package com.vsulimov.resonance.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Data Access Object for managing offline albums in Room database.
 */
@Dao
interface AlbumDao {

    /**
     * Fetches an album entity by its unique ID.
     *
     * @param id Target album ID.
     * @return [OfflineAlbumEntity] or null if not found.
     */
    @Query("SELECT * FROM offline_albums WHERE id = :id")
    suspend fun getAlbumById(id: String): OfflineAlbumEntity?

    /**
     * Fetches album entities matching a list of IDs (internal chunk).
     *
     * @param ids Target album ID list chunk.
     * @return List of matching [OfflineAlbumEntity].
     */
    @Query("SELECT * FROM offline_albums WHERE id IN (:ids)")
    suspend fun getAlbumsByIdsInternal(ids: List<String>): List<OfflineAlbumEntity>

    /**
     * Executes multi-chunk reads of albums matching deduplicated IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of album IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of matching [OfflineAlbumEntity].
     */
    @Transaction
    suspend fun getAlbumsByIdsChunkedInternal(uniqueIds: List<String>): List<OfflineAlbumEntity> =
        buildList(uniqueIds.size) {
            uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getAlbumsByIdsInternal(chunk))
            }
        }

    /**
     * Fetches album entities matching a list of IDs safely handling large lists.
     *
     * @param ids Target album ID list.
     * @return List of matching [OfflineAlbumEntity].
     */
    suspend fun getAlbumsByIds(ids: List<String>): List<OfflineAlbumEntity> {
        if (ids.isEmpty()) return emptyList()
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getAlbumsByIdsInternal(uniqueIds)
        }
        return getAlbumsByIdsChunkedInternal(uniqueIds)
    }

    /**
     * Internal Room query observing an album entity by ID.
     *
     * @param id Target album ID.
     * @return [Flow] emitting album updates or null.
     */
    @Query("SELECT * FROM offline_albums WHERE id = :id")
    fun observeAlbumByIdInternal(id: String): Flow<OfflineAlbumEntity?>

    /**
     * Observes distinct updates for an album entity by ID.
     *
     * @param id Target album ID.
     * @return Deduplicated [Flow] emitting album updates or null.
     */
    fun observeAlbumById(id: String): Flow<OfflineAlbumEntity?> = observeAlbumByIdInternal(id).distinctUntilChanged()

    /**
     * Internal Room query observing all offline albums sorted alphabetically by name.
     *
     * @return [Flow] emitting list of all albums.
     */
    @Query("SELECT * FROM offline_albums ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun observeAllAlbumsInternal(): Flow<List<OfflineAlbumEntity>>

    /**
     * Retrieves all album entities stored in the local database.
     *
     * @return List of all [OfflineAlbumEntity] rows.
     */
    @Query("SELECT * FROM offline_albums")
    suspend fun getAllAlbums(): List<OfflineAlbumEntity>

    /**
     * Observes distinct updates for all offline albums sorted alphabetically by name.
     *
     * @return Deduplicated [Flow] emitting list of all albums.
     */
    fun observeAllAlbums(): Flow<List<OfflineAlbumEntity>> = observeAllAlbumsInternal().distinctUntilChanged()

    /**
     * Internal Room query observing offline albums that contain at least one downloaded song.
     *
     * @return [Flow] emitting list of albums with downloaded songs.
     */
    @Query(
        "SELECT * FROM offline_albums WHERE id IN (SELECT albumId FROM offline_songs WHERE localFilePath IS NOT NULL AND localFilePath != '' AND albumId IS NOT NULL) ORDER BY name COLLATE NOCASE ASC, id ASC"
    )
    fun observeAlbumsWithDownloadedSongsInternal(): Flow<List<OfflineAlbumEntity>>

    /**
     * Observes distinct updates for offline albums containing at least one downloaded song sorted by name.
     *
     * @return Deduplicated [Flow] emitting list of albums with downloaded songs.
     */
    fun observeAlbumsWithDownloadedSongs(): Flow<List<OfflineAlbumEntity>> =
        observeAlbumsWithDownloadedSongsInternal().distinctUntilChanged()

    /**
     * Internal Room query observing albums for a specific artist with at least one downloaded song.
     *
     * @param artistId Target artist ID.
     * @return [Flow] emitting list of albums with downloaded songs for specified artist.
     */
    @Query(
        "SELECT * FROM offline_albums WHERE artistId = :artistId AND EXISTS (SELECT 1 FROM offline_songs s WHERE s.albumId = offline_albums.id AND s.localFilePath IS NOT NULL AND s.localFilePath != '') ORDER BY year DESC, name COLLATE NOCASE ASC, id ASC"
    )
    fun observeAlbumsByArtistIdWithDownloadedSongsInternal(artistId: String): Flow<List<OfflineAlbumEntity>>

    /**
     * Observes distinct updates for albums associated with an artist containing at least one downloaded song.
     *
     * @param artistId Target artist ID.
     * @return Deduplicated [Flow] emitting list of albums with downloaded songs for specified artist.
     */
    fun observeAlbumsByArtistIdWithDownloadedSongs(artistId: String): Flow<List<OfflineAlbumEntity>> =
        observeAlbumsByArtistIdWithDownloadedSongsInternal(artistId).distinctUntilChanged()

    /**
     * Retrieves albums associated with a list of specific artists (internal chunk).
     *
     * @param artistIds Target artist IDs.
     * @return List of offline albums for specified artists.
     */
    @Query(
        "SELECT * FROM offline_albums WHERE artistId IN (:artistIds) ORDER BY artistId ASC, year DESC, name COLLATE NOCASE ASC, id ASC"
    )
    suspend fun getAlbumsByArtistIdsInternal(artistIds: List<String>): List<OfflineAlbumEntity>

    /**
     * Executes multi-chunk reads of albums for sorted deduplicated artist IDs inside a single transaction.
     *
     * @param sortedUniqueIds Sorted deduplicated list of artist IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of offline albums ordered deterministically by artist, year, and name.
     */
    @Transaction
    suspend fun getAlbumsByArtistIdsChunkedInternal(sortedUniqueIds: List<String>): List<OfflineAlbumEntity> =
        buildList(sortedUniqueIds.size) {
            sortedUniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getAlbumsByArtistIdsInternal(chunk))
            }
        }

    /**
     * Retrieves albums associated with a list of specific artists safely handling large lists.
     *
     * @param artistIds Target artist IDs.
     * @return List of offline albums for specified artists.
     */
    suspend fun getAlbumsByArtistIds(artistIds: List<String>): List<OfflineAlbumEntity> {
        if (artistIds.isEmpty()) return emptyList()
        val sortedUniqueIds = artistIds.asSequence().distinct().sorted().toList()
        if (sortedUniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getAlbumsByArtistIdsInternal(sortedUniqueIds)
        }
        return getAlbumsByArtistIdsChunkedInternal(sortedUniqueIds)
    }

    /**
     * Internal Room query observing starred offline albums containing at least one downloaded song.
     *
     * @return [Flow] emitting list of starred albums with downloaded songs.
     */
    @Query(
        "SELECT * FROM offline_albums WHERE isStarred = 1 AND EXISTS (SELECT 1 FROM offline_songs s WHERE s.albumId = offline_albums.id AND s.localFilePath IS NOT NULL AND s.localFilePath != '') ORDER BY name COLLATE NOCASE ASC, id ASC"
    )
    fun observeStarredAlbumsWithDownloadedSongsInternal(): Flow<List<OfflineAlbumEntity>>

    /**
     * Observes distinct updates for starred offline albums containing at least one downloaded song.
     *
     * @return Deduplicated [Flow] emitting list of starred albums with downloaded songs.
     */
    fun observeStarredAlbumsWithDownloadedSongs(): Flow<List<OfflineAlbumEntity>> =
        observeStarredAlbumsWithDownloadedSongsInternal().distinctUntilChanged()

    /**
     * Inserts or replaces an album entity.
     *
     * @param album Album entity to save.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlbum(album: OfflineAlbumEntity)

    /**
     * Updates starred status of a target album.
     *
     * @param id Target album ID.
     * @param isStarred New starred state.
     */
    @Query("UPDATE offline_albums SET isStarred = :isStarred WHERE id = :id")
    suspend fun updateAlbumStarred(id: String, isStarred: Boolean)

    /**
     * Internal helper clearing starred status for currently starred albums.
     */
    @Query("UPDATE offline_albums SET isStarred = 0 WHERE isStarred = 1")
    suspend fun clearAllAlbumsStarredStatusInternal()

    /**
     * Internal helper setting starred status for a chunk of album IDs.
     *
     * @param starredIds Chunk of starred album IDs.
     */
    @Query("UPDATE offline_albums SET isStarred = 1 WHERE id IN (:starredIds)")
    suspend fun setAlbumsStarredStatusInternal(starredIds: List<String>)

    /**
     * Updates starred status for all albums based on list of starred IDs safely handling large lists.
     *
     * @param starredIds List of starred album IDs.
     */
    @Transaction
    suspend fun updateAlbumsStarredStatus(starredIds: List<String>) {
        clearAllAlbumsStarredStatusInternal()
        if (starredIds.isEmpty()) return
        starredIds.asSequence().distinct().chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            setAlbumsStarredStatusInternal(chunk)
        }
    }

    /**
     * Deletes an album entity by ID.
     *
     * @param id Target album ID.
     */
    @Query("DELETE FROM offline_albums WHERE id = :id")
    suspend fun deleteAlbumById(id: String)

    /**
     * Deletes album entities matching a chunk of IDs.
     *
     * @param ids Target album ID list chunk.
     */
    @Query("DELETE FROM offline_albums WHERE id IN (:ids)")
    suspend fun deleteAlbumsByIdsInternal(ids: List<String>)

    /**
     * Executes multi-chunk deletion of deduplicated album IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of album IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun deleteAlbumsByIdsChunkedInternal(uniqueIds: List<String>) {
        uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            deleteAlbumsByIdsInternal(chunk)
        }
    }

    /**
     * Deletes album entities matching a list of IDs safely handling large lists.
     *
     * @param ids Target album ID list.
     */
    suspend fun deleteAlbumsByIds(ids: List<String>) {
        if (ids.isEmpty()) return
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            deleteAlbumsByIdsInternal(uniqueIds)
            return
        }
        deleteAlbumsByIdsChunkedInternal(uniqueIds)
    }

    /**
     * Clears all albums from database.
     */
    @Query("DELETE FROM offline_albums")
    suspend fun clearAll()
}
