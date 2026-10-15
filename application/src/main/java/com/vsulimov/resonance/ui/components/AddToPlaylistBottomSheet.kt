package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.ui.theme.Dimens

/** Fixed height reserved for the loading indicator inside [AddToPlaylistBottomSheet]. */
private val LOADING_STATE_HEIGHT = 120.dp

/** Maximum number of lines for the bottom sheet title. */
private const val HEADER_TITLE_MAX_LINES = 2

/** Maximum number of lines for the empty playlists label. */
private const val EMPTY_STATE_MAX_LINES = 3

/** LazyColumn content type for the sheet header item. */
private const val CONTENT_TYPE_HEADER = "header"

/** LazyColumn content type for the "New playlist" action item. */
private const val CONTENT_TYPE_CREATE_ACTION = "create_action"

/** LazyColumn content type for loading and empty state items. */
private const val CONTENT_TYPE_STATE = "state"

/** LazyColumn content type for playlist rows. */
private const val CONTENT_TYPE_PLAYLIST = "playlist"

/**
 * Reusable modal bottom sheet for selecting a playlist to add a track to,
 * or triggering creation of a new playlist.
 *
 * @param song The target [Child] song being added.
 * @param playlists List of available user [Playlist] items.
 * @param onDismiss Callback triggered when the bottom sheet is dismissed.
 * @param onCreateNewPlaylistClick Callback triggered when user taps "New playlist".
 * @param onPlaylistSelect Callback triggered when a playlist item is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param containingPlaylistIds Set of playlist IDs that already contain this song.
 * @param isLoading True if playlists list is currently loading.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistBottomSheet(
    song: Child,
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onCreateNewPlaylistClick: () -> Unit,
    onPlaylistSelect: (Playlist) -> Unit,
    modifier: Modifier = Modifier,
    containingPlaylistIds: Set<String> = emptySet(),
    isLoading: Boolean = false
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

        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                start = leftInset,
                end = rightInset,
                bottom = Dimens.paddingMedium
            )
        ) {
            item(key = "header", contentType = CONTENT_TYPE_HEADER) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.add_to_playlist_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = HEADER_TITLE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = Dimens.paddingMedium,
                            vertical = Dimens.paddingSmall
                        )
                    )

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
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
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
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BOTTOM_SHEET_DIVIDER_ALPHA)
                    )
                }
            }

            item(key = "create_new", contentType = CONTENT_TYPE_CREATE_ACTION) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BottomSheetOptionItem(
                        label = stringResource(R.string.add_to_playlist_new_playlist),
                        icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                        onClick = { handleAction(onCreateNewPlaylistClick) },
                        colors = itemColors,
                        iconTint = MaterialTheme.colorScheme.primary,
                        textColor = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = Dimens.paddingSmall),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BOTTOM_SHEET_DIVIDER_ALPHA)
                    )
                }
            }

            when {
                isLoading -> {
                    item(key = "loading", contentType = CONTENT_TYPE_STATE) {
                        LoadingState(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(LOADING_STATE_HEIGHT)
                        )
                    }
                }

                playlists.isEmpty() -> {
                    item(key = "empty", contentType = CONTENT_TYPE_STATE) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Dimens.paddingLarge),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.empty_playlists_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = EMPTY_STATE_MAX_LINES,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                else -> {
                    itemsIndexed(
                        items = playlists,
                        key = { index, playlist -> "playlist_${index}_${playlist.id}" },
                        contentType = { _, _ -> CONTENT_TYPE_PLAYLIST }
                    ) { _, playlist ->
                        val containsSong = containingPlaylistIds.contains(playlist.id)
                        val safeSongCount = playlist.songCount.coerceAtLeast(0)
                        val displayName = remember(playlist.name, unknownTitle) {
                            playlist.name.sanitizeForUi(unknownTitle)
                        }

                        ListItem(
                            onClick = { handleAction { onPlaylistSelect(playlist) } },
                            supportingContent = {
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.song_count_format,
                                        safeSongCount,
                                        safeSongCount
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingContent = {
                                Card(
                                    modifier = Modifier.size(Dimens.artworkSizeSmall),
                                    shape = MaterialTheme.shapes.extraSmall
                                ) {
                                    CoverImage(
                                        coverArtId = playlist.coverArt?.takeIf { safeSongCount > 0 }.orEmpty(),
                                        size = Constants.COVER_ART_THUMBNAIL_SIZE,
                                        modifier = Modifier.fillMaxSize(),
                                        placeholderIcon = Icons.AutoMirrored.Filled.PlaylistPlay
                                    )
                                }
                            },
                            trailingContent = if (containsSong) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = stringResource(
                                            R.string.playlist_already_contains_song
                                        ),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(Dimens.iconMedium)
                                    )
                                }
                            } else {
                                null
                            },
                            colors = itemColors
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
