package com.vsulimov.resonance.core.utils

import androidx.compose.runtime.Immutable
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity

/** Progress ratio representing zero progress. */
private const val PROGRESS_NONE = 0f

/** Progress ratio representing completed download. */
private const val PROGRESS_COMPLETE = 1f

/**
 * Immutable download status bundle for a media collection (album, artist, or playlist).
 *
 * @property status Composite [DownloadStatus] across the collection's known tracks.
 * @property hasDownloadedOrActiveSongs True when at least one track is downloaded, queued, or actively downloading.
 */
@Immutable
data class CollectionDownloadState(
    val status: DownloadStatus = DownloadStatus.NOT_DOWNLOADED,
    val hasDownloadedOrActiveSongs: Boolean = false
)

/**
 * Helper utility functions for resolving download statuses and progress across UI components.
 */
object DownloadUtils {

    /**
     * Determines if an item is fully downloaded based on local flag or active status.
     *
     * @param isDownloaded True if the item is flagged as downloaded locally.
     * @param status The current [DownloadStatus] of the item.
     * @return True if the item is fully downloaded.
     */
    fun isDownloadCompleted(isDownloaded: Boolean, status: DownloadStatus?): Boolean =
        isDownloaded || status == DownloadStatus.DOWNLOADED

    /**
     * Determines if a download is actively processing or queued.
     *
     * @param status The current [DownloadStatus] of the item.
     * @return True if the item is currently queued or downloading.
     */
    fun isDownloadActive(status: DownloadStatus?): Boolean =
        status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED

    /**
     * Determines if the download indicator badge/button should be shown in lists.
     *
     * @param status The current [DownloadStatus] of the item.
     * @param onDownloadClick Callback when the download action is triggered.
     * @param onRemoveDownloadClick Callback when the remove download action is triggered.
     * @return True if the download indicator should be displayed in the UI.
     */
    fun shouldShowDownloadIndicator(
        status: DownloadStatus?,
        onDownloadClick: (() -> Unit)?,
        onRemoveDownloadClick: (() -> Unit)?
    ): Boolean = when (status) {
        null -> false

        DownloadStatus.DOWNLOADING,
        DownloadStatus.QUEUED -> true

        DownloadStatus.NOT_DOWNLOADED -> onDownloadClick != null

        DownloadStatus.DOWNLOADED,
        DownloadStatus.FAILED -> onDownloadClick != null || onRemoveDownloadClick != null
    }

    /**
     * Resolves the current [DownloadStatus] and progress ratio for a song ID in O(1) time.
     *
     * @param songId Target song unique ID.
     * @param tasksBySongId Map of song IDs to active or historical [DownloadTaskEntity] records.
     * @param downloadedSongIds Precalculated set of locally downloaded song IDs.
     * @return Pair of [DownloadStatus] and progress ratio Float (`0f` to `1f`).
     */
    fun resolveSongDownloadState(
        songId: String,
        tasksBySongId: Map<String, DownloadTaskEntity>,
        downloadedSongIds: Set<String>
    ): Pair<DownloadStatus, Float> {
        val task = tasksBySongId[songId]
        val status = resolveEffectiveStatus(
            task = task,
            isDownloadedLocally = downloadedSongIds.contains(songId)
        )
        val progress = when {
            status == DownloadStatus.DOWNLOADED -> PROGRESS_COMPLETE

            status == DownloadStatus.NOT_DOWNLOADED || task == null -> PROGRESS_NONE

            task.totalBytes > 0L && task.bytesDownloaded > 0L ->
                (task.bytesDownloaded.toDouble() / task.totalBytes.toDouble())
                    .coerceIn(PROGRESS_NONE.toDouble(), PROGRESS_COMPLETE.toDouble())
                    .toFloat()

            else -> PROGRESS_NONE
        }
        return Pair(status, progress)
    }

    /**
     * Resolves composite [DownloadStatus] for a group of song IDs (e.g. album or playlist).
     *
     * @param songIds List of known song IDs in collection.
     * @param tasksBySongId Map of song IDs to active or historical [DownloadTaskEntity] records.
     * @param downloadedSongIds Precalculated set of locally downloaded song IDs.
     * @param expectedTotalCount Total expected song count in collection if known.
     * @return Composite [DownloadStatus].
     */
    fun resolveCollectionDownloadStatus(
        songIds: List<String>,
        tasksBySongId: Map<String, DownloadTaskEntity>,
        downloadedSongIds: Set<String>,
        expectedTotalCount: Int = songIds.size
    ): DownloadStatus {
        if (songIds.isEmpty()) return DownloadStatus.NOT_DOWNLOADED

        val targetCount = maxOf(expectedTotalCount, songIds.size)

        var downloadedCount = 0
        var hasDownloading = false
        var hasQueued = false
        var hasFailed = false

        for (i in songIds.indices) {
            val songId = songIds[i]
            val status = resolveEffectiveStatus(
                task = tasksBySongId[songId],
                isDownloadedLocally = downloadedSongIds.contains(songId)
            )
            when (status) {
                DownloadStatus.DOWNLOADED -> downloadedCount++
                DownloadStatus.DOWNLOADING -> hasDownloading = true
                DownloadStatus.QUEUED -> hasQueued = true
                DownloadStatus.FAILED -> hasFailed = true
                DownloadStatus.NOT_DOWNLOADED -> Unit
            }
        }

        val isFullyDownloaded = downloadedCount >= targetCount

        return when {
            isFullyDownloaded -> DownloadStatus.DOWNLOADED
            hasDownloading -> DownloadStatus.DOWNLOADING
            hasQueued -> DownloadStatus.QUEUED
            hasFailed -> DownloadStatus.FAILED
            else -> DownloadStatus.NOT_DOWNLOADED
        }
    }

    /**
     * Checks if at least one song in the specified collection is downloaded or actively downloading/queued.
     *
     * @param songIds List of song IDs in collection.
     * @param tasksBySongId Map of song IDs to active or historical [DownloadTaskEntity] records.
     * @param downloadedSongIds Precalculated set of locally downloaded song IDs.
     * @return True if at least one song is saved or in download queue.
     */
    fun hasDownloadedOrActiveSongs(
        songIds: List<String>,
        tasksBySongId: Map<String, DownloadTaskEntity>,
        downloadedSongIds: Set<String>
    ): Boolean {
        if (songIds.isEmpty()) return false
        for (i in songIds.indices) {
            val songId = songIds[i]
            val status = resolveEffectiveStatus(
                task = tasksBySongId[songId],
                isDownloadedLocally = downloadedSongIds.contains(songId)
            )
            if (status.isDownloadedOrActive()) {
                return true
            }
        }
        return false
    }

    /**
     * Resolves the effective [DownloadStatus] of a single song combining its task record and local availability.
     *
     * @param task Active or historical [DownloadTaskEntity] record, or `null` if none exists.
     * @param isDownloadedLocally True if the song currently has a valid local file on disk.
     * @return Effective [DownloadStatus].
     */
    private fun resolveEffectiveStatus(task: DownloadTaskEntity?, isDownloadedLocally: Boolean): DownloadStatus =
        when (task?.status) {
            DownloadStatus.DOWNLOADING -> DownloadStatus.DOWNLOADING

            DownloadStatus.QUEUED -> DownloadStatus.QUEUED

            DownloadStatus.FAILED -> if (isDownloadedLocally) DownloadStatus.DOWNLOADED else DownloadStatus.FAILED

            DownloadStatus.DOWNLOADED,
            DownloadStatus.NOT_DOWNLOADED,
            null -> if (isDownloadedLocally) DownloadStatus.DOWNLOADED else DownloadStatus.NOT_DOWNLOADED
        }

    /**
     * Checks if the status is considered active or fully downloaded.
     *
     * @return True if the status is downloaded, downloading, or queued.
     */
    private fun DownloadStatus.isDownloadedOrActive(): Boolean =
        this == DownloadStatus.DOWNLOADED || isDownloadActive(this)
}
