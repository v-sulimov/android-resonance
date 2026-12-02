package com.vsulimov.resonance.ui.screens.library.categories.albums

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.components.AlbumOptionsBottomSheet
import com.vsulimov.resonance.ui.components.CategoryTopBar
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.MediaGridItem
import com.vsulimov.resonance.ui.components.MediaListItem
import com.vsulimov.resonance.ui.components.RemoveDownloadDialog
import com.vsulimov.resonance.ui.components.ScrollToTopFab
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.components.rememberKeyboardDismissLauncher
import com.vsulimov.resonance.ui.theme.Dimens
import kotlinx.coroutines.launch

/** Number of columns in portrait or narrow-window grid mode. */
private const val PORTRAIT_COLUMN_COUNT = 2

/** Number of columns in wide landscape grid mode. */
private const val LANDSCAPE_COLUMN_COUNT = 4

/** Minimum window width required to display [LANDSCAPE_COLUMN_COUNT] columns. */
private val LANDSCAPE_GRID_MIN_WIDTH = 520.dp

/** Number of items from the end of the list before triggering the next page load. */
private const val PAGINATION_THRESHOLD = 15

/** Number of visible items required before showing the scroll-to-top FAB. */
private const val SCROLL_TO_TOP_THRESHOLD = 3

/** Extra bottom clearance so [ScrollToTopFab] does not obscure the final album item. */
private val LIST_BOTTOM_FAB_CLEARANCE = 72.dp

/** Key used for the pagination loading footer item in lazy containers. */
private const val PAGINATION_LOADING_KEY = "pagination_loading"

/** Content type identifier for album items in lazy containers. */
private const val CONTENT_TYPE_ALBUM = "album"

/** Content type identifier for pagination loading footers in lazy containers. */
private const val CONTENT_TYPE_LOADING = "loading"

/**
 * Stateful screen composable for the Albums Category view.
 *
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when navigating back.
 * @param onAlbumClick Callback triggered when an album is tapped.
 * @param onArtistClick Callback triggered when an artist is selected from album options.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel holding and managing the screen state.
 */
@Composable
fun AlbumsScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AlbumsViewModel = viewModel(factory = AlbumsViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val albumDownloadStates by viewModel.albumDownloadStates.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.errorEvents.collect { error ->
            snackbarHostState.showSnackbar(error.asString(context))
        }
    }

    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }
    var selectedAlbumIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var albumIdToRemoveDownload by rememberSaveable { mutableStateOf<String?>(null) }
    var albumNameToRemoveDownload by rememberSaveable { mutableStateOf("") }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    val keyboardDismissLauncher = rememberKeyboardDismissLauncher()

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            keyboardDismissLauncher.cancelPending()
            selectedAlbumIdForOptions = null
            if (!uiState.isOfflineMode) {
                showTurnOffOfflineDialog = false
            }
        }
    }

    val onAlbumLongClick: (Album) -> Unit = remember(keyboardDismissLauncher) {
        { album ->
            keyboardDismissLauncher.runAfterKeyboardHidden {
                selectedAlbumIdForOptions = album.id
            }
        }
    }
    val onOfflineClick = remember { { showTurnOffOfflineDialog = true } }

    AlbumsContent(
        uiState = uiState,
        albumDownloadStates = albumDownloadStates,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onRetryClick = viewModel::loadAlbums,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        onLoadMore = viewModel::loadMoreAlbums,
        onSearchQueryChange = viewModel::setSearchQuery,
        onSearchToggle = viewModel::toggleSearch,
        onViewModeToggle = viewModel::toggleViewMode,
        onAlbumClick = onAlbumClick,
        onAlbumLongClick = onAlbumLongClick,
        modifier = modifier
    )

    if (showTurnOffOfflineDialog) {
        TurnOffOfflineDialog(
            onConfirm = viewModel::switchToOnlineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }

    val selectedAlbumForOptions = remember(selectedAlbumIdForOptions, uiState.albums) {
        selectedAlbumIdForOptions?.let { targetId ->
            uiState.albums.firstOrNull { it.id == targetId }
        }
    }

    selectedAlbumForOptions?.let { album ->
        AlbumOptionsSheetHost(
            album = album,
            isOfflineMode = uiState.isOfflineMode,
            albumDownloadStates = albumDownloadStates,
            viewModel = viewModel,
            onDismiss = { selectedAlbumIdForOptions = null },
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

/**
 * Stateless content composable displaying albums in grid or list view with infinite scroll pagination.
 *
 * @param uiState Current UI state containing albums list and status flags.
 * @param albumDownloadStates Map of Album ID to its current [CollectionDownloadState].
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when back navigation is requested.
 * @param onRetryClick Callback triggered when retrying data load after error.
 * @param onSwitchToOfflineClick Callback triggered to switch the app to offline mode.
 * @param onOfflineClick Callback triggered when the offline indicator icon is tapped.
 * @param onLoadMore Callback triggered to fetch the next page of albums.
 * @param onSearchQueryChange Callback triggered on search text input.
 * @param onSearchToggle Callback triggered to toggle search mode.
 * @param onViewModeToggle Callback triggered to toggle between grid and list modes.
 * @param onAlbumClick Callback triggered when an album item is tapped.
 * @param onAlbumLongClick Callback triggered when an album item is long-pressed.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun AlbumsContent(
    uiState: AlbumsUiState,
    albumDownloadStates: Map<String, CollectionDownloadState>,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    onLoadMore: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchToggle: () -> Unit,
    onViewModeToggle: () -> Unit,
    onAlbumClick: (String) -> Unit,
    onAlbumLongClick: (Album) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val bottomInset = maxOf(innerPadding.calculateBottomPadding(), safeInsets.calculateBottomPadding())

    val density = LocalDensity.current
    val windowWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val configuration = LocalConfiguration.current
    val isWideLandscape = (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) &&
        (windowWidthDp >= LANDSCAPE_GRID_MIN_WIDTH)
    val columnsCount = if (isWideLandscape) LANDSCAPE_COLUMN_COUNT else PORTRAIT_COLUMN_COUNT

    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    val isSearchPromptVisible = uiState.isSearchActive && uiState.searchQuery.isBlank()
    val isListVisible =
        !isSearchPromptVisible && !uiState.isLoading && uiState.error == null && uiState.albums.isNotEmpty()

    val trimmedSearchQuery = uiState.searchQuery.trim()
    val scrollContextKey = "${uiState.isOfflineMode}_${uiState.isSearchActive}_$trimmedSearchQuery"
    var previousScrollContextKey by rememberSaveable { mutableStateOf(scrollContextKey) }

    LaunchedEffect(scrollContextKey) {
        if (scrollContextKey != previousScrollContextKey) {
            previousScrollContextKey = scrollContextKey
            gridState.scrollToItem(0)
            listState.scrollToItem(0)
        }
    }

    val isScrollToTopVisible by remember(isListVisible, uiState.isGridMode) {
        derivedStateOf {
            when {
                !isListVisible -> false
                uiState.isGridMode -> gridState.firstVisibleItemIndex > SCROLL_TO_TOP_THRESHOLD
                else -> listState.firstVisibleItemIndex > SCROLL_TO_TOP_THRESHOLD
            }
        }
    }

    val isScrolled by remember(isListVisible, uiState.isGridMode) {
        derivedStateOf {
            when {
                !isListVisible -> false
                uiState.isGridMode -> gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0
                else -> listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            CategoryTopBar(
                title = stringResource(R.string.library_category_albums_title),
                onBackClick = onBackClick,
                searchQuery = uiState.searchQuery,
                isSearchActive = uiState.isSearchActive,
                onSearchQueryChange = onSearchQueryChange,
                onSearchToggle = onSearchToggle,
                onViewModeToggle = onViewModeToggle,
                isGridMode = uiState.isGridMode,
                isOfflineMode = uiState.isOfflineMode,
                onOfflineClick = onOfflineClick,
                isScrolled = isScrolled
            )

            when {
                isSearchPromptVisible -> {
                    EmptyState(
                        icon = Icons.Default.Search,
                        title = stringResource(R.string.search_prompt_albums_title),
                        description = stringResource(R.string.search_prompt_albums_desc),
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                uiState.isLoading -> {
                    LoadingState(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(bottom = bottomInset)
                    )
                }

                uiState.error != null -> {
                    ErrorState(
                        message = uiState.error.asString(),
                        onRetryClick = onRetryClick,
                        onSwitchToOfflineClick = onSwitchToOfflineClick,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                uiState.albums.isEmpty() -> {
                    val emptyDescription = when {
                        uiState.isSearchActive && uiState.searchQuery.isNotBlank() ->
                            stringResource(R.string.empty_albums_search_desc)

                        uiState.isOfflineMode ->
                            stringResource(R.string.empty_albums_offline_desc)

                        else ->
                            stringResource(R.string.empty_albums_desc)
                    }

                    EmptyState(
                        icon = Icons.Default.Album,
                        title = stringResource(R.string.empty_albums_title),
                        description = emptyDescription,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                uiState.isGridMode -> {
                    AlbumsGrid(
                        albums = uiState.albums,
                        albumDownloadStates = albumDownloadStates,
                        isDownloadQueuePaused = uiState.isDownloadQueuePaused,
                        canPaginate = uiState.canPaginate,
                        isPaginationLoading = uiState.isPaginationLoading,
                        columnsCount = columnsCount,
                        gridState = gridState,
                        leftInset = leftInset,
                        rightInset = rightInset,
                        bottomInset = bottomInset,
                        onLoadMore = onLoadMore,
                        onAlbumClick = onAlbumClick,
                        onAlbumLongClick = onAlbumLongClick,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                else -> {
                    AlbumsList(
                        albums = uiState.albums,
                        albumDownloadStates = albumDownloadStates,
                        isDownloadQueuePaused = uiState.isDownloadQueuePaused,
                        canPaginate = uiState.canPaginate,
                        isPaginationLoading = uiState.isPaginationLoading,
                        listState = listState,
                        leftInset = leftInset,
                        rightInset = rightInset,
                        bottomInset = bottomInset,
                        onLoadMore = onLoadMore,
                        onAlbumClick = onAlbumClick,
                        onAlbumLongClick = onAlbumLongClick,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        }

        ScrollToTopFab(
            visible = isScrollToTopVisible,
            onClick = {
                coroutineScope.launch {
                    if (uiState.isGridMode) {
                        gridState.animateScrollToItem(0)
                    } else {
                        listState.animateScrollToItem(0)
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = Dimens.paddingMedium + rightInset,
                    bottom = Dimens.paddingMedium + bottomInset
                )
        )
    }
}

/**
 * Grid representation of albums with infinite scroll pagination and download status badges.
 *
 * @param albums List of [Album] items to display.
 * @param albumDownloadStates Map of Album ID to its current [CollectionDownloadState].
 * @param isDownloadQueuePaused True if active download queue processing is paused.
 * @param canPaginate True if additional pages can be fetched from the server.
 * @param isPaginationLoading True while a subsequent page is loading.
 * @param columnsCount Number of columns to render in the grid.
 * @param gridState [LazyGridState] controlling grid scroll position.
 * @param leftInset Left safe drawing inset.
 * @param rightInset Right safe drawing inset.
 * @param bottomInset Effective bottom clearance inset.
 * @param onLoadMore Callback triggered when reaching the pagination threshold.
 * @param onAlbumClick Callback triggered when an album card is tapped.
 * @param onAlbumLongClick Callback triggered when an album card is long-pressed.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun AlbumsGrid(
    albums: List<Album>,
    albumDownloadStates: Map<String, CollectionDownloadState>,
    isDownloadQueuePaused: Boolean,
    canPaginate: Boolean,
    isPaginationLoading: Boolean,
    columnsCount: Int,
    gridState: LazyGridState,
    leftInset: Dp,
    rightInset: Dp,
    bottomInset: Dp,
    onLoadMore: () -> Unit,
    onAlbumClick: (String) -> Unit,
    onAlbumLongClick: (Album) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentCanPaginate by rememberUpdatedState(canPaginate)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)

    val shouldLoadMore by remember(gridState) {
        derivedStateOf {
            val lastVisibleItemIndex = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItemsCount = gridState.layoutInfo.totalItemsCount
            totalItemsCount > 0 &&
                lastVisibleItemIndex >= totalItemsCount - PAGINATION_THRESHOLD &&
                currentCanPaginate
        }
    }

    LaunchedEffect(shouldLoadMore, albums.size) {
        if (shouldLoadMore) {
            currentOnLoadMore()
        }
    }

    val unknownAlbum = stringResource(R.string.unknown_album)
    val unknownArtist = stringResource(R.string.unknown_artist)

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(columnsCount),
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Dimens.paddingMedium),
        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingMedium),
        contentPadding = PaddingValues(
            bottom = LIST_BOTTOM_FAB_CLEARANCE + bottomInset,
            start = Dimens.paddingMedium + leftInset,
            end = Dimens.paddingMedium + rightInset
        )
    ) {
        items(
            items = albums,
            key = { album -> album.id },
            contentType = { CONTENT_TYPE_ALBUM }
        ) { album ->
            val albumStatus = albumDownloadStates[album.id]?.status ?: DownloadStatus.NOT_DOWNLOADED
            val displayTitle = remember(album.name, unknownAlbum) {
                album.name.sanitizeForUi(unknownAlbum)
            }
            val displaySubtitle = remember(album.artist, unknownArtist) {
                album.artist.sanitizeForUi(unknownArtist)
            }

            MediaGridItem(
                title = displayTitle,
                subtitle = displaySubtitle,
                coverArtId = album.coverArt,
                placeholderIcon = Icons.Default.Album,
                onClick = { onAlbumClick(album.id) },
                onLongClick = { onAlbumLongClick(album) },
                isDownloaded = albumStatus == DownloadStatus.DOWNLOADED,
                downloadStatus = albumStatus,
                isQueuePaused = isDownloadQueuePaused
            )
        }

        if (isPaginationLoading) {
            item(
                key = PAGINATION_LOADING_KEY,
                span = { GridItemSpan(maxLineSpan) },
                contentType = CONTENT_TYPE_LOADING
            ) {
                PaginationLoadingFooter()
            }
        }
    }
}

/**
 * List representation of albums with infinite scroll pagination and download status badges.
 *
 * @param albums List of [Album] items to display.
 * @param albumDownloadStates Map of Album ID to its current [CollectionDownloadState].
 * @param isDownloadQueuePaused True if active download queue processing is paused.
 * @param canPaginate True if additional pages can be fetched from the server.
 * @param isPaginationLoading True while a subsequent page is loading.
 * @param listState [LazyListState] controlling list scroll position.
 * @param leftInset Left safe drawing inset.
 * @param rightInset Right safe drawing inset.
 * @param bottomInset Effective bottom clearance inset.
 * @param onLoadMore Callback triggered when reaching the pagination threshold.
 * @param onAlbumClick Callback triggered when an album row is tapped.
 * @param onAlbumLongClick Callback triggered when an album row is long-pressed.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun AlbumsList(
    albums: List<Album>,
    albumDownloadStates: Map<String, CollectionDownloadState>,
    isDownloadQueuePaused: Boolean,
    canPaginate: Boolean,
    isPaginationLoading: Boolean,
    listState: LazyListState,
    leftInset: Dp,
    rightInset: Dp,
    bottomInset: Dp,
    onLoadMore: () -> Unit,
    onAlbumClick: (String) -> Unit,
    onAlbumLongClick: (Album) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentCanPaginate by rememberUpdatedState(canPaginate)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)

    val shouldLoadMore by remember(listState) {
        derivedStateOf {
            val lastVisibleItemIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItemsCount = listState.layoutInfo.totalItemsCount
            totalItemsCount > 0 &&
                lastVisibleItemIndex >= totalItemsCount - PAGINATION_THRESHOLD &&
                currentCanPaginate
        }
    }

    LaunchedEffect(shouldLoadMore, albums.size) {
        if (shouldLoadMore) {
            currentOnLoadMore()
        }
    }

    val unknownAlbum = stringResource(R.string.unknown_album)
    val unknownArtist = stringResource(R.string.unknown_artist)

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(
            bottom = LIST_BOTTOM_FAB_CLEARANCE + bottomInset,
            start = leftInset,
            end = rightInset
        )
    ) {
        items(
            items = albums,
            key = { album -> album.id },
            contentType = { CONTENT_TYPE_ALBUM }
        ) { album ->
            val albumStatus = albumDownloadStates[album.id]?.status ?: DownloadStatus.NOT_DOWNLOADED
            val displayTitle = remember(album.name, unknownAlbum) {
                album.name.sanitizeForUi(unknownAlbum)
            }
            val displaySubtitle = remember(album.artist, unknownArtist) {
                album.artist.sanitizeForUi(unknownArtist)
            }

            MediaListItem(
                title = displayTitle,
                subtitle = displaySubtitle,
                coverArtId = album.coverArt,
                placeholderIcon = Icons.Default.Album,
                onClick = { onAlbumClick(album.id) },
                onLongClick = { onAlbumLongClick(album) },
                isDownloaded = albumStatus == DownloadStatus.DOWNLOADED,
                downloadStatus = albumStatus,
                isQueuePaused = isDownloadQueuePaused
            )
        }

        if (isPaginationLoading) {
            item(
                key = PAGINATION_LOADING_KEY,
                contentType = CONTENT_TYPE_LOADING
            ) {
                PaginationLoadingFooter()
            }
        }
    }
}

/**
 * Centered progress indicator footer shown while fetching the next page of albums.
 *
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun PaginationLoadingFooter(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(Dimens.paddingMedium),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator()
    }
}

/**
 * Isolated bottom sheet host collecting favorite state only while the album options sheet is open,
 * preventing unnecessary root screen recompositions.
 *
 * @param album Target [Album] selected by the user.
 * @param isOfflineMode True when strict offline mode is active.
 * @param albumDownloadStates Map of Album ID to its current [CollectionDownloadState].
 * @param viewModel [AlbumsViewModel] exposing reactive favorite state and album actions.
 * @param onDismiss Callback triggered when the bottom sheet is dismissed.
 * @param onRemoveDownloadClick Callback triggered when the user taps "Remove Download".
 * @param onArtistClick Callback triggered when the user navigates to the album's artist.
 */
@Composable
private fun AlbumOptionsSheetHost(
    album: Album,
    isOfflineMode: Boolean,
    albumDownloadStates: Map<String, CollectionDownloadState>,
    viewModel: AlbumsViewModel,
    onDismiss: () -> Unit,
    onRemoveDownloadClick: (Album) -> Unit,
    onArtistClick: (String) -> Unit
) {
    val starredAlbumIds by viewModel.starredAlbumIds.collectAsStateWithLifecycle()

    val isFavorite = starredAlbumIds.contains(album.id)
    val albumState = albumDownloadStates[album.id]
    val albumStatus = albumState?.status ?: DownloadStatus.NOT_DOWNLOADED
    val hasDownloadedSongs = albumState?.hasDownloadedOrActiveSongs == true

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
        hasDownloadedSongs = hasDownloadedSongs,
        downloadStatus = albumStatus
    )
}
