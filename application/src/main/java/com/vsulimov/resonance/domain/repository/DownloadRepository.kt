package com.vsulimov.resonance.domain.repository

import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Repository interface for managing offline music downloads and batch queue resolvers.
 */
interface DownloadRepository {

    /**
     * Flow emitting true when a download queue is actively being constructed (resolving albums/tracks).
     */
    val isBuildingQueueState: StateFlow<Boolean>

    /**
     * Flow emitting count of enqueued items so far during active queue construction.
     */
    val buildingQueueCountState: StateFlow<Int>

    /**
     * Cancels active queue construction job if in progress.
     */
    fun cancelBuildingQueue()

    /**
     * Clears completed download task entries from the database queue table.
     */
    suspend fun clearCompletedDownloadTasks()

    /**
     * Resumes pending downloads, interrupted full-library enqueuing, and missing offline cover art
     * on app startup when strict offline mode is disabled.
     */
    fun resumeActiveDownloadsOnAppStart()

    /**
     * Enqueues a single song for offline download.
     *
     * @param song The song model to download.
     */
    suspend fun enqueueSong(song: Child)

    /**
     * Enqueues an entire album for offline download.
     *
     * @param albumId Unique identifier for target album.
     */
    suspend fun enqueueAlbum(albumId: String)

    /**
     * Enqueues an artist (all associated albums and tracks) for offline download.
     *
     * @param artistId Unique identifier for target artist.
     */
    suspend fun enqueueArtist(artistId: String)

    /**
     * Enqueues a playlist (metadata, cross-refs, and tracks) for offline download.
     *
     * @param playlistId Unique identifier for target playlist.
     */
    suspend fun enqueuePlaylist(playlistId: String)

    /**
     * Enqueues the entire server library for offline download by iteratively fetching all albums and tracks.
     */
    suspend fun enqueueEntireLibrary()

    /**
     * Cancels a specific download task and deletes any partial local audio file.
     *
     * @param songId Target song unique ID.
     */
    suspend fun cancelDownload(songId: String)

    /**
     * Cancels all queued and active download tasks and removes them from queue.
     */
    suspend fun cancelAllDownloads()

    /**
     * Removes all failed download tasks from the database.
     */
    suspend fun clearFailedDownloads()

    /**
     * Retries all failed download tasks by resetting their status to QUEUED and starting the service.
     */
    suspend fun retryFailedDownloads()

    /**
     * Pauses the active download queue and notifies the foreground download service if running.
     */
    fun pauseDownloads()

    /**
     * Resumes the download queue and starts the foreground download service when offline mode is disabled.
     */
    fun resumeDownloads()

    /**
     * Deletes a downloaded song from disk and database.
     *
     * @param songId Target song unique ID.
     */
    suspend fun deleteDownloadedSong(songId: String)

    /**
     * Deletes all downloaded songs for an album from disk and database.
     *
     * @param albumId Target album unique ID.
     */
    suspend fun deleteDownloadedAlbum(albumId: String)

    /**
     * Deletes all downloaded songs for an artist from disk and database.
     *
     * @param artistId Target artist unique ID.
     */
    suspend fun deleteDownloadedArtist(artistId: String)

    /**
     * Removes downloaded audio files and active download tasks for all tracks in a playlist while
     * preserving the playlist entity and cross-references, then cleans up unused albums, artists,
     * and orphaned cover art.
     *
     * @param playlistId Target playlist unique ID.
     */
    suspend fun deleteDownloadedPlaylist(playlistId: String)

    /**
     * Deletes all downloaded audio files, permanent offline covers, and clears offline Room metadata.
     */
    suspend fun deleteAllDownloads()

    /**
     * Observes all download tasks ordered by queue time. Emits on every database change, including bytes downloaded.
     *
     * @return [Flow] emitting list of [DownloadTaskEntity].
     */
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

    /**
     * Observes all download tasks, simplifying each item by zeroing `bytesDownloaded` and `updatedAt`
     * to prevent high-frequency UI recompositions when only transfer progress is changing.
     *
     * @return [Flow] emitting list of simplified [DownloadTaskEntity].
     */
    fun observeAllTasksSimplified(): Flow<List<DownloadTaskEntity>>

    /**
     * Observes download tasks for a specific set of song IDs, simplifying each item by zeroing
     * `bytesDownloaded` and `updatedAt` to prevent high-frequency UI recompositions.
     *
     * @param songIds Target song ID list filter.
     * @return [Flow] emitting list of simplified [DownloadTaskEntity] matching target song IDs.
     */
    fun observeTasksForSongIdsSimplified(songIds: List<String>): Flow<List<DownloadTaskEntity>>

    /**
     * Observes count of queued and active downloading tasks.
     *
     * @return [Flow] emitting count of active tasks.
     */
    fun observeActiveTaskCount(): Flow<Int>
}
