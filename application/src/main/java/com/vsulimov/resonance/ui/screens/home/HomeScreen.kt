package com.vsulimov.resonance.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.ui.components.AlbumOptionsBottomSheet
import com.vsulimov.resonance.ui.components.CircularWavyProgressIndicator
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.RemoveDownloadDialog
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens

/** Size of the inner download icon within active download progress indicator. */
private val DOWNLOAD_PROGRESS_ICON_SIZE = 12.dp

/** Alpha applied to hero subtitle text. */
private const val HERO_SUBTITLE_ALPHA = 0.8f

/** Vertical spacing between album title and artist text in carousel items. */
private val TEXT_LINE_SPACING = 2.dp

/** Aspect ratio for square album artwork cards. */
private const val SQUARE_ASPECT_RATIO = 1f

/** Background alpha for the favorite badge overlaid on starred album artwork. */
private const val STARRED_BADGE_BACKGROUND_ALPHA = 0.85f

/**
 * Mutable tracker remembering the previous starred carousel state without triggering snapshot recompositions.
 *
 * @property count Number of albums previously displayed in the starred carousel.
 * @property firstId ID of the first album previously displayed in the starred carousel.
 */
private class StarredCarouselTracker(var count: Int, var firstId: String?)

/**
 * Main Home screen displaying personalized greeting, hero shuffle card, and music discovery carousels.
 *
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onProfileClick Callback triggered when user profile icon is clicked.
 * @param onDownloadsClick Callback triggered when active download progress indicator is clicked.
 * @param onAlbumClick Callback triggered when an album item in a carousel is clicked.
 * @param modifier The modifier to be applied to the layout.
 * @param onArtistClick Callback triggered when an artist is selected from album options.
 * @param scrollToTopTrigger Incrementing counter that triggers scroll to top when changed.
 * @param viewModel ViewModel holding and managing the Home screen state.
 */
@Composable
fun HomeScreen(
    innerPadding: PaddingValues,
    onProfileClick: () -> Unit,
    onDownloadsClick: () -> Unit,
    onAlbumClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onArtistClick: ((String) -> Unit)? = null,
    scrollToTopTrigger: Int = 0,
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.errorEvents.collect { error ->
            snackbarHostState.showSnackbar(error.asString(context))
        }
    }

    var timeOfDay by remember { mutableStateOf(viewModel.getGreetingTimeOfDay()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        timeOfDay = viewModel.getGreetingTimeOfDay()
    }

    val listState = rememberLazyListState()
    val starredCarouselState = rememberLazyListState()
    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }
    var selectedAlbumIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var albumIdToRemoveDownload by rememberSaveable { mutableStateOf<String?>(null) }
    var albumNameToRemoveDownload by rememberSaveable { mutableStateOf("") }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            selectedAlbumIdForOptions = null
            albumIdToRemoveDownload = null
            albumNameToRemoveDownload = ""
        }
    }

    var lastProcessedScrollTrigger by rememberSaveable { mutableIntStateOf(scrollToTopTrigger) }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > lastProcessedScrollTrigger) {
            lastProcessedScrollTrigger = scrollToTopTrigger
            listState.animateScrollToItem(0)
        }
    }

    val starredAlbumCount = uiState.starredAlbums.size
    val firstStarredAlbumId = uiState.starredAlbums.firstOrNull()?.id
    val starredCarouselTracker = remember(uiState.isOfflineMode) {
        StarredCarouselTracker(starredAlbumCount, firstStarredAlbumId)
    }

    LaunchedEffect(firstStarredAlbumId, starredAlbumCount) {
        val previousCount = starredCarouselTracker.count
        val previousFirstId = starredCarouselTracker.firstId
        starredCarouselTracker.count = starredAlbumCount
        starredCarouselTracker.firstId = firstStarredAlbumId

        if (previousFirstId != null &&
            firstStarredAlbumId != null &&
            firstStarredAlbumId != previousFirstId &&
            starredAlbumCount >= previousCount
        ) {
            starredCarouselState.animateScrollToItem(0)
        }
    }

    val systemBarInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val leftInset = systemBarInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = systemBarInsets.calculateRightPadding(LayoutDirection.Ltr)
    val topInset = innerPadding.calculateTopPadding()
    val bottomInset = innerPadding.calculateBottomPadding()

    if (uiState.isLoading) {
        LoadingState(
            modifier = modifier
                .fillMaxSize()
                .padding(
                    start = leftInset,
                    end = rightInset,
                    top = topInset,
                    bottom = bottomInset
                )
        )
        return
    }

    val currentError = uiState.error
    val isAllListsEmpty = uiState.recentlyPlayed.isEmpty() &&
        uiState.recentlyAdded.isEmpty() &&
        uiState.mostPlayed.isEmpty() &&
        uiState.randomAlbums.isEmpty() &&
        uiState.starredAlbums.isEmpty()

    if (currentError != null && isAllListsEmpty) {
        ErrorState(
            message = currentError.asString(),
            onRetryClick = viewModel::loadData,
            onSwitchToOfflineClick = if (uiState.isOfflineMode) null else viewModel::switchToOfflineMode,
            contentPadding = PaddingValues(top = topInset, bottom = bottomInset),
            modifier = modifier.fillMaxSize()
        )
        return
    }

    val carouselPadding = remember(leftInset, rightInset) {
        PaddingValues(
            start = Dimens.paddingLarge + leftInset,
            end = Dimens.paddingLarge + rightInset
        )
    }

    val pullToRefreshState = rememberPullToRefreshState()
    val onRefresh = remember(viewModel) { { viewModel.loadData(isPullToRefresh = true) } }
    val onAlbumLongClick: (Album) -> Unit = remember { { album -> selectedAlbumIdForOptions = album.id } }
    val onOfflineClickAction = remember { { showTurnOffOfflineDialog = true } }
    val onDismissTurnOffOffline = remember { { showTurnOffOfflineDialog = false } }
    val onDismissAlbumOptions = remember { { selectedAlbumIdForOptions = null } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pullToRefresh(
                isRefreshing = uiState.isRefreshing,
                state = pullToRefreshState,
                enabled = !uiState.isOfflineMode,
                onRefresh = onRefresh
            )
    ) {
        if (isAllListsEmpty) {
            Column(modifier = Modifier.fillMaxSize()) {
                HomeTopBar(
                    username = uiState.username,
                    timeOfDay = timeOfDay,
                    hasActiveDownloads = uiState.hasActiveDownloads,
                    isDownloadQueuePaused = uiState.isDownloadQueuePaused,
                    onProfileClick = onProfileClick,
                    onDownloadsClick = onDownloadsClick,
                    isOfflineMode = uiState.isOfflineMode,
                    onOfflineClick = onOfflineClickAction,
                    modifier = Modifier.padding(
                        top = topInset + Dimens.paddingSmall,
                        start = leftInset,
                        end = rightInset
                    )
                )

                EmptyState(
                    icon = if (uiState.isOfflineMode) Icons.Default.CloudOff else Icons.Default.Album,
                    title = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.home_empty_offline_title
                        } else {
                            R.string.home_empty_online_title
                        }
                    ),
                    description = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.home_empty_offline_desc
                        } else {
                            R.string.home_empty_online_desc
                        }
                    ),
                    contentPadding = PaddingValues(bottom = bottomInset),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Dimens.paddingLarge),
                contentPadding = PaddingValues(
                    top = topInset + Dimens.paddingSmall,
                    bottom = bottomInset + Dimens.paddingLarge
                )
            ) {
                item(key = "home_top_bar", contentType = "header") {
                    HomeTopBar(
                        username = uiState.username,
                        timeOfDay = timeOfDay,
                        hasActiveDownloads = uiState.hasActiveDownloads,
                        isDownloadQueuePaused = uiState.isDownloadQueuePaused,
                        onProfileClick = onProfileClick,
                        onDownloadsClick = onDownloadsClick,
                        isOfflineMode = uiState.isOfflineMode,
                        onOfflineClick = onOfflineClickAction,
                        modifier = Modifier.padding(
                            start = leftInset,
                            end = rightInset
                        )
                    )
                }

                item(key = "hero_action_card", contentType = "hero") {
                    HeroActionCard(
                        onShuffleClick = viewModel::shuffleAll,
                        modifier = Modifier.padding(
                            start = Dimens.paddingLarge + leftInset,
                            end = Dimens.paddingLarge + rightInset
                        )
                    )
                }

                if (uiState.recentlyPlayed.isNotEmpty()) {
                    item(key = "section_recently_played", contentType = "carousel") {
                        AlbumCarousel(
                            title = stringResource(R.string.home_section_recently_played),
                            albums = uiState.recentlyPlayed,
                            contentPadding = carouselPadding,
                            onAlbumClick = onAlbumClick,
                            onAlbumLongClick = onAlbumLongClick
                        )
                    }
                }

                if (uiState.recentlyAdded.isNotEmpty()) {
                    item(key = "section_recently_added", contentType = "carousel") {
                        AlbumCarousel(
                            title = stringResource(R.string.home_section_recently_added),
                            albums = uiState.recentlyAdded,
                            contentPadding = carouselPadding,
                            onAlbumClick = onAlbumClick,
                            onAlbumLongClick = onAlbumLongClick
                        )
                    }
                }

                if (uiState.randomAlbums.isNotEmpty()) {
                    item(key = "section_random", contentType = "carousel") {
                        AlbumCarousel(
                            title = stringResource(R.string.home_section_random),
                            albums = uiState.randomAlbums,
                            contentPadding = carouselPadding,
                            onAlbumClick = onAlbumClick,
                            onAlbumLongClick = onAlbumLongClick
                        )
                    }
                }

                if (uiState.starredAlbums.isNotEmpty()) {
                    item(key = "section_starred", contentType = "carousel") {
                        AlbumCarousel(
                            title = stringResource(R.string.home_section_starred),
                            albums = uiState.starredAlbums,
                            contentPadding = carouselPadding,
                            onAlbumClick = onAlbumClick,
                            lazyListState = starredCarouselState,
                            onAlbumLongClick = onAlbumLongClick,
                            isStarred = true
                        )
                    }
                }

                if (uiState.mostPlayed.isNotEmpty()) {
                    item(key = "section_most_played", contentType = "carousel") {
                        AlbumCarousel(
                            title = stringResource(R.string.home_section_most_played),
                            albums = uiState.mostPlayed,
                            contentPadding = carouselPadding,
                            onAlbumClick = onAlbumClick,
                            onAlbumLongClick = onAlbumLongClick
                        )
                    }
                }
            }
        }

        if (!uiState.isOfflineMode) {
            PullToRefreshDefaults.Indicator(
                state = pullToRefreshState,
                isRefreshing = uiState.isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topInset)
            )
        }

        if (showTurnOffOfflineDialog) {
            TurnOffOfflineDialog(
                onConfirm = viewModel::switchToOnlineMode,
                onDismiss = onDismissTurnOffOffline
            )
        }

        val selectedAlbumForOptions = remember(
            selectedAlbumIdForOptions,
            uiState.recentlyAdded,
            uiState.recentlyPlayed,
            uiState.mostPlayed,
            uiState.randomAlbums,
            uiState.starredAlbums
        ) {
            selectedAlbumIdForOptions?.let { targetId ->
                uiState.recentlyPlayed.firstOrNull { it.id == targetId }
                    ?: uiState.recentlyAdded.firstOrNull { it.id == targetId }
                    ?: uiState.mostPlayed.firstOrNull { it.id == targetId }
                    ?: uiState.randomAlbums.firstOrNull { it.id == targetId }
                    ?: uiState.starredAlbums.firstOrNull { it.id == targetId }
            }
        }

        selectedAlbumForOptions?.let { album ->
            HomeAlbumOptionsSheetHost(
                album = album,
                isOfflineMode = uiState.isOfflineMode,
                viewModel = viewModel,
                onDismiss = onDismissAlbumOptions,
                onRemoveDownloadClick = { targetAlbum ->
                    albumIdToRemoveDownload = targetAlbum.id
                    albumNameToRemoveDownload = targetAlbum.name
                },
                onArtistClick = onArtistClick
            )
        }

        albumIdToRemoveDownload?.let { targetAlbumId ->
            RemoveDownloadDialog(
                itemName = albumNameToRemoveDownload.sanitizeForUi(stringResource(R.string.unknown_album)),
                onConfirm = {
                    viewModel.deleteDownloadedAlbum(targetAlbumId)
                    albumIdToRemoveDownload = null
                    albumNameToRemoveDownload = ""
                },
                onDismiss = {
                    albumIdToRemoveDownload = null
                    albumNameToRemoveDownload = ""
                }
            )
        }
    }
}

/**
 * Isolated bottom sheet host collecting favorite and download state flows only while the album
 * options sheet is open, preventing unnecessary root screen recompositions.
 *
 * @param album Target [Album] selected by the user.
 * @param isOfflineMode True when strict offline mode is active.
 * @param viewModel [HomeViewModel] exposing reactive favorite and download states.
 * @param onDismiss Callback triggered when the bottom sheet is dismissed.
 * @param onRemoveDownloadClick Callback triggered when the user taps "Remove Download".
 * @param onArtistClick Optional callback triggered when the user navigates to the album's artist.
 */
@Composable
private fun HomeAlbumOptionsSheetHost(
    album: Album,
    isOfflineMode: Boolean,
    viewModel: HomeViewModel,
    onDismiss: () -> Unit,
    onRemoveDownloadClick: (Album) -> Unit,
    onArtistClick: ((String) -> Unit)?
) {
    val starredAlbumIds by viewModel.starredAlbumIds.collectAsStateWithLifecycle()
    val albumDownloadStates by viewModel.albumDownloadStates.collectAsStateWithLifecycle()

    val isFavorite = starredAlbumIds.contains(album.id)
    val downloadState = albumDownloadStates[album.id] ?: AlbumDownloadState()
    val onDownloadClick = remember(album.id, viewModel) { { viewModel.downloadAlbum(album.id) } }
    val onRemoveClick = remember(album, onRemoveDownloadClick) { { onRemoveDownloadClick(album) } }
    val onToggleFavorite = remember(album.id, viewModel) { { viewModel.toggleAlbumFavorite(album.id) } }

    AlbumOptionsBottomSheet(
        album = album,
        onDismiss = onDismiss,
        onDownloadClick = onDownloadClick,
        onRemoveDownloadClick = onRemoveClick,
        onToggleFavorite = onToggleFavorite,
        onGoToArtist = onArtistClick,
        isOfflineMode = isOfflineMode,
        isFavorite = isFavorite,
        hasDownloadedSongs = downloadState.hasDownloadedOrActiveSongs || isOfflineMode,
        downloadStatus = downloadState.status
    )
}

/**
 * Top bar displaying greeting header with current user name, offline status, active download
 * progress indicator, and profile action button.
 *
 * @param username Current user's display name.
 * @param timeOfDay Current time of day for personalized greeting message.
 * @param hasActiveDownloads Whether there are active or queued downloads in progress.
 * @param isDownloadQueuePaused Whether the active download queue is currently paused.
 * @param onProfileClick Callback triggered when profile icon is clicked.
 * @param onDownloadsClick Callback triggered when active download progress indicator is clicked.
 * @param modifier The modifier to be applied to the layout.
 * @param isOfflineMode True when strict offline mode is currently active.
 * @param onOfflineClick Optional callback triggered when the offline mode indicator is clicked.
 */
@Composable
private fun HomeTopBar(
    username: String,
    timeOfDay: TimeOfDay,
    hasActiveDownloads: Boolean,
    isDownloadQueuePaused: Boolean,
    onProfileClick: () -> Unit,
    onDownloadsClick: () -> Unit,
    modifier: Modifier = Modifier,
    isOfflineMode: Boolean = false,
    onOfflineClick: (() -> Unit)? = null
) {
    val greetingResId = when (timeOfDay) {
        TimeOfDay.MORNING -> R.string.home_greeting_morning
        TimeOfDay.AFTERNOON -> R.string.home_greeting_afternoon
        TimeOfDay.EVENING -> R.string.home_greeting_evening
        TimeOfDay.NIGHT -> R.string.home_greeting_night
    }
    val sanitizedUsername = remember(username) { username.sanitizeForUi("") }
    val greetingText = if (sanitizedUsername.isNotEmpty()) {
        stringResource(greetingResId, sanitizedUsername)
    } else {
        stringResource(R.string.application_name)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = Dimens.paddingLarge,
                end = Dimens.paddingMedium,
                top = Dimens.paddingSmall
            ),
        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = greetingText,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isOfflineMode && onOfflineClick != null) {
                IconButton(onClick = onOfflineClick) {
                    Icon(
                        imageVector = Icons.Default.CloudOff,
                        contentDescription = stringResource(R.string.cd_offline_indicator),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(Dimens.iconSmall)
                    )
                }
            }

            if (hasActiveDownloads) {
                IconButton(onClick = onDownloadsClick) {
                    if (isDownloadQueuePaused || isOfflineMode) {
                        Icon(
                            imageVector = Icons.Outlined.PauseCircle,
                            contentDescription = stringResource(R.string.cd_downloads_paused),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(Dimens.iconMedium)
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            CircularWavyProgressIndicator(
                                progressProvider = null,
                                modifier = Modifier.size(Dimens.iconMedium)
                            )
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = stringResource(R.string.cd_active_downloads_progress),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(DOWNLOAD_PROGRESS_ICON_SIZE)
                            )
                        }
                    }
                }
            }

            IconButton(onClick = onProfileClick) {
                Icon(
                    imageVector = Icons.Default.AccountCircle,
                    contentDescription = stringResource(R.string.cd_profile_icon),
                    modifier = Modifier.size(Dimens.iconLarge),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Hero banner action card offering instant shuffle button.
 *
 * @param onShuffleClick Callback triggered when shuffle all action button is tapped.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun HeroActionCard(onShuffleClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.paddingLarge),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_hero_subtitle),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = HERO_SUBTITLE_ALPHA),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))
                Text(
                    text = stringResource(R.string.home_hero_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(Dimens.paddingMedium))

            FilledIconButton(
                onClick = onShuffleClick,
                modifier = Modifier.size(Dimens.buttonHeight),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Shuffle,
                    contentDescription = stringResource(R.string.home_btn_shuffle_all),
                    modifier = Modifier.size(Dimens.iconLarge)
                )
            }
        }
    }
}

/**
 * Horizontal scrolling album list carousel with section title.
 *
 * @param title Section header title string.
 * @param albums List of album domain models.
 * @param contentPadding Horizontal and vertical padding for lazy row items.
 * @param onAlbumClick Callback triggered when an album item is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param lazyListState [LazyListState] managing horizontal scroll state.
 * @param onAlbumLongClick Optional callback triggered when an album item is long-pressed.
 * @param isStarred True if carousel renders favorite/starred albums.
 */
@Composable
private fun AlbumCarousel(
    title: String,
    albums: List<Album>,
    contentPadding: PaddingValues,
    onAlbumClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    lazyListState: LazyListState = rememberLazyListState(),
    onAlbumLongClick: ((Album) -> Unit)? = null,
    isStarred: Boolean = false
) {
    val unknownAlbum = stringResource(R.string.unknown_album)
    val unknownArtist = stringResource(R.string.unknown_artist)

    Column(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = contentPadding.calculateLeftPadding(LayoutDirection.Ltr),
                    end = contentPadding.calculateRightPadding(LayoutDirection.Ltr)
                )
        )

        Spacer(modifier = Modifier.height(Dimens.paddingMedium))

        LazyRow(
            state = lazyListState,
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(Dimens.paddingMedium)
        ) {
            items(albums, key = { it.id }, contentType = { "album" }) { album ->
                val onItemClick = remember(album.id, onAlbumClick) { { onAlbumClick(album.id) } }
                val onItemLongClick: (() -> Unit)? = remember(album, onAlbumLongClick) {
                    onAlbumLongClick?.let { callback -> { callback(album) } }
                }

                val albumName = remember(album.name, unknownAlbum) {
                    album.name.sanitizeForUi(unknownAlbum)
                }
                val artistName = remember(album.artist, unknownArtist) {
                    album.artist.sanitizeForUi(unknownArtist)
                }

                AlbumItem(
                    title = albumName,
                    artist = artistName,
                    coverArtId = album.coverArt,
                    onClick = onItemClick,
                    modifier = Modifier.width(Dimens.carouselItemWidth),
                    onLongClick = onItemLongClick,
                    isStarred = isStarred
                )
            }
        }
    }
}

/**
 * Album card item displaying artwork thumbnail, title, and artist name.
 *
 * @param title Primary title string.
 * @param artist Secondary artist string.
 * @param coverArtId Optional cover art ID for remote image loading.
 * @param onClick Callback triggered when the album item is clicked.
 * @param modifier The modifier to be applied to the layout.
 * @param onLongClick Optional callback triggered when the album item is long-pressed.
 * @param isStarred True if a favorite heart badge should be displayed on the artwork.
 */
@Composable
private fun AlbumItem(
    title: String,
    artist: String,
    coverArtId: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isStarred: Boolean = false
) {
    val cardShape = MaterialTheme.shapes.large
    val itemClipShape = remember(cardShape) {
        cardShape.copy(
            bottomStart = ZeroCornerSize,
            bottomEnd = ZeroCornerSize
        )
    }

    Column(
        modifier = modifier
            .clip(itemClipShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(SQUARE_ASPECT_RATIO),
            shape = cardShape,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                CoverImage(
                    coverArtId = coverArtId.orEmpty(),
                    size = Constants.COVER_ART_THUMBNAIL_SIZE,
                    modifier = Modifier.fillMaxSize()
                )

                if (isStarred) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(Dimens.paddingSmall)
                            .size(Dimens.iconMedium)
                            .clip(CircleShape)
                            .background(
                                MaterialTheme.colorScheme.surface.copy(alpha = STARRED_BADGE_BACKGROUND_ALPHA)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(Dimens.iconSmall)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(TEXT_LINE_SPACING))

        Text(
            text = artist,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
