package com.vsulimov.resonance.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.data.db.entity.OfflinePlaylistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.db.entity.PlaylistSongCrossRefEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Aggregated downloaded track count and total duration in seconds for an offline playlist.
 *
 * @property playlistId Target playlist unique ID.
 * @property songCount Number of downloaded tracks in the playlist.
 * @property duration Total duration in seconds across downloaded tracks.
 */
data class PlaylistDownloadedStats(val playlistId: String, val songCount: Int, val duration: Long)

/**
 * Data Access Object for managing offline playlists and cross-references in Room database.
 */
@Dao
interface PlaylistDao {

    /**
     * Fetches a playlist entity by unique ID.
     *
     * @param id Target playlist ID.
     * @return [OfflinePlaylistEntity] or null if not found.
     */
    @Query("SELECT * FROM offline_playlists WHERE id = :id")
    suspend fun getPlaylistById(id: String): OfflinePlaylistEntity?

    /**
     * Fetches playlist entities matching a chunk of IDs.
     *
     * @param ids Target playlist ID chunk.
     * @return List of matching [OfflinePlaylistEntity].
     */
    @Query("SELECT * FROM offline_playlists WHERE id IN (:ids)")
    suspend fun getPlaylistsByIdsInternal(ids: List<String>): List<OfflinePlaylistEntity>

    /**
     * Executes multi-chunk reads of playlist entities matching deduplicated IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of playlist IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of matching [OfflinePlaylistEntity].
     */
    @Transaction
    suspend fun getPlaylistsByIdsChunkedInternal(uniqueIds: List<String>): List<OfflinePlaylistEntity> =
        buildList(uniqueIds.size) {
            uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getPlaylistsByIdsInternal(chunk))
            }
        }

    /**
     * Fetches playlist entities matching a list of IDs safely handling large lists.
     *
     * @param ids Target playlist ID list.
     * @return List of matching [OfflinePlaylistEntity].
     */
    suspend fun getPlaylistsByIds(ids: List<String>): List<OfflinePlaylistEntity> {
        if (ids.isEmpty()) return emptyList()
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getPlaylistsByIdsInternal(uniqueIds)
        }
        return getPlaylistsByIdsChunkedInternal(uniqueIds)
    }

    /**
     * Internal Room query observing a playlist entity by ID.
     *
     * @param id Target playlist ID.
     * @return [Flow] emitting playlist updates or null.
     */
    @Query("SELECT * FROM offline_playlists WHERE id = :id")
    fun observePlaylistByIdInternal(id: String): Flow<OfflinePlaylistEntity?>

    /**
     * Observes distinct updates for a playlist entity by ID.
     *
     * @param id Target playlist ID.
     * @return Deduplicated [Flow] emitting playlist updates or null.
     */
    fun observePlaylistById(id: String): Flow<OfflinePlaylistEntity?> =
        observePlaylistByIdInternal(id).distinctUntilChanged()

    /**
     * Internal Room query observing all offline playlists sorted alphabetically by name.
     *
     * @return [Flow] emitting list of all playlists.
     */
    @Query("SELECT * FROM offline_playlists ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun observeAllPlaylistsInternal(): Flow<List<OfflinePlaylistEntity>>

    /**
     * Observes distinct updates for all offline playlists sorted alphabetically by name.
     *
     * @return Deduplicated [Flow] emitting list of all playlists.
     */
    fun observeAllPlaylists(): Flow<List<OfflinePlaylistEntity>> = observeAllPlaylistsInternal().distinctUntilChanged()

    /**
     * Retrieves all offline playlists sorted alphabetically by name.
     *
     * @return List of all playlists.
     */
    @Query("SELECT * FROM offline_playlists ORDER BY name COLLATE NOCASE ASC, id ASC")
    suspend fun getAllPlaylists(): List<OfflinePlaylistEntity>

    /**
     * Internal Room query observing offline playlists associated with at least one downloaded song sorted by name.
     *
     * @return [Flow] emitting list of playlists with downloaded songs.
     */
    @Query(
        """
        SELECT * FROM offline_playlists p
        WHERE EXISTS (
            SELECT 1 FROM playlist_song_cross_ref ref
            INNER JOIN offline_songs s ON ref.songId = s.id
            WHERE ref.playlistId = p.id
            AND s.localFilePath IS NOT NULL AND s.localFilePath != ''
        )
        ORDER BY p.name COLLATE NOCASE ASC, p.id ASC
        """
    )
    fun observePlaylistsWithDownloadedSongsInternal(): Flow<List<OfflinePlaylistEntity>>

    /**
     * Observes distinct updates for offline playlists associated with at least one downloaded song sorted by name.
     *
     * @return Deduplicated [Flow] emitting list of playlists with downloaded songs.
     */
    fun observePlaylistsWithDownloadedSongs(): Flow<List<OfflinePlaylistEntity>> =
        observePlaylistsWithDownloadedSongsInternal().distinctUntilChanged()

    /**
     * Internal Room query aggregating downloaded track count and duration per playlist.
     *
     * @return [Flow] emitting aggregated download stats per playlist.
     */
    @Query(
        """
        SELECT ref.playlistId AS playlistId,
               COUNT(s.id) AS songCount,
               COALESCE(SUM(CASE WHEN s.duration > 0 THEN s.duration ELSE 0 END), 0) AS duration
        FROM playlist_song_cross_ref ref
        INNER JOIN offline_songs s ON ref.songId = s.id
        WHERE s.localFilePath IS NOT NULL AND s.localFilePath != ''
        GROUP BY ref.playlistId
        ORDER BY ref.playlistId ASC
        """
    )
    fun observeDownloadedPlaylistStatsInternal(): Flow<List<PlaylistDownloadedStats>>

    /**
     * Observes distinct updates for downloaded track count and duration per playlist.
     *
     * @return Deduplicated [Flow] emitting aggregated download stats per playlist.
     */
    fun observeDownloadedPlaylistStats(): Flow<List<PlaylistDownloadedStats>> =
        observeDownloadedPlaylistStatsInternal().distinctUntilChanged()

    /**
     * Internal Room query observing songs contained within a playlist ordered by cross-reference position.
     *
     * @param playlistId Target playlist ID.
     * @return [Flow] emitting ordered song entities for playlist.
     */
    @Query(
        """
        SELECT s.* FROM offline_songs s
        INNER JOIN playlist_song_cross_ref ref ON s.id = ref.songId
        WHERE ref.playlistId = :playlistId
        ORDER BY ref.position ASC
        """
    )
    fun observeSongsForPlaylistInternal(playlistId: String): Flow<List<OfflineSongEntity>>

    /**
     * Observes distinct updates for songs contained within a playlist ordered by cross-reference position.
     *
     * @param playlistId Target playlist ID.
     * @return Deduplicated [Flow] emitting ordered song entities for playlist.
     */
    fun observeSongsForPlaylist(playlistId: String): Flow<List<OfflineSongEntity>> =
        observeSongsForPlaylistInternal(playlistId).distinctUntilChanged()

    /**
     * Internal Room query observing downloaded songs contained within a playlist ordered by cross-reference position.
     *
     * @param playlistId Target playlist ID.
     * @return [Flow] emitting ordered downloaded song entities for playlist.
     */
    @Query(
        """
        SELECT s.* FROM offline_songs s
        INNER JOIN playlist_song_cross_ref ref ON s.id = ref.songId
        WHERE ref.playlistId = :playlistId
        AND s.localFilePath IS NOT NULL AND s.localFilePath != ''
        ORDER BY ref.position ASC
        """
    )
    fun observeDownloadedSongsForPlaylistInternal(playlistId: String): Flow<List<OfflineSongEntity>>

    /**
     * Observes distinct updates for downloaded songs contained within a playlist ordered by cross-reference position.
     *
     * @param playlistId Target playlist ID.
     * @return Deduplicated [Flow] emitting ordered downloaded song entities for playlist.
     */
    fun observeDownloadedSongsForPlaylist(playlistId: String): Flow<List<OfflineSongEntity>> =
        observeDownloadedSongsForPlaylistInternal(playlistId).distinctUntilChanged()

    /**
     * Retrieves songs contained within a playlist ordered by cross-reference position.
     *
     * @param playlistId Target playlist ID.
     * @return Ordered song entities for playlist.
     */
    @Query(
        """
        SELECT s.* FROM offline_songs s
        INNER JOIN playlist_song_cross_ref ref ON s.id = ref.songId
        WHERE ref.playlistId = :playlistId
        ORDER BY ref.position ASC
        """
    )
    suspend fun getSongsForPlaylist(playlistId: String): List<OfflineSongEntity>

    /**
     * Upserts a playlist entity.
     *
     * @param playlist Playlist entity to save.
     */
    @Upsert
    suspend fun insertPlaylist(playlist: OfflinePlaylistEntity)

    /**
     * Internal method to upsert a chunk of playlist entities.
     *
     * @param playlists Chunk of playlist entities.
     */
    @Upsert
    suspend fun insertPlaylistsInternal(playlists: List<OfflinePlaylistEntity>)

    /**
     * Executes multi-chunk upserts of playlist entities inside a single transaction.
     *
     * @param playlists List of playlist entities exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun insertPlaylistsChunkedInternal(playlists: List<OfflinePlaylistEntity>) {
        playlists.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            insertPlaylistsInternal(chunk)
        }
    }

    /**
     * Upserts a list of playlist entities safely handling large lists.
     *
     * @param playlists List of playlist entities to save.
     */
    suspend fun insertPlaylists(playlists: List<OfflinePlaylistEntity>) {
        if (playlists.isEmpty()) return
        if (playlists.size <= Constants.SQLITE_CHUNK_SIZE) {
            insertPlaylistsInternal(playlists)
            return
        }
        insertPlaylistsChunkedInternal(playlists)
    }

    /**
     * Internal method to insert a chunk of cross-reference entities.
     *
     * @param crossRefs Chunk of playlist-song mappings.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSongCrossRefsInternal(crossRefs: List<PlaylistSongCrossRefEntity>)

    /**
     * Executes multi-chunk insertions of cross-reference entities inside a single transaction.
     *
     * @param crossRefs List of playlist-song mappings exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun insertPlaylistSongCrossRefsChunkedInternal(crossRefs: List<PlaylistSongCrossRefEntity>) {
        crossRefs.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            insertPlaylistSongCrossRefsInternal(chunk)
        }
    }

    /**
     * Inserts or replaces cross-reference entities safely handling large lists.
     *
     * @param crossRefs List of playlist-song mappings.
     */
    suspend fun insertPlaylistSongCrossRefs(crossRefs: List<PlaylistSongCrossRefEntity>) {
        if (crossRefs.isEmpty()) return
        if (crossRefs.size <= Constants.SQLITE_CHUNK_SIZE) {
            insertPlaylistSongCrossRefsInternal(crossRefs)
            return
        }
        insertPlaylistSongCrossRefsChunkedInternal(crossRefs)
    }

    /**
     * Deletes all cross-reference entries for a playlist.
     *
     * @param playlistId Target playlist ID.
     */
    @Query("DELETE FROM playlist_song_cross_ref WHERE playlistId = :playlistId")
    suspend fun deletePlaylistSongCrossRefs(playlistId: String)

    /**
     * Retrieves ordered song IDs contained within a playlist by cross-reference position.
     *
     * @param playlistId Target playlist ID.
     * @return Ordered song ID list for playlist.
     */
    @Query("SELECT songId FROM playlist_song_cross_ref WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getSongIdsForPlaylist(playlistId: String): List<String>

    /**
     * Retrieves cross-references for a chunk of playlists ordered deterministically by playlist and position.
     *
     * @param playlistIds Target playlist IDs chunk.
     * @return Ordered list of cross-references for specified playlists.
     */
    @Query(
        "SELECT * FROM playlist_song_cross_ref WHERE playlistId IN (:playlistIds) ORDER BY playlistId ASC, position ASC"
    )
    suspend fun getPlaylistSongCrossRefsInternal(playlistIds: List<String>): List<PlaylistSongCrossRefEntity>

    /**
     * Executes multi-chunk reads of cross-references for sorted deduplicated playlist IDs inside a single transaction.
     *
     * @param sortedUniqueIds Sorted deduplicated list of playlist IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined ordered list of cross-references for specified playlists.
     */
    @Transaction
    suspend fun getPlaylistSongCrossRefsChunkedInternal(
        sortedUniqueIds: List<String>
    ): List<PlaylistSongCrossRefEntity> = buildList(sortedUniqueIds.size) {
        sortedUniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            addAll(getPlaylistSongCrossRefsInternal(chunk))
        }
    }

    /**
     * Retrieves cross-references for a list of playlists safely handling large lists.
     *
     * @param playlistIds Target playlist IDs.
     * @return Ordered list of all cross-references for specified playlists.
     */
    suspend fun getPlaylistSongCrossRefs(playlistIds: List<String>): List<PlaylistSongCrossRefEntity> {
        if (playlistIds.isEmpty()) return emptyList()
        val sortedUniqueIds = playlistIds.asSequence().distinct().sorted().toList()
        if (sortedUniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getPlaylistSongCrossRefsInternal(sortedUniqueIds)
        }
        return getPlaylistSongCrossRefsChunkedInternal(sortedUniqueIds)
    }

    /**
     * Counts how many cross-reference entries exist for a playlist.
     *
     * @param playlistId Target playlist ID.
     * @return Number of cross-reference entries.
     */
    @Query("SELECT COUNT(*) FROM playlist_song_cross_ref WHERE playlistId = :playlistId")
    suspend fun getPlaylistSongCount(playlistId: String): Int

    /**
     * Transactionally updates playlist and replaces all contained song cross-references in order.
     *
     * @param playlist Playlist entity.
     * @param songs Ordered list of song entities within playlist.
     */
    @Transaction
    suspend fun updatePlaylistWithSongs(playlist: OfflinePlaylistEntity, songs: List<OfflineSongEntity>) {
        insertPlaylist(playlist)
        deletePlaylistSongCrossRefs(playlist.id)
        if (songs.isEmpty()) return
        val crossRefs = songs.mapIndexed { index, song ->
            PlaylistSongCrossRefEntity(
                playlistId = playlist.id,
                songId = song.id,
                position = index
            )
        }
        insertPlaylistSongCrossRefs(crossRefs)
    }

    /**
     * Transactionally updates playlist entity and replaces all contained song ID cross-references in order.
     *
     * @param playlist Playlist entity.
     * @param songIds Ordered list of song IDs within playlist.
     */
    @Transaction
    suspend fun updatePlaylistWithSongIds(playlist: OfflinePlaylistEntity, songIds: List<String>) {
        insertPlaylist(playlist)
        deletePlaylistSongCrossRefs(playlist.id)
        if (songIds.isEmpty()) return
        val crossRefs = songIds.mapIndexed { index, songId ->
            PlaylistSongCrossRefEntity(
                playlistId = playlist.id,
                songId = songId,
                position = index
            )
        }
        insertPlaylistSongCrossRefs(crossRefs)
    }

    /**
     * Deletes a playlist entity by ID.
     *
     * @param id Target playlist ID.
     */
    @Query("DELETE FROM offline_playlists WHERE id = :id")
    suspend fun deletePlaylistById(id: String)

    /**
     * Clears all playlists from database.
     */
    @Query("DELETE FROM offline_playlists")
    suspend fun clearAll()

    /**
     * Internal Room query observing playlist IDs that contain a specific song ID ordered deterministically.
     *
     * @param songId Target song unique ID.
     * @return [Flow] emitting ordered list of containing playlist IDs.
     */
    @Query("SELECT DISTINCT playlistId FROM playlist_song_cross_ref WHERE songId = :songId ORDER BY playlistId ASC")
    fun observePlaylistIdsContainingSongInternal(songId: String): Flow<List<String>>

    /**
     * Observes distinct updates for playlist IDs that contain a specific song ID.
     *
     * @param songId Target song unique ID.
     * @return Deduplicated [Flow] emitting ordered list of containing playlist IDs.
     */
    fun observePlaylistIdsContainingSong(songId: String): Flow<List<String>> =
        observePlaylistIdsContainingSongInternal(songId).distinctUntilChanged()

    /**
     * Retrieves ordered list of playlist IDs that contain a specific song ID.
     *
     * @param songId Target song unique ID.
     * @return Ordered list of containing playlist IDs.
     */
    @Query("SELECT DISTINCT playlistId FROM playlist_song_cross_ref WHERE songId = :songId ORDER BY playlistId ASC")
    suspend fun getPlaylistIdsContainingSong(songId: String): List<String>
}
