package com.vsulimov.resonance.ui.screens.library.categories.playlists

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.components.CategoryHeaderActions
import com.vsulimov.resonance.ui.components.CategoryTopBar
import com.vsulimov.resonance.ui.components.CreatePlaylistDialog
import com.vsulimov.resonance.ui.components.DeletePlaylistDialog
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.MediaGridItem
import com.vsulimov.resonance.ui.components.MediaListItem
import com.vsulimov.resonance.ui.components.PlaylistOptionsBottomSheet
import com.vsulimov.resonance.ui.components.RemoveDownloadDialog
import com.vsulimov.resonance.ui.components.ScrollToTopFab
import com.vsulimov.resonance.ui.components.SortBottomSheet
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

/** Number of visible items required before showing the scroll-to-top FAB. */
private const val SCROLL_TO_TOP_THRESHOLD = 3

/** Extra bottom clearance so both the create FAB and [ScrollToTopFab] never obscure the final item. */
private val LIST_BOTTOM_ONLINE_FAB_CLEARANCE = 144.dp

/** Extra bottom clearance so [ScrollToTopFab] never obscures the final item in offline mode. */
private val LIST_BOTTOM_OFFLINE_FAB_CLEARANCE = 72.dp

/** Key used for the top header item displaying total playlist count. */
private const val KEY_HEADER_ACTIONS = "header_actions"

/** Key prefix for playlist items to prevent key collisions with header keys. */
private const val KEY_PREFIX_PLAYLIST = "playlist_"

/** Content type identifier for the top header actions item. */
private const val CONTENT_TYPE_HEADER = "playlist_header"

/** Content type identifier for playlist items in lazy containers. */
private const val CONTENT_TYPE_PLAYLIST = "playlist_item"

/**
 * Stateful screen composable for the Playlists Category view.
 *
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when navigating back.
 * @param onPlaylistClick Callback triggered when a playlist is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel holding and managing the screen state.
 */
@Composable
fun PlaylistsScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onPlaylistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlaylistsViewModel = viewModel(factory = PlaylistsViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playlistDownloadStates by viewModel.playlistDownloadStates.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.errorEvents.collect { error ->
            snackbarHostState.showSnackbar(error.asString(context))
        }
    }

    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }
    var selectedPlaylistIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistIdToDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistNameToDelete by rememberSaveable { mutableStateOf("") }
    var playlistIdToRemoveDownload by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistNameToRemoveDownload by rememberSaveable { mutableStateOf("") }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    val keyboardDismissLauncher = rememberKeyboardDismissLauncher()

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            keyboardDismissLauncher.cancelPending()
            selectedPlaylistIdForOptions = null
            if (uiState.isOfflineMode) {
                playlistIdToDelete = null
                playlistNameToDelete = ""
            } else {
                showTurnOffOfflineDialog = false
            }
        }
    }

    val onOfflineClick = remember { { showTurnOffOfflineDialog = true } }
    val onPlaylistOptionsClick: (Playlist) -> Unit = remember(keyboardDismissLauncher) {
        { playlist ->
            keyboardDismissLauncher.runAfterKeyboardHidden {
                selectedPlaylistIdForOptions = playlist.id
            }
        }
    }

    PlaylistsContent(
        uiState = uiState,
        playlistDownloadStates = playlistDownloadStates,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onRetryClick = viewModel::loadPlaylists,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        onSearchQueryChange = viewModel::setSearchQuery,
        onSearchToggle = viewModel::toggleSearch,
        onSortClick = viewModel::openSortSheet,
        onViewModeToggle = viewModel::toggleViewMode,
        onCreatePlaylistClick = viewModel::openCreatePlaylistDialog,
        onPlaylistClick = onPlaylistClick,
        onPlaylistOptionsClick = onPlaylistOptionsClick,
        modifier = modifier
    )

    if (uiState.isSortSheetOpen) {
        SortBottomSheet(
            options = PLAYLIST_SORT_OPTIONS,
            selectedOption = uiState.selectedSort,
            isAscending = uiState.isSortAscending,
            onOptionSelect = viewModel::setSortOption,
            onAscendingToggle = viewModel::toggleSortDirection,
            onDismissRequest = viewModel::dismissSortSheet
        )
    }

    if (uiState.isCreatePlaylistDialogOpen) {
        CreatePlaylistDialog(
            isLoading = uiState.isCreatingPlaylist,
            onConfirm = viewModel::createPlaylist,
            onDismiss = viewModel::dismissCreatePlaylistDialog
        )
    }

    val selectedPlaylistForOptions = remember(selectedPlaylistIdForOptions, uiState.filteredPlaylists) {
        selectedPlaylistIdForOptions?.let { targetId ->
            uiState.filteredPlaylists.firstOrNull { it.id == targetId }
        }
    }

    selectedPlaylistForOptions?.let { playlist ->
        val downloadState = playlistDownloadStates[playlist.id] ?: CollectionDownloadState()

        PlaylistOptionsBottomSheet(
            playlist = playlist,
            onDismiss = { selectedPlaylistIdForOptions = null },
            isOfflineMode = uiState.isOfflineMode,
            hasDownloadedSongs = downloadState.hasDownloadedOrActiveSongs,
            downloadStatus = downloadState.status,
            onDownloadClick = { viewModel.downloadPlaylist(playlist.id) },
            onRemoveDownloadClick = {
                playlistIdToRemoveDownload = playlist.id
                playlistNameToRemoveDownload = playlist.name
            },
            onDeletePlaylistClick = {
                playlistIdToDelete = playlist.id
                playlistNameToDelete = playlist.name
            }
        )
    }

    playlistIdToDelete?.let { targetPlaylistId ->
        DeletePlaylistDialog(
            playlistName = playlistNameToDelete,
            onConfirm = {
                viewModel.deletePlaylist(targetPlaylistId)
                playlistIdToDelete = null
                playlistNameToDelete = ""
            },
            onDismiss = {
                playlistIdToDelete = null
                playlistNameToDelete = ""
            }
        )
    }

    playlistIdToRemoveDownload?.let { targetPlaylistId ->
        RemoveDownloadDialog(
            itemName = playlistNameToRemoveDownload,
            onConfirm = {
                viewModel.deleteDownloadedPlaylist(targetPlaylistId)
                playlistIdToRemoveDownload = null
                playlistNameToRemoveDownload = ""
            },
            onDismiss = {
                playlistIdToRemoveDownload = null
                playlistNameToRemoveDownload = ""
            }
        )
    }

    if (showTurnOffOfflineDialog) {
        TurnOffOfflineDialog(
            onConfirm = viewModel::switchToOnlineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }
}

/**
 * Stateless content composable displaying playlists in grid or list view.
 *
 * @param uiState Current UI state containing playlists list and status flags.
 * @param playlistDownloadStates Map of playlist IDs to resolved [CollectionDownloadState] values.
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when back navigation is requested.
 * @param onRetryClick Callback triggered when retrying data load after error.
 * @param onSwitchToOfflineClick Callback triggered to switch to offline mode.
 * @param onOfflineClick Callback triggered when the offline indicator icon is tapped.
 * @param onSearchQueryChange Callback triggered on search text input.
 * @param onSearchToggle Callback triggered to toggle search mode.
 * @param onSortClick Callback triggered to open sort sheet.
 * @param onViewModeToggle Callback triggered to toggle between grid and list modes.
 * @param onCreatePlaylistClick Callback triggered when the create playlist FAB is tapped.
 * @param onPlaylistClick Callback triggered when a playlist item is tapped.
 * @param onPlaylistOptionsClick Callback triggered to open playlist actions for a playlist.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun PlaylistsContent(
    uiState: PlaylistsUiState,
    playlistDownloadStates: Map<String, CollectionDownloadState>,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchToggle: () -> Unit,
    onSortClick: () -> Unit,
    onViewModeToggle: () -> Unit,
    onCreatePlaylistClick: () -> Unit,
    onPlaylistClick: (String) -> Unit,
    onPlaylistOptionsClick: (Playlist) -> Unit,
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

    val isListVisible = !uiState.isLoading && uiState.error == null && uiState.filteredPlaylists.isNotEmpty()

    val trimmedSearchQuery = uiState.searchQuery.trim()
    val scrollContextKey = "${uiState.isOfflineMode}_${uiState.isSearchActive}_${trimmedSearchQuery}_" +
        "${uiState.selectedSort.id}_${uiState.isSortAscending}"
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

    val listBottomClearance = if (uiState.isOfflineMode) {
        LIST_BOTTOM_OFFLINE_FAB_CLEARANCE
    } else {
        LIST_BOTTOM_ONLINE_FAB_CLEARANCE
    }

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            CategoryTopBar(
                title = stringResource(R.string.library_category_playlists_title),
                onBackClick = onBackClick,
                searchQuery = uiState.searchQuery,
                isSearchActive = uiState.isSearchActive,
                onSearchQueryChange = onSearchQueryChange,
                onSearchToggle = onSearchToggle,
                onSortClick = onSortClick,
                onViewModeToggle = onViewModeToggle,
                isGridMode = uiState.isGridMode,
                isOfflineMode = uiState.isOfflineMode,
                onOfflineClick = onOfflineClick,
                isScrolled = isScrolled
            )

            when {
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

                uiState.filteredPlaylists.isEmpty() -> {
                    val emptyDescription = when {
                        uiState.isSearchActive && uiState.searchQuery.isNotBlank() ->
                            stringResource(R.string.empty_playlists_search_desc)

                        uiState.isOfflineMode ->
                            stringResource(R.string.empty_playlists_offline_desc)

                        else ->
                            stringResource(R.string.empty_playlists_desc)
                    }

                    EmptyState(
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        title = stringResource(R.string.empty_playlists_title),
                        description = emptyDescription,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                uiState.isGridMode -> {
                    val unknownTitle = stringResource(R.string.unknown_title)

                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(columnsCount),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(Dimens.paddingMedium),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingMedium),
                        contentPadding = PaddingValues(
                            bottom = listBottomClearance + bottomInset,
                            start = Dimens.paddingMedium + leftInset,
                            end = Dimens.paddingMedium + rightInset
                        )
                    ) {
                        item(
                            key = KEY_HEADER_ACTIONS,
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = CONTENT_TYPE_HEADER
                        ) {
                            CategoryHeaderActions(
                                itemCount = uiState.filteredPlaylists.size,
                                contentPadding = PaddingValues(vertical = Dimens.paddingSmall)
                            )
                        }

                        items(
                            items = uiState.filteredPlaylists,
                            key = { playlist -> "$KEY_PREFIX_PLAYLIST${playlist.id}" },
                            contentType = { CONTENT_TYPE_PLAYLIST }
                        ) { playlist ->
                            val safeSongCount = playlist.songCount.coerceAtLeast(0)
                            val subtitle = pluralStringResource(
                                R.plurals.song_count_format,
                                safeSongCount,
                                safeSongCount
                            )
                            val playlistStatus = playlistDownloadStates[playlist.id]?.status
                                ?: DownloadStatus.NOT_DOWNLOADED
                            val displayTitle = remember(playlist.name, unknownTitle) {
                                playlist.name.sanitizeForUi(unknownTitle)
                            }

                            MediaGridItem(
                                title = displayTitle,
                                subtitle = subtitle,
                                coverArtId = if (safeSongCount > 0) playlist.coverArt else null,
                                placeholderIcon = Icons.AutoMirrored.Filled.PlaylistPlay,
                                onClick = { onPlaylistClick(playlist.id) },
                                onLongClick = { onPlaylistOptionsClick(playlist) },
                                isDownloaded = playlistStatus == DownloadStatus.DOWNLOADED,
                                downloadStatus = playlistStatus,
                                isQueuePaused = uiState.isDownloadQueuePaused
                            )
                        }
                    }
                }

                else -> {
                    val unknownTitle = stringResource(R.string.unknown_title)

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(
                            bottom = listBottomClearance + bottomInset,
                            start = leftInset,
                            end = rightInset
                        )
                    ) {
                        item(
                            key = KEY_HEADER_ACTIONS,
                            contentType = CONTENT_TYPE_HEADER
                        ) {
                            CategoryHeaderActions(
                                itemCount = uiState.filteredPlaylists.size
                            )
                        }

                        items(
                            items = uiState.filteredPlaylists,
                            key = { playlist -> "$KEY_PREFIX_PLAYLIST${playlist.id}" },
                            contentType = { CONTENT_TYPE_PLAYLIST }
                        ) { playlist ->
                            val safeSongCount = playlist.songCount.coerceAtLeast(0)
                            val songsCountText = pluralStringResource(
                                R.plurals.song_count_format,
                                safeSongCount,
                                safeSongCount
                            )
                            val playlistStatus = playlistDownloadStates[playlist.id]?.status
                                ?: DownloadStatus.NOT_DOWNLOADED
                            val displayTitle = remember(playlist.name, unknownTitle) {
                                playlist.name.sanitizeForUi(unknownTitle)
                            }

                            MediaListItem(
                                title = displayTitle,
                                subtitle = songsCountText,
                                coverArtId = if (safeSongCount > 0) playlist.coverArt else null,
                                placeholderIcon = Icons.AutoMirrored.Filled.PlaylistPlay,
                                onClick = { onPlaylistClick(playlist.id) },
                                onLongClick = { onPlaylistOptionsClick(playlist) },
                                isDownloaded = playlistStatus == DownloadStatus.DOWNLOADED,
                                downloadStatus = playlistStatus,
                                isQueuePaused = uiState.isDownloadQueuePaused,
                                trailingContent = {
                                    IconButton(onClick = { onPlaylistOptionsClick(playlist) }) {
                                        Icon(
                                            imageVector = Icons.Default.MoreVert,
                                            contentDescription = stringResource(R.string.cd_playlist_options),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = Dimens.paddingMedium + rightInset,
                    bottom = Dimens.paddingMedium + bottomInset
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Dimens.paddingMedium)
        ) {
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
                }
            )

            if (!uiState.isOfflineMode && !uiState.isLoading && uiState.error == null) {
                FloatingActionButton(
                    onClick = onCreatePlaylistClick,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.cd_create_playlist)
                    )
                }
            }
        }
    }
}
