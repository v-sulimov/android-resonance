package com.vsulimov.resonance.ui.screens.nowplaying

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.DurationFormatter
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.ui.components.BOTTOM_SHEET_DIVIDER_ALPHA
import com.vsulimov.resonance.ui.components.ConfigureBottomSheetSystemBars
import com.vsulimov.resonance.ui.components.MediaListItem
import com.vsulimov.resonance.ui.components.PlayingEqualizerIndicator
import com.vsulimov.resonance.ui.theme.Dimens
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/** LazyColumn item content type for playback queue track rows. */
private const val CONTENT_TYPE_QUEUE_ITEM = "queue_item"

/** Failsafe timeout before unlocking queue item removal if the controller does not emit an updated queue. */
private const val REMOVE_LOCK_TIMEOUT_MS = 500L

/**
 * Modal bottom sheet displaying the current playback queue items and queue control actions.
 *
 * @param queueProvider Current list of [Child] songs in the playback queue.
 * @param currentIndexProvider 0-based index of the currently playing track, or -1 when the queue is empty.
 * @param isPlayingProvider True if playback is currently active to animate the playing indicator.
 * @param onDismiss Callback triggered when the sheet is dismissed.
 * @param onItemClick Callback triggered when user taps a song in the queue to jump to it.
 * @param onItemRemove Callback triggered when user removes an item at specified index from the queue.
 * @param onClearQueue Callback triggered when user taps "Clear Queue".
 * @param modifier The modifier to be applied to the layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueBottomSheet(
    queueProvider: () -> List<Child>,
    currentIndexProvider: () -> Int,
    isPlayingProvider: () -> Boolean,
    onDismiss: () -> Unit,
    onItemClick: (Int) -> Unit,
    onItemRemove: (Int) -> Unit,
    onClearQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var isDismissed by remember { mutableStateOf(false) }
    val initialScrollIndex = remember {
        val initialQueue = queueProvider()
        val initialIndex = currentIndexProvider()
        if (initialIndex in initialQueue.indices) {
            (initialIndex - 1).coerceAtLeast(0)
        } else {
            0
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialScrollIndex)

    ModalBottomSheet(
        onDismissRequest = {
            if (!isDismissed) {
                isDismissed = true
                onDismiss()
            }
        },
        sheetState = sheetState,
        modifier = modifier
    ) {
        val queue = queueProvider()
        val currentIndex = currentIndexProvider()
        var isRemovalPending by remember(queue) { mutableStateOf(false) }

        LaunchedEffect(isRemovalPending) {
            if (isRemovalPending) {
                delay(REMOVE_LOCK_TIMEOUT_MS.milliseconds)
                isRemovalPending = false
            }
        }

        ConfigureBottomSheetSystemBars()

        val systemBarInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val leftInset = systemBarInsets.calculateLeftPadding(LayoutDirection.Ltr)
        val rightInset = systemBarInsets.calculateRightPadding(LayoutDirection.Ltr)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = leftInset,
                    end = rightInset
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.paddingMedium),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = Dimens.paddingSmall)
                ) {
                    Text(
                        text = stringResource(R.string.player_queue_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                    Text(
                        text = pluralStringResource(R.plurals.song_count_format, queue.size, queue.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                }

                if (queue.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            if (!isDismissed) {
                                isDismissed = true
                                onClearQueue()
                                onDismiss()
                            }
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.player_queue_clear),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = Dimens.paddingSmall),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BOTTOM_SHEET_DIVIDER_ALPHA)
            )

            if (queue.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.artworkSizeMedium)
                        .padding(Dimens.paddingMedium),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.player_queue_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val unknownTitle = stringResource(R.string.unknown_title)
                val unknownArtist = stringResource(R.string.unknown_artist)
                val nowPlayingDescription = stringResource(R.string.player_now_playing_title)
                val removeDescription = stringResource(R.string.action_remove)

                val nestedScrollConnection = remember {
                    object : NestedScrollConnection {
                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource
                        ): Offset = Offset(0f, available.y)

                        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                            Velocity(0f, available.y)
                    }
                }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = Dimens.paddingMedium),
                    modifier = Modifier
                        .fillMaxWidth()
                        .nestedScroll(nestedScrollConnection)
                ) {
                    itemsIndexed(
                        items = queue,
                        key = { index, song -> "${index}_${song.id}" },
                        contentType = { _, _ -> CONTENT_TYPE_QUEUE_ITEM }
                    ) { index, song ->
                        QueueTrackItem(
                            song = song,
                            index = index,
                            isCurrent = index == currentIndex,
                            isPlayingProvider = isPlayingProvider,
                            unknownTitle = unknownTitle,
                            unknownArtist = unknownArtist,
                            nowPlayingDescription = nowPlayingDescription,
                            removeDescription = removeDescription,
                            onItemClick = { onItemClick(index) },
                            onItemRemove = {
                                if (!isRemovalPending && !isDismissed) {
                                    isRemovalPending = true
                                    onItemRemove(index)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Single playback queue track row showing track position or active equalizer, metadata, duration,
 * and queue removal control.
 *
 * @param song Queue track metadata.
 * @param index 0-based position in the queue.
 * @param isCurrent True when this row corresponds to the currently active track.
 * @param isPlayingProvider Provider read only for the active row to isolate equalizer recompositions.
 * @param unknownTitle Localized fallback when song title is missing.
 * @param unknownArtist Localized fallback when artist name is missing.
 * @param nowPlayingDescription Accessibility label for the active equalizer indicator.
 * @param removeDescription Accessibility label for the remove button.
 * @param onItemClick Callback invoked when the row is tapped.
 * @param onItemRemove Callback invoked when the remove button is tapped.
 * @param modifier The modifier to be applied to the row.
 */
@Composable
private fun QueueTrackItem(
    song: Child,
    index: Int,
    isCurrent: Boolean,
    isPlayingProvider: () -> Boolean,
    unknownTitle: String,
    unknownArtist: String,
    nowPlayingDescription: String,
    removeDescription: String,
    onItemClick: () -> Unit,
    onItemRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayTitle = remember(song.title, unknownTitle) {
        song.title.sanitizeForUi(unknownTitle)
    }
    val displayArtist = remember(song.artist, unknownArtist) {
        song.artist.sanitizeForUi(unknownArtist)
    }
    val formattedDuration = remember(song.duration) {
        DurationFormatter.formatSeconds(song.duration)
    }

    MediaListItem(
        title = displayTitle,
        subtitle = displayArtist,
        coverArtId = null,
        placeholderIcon = null,
        onClick = onItemClick,
        modifier = modifier,
        showArtwork = false,
        leadingContent = {
            Box(
                modifier = Modifier.widthIn(min = Dimens.trackNumberBoxSize),
                contentAlignment = Alignment.Center
            ) {
                if (isCurrent) {
                    PlayingEqualizerIndicator(
                        isPlaying = isPlayingProvider(),
                        modifier = Modifier.semantics { contentDescription = nowPlayingDescription }
                    )
                } else {
                    Text(
                        text = (index + 1).toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formattedDuration,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
                IconButton(onClick = onItemRemove) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = removeDescription,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    )
}
