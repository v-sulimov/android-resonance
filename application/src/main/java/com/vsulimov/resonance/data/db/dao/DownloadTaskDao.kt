package com.vsulimov.resonance.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn

private val ACTIVE_DOWNLOAD_STATUSES = listOf(
    DownloadStatus.QUEUED,
    DownloadStatus.DOWNLOADING
)

/**
 * Data Access Object for managing download tasks in Room database.
 */
@Dao
interface DownloadTaskDao {

    /**
     * Fetches a task entity by unique ID.
     *
     * @param id Target task ID.
     * @return [DownloadTaskEntity] or null if not found.
     */
    @Query("SELECT * FROM download_tasks WHERE id = :id")
    suspend fun getTaskById(id: String): DownloadTaskEntity?

    /**
     * Fetches task entities matching a list of song IDs (internal chunk).
     *
     * @param songIds Target song ID list chunk.
     * @return List of matching [DownloadTaskEntity].
     */
    @Query("SELECT * FROM download_tasks WHERE songId IN (:songIds)")
    suspend fun getTasksBySongIdsInternal(songIds: List<String>): List<DownloadTaskEntity>

    /**
     * Executes multi-chunk reads of download tasks matching deduplicated song IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of song IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     * @return Combined list of matching [DownloadTaskEntity].
     */
    @Transaction
    suspend fun getTasksBySongIdsChunkedInternal(uniqueIds: List<String>): List<DownloadTaskEntity> =
        buildList(uniqueIds.size) {
            uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
                addAll(getTasksBySongIdsInternal(chunk))
            }
        }

    /**
     * Fetches task entities matching a list of song IDs safely handling large lists.
     *
     * @param songIds Target song ID list.
     * @return List of matching [DownloadTaskEntity].
     */
    suspend fun getTasksBySongIds(songIds: List<String>): List<DownloadTaskEntity> {
        if (songIds.isEmpty()) return emptyList()
        val uniqueIds = songIds.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            return getTasksBySongIdsInternal(uniqueIds)
        }
        return getTasksBySongIdsChunkedInternal(uniqueIds)
    }

    /**
     * Internal Room query observing all download tasks ordered deterministically by queue time ascending.
     *
     * @return [Flow] emitting list of all download tasks.
     */
    @Query("SELECT * FROM download_tasks ORDER BY addedAt ASC, id ASC")
    fun observeAllTasksInternal(): Flow<List<DownloadTaskEntity>>

    /**
     * Observes distinct updates for all download tasks ordered by queue time ascending.
     *
     * @return Deduplicated [Flow] emitting list of all download tasks.
     */
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>> = observeAllTasksInternal().distinctUntilChanged()

    /**
     * Retrieves download tasks filtering by status ordered deterministically by queue time ascending.
     *
     * @param status Target status filter.
     * @return Filtered list of download tasks.
     */
    @Query("SELECT * FROM download_tasks WHERE status = :status ORDER BY addedAt ASC, id ASC")
    suspend fun getTasksByStatus(status: DownloadStatus): List<DownloadTaskEntity>

    /**
     * Retrieves the next single task with the specified status in deterministic queue order.
     *
     * @param status Target status filter.
     * @return Next [DownloadTaskEntity] or null if none exist.
     */
    @Query("SELECT * FROM download_tasks WHERE status = :status ORDER BY addedAt ASC, id ASC LIMIT 1")
    suspend fun getNextTaskByStatus(status: DownloadStatus): DownloadTaskEntity?

    /**
     * Counts the number of tasks currently matching a single [status].
     *
     * @param status Target status filter.
     * @return Number of matching tasks.
     */
    @Query("SELECT COUNT(*) FROM download_tasks WHERE status = :status")
    suspend fun getTaskCountByStatus(status: DownloadStatus): Int

    /**
     * Internal Room query observing total count of tasks matching any of the given statuses.
     *
     * @param statuses Target statuses to count.
     * @return [Flow] emitting count of matching download tasks.
     */
    @Query("SELECT COUNT(*) FROM download_tasks WHERE status IN (:statuses)")
    fun observeTaskCountByStatusesInternal(statuses: List<DownloadStatus>): Flow<Int>

    /**
     * Observes total count of active tasks (QUEUED or DOWNLOADING).
     *
     * @return Deduplicated [Flow] emitting count of active download tasks.
     */
    fun observeActiveTaskCount(): Flow<Int> =
        observeTaskCountByStatusesInternal(ACTIVE_DOWNLOAD_STATUSES).distinctUntilChanged()

    /**
     * Internal Room query counting tasks matching any of the given statuses.
     *
     * @param statuses Target statuses to count.
     * @return Total number of matching tasks.
     */
    @Query("SELECT COUNT(*) FROM download_tasks WHERE status IN (:statuses)")
    suspend fun getTaskCountByStatusesInternal(statuses: List<DownloadStatus>): Int

    /**
     * Returns the current count of active tasks (QUEUED or DOWNLOADING).
     *
     * @return Count of active download tasks.
     */
    suspend fun getActiveTaskCount(): Int = getTaskCountByStatusesInternal(ACTIVE_DOWNLOAD_STATUSES)

    /**
     * Internal method to observe download tasks matching specified list of song IDs in deterministic order.
     *
     * @param songIds Target song IDs filter.
     * @return [Flow] emitting list of download tasks matching song IDs.
     */
    @Query("SELECT * FROM download_tasks WHERE songId IN (:songIds) ORDER BY songId ASC")
    fun observeTasksForSongIdsInternal(songIds: List<String>): Flow<List<DownloadTaskEntity>>

    /**
     * Observes download tasks matching specified list of song IDs safely handling large lists.
     *
     * @param songIds Target song IDs filter.
     * @return Deduplicated [Flow] emitting list of download tasks matching song IDs.
     */
    fun observeTasksForSongIds(songIds: List<String>): Flow<List<DownloadTaskEntity>> {
        if (songIds.isEmpty()) return flowOf(emptyList())
        return flow {
            val uniqueIds = songIds.distinct()
            val sourceFlow = if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
                observeTasksForSongIdsInternal(uniqueIds).distinctUntilChanged()
            } else {
                val flows = uniqueIds.asSequence()
                    .chunked(Constants.SQLITE_CHUNK_SIZE)
                    .map { chunk -> observeTasksForSongIdsInternal(chunk).distinctUntilChanged() }
                    .toList()
                combine(flows) { arrays ->
                    val totalSize = arrays.sumOf { it.size }
                    buildList(totalSize) {
                        arrays.forEach { addAll(it) }
                    }
                }.distinctUntilChanged()
            }
            emitAll(sourceFlow)
        }.flowOn(Dispatchers.Default)
    }

    /**
     * Internal method to insert a chunk of download task entities.
     *
     * @param tasks Chunk of task entities.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTasksInternal(tasks: List<DownloadTaskEntity>)

    /**
     * Executes multi-chunk insertion of download tasks inside a single transaction.
     *
     * @param tasks List of task entities exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun insertTasksChunkedInternal(tasks: List<DownloadTaskEntity>) {
        tasks.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            insertTasksInternal(chunk)
        }
    }

    /**
     * Inserts or replaces a list of download task entities safely handling large lists.
     *
     * @param tasks List of task entities to save.
     */
    suspend fun insertTasks(tasks: List<DownloadTaskEntity>) {
        if (tasks.isEmpty()) return
        if (tasks.size <= Constants.SQLITE_CHUNK_SIZE) {
            insertTasksInternal(tasks)
            return
        }
        insertTasksChunkedInternal(tasks)
    }

    /**
     * Updates transferred byte progress for an actively downloading task without altering indexed status columns.
     *
     * @param id Target task ID.
     * @param downloadingStatus Expected active downloading status guard.
     * @param bytesDownloaded Current byte count downloaded.
     * @param updatedAt Timestamp of update.
     * @return Number of rows updated (0 if the task was deleted or no longer downloading).
     */
    @Query(
        "UPDATE download_tasks SET bytesDownloaded = :bytesDownloaded, updatedAt = :updatedAt WHERE id = :id AND status = :downloadingStatus"
    )
    suspend fun updateBytesDownloaded(
        id: String,
        downloadingStatus: DownloadStatus,
        bytesDownloaded: Long,
        updatedAt: Long
    ): Int

    /**
     * Transitions a task to [downloadingStatus], resetting byte progress and error state,
     * and populating [fallbackTotalBytes] when `totalBytes` is currently non-positive.
     *
     * @param id Target task ID.
     * @param downloadingStatus Active downloading status.
     * @param fallbackTotalBytes Expected file size in bytes if `totalBytes <= 0`.
     * @param updatedAt Timestamp of transition.
     */
    @Query(
        "UPDATE download_tasks SET status = :downloadingStatus, bytesDownloaded = 0, totalBytes = CASE WHEN totalBytes > 0 THEN totalBytes ELSE :fallbackTotalBytes END, errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun markTaskDownloading(
        id: String,
        downloadingStatus: DownloadStatus,
        fallbackTotalBytes: Long,
        updatedAt: Long
    )

    /**
     * Marks a download task as completed with exact finalized file byte totals and cleared error state.
     *
     * @param id Target task ID.
     * @param completedStatus Completed download status.
     * @param finalBytes Finalized size of the downloaded file in bytes.
     * @param updatedAt Timestamp of completion.
     */
    @Query(
        "UPDATE download_tasks SET status = :completedStatus, bytesDownloaded = :finalBytes, totalBytes = :finalBytes, errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun markTaskCompleted(id: String, completedStatus: DownloadStatus, finalBytes: Long, updatedAt: Long)

    /**
     * Resets a single task back to [queuedStatus] with zeroed byte progress and cleared error state.
     *
     * @param id Target task ID.
     * @param queuedStatus Target queued status.
     * @param updatedAt Timestamp of reset.
     */
    @Query(
        "UPDATE download_tasks SET status = :queuedStatus, bytesDownloaded = 0, errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun resetTaskToQueued(id: String, queuedStatus: DownloadStatus, updatedAt: Long)

    /**
     * Resets all tasks left in [downloadingStatus] back to [queuedStatus] in a single batch query.
     *
     * @param downloadingStatus Stale downloading status to recover.
     * @param queuedStatus Target queued status.
     * @param updatedAt Timestamp of recovery.
     */
    @Query(
        "UPDATE download_tasks SET status = :queuedStatus, bytesDownloaded = 0, errorMessage = NULL, updatedAt = :updatedAt WHERE status = :downloadingStatus"
    )
    suspend fun resetDownloadingTasksToQueued(
        downloadingStatus: DownloadStatus,
        queuedStatus: DownloadStatus,
        updatedAt: Long
    )

    /**
     * Updates status and optional error message for a download task.
     *
     * @param id Target task ID.
     * @param status Updated status.
     * @param errorMessage Error description or null.
     * @param updatedAt Timestamp of update.
     */
    @Query(
        "UPDATE download_tasks SET status = :status, errorMessage = :errorMessage, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateStatusAndError(id: String, status: DownloadStatus, errorMessage: String?, updatedAt: Long)

    /**
     * Internal Room query resetting tasks matching [failedStatus] back to [queuedStatus].
     *
     * @param queuedStatus Target queued status.
     * @param failedStatus Failed status to match.
     * @param updatedAt Timestamp of update.
     */
    @Query(
        "UPDATE download_tasks SET status = :queuedStatus, bytesDownloaded = 0, errorMessage = NULL, updatedAt = :updatedAt WHERE status = :failedStatus"
    )
    suspend fun retryTasksByStatusInternal(queuedStatus: DownloadStatus, failedStatus: DownloadStatus, updatedAt: Long)

    /**
     * Resets all failed download tasks back to QUEUED with zeroed byte progress in a single batch query.
     *
     * @param updatedAt Timestamp of retry scheduling.
     */
    suspend fun retryFailedTasks(updatedAt: Long = System.currentTimeMillis()) = retryTasksByStatusInternal(
        queuedStatus = DownloadStatus.QUEUED,
        failedStatus = DownloadStatus.FAILED,
        updatedAt = updatedAt
    )

    /**
     * Deletes a download task by ID.
     *
     * @param id Target task ID.
     */
    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteTaskById(id: String)

    /**
     * Deletes download task entities matching list of song IDs in a single batch query internally.
     *
     * @param songIds Target song ID list chunk.
     */
    @Query("DELETE FROM download_tasks WHERE songId IN (:songIds)")
    suspend fun deleteTasksBySongIdsInternal(songIds: List<String>)

    /**
     * Executes multi-chunk deletion of download tasks matching deduplicated song IDs inside a single transaction.
     *
     * @param uniqueIds Deduplicated list of song IDs exceeding [Constants.SQLITE_CHUNK_SIZE].
     */
    @Transaction
    suspend fun deleteTasksBySongIdsChunkedInternal(uniqueIds: List<String>) {
        uniqueIds.chunked(Constants.SQLITE_CHUNK_SIZE).forEach { chunk ->
            deleteTasksBySongIdsInternal(chunk)
        }
    }

    /**
     * Deletes download task entities matching list of song IDs safely handling large lists.
     *
     * @param songIds Target song ID list.
     */
    suspend fun deleteTasksBySongIds(songIds: List<String>) {
        if (songIds.isEmpty()) return
        val uniqueIds = songIds.distinct()
        if (uniqueIds.size <= Constants.SQLITE_CHUNK_SIZE) {
            deleteTasksBySongIdsInternal(uniqueIds)
            return
        }
        deleteTasksBySongIdsChunkedInternal(uniqueIds)
    }

    /**
     * Deletes all tasks matching specified status.
     *
     * @param status Status to delete.
     */
    @Query("DELETE FROM download_tasks WHERE status = :status")
    suspend fun deleteTasksByStatus(status: DownloadStatus)

    /**
     * Clears all download tasks from database.
     */
    @Query("DELETE FROM download_tasks")
    suspend fun clearAll()
}
