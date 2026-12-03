package com.vsulimov.resonance.ui.screens.nowplaying

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.utils.DurationFormatter
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.player.model.PlaybackState
import com.vsulimov.resonance.player.model.RepeatMode
import com.vsulimov.resonance.ui.components.AddToPlaylistBottomSheet
import com.vsulimov.resonance.ui.components.ConfigureBottomSheetSystemBars
import com.vsulimov.resonance.ui.components.CreatePlaylistDialog
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.RemoveSongFromPlaylistDialog
import com.vsulimov.resonance.ui.theme.Dimens
import com.vsulimov.resonance.ui.theme.Motion
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.sin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Default height of the primary playback controls row in portrait mode. */
private val PRIMARY_CONTROLS_ROW_HEIGHT = 88.dp

/** Compact height of the primary playback controls row in landscape mode. */
private val LANDSCAPE_CONTROLS_ROW_HEIGHT = 64.dp

/** Icon size for the primary Play/Pause button. */
private val PRIMARY_PLAY_ICON_SIZE = 38.dp

/** Icon size for the Skip Previous and Skip Next buttons. */
private val PRIMARY_SKIP_ICON_SIZE = 34.dp

/** Horizontal spacing between buttons in the primary playback controls row. */
private val PRIMARY_ROW_SPACING = 8.dp

/** Horizontal padding applied around the primary playback controls row. */
private val PRIMARY_ROW_HORIZONTAL_PADDING = 12.dp

/** Height of each segmented button inside the bottom toggle row. */
private val SECONDARY_ROW_HEIGHT = 52.dp

/** Icon size for the bottom toggle row buttons. */
private val SECONDARY_ICON_SIZE = 24.dp

/** Horizontal spacing between buttons inside the bottom toggle row. */
private val SECONDARY_ROW_SPACING = 8.dp

/** Maximum pill width for the bottom toggle row to keep comfortable proportions on large screens. */
private val TOGGLE_ROW_MAX_WIDTH = 280.dp

/** Diameter of the circular thumb on the wavy progress slider. */
private val SLIDER_THUMB_SIZE = 16.dp

/** Alpha applied to the slider thumb when seeking is disabled. */
private const val DISABLED_THUMB_ALPHA = 0.38f

/** Alpha applied to disabled container surfaces inside the bottom toggle row. */
private const val DISABLED_CONTAINER_ALPHA = 0.5f

/** Alpha applied to disabled icon content inside the bottom toggle row. */
private const val DISABLED_CONTENT_ALPHA = 0.38f

/** Minimum Material 3 interactive touch target dimension. */
private val MIN_TOUCH_TARGET_SIZE = 48.dp

/** Corner radius of the hero artwork card. */
private val EXPRESSIVE_ARTWORK_CORNER_RADIUS = 28.dp

/** Elevation applied to the hero artwork card. */
private val EXPRESSIVE_ELEVATION_ARTWORK = 8.dp

/** Vertical spacing between track title and artist name in portrait mode. */
private val TITLE_ARTIST_SPACING = 4.dp

/** Height reserved for the wavy slider track drawing area. */
private val WAVY_TRACK_HEIGHT = 28.dp

/** Wavelength of the active wavy progress line. */
private val WAVY_WAVELENGTH_DP = 22.dp

/** Peak amplitude of the active wavy progress line. */
private val WAVY_AMPLITUDE_DP = 3.5.dp

/** Stroke width of the progress slider track. */
private val WAVY_STROKE_WIDTH_DP = 4.dp

/** Duration of one complete phase cycle of the wavy progress animation. */
private const val WAVY_ANIMATION_DURATION_MS = 1200

/** Horizontal sampling step for building the sine wave path. */
private val WAVY_STEP_DP = 2.dp

/** Full angular period ($2\pi$) in float radians. */
private const val TWO_PI_FLOAT = (2.0 * PI).toFloat()

/** Animation label for the wavy infinite transition. */
private const val WAVY_TRANSITION_LABEL = "WavyProgressTransition"

/** Animation label for the wavy phase value. */
private const val WAVY_PHASE_ANIMATION_LABEL = "WavePhase"

/** Animation label for the wavy amplitude factor. */
private const val WAVY_AMPLITUDE_ANIMATION_LABEL = "WaveAmplitude"

/** Animation label for the Play/Pause corner morph transition. */
private const val PLAY_CORNER_ANIMATION_LABEL = "PlayCornerRadius"

/** Number of adjacent artwork pages kept composed offscreen for smooth swiping. */
private const val PAGER_BEYOND_VIEWPORT_PAGE_COUNT = 1

/** Maximum page delta for animated pager transitions before jumping directly. */
private const val PAGER_ANIMATE_SCROLL_MAX_DELTA = 1

/** Scale reduction factor applied to off-center artwork pages. */
private const val ARTWORK_SCALE_DELTA = 0.15f

/** Minimum scale applied to off-center artwork pages. */
private const val ARTWORK_MIN_SCALE = 0.85f

/** Alpha reduction factor applied to off-center artwork pages. */
private const val ARTWORK_ALPHA_DELTA = 0.5f

/** Minimum alpha applied to off-center artwork pages. */
private const val ARTWORK_MIN_ALPHA = 0.5f

/** Height fraction occupied by the artwork card inside its landscape container. */
private const val ARTWORK_HEIGHT_FRACTION_LANDSCAPE = 0.9f

/** Height fraction occupied by the artwork card inside its portrait container on standard screens. */
private const val ARTWORK_HEIGHT_FRACTION_PORTRAIT = 0.88f

/** Height fraction occupied by the artwork card inside its portrait container on compact screens. */
private const val ARTWORK_HEIGHT_FRACTION_PORTRAIT_COMPACT = 0.96f

/** Square aspect ratio enforced on the hero artwork card. */
private const val ARTWORK_ASPECT_RATIO = 1f

/** Weight assigned to the artwork pane in landscape mode. */
private const val LANDSCAPE_ARTWORK_WEIGHT = 1f

/** Weight assigned to the controls pane in landscape mode. */
private const val LANDSCAPE_CONTROLS_WEIGHT = 1.2f

/** Available portrait height below the header at or above which full standard spacing and control heights apply. */
private val PORTRAIT_STANDARD_HEIGHT_THRESHOLD = 580.dp

/** Available portrait height below the header at or below which compact spacing and control heights reach their floor. */
private val PORTRAIT_COMPACT_HEIGHT_THRESHOLD = 460.dp

/** Compact height of the primary playback controls row on short portrait screens. */
private val PORTRAIT_COMPACT_CONTROLS_ROW_HEIGHT = 64.dp

/** Minimum square artwork side length below which portrait artwork is hidden to preserve control visibility. */
private val PORTRAIT_MIN_ARTWORK_SIZE = 72.dp

/** Maximum corner radius ratio relative to artwork side length so compact covers remain rounded squares. */
private const val ARTWORK_MAX_CORNER_RATIO = 0.2f

/** Fallback line height for the portrait track title when the theme typography line height is non-`sp`. */
private val PORTRAIT_TITLE_LINE_HEIGHT_FALLBACK = 32.dp

/** Fallback line height for the portrait artist text when the theme typography line height is non-`sp`. */
private val PORTRAIT_ARTIST_LINE_HEIGHT_FALLBACK = 24.dp

/** Fallback line height for the slider duration labels when the theme typography line height is non-`sp`. */
private val PORTRAIT_DURATION_LINE_HEIGHT_FALLBACK = 16.dp

/** Vertical safety margin added when deciding if portrait upper controls require scrolling. */
private val PORTRAIT_UPPER_HEIGHT_SAFETY_MARGIN = 8.dp

/** Number of milliseconds in one second. */
private const val MS_PER_SECOND = 1_000L

/** Minimum elapsed interval between consecutive skip button taps. */
private const val SKIP_DEBOUNCE_INTERVAL_MS = 150L

/** Fallback media item type used when reconstructing a snapshot [Child]. */
private const val FALLBACK_CHILD_TYPE = "music"

/** Corner radius of the Play/Pause button when actively playing (pill shape). */
private val PLAY_CORNER_RADIUS_PLAYING = 44.dp

/** Corner radius of the Play/Pause button when paused (expressive rounded rectangle). */
private val PLAY_CORNER_RADIUS_PAUSED = 24.dp

/** Outer corner radius for the edge buttons in the bottom toggle row. */
private val TOGGLE_OUTER_CORNER_RADIUS = 28.dp

/** Inner corner radius for the edge buttons in the bottom toggle row. */
private val TOGGLE_INNER_CORNER_RADIUS = 12.dp

/** Corner radius for the center favorite button in the bottom toggle row. */
private val TOGGLE_CENTER_CORNER_RADIUS = 16.dp

/** Outlined vector icon for Skip Previous. */
private val OutlinedSkipPreviousIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "OutlinedSkipPrevious",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).run {
        path(fill = SolidColor(Color.White)) {
            moveTo(6f, 6f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(12f)
            horizontalLineTo(6f)
            close()
            moveTo(9.5f, 12f)
            lineToRelative(8.5f, 6f)
            verticalLineTo(6f)
            close()
            moveTo(16f, 14.14f)
            lineTo(12.97f, 12f)
            lineTo(16f, 9.86f)
            close()
        }
        build()
    }
}

/** Outlined vector icon for Skip Next. */
private val OutlinedSkipNextIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "OutlinedSkipNext",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).run {
        path(fill = SolidColor(Color.White)) {
            moveTo(6f, 18f)
            lineToRelative(8.5f, -6f)
            lineTo(6f, 6f)
            close()
            moveTo(8f, 9.86f)
            lineTo(11.03f, 12f)
            lineTo(8f, 14.14f)
            close()
            moveTo(16f, 6f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(12f)
            horizontalLineToRelative(-2f)
            close()
        }
        build()
    }
}

/**
 * Material Design Expressive full-screen Now Playing modal bottom sheet.
 * Features hero artwork, track metadata (single-line ellipsis), wavy progress slider with round circle thumb,
 * tall round weighted playback controls row with outlined icons and morphing play/pause corners,
 * top-right queue trigger, and a bottom toggle row for shuffle, repeat, and favorite.
 *
 * @param playbackStateProvider Provider for active [PlaybackState] containing song details and queue.
 * @param currentPositionMsProvider Provider for the current playback position in milliseconds.
 * @param onDismiss Callback triggered to collapse the Now Playing screen.
 * @param onPlayPauseClick Callback triggered on play/pause button tap.
 * @param onSkipNextClick Callback triggered on skip next button tap.
 * @param onSkipPreviousClick Callback triggered on skip previous button tap.
 * @param onSeekTo Callback triggered when user releases the progress slider.
 * @param onToggleShuffle Callback triggered on shuffle button tap.
 * @param onToggleRepeat Callback triggered on repeat button tap.
 * @param onRemoveFromQueue Callback triggered when user removes a song from the queue.
 * @param onClearQueue Callback triggered when user clears the queue.
 * @param onPlayQueueItem Callback triggered when user selects a song in the queue.
 * @param modifier The modifier to be applied to the layout.
 * @param starredSongIds Set of starred song IDs for resolving favorite status.
 * @param onToggleFavorite Callback triggered when user taps the favorite button.
 * @param isOfflineMode True if app is in strict Offline Mode.
 * @param onArtistClick Optional callback triggered on artist name tap.
 * @param snackbarEvents Stream of transient feedback messages displayed in the sheet's snackbar host.
 * @param isSyncingPlaylists True while user playlists are syncing from the Subsonic server.
 * @param isCreatePlaylistDialogOpen True when the create-playlist dialog should be visible.
 * @param isCreatingPlaylist True while a create-playlist API request is in progress.
 * @param observePlaylists Provider returning a reactive flow of user playlists for the given offline flag.
 * @param observePlaylistIdsContainingSong Provider returning a reactive flow of playlist IDs containing a song.
 * @param onSyncPlaylists Callback triggered to sync playlists when opening Add to Playlist.
 * @param onAddSongToPlaylist Callback triggered to add a target song ID to an existing playlist.
 * @param onRemoveSongFromPlaylist Callback triggered to remove a target song ID from a playlist.
 * @param onOpenCreatePlaylistDialog Callback triggered to open the create-playlist dialog for a target song ID.
 * @param onDismissCreatePlaylistDialog Callback triggered to dismiss the create-playlist dialog.
 * @param onCreatePlaylist Callback triggered to create a playlist with the supplied name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    playbackStateProvider: () -> PlaybackState,
    currentPositionMsProvider: () -> Long,
    onDismiss: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onSkipNextClick: () -> Unit,
    onSkipPreviousClick: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onPlayQueueItem: (Int) -> Unit,
    modifier: Modifier = Modifier,
    starredSongIds: Set<String> = emptySet(),
    onToggleFavorite: (Child) -> Unit = { _ -> },
    isOfflineMode: Boolean = false,
    onArtistClick: ((String) -> Unit)? = null,
    snackbarEvents: Flow<UiText> = emptyFlow(),
    isSyncingPlaylists: Boolean = false,
    isCreatePlaylistDialogOpen: Boolean = false,
    isCreatingPlaylist: Boolean = false,
    observePlaylists: (Boolean) -> Flow<List<Playlist>> = { emptyFlow() },
    observePlaylistIdsContainingSong: (String) -> Flow<Set<String>> = { emptyFlow() },
    onSyncPlaylists: () -> Unit = {},
    onAddSongToPlaylist: (Playlist, String) -> Unit = { _, _ -> },
    onRemoveSongFromPlaylist: (String, String, String) -> Unit = { _, _, _ -> },
    onOpenCreatePlaylistDialog: (String?) -> Unit = {},
    onDismissCreatePlaylistDialog: () -> Unit = {},
    onCreatePlaylist: (String) -> Unit = {}
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var isCollapsing by remember { mutableStateOf(false) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var addToPlaylistTargetSongId by rememberSaveable { mutableStateOf<String?>(null) }
    var addToPlaylistTargetSongTitle by rememberSaveable { mutableStateOf("") }
    var addToPlaylistTargetSongArtist by rememberSaveable { mutableStateOf<String?>(null) }
    var addToPlaylistTargetSongCoverArt by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistName by rememberSaveable { mutableStateOf("") }
    var pendingRemoveSongId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveSongTitle by rememberSaveable { mutableStateOf("") }

    val songState by remember(playbackStateProvider) { derivedStateOf { playbackStateProvider().currentSong } }
    val song = songState ?: return

    val queueState = remember(playbackStateProvider) { derivedStateOf { playbackStateProvider().queue } }
    val queueIndexState = remember(playbackStateProvider) { derivedStateOf { playbackStateProvider().queueIndex } }
    val isEffectivelyPlayingState = remember(playbackStateProvider) {
        derivedStateOf {
            val state = playbackStateProvider()
            state.isPlaying || (state.playWhenReady && state.isBuffering)
        }
    }
    val durationMsState = remember(playbackStateProvider) { derivedStateOf { playbackStateProvider().durationMs } }
    val shuffleModeEnabledState = remember(playbackStateProvider) {
        derivedStateOf { playbackStateProvider().shuffleModeEnabled }
    }
    val repeatModeState = remember(playbackStateProvider) { derivedStateOf { playbackStateProvider().repeatMode } }

    LaunchedEffect(snackbarEvents, snackbarHostState, context) {
        snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message.asString(context))
        }
    }

    LaunchedEffect(isOfflineMode) {
        if (isOfflineMode) {
            addToPlaylistTargetSongId = null
            addToPlaylistTargetSongTitle = ""
            addToPlaylistTargetSongArtist = null
            addToPlaylistTargetSongCoverArt = null
            pendingRemovePlaylistId = null
            pendingRemovePlaylistName = ""
            pendingRemoveSongId = null
            pendingRemoveSongTitle = ""
        }
    }

    val openAddToPlaylist = remember {
        { targetSong: Child ->
            addToPlaylistTargetSongId = targetSong.id
            addToPlaylistTargetSongTitle = targetSong.title
            addToPlaylistTargetSongArtist = targetSong.artist
            addToPlaylistTargetSongCoverArt = targetSong.coverArt
        }
    }

    val clearAddToPlaylistTarget = remember {
        {
            addToPlaylistTargetSongId = null
            addToPlaylistTargetSongTitle = ""
            addToPlaylistTargetSongArtist = null
            addToPlaylistTargetSongCoverArt = null
        }
    }

    val collapseSheet: () -> Unit = remember(sheetState, coroutineScope, onDismiss) {
        {
            if (!isCollapsing) {
                isCollapsing = true
                coroutineScope.launch {
                    sheetState.hide()
                }.invokeOnCompletion {
                    isCollapsing = false
                    if (!sheetState.isVisible) {
                        onDismiss()
                    }
                }
            }
        }
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val systemBarInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val leftInset = systemBarInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = systemBarInsets.calculateRightPadding(LayoutDirection.Ltr)

    val unknownArtist = stringResource(R.string.unknown_artist)
    val artistName = remember(song.artist, unknownArtist) {
        song.artist.sanitizeForUi(unknownArtist)
    }

    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            dragHandle = null,
            modifier = modifier.fillMaxSize()
        ) {
            ConfigureBottomSheetSystemBars()

            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = Dimens.paddingLarge + leftInset,
                            end = Dimens.paddingLarge + rightInset,
                            bottom = Dimens.paddingSmall,
                            top = Dimens.paddingSmall
                        )
                ) {
                    HeaderRow(
                        albumName = song.album,
                        onCollapseClick = collapseSheet,
                        onQueueClick = { showQueueSheet = true }
                    )

                    val isSongFavorite = starredSongIds.contains(song.id)
                    val artistId = song.artistId
                    val isArtistClickable = (onArtistClick != null) && !artistId.isNullOrBlank()

                    if (isLandscape) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(vertical = Dimens.paddingSmall),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.paddingLarge)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(LANDSCAPE_ARTWORK_WEIGHT)
                                    .fillMaxHeight()
                                    .padding(vertical = Dimens.paddingSmall),
                                contentAlignment = Alignment.Center
                            ) {
                                ArtworkHorizontalPager(
                                    queueProvider = { queueState.value },
                                    queueIndexProvider = { queueIndexState.value },
                                    currentSong = song,
                                    onSkipToQueueIndex = onPlayQueueItem,
                                    modifier = Modifier.fillMaxSize(),
                                    artworkModifier = Modifier
                                        .padding(Dimens.paddingSmall)
                                        .fillMaxHeight(ARTWORK_HEIGHT_FRACTION_LANDSCAPE)
                                        .aspectRatio(ARTWORK_ASPECT_RATIO, matchHeightConstraintsFirst = true)
                                )
                            }

                            BoxWithConstraints(
                                modifier = Modifier
                                    .weight(LANDSCAPE_CONTROLS_WEIGHT)
                                    .fillMaxHeight()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = maxHeight)
                                        .verticalScroll(rememberScrollState()),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(
                                        Dimens.paddingMedium,
                                        Alignment.CenterVertically
                                    )
                                ) {
                                    TrackTitleAndArtistWithFavorite(
                                        title = song.title,
                                        artistName = artistName,
                                        isArtistClickable = isArtistClickable,
                                        isFavorite = isSongFavorite,
                                        onArtistClick = {
                                            if (artistId != null) {
                                                onArtistClick?.invoke(artistId)
                                                onDismiss()
                                            }
                                        },
                                        onToggleFavorite = { onToggleFavorite(song) },
                                        onAddToPlaylist = { openAddToPlaylist(song) },
                                        isOfflineMode = isOfflineMode
                                    )

                                    WavySliderSection(
                                        durationMsProvider = { durationMsState.value },
                                        currentPosMsProvider = currentPositionMsProvider,
                                        isPlayingProvider = { isEffectivelyPlayingState.value },
                                        onSeekTo = onSeekTo
                                    )

                                    AnimatedPlaybackControlsRow(
                                        isEffectivelyPlayingProvider = { isEffectivelyPlayingState.value },
                                        onPlayPauseClick = onPlayPauseClick,
                                        onSkipPreviousClick = onSkipPreviousClick,
                                        onSkipNextClick = onSkipNextClick,
                                        controlsHeight = LANDSCAPE_CONTROLS_ROW_HEIGHT
                                    )
                                }
                            }
                        }
                    } else {
                        PortraitNowPlayingContent(
                            song = song,
                            artistName = artistName,
                            isArtistClickable = isArtistClickable,
                            isSongFavorite = isSongFavorite,
                            isOfflineMode = isOfflineMode,
                            queueProvider = { queueState.value },
                            queueIndexProvider = { queueIndexState.value },
                            durationMsProvider = { durationMsState.value },
                            currentPositionMsProvider = currentPositionMsProvider,
                            isEffectivelyPlayingProvider = { isEffectivelyPlayingState.value },
                            shuffleModeEnabledProvider = { shuffleModeEnabledState.value },
                            repeatModeProvider = { repeatModeState.value },
                            onSkipToQueueIndex = onPlayQueueItem,
                            onArtistClick = {
                                if (artistId != null) {
                                    onArtistClick?.invoke(artistId)
                                    onDismiss()
                                }
                            },
                            onSeekTo = onSeekTo,
                            onPlayPauseClick = onPlayPauseClick,
                            onSkipPreviousClick = onSkipPreviousClick,
                            onSkipNextClick = onSkipNextClick,
                            onToggleShuffle = onToggleShuffle,
                            onToggleRepeat = onToggleRepeat,
                            onToggleFavorite = { onToggleFavorite(song) },
                            onAddToPlaylist = { openAddToPlaylist(song) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = Dimens.paddingMedium + leftInset,
                            end = Dimens.paddingMedium + rightInset,
                            bottom = Dimens.paddingMedium
                        )
                )
            }
        }

        if (showQueueSheet) {
            QueueBottomSheet(
                queueProvider = { queueState.value },
                currentIndexProvider = { queueIndexState.value },
                isPlayingProvider = { isEffectivelyPlayingState.value },
                onDismiss = { showQueueSheet = false },
                onItemClick = onPlayQueueItem,
                onItemRemove = onRemoveFromQueue,
                onClearQueue = onClearQueue
            )
        }

        val addToPlaylistTargetSong = remember(
            addToPlaylistTargetSongId,
            addToPlaylistTargetSongTitle,
            addToPlaylistTargetSongArtist,
            addToPlaylistTargetSongCoverArt,
            queueState.value,
            song
        ) {
            addToPlaylistTargetSongId?.let { targetId ->
                if (song.id == targetId) {
                    song
                } else {
                    queueState.value.firstOrNull { it.id == targetId }
                        ?: buildSnapshotChild(
                            id = targetId,
                            title = addToPlaylistTargetSongTitle,
                            artist = addToPlaylistTargetSongArtist,
                            coverArt = addToPlaylistTargetSongCoverArt
                        )
                }
            }
        }

        LaunchedEffect(addToPlaylistTargetSong?.id, isOfflineMode) {
            if ((addToPlaylistTargetSong != null) && !isOfflineMode) {
                onSyncPlaylists()
            }
        }

        if ((addToPlaylistTargetSong != null) && !isOfflineMode) {
            val playlistsFlow = remember(observePlaylists) {
                observePlaylists(false)
            }
            val playlists by playlistsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

            val containingPlaylistIdsFlow = remember(observePlaylistIdsContainingSong, addToPlaylistTargetSong.id) {
                observePlaylistIdsContainingSong(addToPlaylistTargetSong.id)
            }
            val containingPlaylistIds by containingPlaylistIdsFlow.collectAsStateWithLifecycle(
                initialValue = emptySet()
            )

            AddToPlaylistBottomSheet(
                song = addToPlaylistTargetSong,
                playlists = playlists,
                containingPlaylistIds = containingPlaylistIds,
                isLoading = isSyncingPlaylists && playlists.isEmpty(),
                onDismiss = clearAddToPlaylistTarget,
                onCreateNewPlaylistClick = {
                    onOpenCreatePlaylistDialog(addToPlaylistTargetSong.id)
                },
                onPlaylistSelect = { targetPlaylist ->
                    if (containingPlaylistIds.contains(targetPlaylist.id)) {
                        pendingRemovePlaylistId = targetPlaylist.id
                        pendingRemovePlaylistName = targetPlaylist.name
                        pendingRemoveSongId = addToPlaylistTargetSong.id
                        pendingRemoveSongTitle = addToPlaylistTargetSong.title
                    } else {
                        onAddSongToPlaylist(targetPlaylist, addToPlaylistTargetSong.id)
                    }
                }
            )
        }

        val activeRemovePlaylistId = pendingRemovePlaylistId
        val activeRemoveSongId = pendingRemoveSongId
        if ((activeRemovePlaylistId != null) && (activeRemoveSongId != null) && !isOfflineMode) {
            RemoveSongFromPlaylistDialog(
                songTitle = pendingRemoveSongTitle,
                playlistName = pendingRemovePlaylistName,
                onConfirm = {
                    onRemoveSongFromPlaylist(activeRemovePlaylistId, pendingRemovePlaylistName, activeRemoveSongId)
                    pendingRemovePlaylistId = null
                    pendingRemovePlaylistName = ""
                    pendingRemoveSongId = null
                    pendingRemoveSongTitle = ""
                },
                onDismiss = {
                    pendingRemovePlaylistId = null
                    pendingRemovePlaylistName = ""
                    pendingRemoveSongId = null
                    pendingRemoveSongTitle = ""
                }
            )
        }

        if (isCreatePlaylistDialogOpen && !isOfflineMode) {
            CreatePlaylistDialog(
                isLoading = isCreatingPlaylist,
                onConfirm = onCreatePlaylist,
                onDismiss = onDismissCreatePlaylistDialog
            )
        }
    }
}

/**
 * Adaptive portrait body layout for [NowPlayingScreen] that keeps [BottomToggleRow]
 * (Shuffle, Favorite, Repeat) pinned and visible across all screen heights while smoothly
 * scaling artwork and compacting controls on shorter windows.
 *
 * @param song Currently active track.
 * @param artistName Sanitized artist name for display.
 * @param isArtistClickable Whether tapping the artist name navigates to artist details.
 * @param isSongFavorite Whether the active track is marked as a favorite.
 * @param isOfflineMode True when strict Offline Mode is active.
 * @param queueProvider Provider returning the current playback queue.
 * @param queueIndexProvider Provider returning the active track index in the queue.
 * @param durationMsProvider Provider returning the total duration of the track in milliseconds.
 * @param currentPositionMsProvider Provider returning the current playback position in milliseconds.
 * @param isEffectivelyPlayingProvider Provider returning whether playback is actively running or buffering to play.
 * @param shuffleModeEnabledProvider Provider returning whether shuffle mode is enabled.
 * @param repeatModeProvider Provider returning the active [RepeatMode].
 * @param onSkipToQueueIndex Callback invoked when swiping to a different queue index.
 * @param onArtistClick Callback invoked when the artist label is tapped.
 * @param onSeekTo Callback invoked when the user commits a seek position in milliseconds.
 * @param onPlayPauseClick Callback invoked when toggling play/pause.
 * @param onSkipPreviousClick Callback invoked when skipping to the previous track.
 * @param onSkipNextClick Callback invoked when skipping to the next track.
 * @param onToggleShuffle Callback invoked when toggling shuffle mode.
 * @param onToggleRepeat Callback invoked when cycling repeat mode.
 * @param onToggleFavorite Callback invoked when toggling favorite status.
 * @param onAddToPlaylist Callback invoked when long-pressing the favorite button to manage playlists.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun PortraitNowPlayingContent(
    song: Child,
    artistName: String,
    isArtistClickable: Boolean,
    isSongFavorite: Boolean,
    isOfflineMode: Boolean,
    queueProvider: () -> List<Child>,
    queueIndexProvider: () -> Int,
    durationMsProvider: () -> Long,
    currentPositionMsProvider: () -> Long,
    isEffectivelyPlayingProvider: () -> Boolean,
    shuffleModeEnabledProvider: () -> Boolean,
    repeatModeProvider: () -> RepeatMode,
    onSkipToQueueIndex: (Int) -> Unit,
    onArtistClick: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onPlayPauseClick: () -> Unit,
    onSkipPreviousClick: () -> Unit,
    onSkipNextClick: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val typography = MaterialTheme.typography
    val titleLineHeight = typography.headlineSmall.lineHeight.toDpOrFallback(
        density = density,
        fallbackBaseDp = PORTRAIT_TITLE_LINE_HEIGHT_FALLBACK
    )
    val artistLineHeight = typography.titleMedium.lineHeight.toDpOrFallback(
        density = density,
        fallbackBaseDp = PORTRAIT_ARTIST_LINE_HEIGHT_FALLBACK
    )
    val durationLineHeight = typography.labelMedium.lineHeight.toDpOrFallback(
        density = density,
        fallbackBaseDp = PORTRAIT_DURATION_LINE_HEIGHT_FALLBACK
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val expansionFraction = computePortraitExpansionFraction(maxHeight)
        val controlsSpacing = lerp(Dimens.paddingSmall, Dimens.paddingLarge, expansionFraction)
        val controlsHeight = lerp(
            PORTRAIT_COMPACT_CONTROLS_ROW_HEIGHT,
            PRIMARY_CONTROLS_ROW_HEIGHT,
            expansionFraction
        )
        val artworkBottomPadding = lerp(Dimens.paddingSmall, Dimens.paddingMedium, expansionFraction)
        val artworkInnerPadding = lerp(Dimens.paddingExtraSmall, Dimens.paddingSmall, expansionFraction)
        val artworkHeightFraction = computePortraitArtworkHeightFraction(expansionFraction)
        val minUpperControlsHeight = estimateMinPortraitUpperControlsHeight(
            titleLineHeight = titleLineHeight,
            artistLineHeight = artistLineHeight,
            durationLineHeight = durationLineHeight,
            controlsSpacing = controlsSpacing,
            controlsHeight = controlsHeight
        )

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (maxHeight < minUpperControlsHeight) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PortraitUpperControls(
                            title = song.title,
                            artistName = artistName,
                            isArtistClickable = isArtistClickable,
                            durationMsProvider = durationMsProvider,
                            currentPositionMsProvider = currentPositionMsProvider,
                            isEffectivelyPlayingProvider = isEffectivelyPlayingProvider,
                            onArtistClick = onArtistClick,
                            onSeekTo = onSeekTo,
                            onPlayPauseClick = onPlayPauseClick,
                            onSkipPreviousClick = onSkipPreviousClick,
                            onSkipNextClick = onSkipNextClick,
                            controlsSpacing = controlsSpacing,
                            controlsHeight = controlsHeight
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(
                                    top = Dimens.paddingExtraSmall,
                                    bottom = artworkBottomPadding
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            val innerPaddingTotal = artworkInnerPadding + artworkInnerPadding
                            val availableWidth = (maxWidth - innerPaddingTotal).coerceAtLeast(0.dp)
                            val availableHeight = ((maxHeight * artworkHeightFraction) - innerPaddingTotal)
                                .coerceAtLeast(0.dp)
                            val artworkSize = minOf(availableWidth, availableHeight)

                            if (artworkSize >= PORTRAIT_MIN_ARTWORK_SIZE) {
                                val artworkCornerRadius = EXPRESSIVE_ARTWORK_CORNER_RADIUS
                                    .coerceAtMost(artworkSize * ARTWORK_MAX_CORNER_RATIO)
                                ArtworkHorizontalPager(
                                    queueProvider = queueProvider,
                                    queueIndexProvider = queueIndexProvider,
                                    currentSong = song,
                                    onSkipToQueueIndex = onSkipToQueueIndex,
                                    modifier = Modifier.fillMaxSize(),
                                    artworkModifier = Modifier
                                        .padding(artworkInnerPadding)
                                        .size(artworkSize),
                                    artworkCornerRadius = artworkCornerRadius
                                )
                            }
                        }

                        PortraitUpperControls(
                            title = song.title,
                            artistName = artistName,
                            isArtistClickable = isArtistClickable,
                            durationMsProvider = durationMsProvider,
                            currentPositionMsProvider = currentPositionMsProvider,
                            isEffectivelyPlayingProvider = isEffectivelyPlayingProvider,
                            onArtistClick = onArtistClick,
                            onSeekTo = onSeekTo,
                            onPlayPauseClick = onPlayPauseClick,
                            onSkipPreviousClick = onSkipPreviousClick,
                            onSkipNextClick = onSkipNextClick,
                            controlsSpacing = controlsSpacing,
                            controlsHeight = controlsHeight
                        )
                    }
                }
            }

            BottomToggleRow(
                shuffleModeEnabledProvider = shuffleModeEnabledProvider,
                repeatModeProvider = repeatModeProvider,
                isFavorite = isSongFavorite,
                onToggleShuffle = onToggleShuffle,
                onToggleRepeat = onToggleRepeat,
                onToggleFavorite = onToggleFavorite,
                onAddToPlaylist = onAddToPlaylist,
                isOfflineMode = isOfflineMode,
                modifier = Modifier
                    .padding(
                        top = controlsSpacing,
                        start = Dimens.paddingSmall,
                        end = Dimens.paddingSmall
                    )
                    .widthIn(max = TOGGLE_ROW_MAX_WIDTH)
                    .fillMaxWidth()
            )
        }
    }
}

/**
 * Groups the portrait metadata, progress slider, and primary playback controls above [BottomToggleRow].
 *
 * @param title Active track title.
 * @param artistName Sanitized artist name for display.
 * @param isArtistClickable Whether tapping the artist label opens artist details.
 * @param durationMsProvider Provider returning the total duration of the track in milliseconds.
 * @param currentPositionMsProvider Provider returning the current playback position in milliseconds.
 * @param isEffectivelyPlayingProvider Provider returning whether playback is actively running or buffering to play.
 * @param onArtistClick Callback invoked when the artist label is tapped.
 * @param onSeekTo Callback invoked when the user commits a seek position in milliseconds.
 * @param onPlayPauseClick Callback invoked when toggling play/pause.
 * @param onSkipPreviousClick Callback invoked when skipping to the previous track.
 * @param onSkipNextClick Callback invoked when skipping to the next track.
 * @param modifier The modifier to be applied to the layout.
 * @param controlsSpacing Vertical spacing between metadata, slider, and primary playback controls.
 * @param controlsHeight Height of the primary playback controls row.
 */
@Composable
private fun PortraitUpperControls(
    title: String,
    artistName: String,
    isArtistClickable: Boolean,
    durationMsProvider: () -> Long,
    currentPositionMsProvider: () -> Long,
    isEffectivelyPlayingProvider: () -> Boolean,
    onArtistClick: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onPlayPauseClick: () -> Unit,
    onSkipPreviousClick: () -> Unit,
    onSkipNextClick: () -> Unit,
    modifier: Modifier = Modifier,
    controlsSpacing: Dp = Dimens.paddingLarge,
    controlsHeight: Dp = PRIMARY_CONTROLS_ROW_HEIGHT
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(controlsSpacing)
    ) {
        TrackTitleAndArtist(
            title = title,
            artistName = artistName,
            isArtistClickable = isArtistClickable,
            onArtistClick = onArtistClick
        )

        WavySliderSection(
            durationMsProvider = durationMsProvider,
            currentPosMsProvider = currentPositionMsProvider,
            isPlayingProvider = isEffectivelyPlayingProvider,
            onSeekTo = onSeekTo
        )

        AnimatedPlaybackControlsRow(
            isEffectivelyPlayingProvider = isEffectivelyPlayingProvider,
            onPlayPauseClick = onPlayPauseClick,
            onSkipPreviousClick = onSkipPreviousClick,
            onSkipNextClick = onSkipNextClick,
            controlsHeight = controlsHeight
        )
    }
}

/**
 * Computes a normalized expansion factor in `0f..1f` for portrait spacing and control sizing,
 * ensuring artwork height shrinks monotonically as available window height decreases.
 */
private fun computePortraitExpansionFraction(availableHeight: Dp): Float {
    val span = PORTRAIT_STANDARD_HEIGHT_THRESHOLD - PORTRAIT_COMPACT_HEIGHT_THRESHOLD
    if (span <= 0.dp) return 1f
    return ((availableHeight - PORTRAIT_COMPACT_HEIGHT_THRESHOLD) / span).coerceIn(0f, 1f)
}

/**
 * Computes the portrait artwork container height fraction for the given [expansionFraction].
 */
private fun computePortraitArtworkHeightFraction(expansionFraction: Float): Float =
    ARTWORK_HEIGHT_FRACTION_PORTRAIT_COMPACT +
        ((ARTWORK_HEIGHT_FRACTION_PORTRAIT - ARTWORK_HEIGHT_FRACTION_PORTRAIT_COMPACT) * expansionFraction)

/**
 * Estimates the minimum height required by [PortraitUpperControls] for the active typography metrics,
 * spacing, and controls row height to determine when the upper portrait region must fall back to scrolling.
 */
private fun estimateMinPortraitUpperControlsHeight(
    titleLineHeight: Dp,
    artistLineHeight: Dp,
    durationLineHeight: Dp,
    controlsSpacing: Dp,
    controlsHeight: Dp
): Dp {
    val artistVerticalPadding = Dimens.paddingExtraSmall + Dimens.paddingExtraSmall
    val artistHeight = maxOf(MIN_TOUCH_TARGET_SIZE, artistLineHeight + artistVerticalPadding)
    val spacingBetweenSections = controlsSpacing + controlsSpacing
    return TITLE_ARTIST_SPACING +
        titleLineHeight +
        artistHeight +
        spacingBetweenSections +
        MIN_TOUCH_TARGET_SIZE +
        durationLineHeight +
        controlsHeight +
        PORTRAIT_UPPER_HEIGHT_SAFETY_MARGIN
}

/**
 * Converts an `sp` [TextUnit] to [Dp] using [density], falling back to [fallbackBaseDp] scaled
 * by the active font scale when the unit is unspecified or non-`sp`.
 */
private fun TextUnit.toDpOrFallback(density: Density, fallbackBaseDp: Dp): Dp {
    if (isSp) {
        val converted = with(density) { toDp() }
        if (converted.value.isFinite() && (converted >= 0.dp)) {
            return converted
        }
    }
    val rawFontScale = density.fontScale
    val safeFontScale = if (rawFontScale.isFinite()) rawFontScale.coerceAtLeast(1f) else 1f
    return fallbackBaseDp * safeFontScale
}

/**
 * Top bar header displaying collapse button, now playing screen title, and queue button on the right.
 *
 * @param albumName The name of the album to display.
 * @param onCollapseClick Callback when the collapse button is clicked.
 * @param onQueueClick Callback when the queue button is clicked.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun HeaderRow(
    albumName: String?,
    onCollapseClick: () -> Unit,
    onQueueClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val defaultTitle = stringResource(R.string.player_now_playing_title)
    val displayTitle = remember(albumName, defaultTitle) {
        albumName.sanitizeForUi(defaultTitle)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.paddingSmall),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onCollapseClick) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(R.string.cd_collapse),
                modifier = Modifier.size(Dimens.iconLarge)
            )
        }

        Text(
            text = displayTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Dimens.paddingSmall)
        )

        IconButton(onClick = onQueueClick) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = stringResource(R.string.cd_show_queue),
                modifier = Modifier.size(Dimens.iconMedium)
            )
        }
    }
}

/**
 * Horizontal scrolling artwork pager supporting gesture swiping across queue track items with scale and alpha page transition animations.
 *
 * @param queueProvider Provider for the current playback queue.
 * @param queueIndexProvider Provider for the current track index in the queue.
 * @param currentSong The currently active song.
 * @param onSkipToQueueIndex Callback triggered to skip to a specific queue index.
 * @param modifier The modifier for the pager layout.
 * @param artworkModifier The modifier for the artwork card.
 * @param artworkCornerRadius Corner radius applied to the artwork card.
 */
@Composable
private fun ArtworkHorizontalPager(
    queueProvider: () -> List<Child>,
    queueIndexProvider: () -> Int,
    currentSong: Child,
    onSkipToQueueIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    artworkModifier: Modifier = Modifier,
    artworkCornerRadius: Dp = EXPRESSIVE_ARTWORK_CORNER_RADIUS
) {
    val rawQueue = queueProvider()
    val rawQueueIndex = queueIndexProvider()

    val displayQueue = remember(rawQueue, currentSong) {
        rawQueue.ifEmpty { listOf(currentSong) }
    }

    val displayIndex = remember(rawQueueIndex, displayQueue, currentSong) {
        if (rawQueueIndex in displayQueue.indices) {
            rawQueueIndex
        } else {
            displayQueue.indexOfFirst { it.id == currentSong.id }.coerceAtLeast(0)
        }
    }

    val pagerState = rememberPagerState(
        initialPage = displayIndex,
        pageCount = { displayQueue.size }
    )

    val pendingSwipeTargets = remember { ArrayDeque<Int>() }
    var syncedQueue by remember { mutableStateOf<List<Child>?>(null) }
    var syncedIndex by remember { mutableIntStateOf(-1) }

    val currentDisplayQueue by rememberUpdatedState(displayQueue)
    val currentDisplayIndex by rememberUpdatedState(displayIndex)
    val currentOnSkipToQueueIndex by rememberUpdatedState(onSkipToQueueIndex)

    LaunchedEffect(displayIndex, displayQueue) {
        val queueChanged = (syncedQueue != null) && (syncedQueue != displayQueue)
        if (queueChanged) {
            pendingSwipeTargets.clear()
        }

        val matchingSwipePosition = pendingSwipeTargets.indexOf(displayIndex)
        if (matchingSwipePosition >= 0) {
            repeat(matchingSwipePosition + 1) {
                pendingSwipeTargets.removeFirst()
            }
            syncedQueue = displayQueue
            syncedIndex = displayIndex
            return@LaunchedEffect
        }

        pendingSwipeTargets.clear()

        if (displayIndex in displayQueue.indices) {
            if (pagerState.isScrollInProgress) {
                snapshotFlow { pagerState.isScrollInProgress }.first { !it }
            }
            if ((pagerState.currentPage != displayIndex) && pendingSwipeTargets.isEmpty()) {
                if ((pagerState.currentPage - displayIndex).absoluteValue > PAGER_ANIMATE_SCROLL_MAX_DELTA) {
                    pagerState.scrollToPage(displayIndex)
                } else {
                    pagerState.animateScrollToPage(displayIndex)
                }
            }
        }
        syncedQueue = displayQueue
        syncedIndex = displayIndex
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { targetIndex ->
                val effectiveIndex = pendingSwipeTargets.lastOrNull() ?: currentDisplayIndex
                if ((syncedQueue == currentDisplayQueue) &&
                    (syncedIndex == currentDisplayIndex) &&
                    (targetIndex != effectiveIndex) &&
                    (targetIndex in currentDisplayQueue.indices)
                ) {
                    pendingSwipeTargets.addLast(targetIndex)
                    currentOnSkipToQueueIndex(targetIndex)
                }
            }
    }

    val baseOverscrollEffect = rememberOverscrollEffect()
    val overscrollEffect = remember(baseOverscrollEffect) {
        baseOverscrollEffect?.let(::BoundedFlingOverscrollEffect)
    }

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = PAGER_BEYOND_VIEWPORT_PAGE_COUNT,
        key = { page -> "${page}_${displayQueue.getOrNull(page)?.id}" },
        overscrollEffect = overscrollEffect,
        modifier = modifier
    ) { page ->
        val pageSong = displayQueue.getOrNull(page) ?: currentSong

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            ExpressiveArtworkCard(
                coverArtId = pageSong.coverArt,
                modifier = artworkModifier.graphicsLayer {
                    val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                    val scale = (1f - (ARTWORK_SCALE_DELTA * pageOffset.absoluteValue))
                        .coerceIn(ARTWORK_MIN_SCALE, 1f)
                    val alpha = (1f - (ARTWORK_ALPHA_DELTA * pageOffset.absoluteValue))
                        .coerceIn(ARTWORK_MIN_ALPHA, 1f)
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                },
                cornerRadius = artworkCornerRadius
            )
        }
    }
}

/**
 * [OverscrollEffect] wrapper that clamps consumed fling velocity within the available fling velocity range.
 *
 * Works around a Compose Material 3 1.5.0 regression (`b/577461569`) where `ModalBottomSheet`'s
 * `onPostFling` double-counts the child's horizontal fling velocity, inverting the leftover velocity
 * into an unwanted reverse edge glow (API <= 30) or stretch twitch (API 31+) after swiping pages.
 * Legitimate overscroll at queue boundaries remains unaffected.
 */
@Stable
private class BoundedFlingOverscrollEffect(
    private val delegate: OverscrollEffect
) : OverscrollEffect by delegate {

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity
    ) {
        delegate.applyToFling(velocity) { available ->
            val consumed = performFling(available)
            Velocity(
                x = clampConsumedVelocityComponent(consumed = consumed.x, available = available.x),
                y = clampConsumedVelocityComponent(consumed = consumed.y, available = available.y)
            )
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is BoundedFlingOverscrollEffect && delegate == other.delegate)

    override fun hashCode(): Int = delegate.hashCode()
}

/**
 * Clamps a single [consumed] velocity axis component so it never exceeds [available] or reverses its sign.
 */
private fun clampConsumedVelocityComponent(consumed: Float, available: Float): Float {
    if (!consumed.isFinite() || !available.isFinite()) return 0f
    return if (available >= 0f) {
        consumed.coerceIn(0f, available)
    } else {
        consumed.coerceIn(available, 0f)
    }
}

/**
 * Hero artwork card styled according to Material 3 Expressive guidelines with expressive rounded corners.
 *
 * @param coverArtId The ID of the cover art to load, or null for placeholder.
 * @param modifier The modifier to be applied to the layout.
 * @param cornerRadius Corner radius applied to the card shape.
 */
@Composable
private fun ExpressiveArtworkCard(
    coverArtId: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = EXPRESSIVE_ARTWORK_CORNER_RADIUS
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        elevation = CardDefaults.cardElevation(defaultElevation = EXPRESSIVE_ELEVATION_ARTWORK)
    ) {
        CoverImage(
            coverArtId = coverArtId.orEmpty(),
            placeholderIcon = Icons.Default.MusicNote,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Displays track title and artist name with single-line maxLines and ellipsis truncation.
 *
 * @param title The track title.
 * @param artistName The sanitized name of the artist.
 * @param isArtistClickable Whether the artist name should be clickable.
 * @param onArtistClick Callback triggered when the artist name is clicked.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun TrackTitleAndArtist(
    title: String,
    artistName: String,
    isArtistClickable: Boolean,
    onArtistClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val unknownTitle = stringResource(R.string.unknown_title)
    val displayTitle = remember(title, unknownTitle) {
        title.sanitizeForUi(unknownTitle)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.paddingMedium),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = displayTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(TITLE_ARTIST_SPACING))

        val artistBoxModifier = if (isArtistClickable) {
            Modifier
                .heightIn(min = MIN_TOUCH_TARGET_SIZE)
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClick = onArtistClick)
                .padding(horizontal = Dimens.paddingSmall, vertical = Dimens.paddingExtraSmall)
        } else {
            Modifier.padding(horizontal = Dimens.paddingSmall)
        }

        Box(
            modifier = artistBoxModifier,
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = artistName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isArtistClickable) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Displays track title and artist name alongside an inline favorite heart button for landscape view.
 *
 * @param title The track title.
 * @param artistName The sanitized name of the artist.
 * @param isArtistClickable Whether the artist name should be clickable.
 * @param isFavorite Whether the track is marked as a favorite.
 * @param onArtistClick Callback triggered when the artist name is clicked.
 * @param onToggleFavorite Callback triggered when the favorite button is toggled.
 * @param onAddToPlaylist Callback triggered when the favorite button is long-pressed.
 * @param modifier The modifier to be applied to the layout.
 * @param isOfflineMode True if the app is in strict Offline Mode.
 */
@Composable
private fun TrackTitleAndArtistWithFavorite(
    title: String,
    artistName: String,
    isArtistClickable: Boolean,
    isFavorite: Boolean,
    onArtistClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    modifier: Modifier = Modifier,
    isOfflineMode: Boolean = false
) {
    val haptic = LocalHapticFeedback.current
    val unknownTitle = stringResource(R.string.unknown_title)
    val displayTitle = remember(title, unknownTitle) {
        title.sanitizeForUi(unknownTitle)
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            val artistBoxModifier = if (isArtistClickable) {
                Modifier
                    .heightIn(min = MIN_TOUCH_TARGET_SIZE)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Button, onClick = onArtistClick)
                    .padding(vertical = Dimens.paddingExtraSmall)
            } else {
                Modifier
            }

            Box(
                modifier = artistBoxModifier,
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = artistName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isArtistClickable) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (!isOfflineMode) {
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = MIN_TOUCH_TARGET_SIZE, minHeight = MIN_TOUCH_TARGET_SIZE)
                    .clip(CircleShape)
                    .combinedClickable(
                        role = Role.Button,
                        onLongClickLabel = stringResource(R.string.add_to_playlist_title),
                        onClick = onToggleFavorite,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAddToPlaylist()
                        }
                    )
                    .padding(Dimens.paddingSmall),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = stringResource(
                        if (isFavorite) R.string.cd_remove_from_favorites else R.string.cd_add_to_favorites
                    ),
                    tint = if (isFavorite) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

/**
 * Wavy progress slider section displaying an animated squiggly waveform progress line with a round thumb and durations.
 *
 * @param durationMsProvider Provider for the total duration of the track in milliseconds.
 * @param currentPosMsProvider Provider for the current playback position in milliseconds.
 * @param isPlayingProvider Provider for the current playback state (playing or paused).
 * @param onSeekTo Callback triggered when the user finishes seeking.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun WavySliderSection(
    durationMsProvider: () -> Long,
    currentPosMsProvider: () -> Long,
    isPlayingProvider: () -> Boolean,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var isDraggingSlider by remember { mutableStateOf(value = false) }
    var sliderPosition by remember { mutableFloatStateOf(0f) }

    val durationMs = durationMsProvider()
    val hasValidDuration = durationMs > 0L

    val displayedPosition = if (isDraggingSlider && hasValidDuration) {
        (sliderPosition * durationMs).toLong()
    } else {
        currentPosMsProvider()
    }

    val currentFraction = if (hasValidDuration) {
        if (isDraggingSlider) {
            sliderPosition
        } else {
            (currentPosMsProvider().toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        }
    } else {
        0f
    }

    Column(modifier = modifier.fillMaxWidth()) {
        WavySlider(
            value = currentFraction,
            isPlayingProvider = isPlayingProvider,
            onValueChange = { fraction ->
                if (hasValidDuration) {
                    isDraggingSlider = true
                    sliderPosition = fraction
                }
            },
            onValueChangeFinished = {
                if (isDraggingSlider && hasValidDuration) {
                    onSeekTo((sliderPosition * durationMs).toLong())
                }
                isDraggingSlider = false
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = hasValidDuration
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall)
        ) {
            Text(
                text = DurationFormatter.formatSeconds(displayedPosition.toDurationSecondsOrNull()),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = DurationFormatter.formatSeconds(durationMs.toDurationSecondsOrNull()),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Custom Material 3 Wavy Slider rendering an animated sine wave for active track with a round circle thumb.
 *
 * @param value The current progress fraction (0f to 1f).
 * @param isPlayingProvider Provider for the current playback state to animate the wave.
 * @param onValueChange Callback triggered when the user drags the slider.
 * @param onValueChangeFinished Callback triggered when the user finishes dragging the slider.
 * @param modifier The modifier to be applied to the layout.
 * @param enabled Whether the slider is interactive.
 */
@Composable
private fun WavySlider(
    value: Float,
    isPlayingProvider: () -> Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val amplitudeFactorState = animateFloatAsState(
        targetValue = if (isPlayingProvider()) 1f else 0f,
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
                animation = tween(durationMillis = WAVY_ANIMATION_DURATION_MS, easing = LinearEasing)
            ),
            label = WAVY_PHASE_ANIMATION_LABEL
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val thumbColor = if (enabled) primaryColor else primaryColor.copy(alpha = DISABLED_THUMB_ALPHA)

    val sliderState = rememberSliderState(value = value)
    sliderState.value = value

    Slider(
        state = sliderState,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        modifier = modifier,
        thumb = {
            Box(
                modifier = Modifier
                    .size(SLIDER_THUMB_SIZE)
                    .background(
                        color = thumbColor,
                        shape = CircleShape
                    )
            )
        },
        track = { trackSliderState ->
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WAVY_TRACK_HEIGHT)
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

                            val rawFraction = trackSliderState.value
                            val activeFraction = if (rawFraction.isFinite()) {
                                rawFraction.coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            val activeWidth = width * activeFraction

                            if (activeWidth < width) {
                                drawLine(
                                    color = inactiveTrackColor,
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
    )
}

/**
 * Material Design Expressive weighted playback controls row with outlined icons (Skip Previous, Play/Pause, Skip Next).
 * Each button occupies equal weight across the available width with an expressive morphing corner radius for Play/Pause.
 *
 * @param isEffectivelyPlayingProvider Provider for the effective playing state (playing or buffering with playback intent).
 * @param onPlayPauseClick Callback triggered when the play/pause button is clicked.
 * @param onSkipPreviousClick Callback triggered when the skip previous button is clicked.
 * @param onSkipNextClick Callback triggered when the skip next button is clicked.
 * @param modifier The modifier to be applied to the layout.
 * @param controlsHeight Height of the playback control buttons row.
 */
@Composable
private fun AnimatedPlaybackControlsRow(
    isEffectivelyPlayingProvider: () -> Boolean,
    onPlayPauseClick: () -> Unit,
    onSkipPreviousClick: () -> Unit,
    onSkipNextClick: () -> Unit,
    modifier: Modifier = Modifier,
    controlsHeight: Dp = PRIMARY_CONTROLS_ROW_HEIGHT
) {
    var lastSkipTime by remember { mutableLongStateOf(0L) }
    val handleSkipClick: (() -> Unit) -> Unit = { skipAction ->
        val now = SystemClock.elapsedRealtime()
        if ((now - lastSkipTime) >= SKIP_DEBOUNCE_INTERVAL_MS) {
            lastSkipTime = now
            skipAction()
        }
    }

    val isEffectivelyPlaying = isEffectivelyPlayingProvider()
    val playingCornerRadius = PLAY_CORNER_RADIUS_PLAYING.coerceAtMost(controlsHeight / 2f)
    val playCornerRadius by animateDpAsState(
        targetValue = if (isEffectivelyPlaying) playingCornerRadius else PLAY_CORNER_RADIUS_PAUSED,
        label = PLAY_CORNER_ANIMATION_LABEL
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PRIMARY_ROW_HORIZONTAL_PADDING)
            .height(controlsHeight),
        horizontalArrangement = Arrangement.spacedBy(PRIMARY_ROW_SPACING),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable(role = Role.Button) { handleSkipClick(onSkipPreviousClick) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = OutlinedSkipPreviousIcon,
                contentDescription = stringResource(R.string.cd_skip_previous),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(PRIMARY_SKIP_ICON_SIZE)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(playCornerRadius))
                .background(MaterialTheme.colorScheme.primary)
                .clickable(role = Role.Button, onClick = onPlayPauseClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isEffectivelyPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = if (isEffectivelyPlaying) {
                    stringResource(R.string.cd_pause)
                } else {
                    stringResource(R.string.cd_play)
                },
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(PRIMARY_PLAY_ICON_SIZE)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable(role = Role.Button) { handleSkipClick(onSkipNextClick) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = OutlinedSkipNextIcon,
                contentDescription = stringResource(R.string.cd_skip_next),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(PRIMARY_SKIP_ICON_SIZE)
            )
        }
    }
}

/**
 * Material Design Expressive compact bottom toggle row enclosing shuffle, favorite, and repeat inside a surface container.
 * Features segmented shapes: rounded outer corners for left/right toggles and a rounded rectangle for the center favorite toggle.
 *
 * @param shuffleModeEnabledProvider Provider for the current shuffle mode state.
 * @param repeatModeProvider Provider for the current repeat mode state.
 * @param isFavorite Whether the current track is marked as a favorite.
 * @param onToggleShuffle Callback triggered to toggle shuffle mode.
 * @param onToggleRepeat Callback triggered to toggle repeat mode.
 * @param onToggleFavorite Callback triggered to toggle favorite status.
 * @param onAddToPlaylist Callback triggered when the favorite button is long-pressed.
 * @param modifier The modifier to be applied to the layout.
 * @param isOfflineMode True if the app is in strict Offline Mode.
 */
@Composable
private fun BottomToggleRow(
    shuffleModeEnabledProvider: () -> Boolean,
    repeatModeProvider: () -> RepeatMode,
    isFavorite: Boolean,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    modifier: Modifier = Modifier,
    isOfflineMode: Boolean = false
) {
    val haptic = LocalHapticFeedback.current
    val shuffleModeEnabled = shuffleModeEnabledProvider()
    val repeatMode = repeatModeProvider()

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.paddingSmall),
            horizontalArrangement = Arrangement.spacedBy(SECONDARY_ROW_SPACING),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shuffleContainerColor = if (shuffleModeEnabled) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val shuffleContentColor = if (shuffleModeEnabled) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(SECONDARY_ROW_HEIGHT)
                    .clip(
                        RoundedCornerShape(
                            topStart = TOGGLE_OUTER_CORNER_RADIUS,
                            bottomStart = TOGGLE_OUTER_CORNER_RADIUS,
                            topEnd = TOGGLE_INNER_CORNER_RADIUS,
                            bottomEnd = TOGGLE_INNER_CORNER_RADIUS
                        )
                    )
                    .background(shuffleContainerColor)
                    .semantics { selected = shuffleModeEnabled }
                    .clickable(role = Role.Button, onClick = onToggleShuffle),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Shuffle,
                    contentDescription = stringResource(R.string.cd_shuffle),
                    tint = shuffleContentColor,
                    modifier = Modifier.size(SECONDARY_ICON_SIZE)
                )
            }

            val favoriteContainerColor = if (isOfflineMode) {
                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = DISABLED_CONTAINER_ALPHA)
            } else if (isFavorite) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val favoriteContentColor = if (isOfflineMode) {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DISABLED_CONTENT_ALPHA)
            } else if (isFavorite) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(SECONDARY_ROW_HEIGHT)
                    .clip(RoundedCornerShape(TOGGLE_CENTER_CORNER_RADIUS))
                    .background(favoriteContainerColor)
                    .combinedClickable(
                        enabled = !isOfflineMode,
                        role = Role.Button,
                        onLongClickLabel = stringResource(R.string.add_to_playlist_title),
                        onClick = onToggleFavorite,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAddToPlaylist()
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = stringResource(
                        if (isFavorite) R.string.cd_remove_from_favorites else R.string.cd_add_to_favorites
                    ),
                    tint = favoriteContentColor,
                    modifier = Modifier.size(SECONDARY_ICON_SIZE)
                )
            }

            val isRepeatActive = repeatMode != RepeatMode.OFF
            val (repeatIcon, repeatCdRes) = when (repeatMode) {
                RepeatMode.OFF -> Pair(Icons.Outlined.Repeat, R.string.player_repeat_off)
                RepeatMode.ALL -> Pair(Icons.Outlined.Repeat, R.string.player_repeat_all)
                RepeatMode.ONE -> Pair(Icons.Outlined.RepeatOne, R.string.player_repeat_one)
            }

            val repeatContainerColor = if (isRepeatActive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val repeatContentColor = if (isRepeatActive) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(SECONDARY_ROW_HEIGHT)
                    .clip(
                        RoundedCornerShape(
                            topStart = TOGGLE_INNER_CORNER_RADIUS,
                            bottomStart = TOGGLE_INNER_CORNER_RADIUS,
                            topEnd = TOGGLE_OUTER_CORNER_RADIUS,
                            bottomEnd = TOGGLE_OUTER_CORNER_RADIUS
                        )
                    )
                    .background(repeatContainerColor)
                    .clickable(role = Role.Button, onClick = onToggleRepeat),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = repeatIcon,
                    contentDescription = stringResource(repeatCdRes),
                    tint = repeatContentColor,
                    modifier = Modifier.size(SECONDARY_ICON_SIZE)
                )
            }
        }
    }
}

/**
 * Converts a millisecond duration to whole seconds clamped for [DurationFormatter], or returns null if negative.
 */
private fun Long.toDurationSecondsOrNull(): Int? = if (this < 0L) {
    null
} else {
    (this / MS_PER_SECOND).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/**
 * Reconstructs a minimal [Child] snapshot when the target song is no longer present in the live queue.
 */
private fun buildSnapshotChild(id: String, title: String, artist: String?, coverArt: String?): Child = Child(
    id = id,
    parent = null,
    isDir = false,
    title = title,
    album = null,
    artist = artist,
    track = null,
    year = null,
    genre = null,
    coverArt = coverArt,
    size = null,
    contentType = null,
    suffix = null,
    duration = null,
    bitRate = null,
    path = null,
    albumId = null,
    artistId = null,
    type = FALLBACK_CHILD_TYPE
)
