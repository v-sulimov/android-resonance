package com.vsulimov.resonance.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity

/**
 * A wrapper around [MediaListItem] that renders a song row with download progress state,
 * receiving screen-level reactive state to prevent per-item database or preferences subscriptions.
 *
 * @param song Target [Child] song item to represent.
 * @param title Primary song title string.
 * @param subtitle Optional secondary subtitle text (e.g. artist and album).
 * @param onClick Callback triggered when the song row is clicked.
 * @param modifier The modifier to be applied to the layout.
 * @param tasksBySongId Screen-level map of song IDs to [DownloadTaskEntity] records.
 * @param downloadedSongIds Screen-level set of locally downloaded song IDs.
 * @param coverArtId Optional cover art identifier for image loading.
 * @param placeholderIcon Fallback vector icon when cover art is unavailable.
 * @param showArtwork Whether to display the left artwork card or icon slot.
 * @param isCircularArtwork Whether the artwork avatar should be rendered in a circle shape.
 * @param isQueuePaused True if the active download queue is paused.
 * @param leadingContent Optional composable leading slot (e.g. track index number) rendered instead of artwork.
 * @param trailingContent Optional composable trailing slot for duration or action menu.
 * @param onDownloadClick Optional callback triggered when the download button is tapped.
 * @param onRemoveDownloadClick Optional callback triggered when the downloaded checkmark button is tapped.
 */
@Composable
fun SongMediaListItem(
    song: Child,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tasksBySongId: Map<String, DownloadTaskEntity> = emptyMap(),
    downloadedSongIds: Set<String> = emptySet(),
    coverArtId: String? = null,
    placeholderIcon: ImageVector? = null,
    showArtwork: Boolean = true,
    isCircularArtwork: Boolean = false,
    isQueuePaused: Boolean = false,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    onDownloadClick: (() -> Unit)? = null,
    onRemoveDownloadClick: (() -> Unit)? = null
) {
    val (status, _) = DownloadUtils.resolveSongDownloadState(
        songId = song.id,
        tasksBySongId = tasksBySongId,
        downloadedSongIds = downloadedSongIds
    )

    MediaListItem(
        title = title,
        subtitle = subtitle,
        coverArtId = coverArtId,
        placeholderIcon = placeholderIcon,
        onClick = onClick,
        modifier = modifier,
        showArtwork = showArtwork,
        isCircularArtwork = isCircularArtwork,
        isDownloaded = status == DownloadStatus.DOWNLOADED,
        isQueuePaused = isQueuePaused,
        leadingContent = leadingContent,
        trailingContent = trailingContent,
        downloadStatus = status,
        onDownloadClick = onDownloadClick,
        onRemoveDownloadClick = onRemoveDownloadClick
    )
}
