package com.vsulimov.resonance.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Data Access Object for managing offline artists in Room database.
 */
@Dao
interface ArtistDao {

    /**
     * Fetches an artist entity by unique ID.
     *
     * @param id Target artist ID.
     * @return [OfflineArtistEntity] or null if not found.
     */
    @Query("SELECT * FROM offline_artists WHERE id = :id")
    suspend fun getArtistById(id: String): OfflineArtistEntity?

    /**
     * Retrieves all artist entities stored in the local database.
     *
     * @return List of all [OfflineArtistEntity] rows.
     */
    @Query("SELECT * FROM offline_artists")
    suspend fun getAllArtists(): List<OfflineArtistEntity>

    /**
     * Fetches artist entities matching a list of IDs (internal chunk).
     *
     * @param ids Target artist ID list chunk.
     * @return List of matching [OfflineArtistEntity].
     */
    @Query("SELECT * FROM offline_artists WHERE id IN (:ids)")
    suspend fun getArtistsByIdsInternal(ids: List<String>): List<OfflineArtistEntity>

    /**
     * Executes multi-chunk reads of artists matching deduplicated IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of artist IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of matching [OfflineArtistEntity].
     */
    @Transaction
    suspend fun getArtistsByIdsChunkedInternal(uniqueIds: List<String>): List<OfflineArtistEntity> =
        buildList(uniqueIds.size) {
            uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getArtistsByIdsInternal(chunk))
            }
        }

    /**
     * Fetches artist entities matching a list of IDs safely handling large lists.
     *
     * @param ids Target artist ID list.
     * @return List of matching [OfflineArtistEntity].
     */
    suspend fun getArtistsByIds(ids: List<String>): List<OfflineArtistEntity> {
        if (ids.isEmpty()) return emptyList()
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getArtistsByIdsInternal(uniqueIds)
        }
        return getArtistsByIdsChunkedInternal(uniqueIds)
    }

    /**
     * Internal Room query observing an artist entity by ID.
     *
     * @param id Target artist ID.
     * @return [Flow] emitting artist updates or null.
     */
    @Query("SELECT * FROM offline_artists WHERE id = :id")
    fun observeArtistByIdInternal(id: String): Flow<OfflineArtistEntity?>

    /**
     * Observes distinct updates for an artist entity by ID.
     *
     * @param id Target artist ID.
     * @return Deduplicated [Flow] emitting artist updates or null.
     */
    fun observeArtistById(id: String): Flow<OfflineArtistEntity?> = observeArtistByIdInternal(id).distinctUntilChanged()

    /**
     * Internal Room query observing all offline artists sorted alphabetically by name.
     *
     * @return [Flow] emitting list of all artists.
     */
    @Query("SELECT * FROM offline_artists ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun observeAllArtistsInternal(): Flow<List<OfflineArtistEntity>>

    /**
     * Observes distinct updates for all offline artists sorted alphabetically by name.
     *
     * @return Deduplicated [Flow] emitting list of all artists.
     */
    fun observeAllArtists(): Flow<List<OfflineArtistEntity>> = observeAllArtistsInternal().distinctUntilChanged()

    /**
     * Internal Room query observing offline artists associated with at least one downloaded song or album.
     *
     * @return [Flow] emitting list of artists with downloaded songs or albums.
     */
    @Query(
        """
        SELECT * FROM offline_artists a
        WHERE EXISTS (
            SELECT 1 FROM offline_songs s
            WHERE s.artistId = a.id
            AND s.localFilePath IS NOT NULL AND s.localFilePath != ''
        )
        OR EXISTS (
            SELECT 1 FROM offline_albums al
            INNER JOIN offline_songs s ON s.albumId = al.id
            WHERE al.artistId = a.id
            AND s.localFilePath IS NOT NULL AND s.localFilePath != ''
        )
        ORDER BY a.name COLLATE NOCASE ASC, a.id ASC
        """
    )
    fun observeArtistsWithDownloadedSongsInternal(): Flow<List<OfflineArtistEntity>>

    /**
     * Observes distinct updates for offline artists associated with at least one downloaded song or album.
     *
     * @return Deduplicated [Flow] emitting list of artists with downloaded songs or albums.
     */
    fun observeArtistsWithDownloadedSongs(): Flow<List<OfflineArtistEntity>> =
        observeArtistsWithDownloadedSongsInternal().distinctUntilChanged()

    /**
     * Internal Room query observing starred offline artists associated with at least one downloaded song or album.
     *
     * @return [Flow] emitting list of starred artists with downloaded songs or albums.
     */
    @Query(
        """
        SELECT * FROM offline_artists a
        WHERE a.isStarred = 1
        AND (
            EXISTS (
                SELECT 1 FROM offline_songs s
                WHERE s.artistId = a.id
                AND s.localFilePath IS NOT NULL AND s.localFilePath != ''
            )
            OR EXISTS (
                SELECT 1 FROM offline_albums al
                INNER JOIN offline_songs s ON s.albumId = al.id
                WHERE al.artistId = a.id
                AND s.localFilePath IS NOT NULL AND s.localFilePath != ''
            )
        )
        ORDER BY a.name COLLATE NOCASE ASC, a.id ASC
        """
    )
    fun observeStarredArtistsWithDownloadedSongsInternal(): Flow<List<OfflineArtistEntity>>

    /**
     * Observes distinct updates for starred offline artists associated with at least one downloaded song or album.
     *
     * @return Deduplicated [Flow] emitting list of starred artists with downloaded songs or albums.
     */
    fun observeStarredArtistsWithDownloadedSongs(): Flow<List<OfflineArtistEntity>> =
        observeStarredArtistsWithDownloadedSongsInternal().distinctUntilChanged()

    /**
     * Inserts or replaces an artist entity.
     *
     * @param artist Artist entity to save.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArtist(artist: OfflineArtistEntity)

    /**
     * Internal method to insert a chunk of artist entities.
     *
     * @param artists Chunk of artist entities.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArtistsInternal(artists: List<OfflineArtistEntity>)

    /**
     * Executes multi-chunk insertion of artist entities inside a single transaction.
     *
     * @param artists List of artist entities exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun insertArtistsChunkedInternal(artists: List<OfflineArtistEntity>) {
        artists.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            insertArtistsInternal(chunk)
        }
    }

    /**
     * Inserts or replaces a list of artist entities safely handling large lists.
     *
     * @param artists List of artist entities to save.
     */
    suspend fun insertArtists(artists: List<OfflineArtistEntity>) {
        if (artists.isEmpty()) return
        if (artists.size <= Constants.SQLITE_CHUNK_SIZE) {
            insertArtistsInternal(artists)
            return
        }
        insertArtistsChunkedInternal(artists)
    }

    /**
     * Updates starred status of a target artist.
     *
     * @param id Target artist ID.
     * @param isStarred New starred state.
     */
    @Query("UPDATE offline_artists SET isStarred = :isStarred WHERE id = :id")
    suspend fun updateArtistStarred(id: String, isStarred: Boolean)

    /**
     * Internal helper clearing starred status for currently starred artists.
     */
    @Query("UPDATE offline_artists SET isStarred = 0 WHERE isStarred = 1")
    suspend fun clearAllArtistsStarredStatusInternal()

    /**
     * Internal helper setting starred status for a chunk of artist IDs.
     *
     * @param starredIds Chunk of starred artist IDs.
     */
    @Query("UPDATE offline_artists SET isStarred = 1 WHERE id IN (:starredIds)")
    suspend fun setArtistsStarredStatusInternal(starredIds: List<String>)

    /**
     * Updates starred status for all artists based on list of starred IDs safely handling large lists.
     *
     * @param starredIds List of starred artist IDs.
     */
    @Transaction
    suspend fun updateArtistsStarredStatus(starredIds: List<String>) {
        clearAllArtistsStarredStatusInternal()
        if (starredIds.isEmpty()) return
        starredIds.asSequence().distinct().chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            setArtistsStarredStatusInternal(chunk)
        }
    }

    /**
     * Deletes artist entities matching a chunk of IDs.
     *
     * @param ids Target artist ID list chunk.
     */
    @Query("DELETE FROM offline_artists WHERE id IN (:ids)")
    suspend fun deleteArtistsByIdsInternal(ids: List<String>)

    /**
     * Executes multi-chunk deletion of deduplicated artist IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of artist IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun deleteArtistsByIdsChunkedInternal(uniqueIds: List<String>) {
        uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            deleteArtistsByIdsInternal(chunk)
        }
    }

    /**
     * Deletes artist entities matching a list of IDs safely handling large lists.
     *
     * @param ids Target artist ID list.
     */
    suspend fun deleteArtistsByIds(ids: List<String>) {
        if (ids.isEmpty()) return
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            deleteArtistsByIdsInternal(uniqueIds)
            return
        }
        deleteArtistsByIdsChunkedInternal(uniqueIds)
    }

    /**
     * Clears all artists from database.
     */
    @Query("DELETE FROM offline_artists")
    suspend fun clearAll()
}
