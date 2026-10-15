package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlaylistRemove
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.theme.Dimens

/** Opacity applied to the header divider inside [SongOptionsBottomSheet]. */
private const val DIVIDER_ALPHA = 0.5f

/** Maximum number of lines for option action labels inside [SongOptionsBottomSheet]. */
private const val OPTION_LABEL_MAX_LINES = 2

/**
 * Reusable modal bottom sheet displaying action options for a selected song track.
 *
 * Actions include: Play Next, Add to Queue, Instant Mix, Download / Remove Download,
 * Toggle Favorite, Add to Playlist, Remove from Playlist, Go to Album, Go to Artist.
 *
 * @param song The selected [Child] song item.
 * @param onDismiss Callback triggered when the bottom sheet is dismissed.
 * @param onPlayNext Callback triggered when user chooses "Play Next".
 * @param onAddToQueue Callback triggered when user chooses "Add to Queue".
 * @param modifier The modifier to be applied to the layout.
 * @param onInstantMix Optional callback triggered when user chooses "Instant Mix".
 * @param onDownloadClick Optional callback triggered when user taps Download action.
 * @param onRemoveDownloadClick Optional callback triggered when user taps Remove Download action.
 * @param onToggleFavorite Optional callback triggered when user taps favorite action.
 * @param onAddToPlaylist Optional callback triggered when user chooses "Add to Playlist".
 * @param onRemoveFromPlaylist Optional callback triggered when user chooses "Remove from Playlist".
 * @param onGoToAlbum Optional callback triggered when user chooses "Go to Album".
 * @param onGoToArtist Optional callback triggered when user chooses "Go to Artist".
 * @param isOfflineMode True if app is currently in strict Offline Mode.
 * @param isFavorite True if the song is currently marked as favorite.
 * @param isDownloaded True if the song is currently downloaded for offline playback.
 * @param downloadStatus Current [DownloadStatus] state of the song item.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongOptionsBottomSheet(
    song: Child,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onInstantMix: (() -> Unit)? = null,
    onDownloadClick: (() -> Unit)? = null,
    onRemoveDownloadClick: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onGoToAlbum: ((String) -> Unit)? = null,
    onGoToArtist: ((String) -> Unit)? = null,
    isOfflineMode: Boolean = false,
    isFavorite: Boolean = false,
    isDownloaded: Boolean = false,
    downloadStatus: DownloadStatus = if (isDownloaded) DownloadStatus.DOWNLOADED else DownloadStatus.NOT_DOWNLOADED
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var isActionHandled by remember(song.id) { mutableStateOf(false) }

    val unknownTitle = stringResource(R.string.unknown_title)
    val unknownArtist = stringResource(R.string.unknown_artist)
    val displayTitle = remember(song.title, unknownTitle) {
        song.title.sanitizeForUi(unknownTitle)
    }
    val displayArtist = remember(song.artist, unknownArtist) {
        song.artist.sanitizeForUi(unknownArtist)
    }

    val isDownloadedOrDownloading =
        DownloadUtils.isDownloadCompleted(isDownloaded, downloadStatus) ||
            DownloadUtils.isDownloadActive(downloadStatus)

    val handleAction: (() -> Unit) -> Unit = { action ->
        if (!isActionHandled) {
            isActionHandled = true
            action()
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!isActionHandled) {
                isActionHandled = true
                onDismiss()
            }
        },
        sheetState = sheetState,
        modifier = modifier
    ) {
        ConfigureBottomSheetSystemBars()

        val systemBarInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val leftInset = systemBarInsets.calculateLeftPadding(LayoutDirection.Ltr)
        val rightInset = systemBarInsets.calculateRightPadding(LayoutDirection.Ltr)
        val itemColors = ListItemDefaults.colors(containerColor = Color.Transparent)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = leftInset,
                    end = rightInset,
                    bottom = Dimens.paddingMedium
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = Dimens.paddingMedium,
                        vertical = Dimens.paddingSmall
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Card(
                    modifier = Modifier
                        .padding(end = Dimens.paddingMedium)
                        .size(Dimens.artworkSizeListItem),
                    shape = MaterialTheme.shapes.small
                ) {
                    CoverImage(
                        coverArtId = song.coverArt.orEmpty(),
                        size = Constants.COVER_ART_THUMBNAIL_SIZE,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = displayArtist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = Dimens.paddingSmall),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DIVIDER_ALPHA)
            )

            SongOptionItem(
                label = stringResource(R.string.player_option_play_next),
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                onClick = { handleAction(onPlayNext) },
                colors = itemColors
            )

            SongOptionItem(
                label = stringResource(R.string.player_option_add_to_queue),
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                onClick = { handleAction(onAddToQueue) },
                colors = itemColors
            )

            if (!isOfflineMode && onInstantMix != null) {
                SongOptionItem(
                    label = stringResource(R.string.song_option_instant_mix),
                    icon = Icons.Default.AutoAwesome,
                    onClick = { handleAction(onInstantMix) },
                    colors = itemColors
                )
            }

            if (!isOfflineMode && onAddToPlaylist != null) {
                SongOptionItem(
                    label = stringResource(R.string.add_to_playlist_title),
                    icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                    onClick = { handleAction(onAddToPlaylist) },
                    colors = itemColors
                )
            }

            if (!isOfflineMode && onRemoveFromPlaylist != null) {
                SongOptionItem(
                    label = stringResource(R.string.playlist_option_remove_song),
                    icon = Icons.Outlined.PlaylistRemove,
                    onClick = { handleAction(onRemoveFromPlaylist) },
                    colors = itemColors,
                    iconTint = MaterialTheme.colorScheme.error,
                    textColor = MaterialTheme.colorScheme.error
                )
            }

            if (isDownloadedOrDownloading && onRemoveDownloadClick != null) {
                SongOptionItem(
                    label = stringResource(R.string.download_option_remove),
                    icon = Icons.Outlined.Delete,
                    onClick = { handleAction(onRemoveDownloadClick) },
                    colors = itemColors,
                    iconTint = MaterialTheme.colorScheme.error,
                    textColor = MaterialTheme.colorScheme.error
                )
            } else if (!isOfflineMode && !isDownloadedOrDownloading && onDownloadClick != null) {
                SongOptionItem(
                    label = stringResource(R.string.download_option_download),
                    icon = Icons.Outlined.Download,
                    onClick = { handleAction(onDownloadClick) },
                    colors = itemColors
                )
            }

            if (!isOfflineMode && onToggleFavorite != null) {
                SongOptionItem(
                    label = stringResource(
                        if (isFavorite) {
                            R.string.player_option_remove_favorite
                        } else {
                            R.string.player_option_add_favorite
                        }
                    ),
                    icon = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    onClick = { handleAction(onToggleFavorite) },
                    colors = itemColors,
                    iconTint = if (isFavorite) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            song.albumId?.takeIf { it.isNotBlank() }?.let { albumId ->
                if (onGoToAlbum != null) {
                    SongOptionItem(
                        label = stringResource(R.string.player_option_go_to_album),
                        icon = Icons.Default.Album,
                        onClick = { handleAction { onGoToAlbum(albumId) } },
                        colors = itemColors
                    )
                }
            }

            song.artistId?.takeIf { it.isNotBlank() }?.let { artistId ->
                if (onGoToArtist != null) {
                    SongOptionItem(
                        label = stringResource(R.string.player_option_go_to_artist),
                        icon = Icons.Default.Person,
                        onClick = { handleAction { onGoToArtist(artistId) } },
                        colors = itemColors
                    )
                }
            }
        }
    }
}

/**
 * Single action row inside [SongOptionsBottomSheet].
 *
 * @param label Localized action title.
 * @param icon Leading vector icon.
 * @param onClick Callback invoked when the row is clicked.
 * @param modifier The modifier to be applied to the list item.
 * @param colors Color configuration for the [ListItem].
 * @param iconTint Optional explicit tint applied to the leading icon.
 * @param textColor Explicit color applied to the action label.
 */
@Composable
private fun SongOptionItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    colors: ListItemColors = ListItemDefaults.colors(containerColor = Color.Transparent),
    iconTint: Color? = null,
    textColor: Color = Color.Unspecified
) {
    ListItem(
        onClick = onClick,
        modifier = modifier,
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint ?: LocalContentColor.current
            )
        },
        colors = colors
    ) {
        Text(
            text = label,
            color = textColor,
            maxLines = OPTION_LABEL_MAX_LINES,
            overflow = TextOverflow.Ellipsis
        )
    }
}
