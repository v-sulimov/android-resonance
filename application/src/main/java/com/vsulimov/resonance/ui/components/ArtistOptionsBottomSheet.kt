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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.theme.Dimens

/**
 * Reusable modal bottom sheet displaying action options for a selected artist.
 *
 * Actions include: Download / Remove Download, Start Radio, Toggle Favorite.
 *
 * @param artist The target [Artist] data object.
 * @param onDismiss Callback triggered when the bottom sheet is dismissed.
 * @param modifier The modifier to be applied to the layout.
 * @param onDownloadClick Optional callback triggered when user taps Download action.
 * @param onRemoveDownloadClick Optional callback triggered when user taps Remove Download action.
 * @param onToggleFavorite Optional callback triggered when user taps Favorite toggle action.
 * @param onStartRadio Optional callback triggered when user taps Start Radio action.
 * @param isOfflineMode True if app is currently in strict Offline Mode.
 * @param isFavorite True if the artist is currently marked as favorite.
 * @param hasDownloadedSongs True if at least one song in the artist discography is downloaded locally.
 * @param downloadStatus Current [DownloadStatus] of the artist collection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistOptionsBottomSheet(
    artist: Artist,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onDownloadClick: (() -> Unit)? = null,
    onRemoveDownloadClick: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    onStartRadio: (() -> Unit)? = null,
    isOfflineMode: Boolean = false,
    isFavorite: Boolean = false,
    hasDownloadedSongs: Boolean = false,
    downloadStatus: DownloadStatus = DownloadStatus.NOT_DOWNLOADED
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var isActionHandled by remember(artist.id) { mutableStateOf(false) }

    val unknownArtist = stringResource(R.string.unknown_artist)
    val displayName = remember(artist.name, unknownArtist) {
        artist.name.sanitizeForUi(unknownArtist)
    }
    val safeAlbumCount = artist.albumCount.coerceAtLeast(0)

    val isFullyDownloaded = DownloadUtils.isDownloadCompleted(isDownloaded = false, status = downloadStatus)
    val isDownloadActive = DownloadUtils.isDownloadActive(downloadStatus)

    val showDownloadOption = !isOfflineMode && !isFullyDownloaded && onDownloadClick != null
    val showRemoveOption =
        (hasDownloadedSongs || isFullyDownloaded || isDownloadActive) && onRemoveDownloadClick != null
    val showStartRadioOption = !isOfflineMode && onStartRadio != null
    val showFavoriteOption = !isOfflineMode && onToggleFavorite != null
    val hasVisibleActions = showDownloadOption || showRemoveOption || showStartRadioOption || showFavoriteOption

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
                    shape = CircleShape
                ) {
                    CoverImage(
                        coverArtId = artist.coverArt.orEmpty(),
                        size = Constants.COVER_ART_THUMBNAIL_SIZE,
                        placeholderIcon = Icons.Default.Person,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = pluralStringResource(R.plurals.album_count_format, safeAlbumCount, safeAlbumCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (hasVisibleActions) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = Dimens.paddingSmall),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BOTTOM_SHEET_DIVIDER_ALPHA)
                )
            }

            if (showDownloadOption) {
                val labelRes = if (hasDownloadedSongs) {
                    R.string.download_option_download_all
                } else {
                    R.string.download_option_download
                }
                BottomSheetOptionItem(
                    label = stringResource(labelRes),
                    icon = Icons.Outlined.Download,
                    onClick = { handleAction(onDownloadClick) },
                    colors = itemColors
                )
            }

            if (showRemoveOption) {
                BottomSheetOptionItem(
                    label = stringResource(R.string.download_option_remove),
                    icon = Icons.Outlined.Delete,
                    onClick = { handleAction(onRemoveDownloadClick) },
                    colors = itemColors,
                    iconTint = MaterialTheme.colorScheme.error,
                    textColor = MaterialTheme.colorScheme.error
                )
            }

            if (showStartRadioOption) {
                BottomSheetOptionItem(
                    label = stringResource(R.string.artist_option_start_radio),
                    icon = Icons.Default.Radio,
                    onClick = { handleAction(onStartRadio) },
                    colors = itemColors
                )
            }

            if (showFavoriteOption) {
                BottomSheetOptionItem(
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
        }
    }
}
