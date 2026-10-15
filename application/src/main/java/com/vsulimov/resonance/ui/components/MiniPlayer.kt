package com.vsulimov.resonance.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.ui.theme.Dimens
import com.vsulimov.resonance.ui.theme.Motion
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.flow.distinctUntilChanged

/** Tonal elevation applied to the floating mini-player surface. */
private val MINI_PLAYER_ELEVATION = 4.dp

/** Expressive outer corner radius of the mini-player container. */
private val EXPRESSIVE_CORNER_RADIUS = 20.dp

/** Corner radius for track artwork thumbnails inside the mini-player. */
private val ARTWORK_CORNER_RADIUS = 12.dp

/** Cached shape for the floating mini-player container. */
private val MINI_PLAYER_SHAPE = RoundedCornerShape(EXPRESSIVE_CORNER_RADIUS)

/** Cached shape for mini-player cover art thumbnails. */
private val ARTWORK_SHAPE = RoundedCornerShape(ARTWORK_CORNER_RADIUS)

/** Minimum Material 3 touch target size for action buttons. */
private val MIN_TOUCH_TARGET_SIZE = 48.dp

/** Visual diameter of circular control buttons inside the touch target. */
private val CONTROL_BUTTON_SIZE = 40.dp

/** Total vertical bounds of the bottom wavy progress bar. */
private val WAVY_PROGRESS_HEIGHT = 8.dp

/** Spatial wavelength of the animated playback progress wave. */
private val WAVY_WAVELENGTH_DP = 22.dp

/** Peak vertical displacement of the animated playback progress wave. */
private val WAVY_AMPLITUDE_DP = 2.5.dp

/** Stroke thickness of the progress indicator line and wave. */
private val WAVY_STROKE_WIDTH_DP = 3.dp

/** Duration of one full phase cycle for the wavy progress animation in milliseconds. */
private const val MINI_PLAYER_WAVY_ANIMATION_DURATION_MS = 1200

/** Horizontal sampling step for drawing the sinusoidal wave path. */
private val WAVY_STEP_DP = 2.dp

/** Full angular period (2 * pi) in radians as a float. */
private const val TWO_PI_FLOAT = (2.0 * PI).toFloat()

/** Animation label for the infinite wave transition. */
private const val WAVY_TRANSITION_LABEL = "MiniPlayerWavyProgressTransition"

/** Animation label for the wave phase offset. */
private const val WAVY_PHASE_ANIMATION_LABEL = "WavePhase"

/** Animation label for smoothly damping wave amplitude on play/pause changes. */
private const val WAVY_AMPLITUDE_ANIMATION_LABEL = "WaveAmplitude"

/**
 * Collapsible floating Mini-Player bar component displaying current track, progress, and playback controls.
 *
 * Styled according to Material 3 Expressive guidelines with expressive rounded corners,
 * vibrant circular play/pause button, pale circular favorite toggle (hidden in Offline Mode),
 * outlined icons, and an animated wavy progress bar underneath matching the full-screen player style.
 *
 * Supports horizontal swiping across playback queue items with page transition animations.
 * Designed to dock above the navigation bar in [com.vsulimov.resonance.ui.navigation.MainShell].
 *
 * @param song Currently active [Child] song metadata.
 * @param isPlaying True if audio is actively playing or buffering with playback intent.
 * @param progressFractionProvider Playback progress fraction provider in range [0.0, 1.0].
 * @param onPlayPauseClick Callback triggered when play/pause button is tapped.
 * @param onClick Callback triggered when user taps the Mini-Player card to expand Now Playing screen.
 * @param modifier The modifier to be applied to the layout.
 * @param queue Optional list of [Child] items in the active playback queue.
 * @param queueIndex 0-based index of the currently playing track in [queue].
 * @param starredSongIds Set of starred song IDs for resolving favorite icon state.
 * @param isOfflineMode True if app is currently in strict Offline Mode.
 * @param onToggleFavorite Callback triggered when user taps the favorite (heart) icon for a track.
 * @param onSkipToQueueIndex Callback triggered when user swipes to a target queue item index.
 */
@Composable
fun MiniPlayer(
    song: Child,
    isPlaying: Boolean,
    progressFractionProvider: () -> Float,
    onPlayPauseClick: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    queue: List<Child> = emptyList(),
    queueIndex: Int = -1,
    starredSongIds: Set<String> = emptySet(),
    isOfflineMode: Boolean = false,
    onToggleFavorite: (Child) -> Unit = {},
    onSkipToQueueIndex: (Int) -> Unit = {}
) {
    val displayQueue = remember(queue, song) {
        queue.ifEmpty { listOf(song) }
    }

    val displayIndex = remember(queueIndex, displayQueue, song) {
        if (queueIndex in displayQueue.indices) {
            queueIndex
        } else {
            displayQueue.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
        }
    }

    val pagerState = rememberPagerState(initialPage = displayIndex) {
        displayQueue.size
    }

    var syncedQueue by remember { mutableStateOf<List<Child>?>(null) }
    var syncedIndex by remember { mutableIntStateOf(-1) }

    val currentDisplayQueue by rememberUpdatedState(displayQueue)
    val currentDisplayIndex by rememberUpdatedState(displayIndex)
    val currentOnSkipToQueueIndex by rememberUpdatedState(onSkipToQueueIndex)

    LaunchedEffect(displayIndex, displayQueue) {
        if ((displayIndex in displayQueue.indices) && (pagerState.currentPage != displayIndex)) {
            pagerState.scrollToPage(displayIndex)
        }
        syncedQueue = displayQueue
        syncedIndex = displayIndex
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { targetIndex ->
                if ((syncedQueue === currentDisplayQueue) &&
                    (syncedIndex == currentDisplayIndex) &&
                    (targetIndex != currentDisplayIndex) &&
                    (targetIndex in currentDisplayQueue.indices)
                ) {
                    currentOnSkipToQueueIndex(targetIndex)
                }
            }
    }

    val unknownTitle = stringResource(R.string.unknown_title)
    val unknownArtist = stringResource(R.string.unknown_artist)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(
                horizontal = Dimens.paddingMedium,
                vertical = Dimens.paddingExtraSmall
            ),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = MINI_PLAYER_ELEVATION,
        shape = MINI_PLAYER_SHAPE
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            HorizontalPager(
                state = pagerState,
                key = { page -> "${page}_${displayQueue.getOrNull(page)?.id}" },
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.miniPlayerHeight)
            ) { page ->
                val pageSong = displayQueue.getOrNull(page) ?: song
                val isCurrentPage = page == displayIndex
                val sanitizedTitle = remember(pageSong.title, unknownTitle) {
                    pageSong.title.sanitizeForUi(unknownTitle)
                }
                val sanitizedArtist = remember(pageSong.artist, unknownArtist) {
                    pageSong.artist.sanitizeForUi(unknownArtist)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.miniPlayerHeight)
                        .clickable(onClick = onClick)
                        .padding(
                            start = Dimens.paddingMedium,
                            end = Dimens.paddingSmall,
                            top = Dimens.paddingExtraSmall,
                            bottom = Dimens.paddingExtraSmall
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverImage(
                        coverArtId = pageSong.coverArt.orEmpty(),
                        size = Constants.COVER_ART_THUMBNAIL_SIZE,
                        placeholderIcon = Icons.Default.MusicNote,
                        modifier = Modifier
                            .size(Dimens.artworkSizeListItem)
                            .clip(ARTWORK_SHAPE)
                    )

                    Spacer(modifier = Modifier.width(Dimens.paddingMedium))

                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = sanitizedTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Text(
                            text = sanitizedArtist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(Dimens.paddingSmall))

                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isEffectivelyPlaying = isCurrentPage && isPlaying

                        Box(
                            modifier = Modifier
                                .size(MIN_TOUCH_TARGET_SIZE)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    if (isCurrentPage) {
                                        onPlayPauseClick()
                                    } else {
                                        onSkipToQueueIndex(page)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(CONTROL_BUTTON_SIZE)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isEffectivelyPlaying) {
                                        Icons.Outlined.Pause
                                    } else {
                                        Icons.Outlined.PlayArrow
                                    },
                                    contentDescription = if (isEffectivelyPlaying) {
                                        stringResource(R.string.cd_pause)
                                    } else {
                                        stringResource(R.string.cd_play)
                                    },
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(Dimens.iconMedium)
                                )
                            }
                        }

                        if (!isOfflineMode) {
                            val isPageSongFavorite = starredSongIds.contains(pageSong.id)

                            Box(
                                modifier = Modifier
                                    .size(MIN_TOUCH_TARGET_SIZE)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onToggleFavorite(pageSong) },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(CONTROL_BUTTON_SIZE)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isPageSongFavorite) {
                                            Icons.Filled.Favorite
                                        } else {
                                            Icons.Outlined.FavoriteBorder
                                        },
                                        contentDescription = stringResource(
                                            if (isPageSongFavorite) {
                                                R.string.cd_remove_from_favorites
                                            } else {
                                                R.string.cd_add_to_favorites
                                            }
                                        ),
                                        tint = if (isPageSongFavorite) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        modifier = Modifier.size(Dimens.iconSmall)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            WavyLinearProgressIndicator(
                progressFractionProvider = progressFractionProvider,
                isPlaying = isPlaying,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Animated wavy linear progress indicator for Mini-Player bottom edge matching full-screen slider wave style.
 * Draws an animated sine waveform when audio is actively playing, transitioning
 * smoothly to a flat line when paused.
 *
 * @param progressFractionProvider Playback progress in range [0.0, 1.0].
 * @param isPlaying True if audio is playing or buffering with playback intent.
 * @param modifier The modifier to be applied to the layout.
 * @param primaryColor Color for active progress wave segment.
 * @param trackColor Color for inactive track segment.
 */
@Composable
private fun WavyLinearProgressIndicator(
    progressFractionProvider: () -> Float,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant
) {
    val amplitudeFactorState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = Motion.DURATION_SHORT),
        label = WAVY_AMPLITUDE_ANIMATION_LABEL
    )
    val isWaveActive by remember {
        derivedStateOf { amplitudeFactorState.value > 0f }
    }
    val wavePhaseState: State<Float> = if (isWaveActive) {
        val infiniteTransition = rememberInfiniteTransition(label = WAVY_TRANSITION_LABEL)
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = TWO_PI_FLOAT,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = MINI_PLAYER_WAVY_ANIMATION_DURATION_MS,
                    easing = LinearEasing
                )
            ),
            label = WAVY_PHASE_ANIMATION_LABEL
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(WAVY_PROGRESS_HEIGHT)
            .drawWithCache {
                val strokeWidth = WAVY_STROKE_WIDTH_DP.toPx()
                val wavelength = WAVY_WAVELENGTH_DP.toPx()
                val maxAmplitude = WAVY_AMPLITUDE_DP.toPx()
                val step = WAVY_STEP_DP.toPx()
                val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                val path = Path()

                onDrawBehind {
                    val width = size.width
                    val height = size.height
                    val centerY = height / 2f

                    val rawFraction = progressFractionProvider()
                    val activeFraction = if (rawFraction.isFinite()) {
                        rawFraction.coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val activeWidth = width * activeFraction

                    if (activeWidth < width) {
                        drawLine(
                            color = trackColor,
                            start = Offset(activeWidth, centerY),
                            end = Offset(width, centerY),
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round
                        )
                    }

                    if (activeWidth > 0f) {
                        val currentAmplitudeFactor = amplitudeFactorState.value
                        if ((currentAmplitudeFactor <= 0f) || (step <= 0f) || (wavelength <= 0f)) {
                            drawLine(
                                color = primaryColor,
                                start = Offset(0f, centerY),
                                end = Offset(activeWidth, centerY),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round
                            )
                        } else {
                            val currentWavePhase = wavePhaseState.value
                            path.reset()
                            val fadeMargin = wavelength.coerceAtMost(activeWidth / 2f)
                            val effectiveMaxAmplitude = maxAmplitude * currentAmplitudeFactor

                            path.moveTo(0f, centerY)

                            var x = step
                            while (x < activeWidth) {
                                val distFromEdge = minOf(x, activeWidth - x)
                                val edgeFactor = if (fadeMargin > 0f) {
                                    (distFromEdge / fadeMargin).coerceIn(0f, 1f)
                                } else {
                                    1f
                                }
                                val dampening = edgeFactor * edgeFactor * (3f - (2f * edgeFactor))
                                val amplitude = effectiveMaxAmplitude * dampening

                                val y = centerY +
                                    (amplitude * sin(((x / wavelength) * TWO_PI_FLOAT) + currentWavePhase))
                                path.lineTo(x, y)
                                x += step
                            }
                            path.lineTo(activeWidth, centerY)

                            drawPath(
                                path = path,
                                color = primaryColor,
                                style = stroke
                            )
                        }
                    }
                }
            }
    )
}
