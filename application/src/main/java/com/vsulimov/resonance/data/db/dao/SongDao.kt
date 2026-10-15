package com.vsulimov.resonance.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/**
 * Data Access Object for managing offline songs in Room database.
 */
@Dao
interface SongDao {

    /**
     * Fetches a song entity by its unique ID.
     *
     * @param id Target song ID.
     * @return [OfflineSongEntity] or null if not found.
     */
    @Query("SELECT * FROM offline_songs WHERE id = :id")
    suspend fun getSongById(id: String): OfflineSongEntity?

    /**
     * Internal Room query observing all song entities in the database sorted alphabetically by title.
     *
     * @return [Flow] emitting list of all offline song entities.
     */
    @Query("SELECT * FROM offline_songs ORDER BY title COLLATE NOCASE ASC, id ASC")
    fun observeAllSongsInternal(): Flow<List<OfflineSongEntity>>

    /**
     * Observes distinct updates for all song entities in the database sorted alphabetically by title.
     *
     * @return Deduplicated [Flow] emitting list of all offline song entities.
     */
    fun observeAllSongs(): Flow<List<OfflineSongEntity>> = observeAllSongsInternal().distinctUntilChanged()

    /**
     * Internal Room query observing only song entities that have a valid non-null, non-empty local audio file path.
     *
     * @return [Flow] emitting list of downloaded songs.
     */
    @Query(
        "SELECT * FROM offline_songs WHERE localFilePath IS NOT NULL AND localFilePath != '' ORDER BY title COLLATE NOCASE ASC, id ASC"
    )
    fun observeAllDownloadedSongsInternal(): Flow<List<OfflineSongEntity>>

    /**
     * Observes distinct updates for song entities that have a valid non-null, non-empty local audio file path.
     *
     * @return Deduplicated [Flow] emitting list of downloaded songs.
     */
    fun observeAllDownloadedSongs(): Flow<List<OfflineSongEntity>> =
        observeAllDownloadedSongsInternal().distinctUntilChanged()

    /**
     * Retrieves all song entities that have a valid non-null, non-empty local audio file path.
     *
     * @return List of downloaded song entities.
     */
    @Query("SELECT * FROM offline_songs WHERE localFilePath IS NOT NULL AND localFilePath != ''")
    suspend fun getAllDownloadedSongs(): List<OfflineSongEntity>

    /**
     * Retrieves all song entities stored in the local database.
     *
     * @return List of all [OfflineSongEntity] rows.
     */
    @Query("SELECT * FROM offline_songs")
    suspend fun getAllSongs(): List<OfflineSongEntity>

    /**
     * Internal Room query observing all song IDs that have a valid non-null, non-empty local audio file path.
     *
     * @return [Flow] emitting list of downloaded song IDs ordered deterministically.
     */
    @Query("SELECT id FROM offline_songs WHERE localFilePath IS NOT NULL AND localFilePath != '' ORDER BY id ASC")
    fun observeAllDownloadedSongIdsInternal(): Flow<List<String>>

    /**
     * Observes distinct updates for all song IDs that have a valid non-null, non-empty local audio file path.
     *
     * @return Deduplicated [Flow] emitting list of downloaded song IDs.
     */
    fun observeAllDownloadedSongIds(): Flow<List<String>> = observeAllDownloadedSongIdsInternal().distinctUntilChanged()

    /**
     * Observes downloaded song IDs matching a specific list of target song IDs (internal chunk).
     *
     * @param songIds Target song IDs to check chunk.
     * @return [Flow] emitting list of downloaded song IDs from target list ordered deterministically.
     */
    @Query(
        "SELECT id FROM offline_songs WHERE id IN (:songIds) AND localFilePath IS NOT NULL AND localFilePath != '' ORDER BY id ASC"
    )
    fun observeDownloadedSongIdsForSongsInternal(songIds: List<String>): Flow<List<String>>

    /**
     * Observes downloaded song IDs matching a specific list of target song IDs safely handling large lists.
     *
     * @param songIds Target song IDs to check.
     * @return Deduplicated [Flow] emitting list of downloaded song IDs from target list.
     */
    fun observeDownloadedSongIdsForSongs(songIds: List<String>): Flow<List<String>> {
        if (songIds.isEmpty()) return flowOf(emptyList())
        val uniqueIds = songIds.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return observeDownloadedSongIdsForSongsInternal(uniqueIds).distinctUntilChanged()
        }
        val chunkedFlows = uniqueIds
            .asSequence()
            .chunked(Constants.SQLITE_CHUNK_SIZE)
            .map { chunk -> observeDownloadedSongIdsForSongsInternal(chunk).distinctUntilChanged() }
            .toList()
        return combine(chunkedFlows) { arrays ->
            buildList(arrays.sumOf { it.size }) {
                arrays.forEach { addAll(it) }
            }
        }.distinctUntilChanged()
    }

    /**
     * Internal Room query observing downloaded songs belonging to a specific album sorted by disc, track, and title.
     *
     * @param albumId Target album ID.
     * @return [Flow] emitting list of downloaded songs for specified album.
     */
    @Query(
        "SELECT * FROM offline_songs WHERE albumId = :albumId AND localFilePath IS NOT NULL AND localFilePath != '' ORDER BY COALESCE(discNumber, 1) ASC, CASE WHEN track IS NULL OR track <= 0 THEN 1 ELSE 0 END ASC, track ASC, title COLLATE NOCASE ASC, id ASC"
    )
    fun observeDownloadedSongsByAlbumIdInternal(albumId: String): Flow<List<OfflineSongEntity>>

    /**
     * Observes distinct updates for downloaded songs belonging to a specific album sorted by disc, track, and title.
     *
     * @param albumId Target album ID.
     * @return Deduplicated [Flow] emitting list of downloaded songs for specified album.
     */
    fun observeDownloadedSongsByAlbumId(albumId: String): Flow<List<OfflineSongEntity>> =
        observeDownloadedSongsByAlbumIdInternal(albumId).distinctUntilChanged()

    /**
     * Retrieves songs belonging to a specific album sorted by disc, track, and title.
     *
     * @param albumId Target album ID.
     * @return List of songs for specified album.
     */
    @Query(
        "SELECT * FROM offline_songs WHERE albumId = :albumId ORDER BY COALESCE(discNumber, 1) ASC, CASE WHEN track IS NULL OR track <= 0 THEN 1 ELSE 0 END ASC, track ASC, title COLLATE NOCASE ASC, id ASC"
    )
    suspend fun getSongsByAlbumId(albumId: String): List<OfflineSongEntity>

    /**
     * Retrieves songs belonging to a list of specific albums sorted by album, disc, track, and title (internal chunk).
     *
     * @param albumIds Target album IDs.
     * @return List of songs for specified albums.
     */
    @Query(
        "SELECT * FROM offline_songs WHERE albumId IN (:albumIds) ORDER BY albumId ASC, COALESCE(discNumber, 1) ASC, CASE WHEN track IS NULL OR track <= 0 THEN 1 ELSE 0 END ASC, track ASC, title COLLATE NOCASE ASC, id ASC"
    )
    suspend fun getSongsByAlbumIdsInternal(albumIds: List<String>): List<OfflineSongEntity>

    /**
     * Executes multi-chunk reads of songs belonging to sorted deduplicated album IDs inside a single transaction.
     *
     * @param sortedUniqueIds Sorted deduplicated list of album IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of songs ordered deterministically by album, disc, track, and title.
     */
    @Transaction
    suspend fun getSongsByAlbumIdsChunkedInternal(sortedUniqueIds: List<String>): List<OfflineSongEntity> =
        buildList(sortedUniqueIds.size) {
            sortedUniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getSongsByAlbumIdsInternal(chunk))
            }
        }

    /**
     * Retrieves songs belonging to a list of specific albums safely handling large lists.
     *
     * @param albumIds Target album IDs.
     * @return List of songs for specified albums.
     */
    suspend fun getSongsByAlbumIds(albumIds: List<String>): List<OfflineSongEntity> {
        if (albumIds.isEmpty()) return emptyList()
        val sortedUniqueIds = albumIds.asSequence().distinct().sorted().toList()
        if (sortedUniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getSongsByAlbumIdsInternal(sortedUniqueIds)
        }
        return getSongsByAlbumIdsChunkedInternal(sortedUniqueIds)
    }

    /**
     * Internal Room query observing songs associated with a specific artist sorted by title.
     *
     * @param artistId Target artist ID.
     * @return [Flow] emitting list of songs for specified artist.
     */
    @Query("SELECT * FROM offline_songs WHERE artistId = :artistId ORDER BY title COLLATE NOCASE ASC, id ASC")
    fun observeSongsByArtistIdInternal(artistId: String): Flow<List<OfflineSongEntity>>

    /**
     * Observes distinct updates for songs associated with a specific artist sorted by title.
     *
     * @param artistId Target artist ID.
     * @return Deduplicated [Flow] emitting list of songs for specified artist.
     */
    fun observeSongsByArtistId(artistId: String): Flow<List<OfflineSongEntity>> =
        observeSongsByArtistIdInternal(artistId).distinctUntilChanged()

    /**
     * Retrieves songs associated with a specific artist sorted by title.
     *
     * @param artistId Target artist ID.
     * @return List of songs for specified artist.
     */
    @Query("SELECT * FROM offline_songs WHERE artistId = :artistId ORDER BY title COLLATE NOCASE ASC, id ASC")
    suspend fun getSongsByArtistId(artistId: String): List<OfflineSongEntity>

    /**
     * Retrieves songs associated with a list of specific artists (internal chunk).
     *
     * @param artistIds Target artist IDs.
     * @return List of songs for specified artists.
     */
    @Query(
        "SELECT * FROM offline_songs WHERE artistId IN (:artistIds) ORDER BY artistId ASC, title COLLATE NOCASE ASC, id ASC"
    )
    suspend fun getSongsByArtistIdsInternal(artistIds: List<String>): List<OfflineSongEntity>

    /**
     * Executes multi-chunk reads of songs for sorted deduplicated artist IDs inside a single transaction.
     *
     * @param sortedUniqueIds Sorted deduplicated list of artist IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of songs ordered deterministically by artist and title.
     */
    @Transaction
    suspend fun getSongsByArtistIdsChunkedInternal(sortedUniqueIds: List<String>): List<OfflineSongEntity> =
        buildList(sortedUniqueIds.size) {
            sortedUniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getSongsByArtistIdsInternal(chunk))
            }
        }

    /**
     * Retrieves songs associated with a list of specific artists safely handling large lists.
     *
     * @param artistIds Target artist IDs.
     * @return List of songs for specified artists.
     */
    suspend fun getSongsByArtistIds(artistIds: List<String>): List<OfflineSongEntity> {
        if (artistIds.isEmpty()) return emptyList()
        val sortedUniqueIds = artistIds.asSequence().distinct().sorted().toList()
        if (sortedUniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getSongsByArtistIdsInternal(sortedUniqueIds)
        }
        return getSongsByArtistIdsChunkedInternal(sortedUniqueIds)
    }

    /**
     * Internal Room query observing all starred/favorited songs that are strictly downloaded.
     *
     * @return [Flow] emitting list of downloaded starred songs.
     */
    @Query(
        "SELECT * FROM offline_songs WHERE isStarred = 1 AND localFilePath IS NOT NULL AND localFilePath != '' ORDER BY title COLLATE NOCASE ASC, id ASC"
    )
    fun observeStarredDownloadedSongsInternal(): Flow<List<OfflineSongEntity>>

    /**
     * Observes distinct updates for all starred/favorited songs that are strictly downloaded.
     *
     * @return Deduplicated [Flow] emitting list of downloaded starred songs.
     */
    fun observeStarredDownloadedSongs(): Flow<List<OfflineSongEntity>> =
        observeStarredDownloadedSongsInternal().distinctUntilChanged()

    /**
     * Counts the total number of songs that have a valid non-null, non-empty local audio file path.
     *
     * @return Total number of downloaded songs.
     */
    @Query("SELECT COUNT(*) FROM offline_songs WHERE localFilePath IS NOT NULL AND localFilePath != ''")
    suspend fun getDownloadedSongCount(): Int

    /**
     * Inserts or replaces a song entity.
     *
     * @param song Song entity to save.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSong(song: OfflineSongEntity)

    /**
     * Inserts or replaces a list of song entities (internal batch).
     *
     * @param songs List of song entities to save.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSongsInternal(songs: List<OfflineSongEntity>)

    /**
     * Executes multi-chunk insertion of song entities inside a single transaction.
     *
     * @param songs List of song entities exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun insertSongsChunkedInternal(songs: List<OfflineSongEntity>) {
        songs.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            insertSongsInternal(chunk)
        }
    }

    /**
     * Inserts or replaces a list of song entities safely handling large lists.
     *
     * @param songs List of song entities to save.
     */
    suspend fun insertSongs(songs: List<OfflineSongEntity>) {
        if (songs.isEmpty()) return
        if (songs.size <= Constants.SQLITE_CHUNK_SIZE) {
            insertSongsInternal(songs)
            return
        }
        insertSongsChunkedInternal(songs)
    }

    /**
     * Atomically updates only local file path and download timestamp for a song without overwriting
     * concurrent changes to metadata or `isStarred`.
     *
     * @param id Target song ID.
     * @param localFilePath Absolute path to the committed audio file on disk.
     * @param downloadedAt Timestamp when download completed.
     * @return Number of updated rows.
     */
    @Query("UPDATE offline_songs SET localFilePath = :localFilePath, downloadedAt = :downloadedAt WHERE id = :id")
    suspend fun markSongDownloaded(id: String, localFilePath: String, downloadedAt: Long): Int

    /**
     * Updates starred status of a target song.
     *
     * @param id Target song ID.
     * @param isStarred New starred state.
     */
    @Query("UPDATE offline_songs SET isStarred = :isStarred WHERE id = :id")
    suspend fun updateSongStarred(id: String, isStarred: Boolean)

    /**
     * Internal helper clearing starred status for currently starred songs.
     */
    @Query("UPDATE offline_songs SET isStarred = 0 WHERE isStarred = 1")
    suspend fun clearAllSongsStarredStatusInternal()

    /**
     * Internal helper setting starred status for a chunk of song IDs.
     *
     * @param starredIds Chunk of starred song IDs.
     */
    @Query("UPDATE offline_songs SET isStarred = 1 WHERE id IN (:starredIds)")
    suspend fun setSongsStarredStatusInternal(starredIds: List<String>)

    /**
     * Updates starred status for all songs based on list of starred IDs safely handling large lists.
     *
     * @param starredIds List of starred song IDs.
     */
    @Transaction
    suspend fun updateSongsStarredStatus(starredIds: List<String>) {
        clearAllSongsStarredStatusInternal()
        if (starredIds.isEmpty()) return
        starredIds.asSequence().distinct().chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            setSongsStarredStatusInternal(chunk)
        }
    }

    /**
     * Internal helper clearing local file path and download timestamp for a chunk of song IDs.
     *
     * @param ids Chunk of target song IDs.
     */
    @Query("UPDATE offline_songs SET localFilePath = NULL, downloadedAt = 0 WHERE id IN (:ids)")
    suspend fun clearLocalFilePathsInternal(ids: List<String>)

    /**
     * Executes multi-chunk clearing of local file paths inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of song IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun clearLocalFilePathsChunkedInternal(uniqueIds: List<String>) {
        uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            clearLocalFilePathsInternal(chunk)
        }
    }

    /**
     * Clears `localFilePath` and resets `downloadedAt = 0` for a list of song IDs while preserving
     * playlist membership and starred flags, safely handling large lists.
     *
     * @param ids Target song ID list.
     */
    suspend fun clearLocalFilePaths(ids: List<String>) {
        if (ids.isEmpty()) return
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            clearLocalFilePathsInternal(uniqueIds)
            return
        }
        clearLocalFilePathsChunkedInternal(uniqueIds)
    }

    /**
     * Deletes song entities matching list of IDs in a single batch query internally.
     *
     * @param ids Target song ID list chunk.
     */
    @Query("DELETE FROM offline_songs WHERE id IN (:ids)")
    suspend fun deleteSongsByIdsInternal(ids: List<String>)

    /**
     * Executes multi-chunk deletion of deduplicated song IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of song IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun deleteSongsByIdsChunkedInternal(uniqueIds: List<String>) {
        uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            deleteSongsByIdsInternal(chunk)
        }
    }

    /**
     * Deletes song entities matching list of IDs safely handling large lists.
     *
     * @param ids Target song ID list.
     */
    suspend fun deleteSongsByIds(ids: List<String>) {
        if (ids.isEmpty()) return
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            deleteSongsByIdsInternal(uniqueIds)
            return
        }
        deleteSongsByIdsChunkedInternal(uniqueIds)
    }

    /**
     * Clears all songs from database.
     */
    @Query("DELETE FROM offline_songs")
    suspend fun clearAll()

    /**
     * Internal Room query returning distinct song IDs from [songIds] referenced in any playlist.
     *
     * @param songIds Chunk of target song IDs.
     * @return List of song IDs present in `playlist_song_cross_ref`.
     */
    @Query("SELECT DISTINCT songId FROM playlist_song_cross_ref WHERE songId IN (:songIds)")
    suspend fun getSongIdsInPlaylistsInternal(songIds: List<String>): List<String>

    /**
     * Executes multi-chunk checks of playlist membership inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of song IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of song IDs present in playlists.
     */
    @Transaction
    suspend fun getSongIdsInPlaylistsChunkedInternal(uniqueIds: List<String>): List<String> =
        buildList(uniqueIds.size) {
            uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getSongIdsInPlaylistsInternal(chunk))
            }
        }

    /**
     * Returns song IDs from [songIds] that are referenced by at least one playlist, safely handling large lists.
     *
     * @param songIds Target song ID list.
     * @return List of song IDs present in at least one playlist.
     */
    suspend fun getSongIdsInPlaylists(songIds: List<String>): List<String> {
        if (songIds.isEmpty()) return emptyList()
        val uniqueIds = songIds.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getSongIdsInPlaylistsInternal(uniqueIds)
        }
        return getSongIdsInPlaylistsChunkedInternal(uniqueIds)
    }

    /**
     * Fetches song entities matching list of IDs (internal chunk).
     *
     * @param ids Target song ID list chunk.
     * @return List of matching [OfflineSongEntity].
     */
    @Query("SELECT * FROM offline_songs WHERE id IN (:ids)")
    suspend fun getSongsByIdsInternal(ids: List<String>): List<OfflineSongEntity>

    /**
     * Executes multi-chunk reads of song entities matching deduplicated IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of song IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of matching [OfflineSongEntity].
     */
    @Transaction
    suspend fun getSongsByIdsChunkedInternal(uniqueIds: List<String>): List<OfflineSongEntity> =
        buildList(uniqueIds.size) {
            uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getSongsByIdsInternal(chunk))
            }
        }

    /**
     * Fetches song entities matching list of IDs safely handling large lists.
     *
     * @param ids Target song ID list.
     * @return List of matching [OfflineSongEntity].
     */
    suspend fun getSongsByIds(ids: List<String>): List<OfflineSongEntity> {
        if (ids.isEmpty()) return emptyList()
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getSongsByIdsInternal(uniqueIds)
        }
        return getSongsByIdsChunkedInternal(uniqueIds)
    }
}
