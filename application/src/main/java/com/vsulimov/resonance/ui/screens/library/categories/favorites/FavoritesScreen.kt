package com.vsulimov.resonance.ui.screens.library.categories.favorites

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.DurationFormatter
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.ui.components.ActionLoadingDialog
import com.vsulimov.resonance.ui.components.AddToPlaylistBottomSheet
import com.vsulimov.resonance.ui.components.AlbumOptionsBottomSheet
import com.vsulimov.resonance.ui.components.ArtistOptionsBottomSheet
import com.vsulimov.resonance.ui.components.CategoryHeaderActions
import com.vsulimov.resonance.ui.components.CategoryTopBar
import com.vsulimov.resonance.ui.components.CreatePlaylistDialog
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.MediaListItem
import com.vsulimov.resonance.ui.components.RemoveDownloadDialog
import com.vsulimov.resonance.ui.components.RemoveSongFromPlaylistDialog
import com.vsulimov.resonance.ui.components.ScrollToTopFab
import com.vsulimov.resonance.ui.components.SongMediaListItem
import com.vsulimov.resonance.ui.components.SongOptionsBottomSheet
import com.vsulimov.resonance.ui.components.SortBottomSheet
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.components.rememberKeyboardDismissLauncher
import com.vsulimov.resonance.ui.theme.Dimens
import kotlinx.coroutines.launch

/** Number of scrolled items required before revealing the scroll-to-top FAB. */
private const val SCROLL_TO_TOP_THRESHOLD = 3

/** Extra bottom clearance so [ScrollToTopFab] never overlaps the last row's action button. */
private val LIST_BOTTOM_FAB_CLEARANCE = 72.dp

/** LazyColumn item key for the top item count header. */
private const val KEY_HEADER_ACTIONS = "header_actions"

/** LazyColumn sticky header key for the starred songs section. */
private const val KEY_HEADER_SONGS = "header_songs"

/** LazyColumn sticky header key for the starred albums section. */
private const val KEY_HEADER_ALBUMS = "header_albums"

/** LazyColumn sticky header key for the starred artists section. */
private const val KEY_HEADER_ARTISTS = "header_artists"

/** LazyColumn key prefix for song rows. */
private const val KEY_PREFIX_SONG = "song_"

/** LazyColumn key prefix for album rows. */
private const val KEY_PREFIX_ALBUM = "album_"

/** LazyColumn key prefix for artist rows. */
private const val KEY_PREFIX_ARTIST = "artist_"

/** LazyColumn content type for the top count header. */
private const val CONTENT_TYPE_HEADER = "favorites_header"

/** LazyColumn content type for sticky category section headers. */
private const val CONTENT_TYPE_SECTION_HEADER = "favorites_section_header"

/** LazyColumn content type for song items. */
private const val CONTENT_TYPE_SONG = "favorites_song"

/** LazyColumn content type for album items. */
private const val CONTENT_TYPE_ALBUM = "favorites_album"

/** LazyColumn content type for artist items. */
private const val CONTENT_TYPE_ARTIST = "favorites_artist"

/** LazyRow content type for filter chips. */
private const val CONTENT_TYPE_FILTER_CHIP = "favorites_filter_chip"

/** Target category used when confirming deletion of offline downloaded content. */
private enum class RemoveDownloadTargetType {
    SONG,
    ALBUM,
    ARTIST
}

/**
 * Stateful screen composable for the Favorites Category view.
 *
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when navigating back.
 * @param modifier The modifier to be applied to the layout.
 * @param onAlbumClick Callback triggered when an album item is clicked.
 * @param onArtistClick Callback triggered when an artist item is clicked.
 * @param viewModel ViewModel holding and managing the screen state.
 */
@Composable
fun FavoritesScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    onAlbumClick: (String) -> Unit = {},
    onArtistClick: (String) -> Unit = {},
    viewModel: FavoritesViewModel = viewModel(factory = FavoritesViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val songTasksById by viewModel.songTasksById.collectAsStateWithLifecycle()
    val downloadedSongIds by viewModel.downloadedSongIds.collectAsStateWithLifecycle()
    val albumDownloadStates by viewModel.albumDownloadStates.collectAsStateWithLifecycle()
    val artistDownloadStates by viewModel.artistDownloadStates.collectAsStateWithLifecycle()
    val starredSongIds by viewModel.starredSongIds.collectAsStateWithLifecycle()
    val starredAlbumIds by viewModel.starredAlbumIds.collectAsStateWithLifecycle()
    val starredArtistIds by viewModel.starredArtistIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()

    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.uiEvents.collect { message ->
            snackbarHostState.showSnackbar(message.asString(context))
        }
    }

    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }
    var selectedSongIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedAlbumIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedArtistIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSongIdForAddToPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistName by rememberSaveable { mutableStateOf("") }
    var pendingRemoveSongIdFromPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveSongTitleFromPlaylist by rememberSaveable { mutableStateOf("") }
    var pendingRemoveDownloadType by rememberSaveable { mutableStateOf<RemoveDownloadTargetType?>(null) }
    var pendingRemoveDownloadId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveDownloadName by rememberSaveable { mutableStateOf("") }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    val keyboardDismissLauncher = rememberKeyboardDismissLauncher()

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            keyboardDismissLauncher.cancelPending()
            selectedSongIdForOptions = null
            selectedAlbumIdForOptions = null
            selectedArtistIdForOptions = null
            if (uiState.isOfflineMode) {
                selectedSongIdForAddToPlaylist = null
                pendingRemovePlaylistId = null
                pendingRemovePlaylistName = ""
                pendingRemoveSongIdFromPlaylist = null
                pendingRemoveSongTitleFromPlaylist = ""
            } else {
                showTurnOffOfflineDialog = false
            }
        }
    }

    LaunchedEffect(selectedSongIdForAddToPlaylist, uiState.isOfflineMode) {
        if (selectedSongIdForAddToPlaylist != null && !uiState.isOfflineMode) {
            viewModel.syncPlaylistsForAddSheet()
        }
    }

    val onOfflineClick = remember { { showTurnOffOfflineDialog = true } }
    val onSongOptionsClick: (Child) -> Unit = remember(keyboardDismissLauncher) {
        { song ->
            keyboardDismissLauncher.runAfterKeyboardHidden {
                selectedSongIdForOptions = song.id
            }
        }
    }
    val onAlbumOptionsClick: (Album) -> Unit = remember(keyboardDismissLauncher) {
        { album ->
            keyboardDismissLauncher.runAfterKeyboardHidden {
                selectedAlbumIdForOptions = album.id
            }
        }
    }
    val onArtistOptionsClick: (Artist) -> Unit = remember(keyboardDismissLauncher) {
        { artist ->
            keyboardDismissLauncher.runAfterKeyboardHidden {
                selectedArtistIdForOptions = artist.id
            }
        }
    }

    FavoritesContent(
        uiState = uiState,
        songTasksById = songTasksById,
        downloadedSongIds = downloadedSongIds,
        albumDownloadStates = albumDownloadStates,
        artistDownloadStates = artistDownloadStates,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onRetryClick = viewModel::loadFavorites,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        onSearchQueryChange = viewModel::setSearchQuery,
        onSearchToggle = viewModel::toggleSearch,
        onSortClick = viewModel::openSortSheet,
        onFilterSelect = viewModel::selectFilter,
        onPlayQueue = viewModel::playQueue,
        onSongOptionsClick = onSongOptionsClick,
        onAlbumClick = onAlbumClick,
        onAlbumOptionsClick = onAlbumOptionsClick,
        onArtistClick = onArtistClick,
        onArtistOptionsClick = onArtistOptionsClick,
        modifier = modifier
    )

    if (uiState.isSortSheetOpen) {
        SortBottomSheet(
            options = FAVORITES_SORT_OPTIONS,
            selectedOption = uiState.selectedSort,
            isAscending = uiState.isSortAscending,
            onOptionSelect = viewModel::setSortOption,
            onAscendingToggle = viewModel::toggleSortDirection,
            onDismissRequest = viewModel::dismissSortSheet
        )
    }

    val selectedSongForOptions = remember(selectedSongIdForOptions, uiState.starredSongs) {
        selectedSongIdForOptions?.let { targetId ->
            uiState.starredSongs.firstOrNull { it.id == targetId }
        }
    }

    selectedSongForOptions?.let { song ->
        val isSongFavorite = starredSongIds.contains(song.id)
        val (songStatus, _) = DownloadUtils.resolveSongDownloadState(
            songId = song.id,
            tasksBySongId = songTasksById,
            downloadedSongIds = downloadedSongIds
        )

        SongOptionsBottomSheet(
            song = song,
            onDismiss = { selectedSongIdForOptions = null },
            onPlayNext = { viewModel.playNext(song) },
            onAddToQueue = { viewModel.addToQueue(song) },
            onInstantMix = if (uiState.isOfflineMode) {
                null
            } else {
                { viewModel.startInstantMix(song) }
            },
            isOfflineMode = uiState.isOfflineMode,
            isFavorite = isSongFavorite,
            downloadStatus = songStatus,
            onDownloadClick = { viewModel.downloadSong(song) },
            onRemoveDownloadClick = {
                pendingRemoveDownloadType = RemoveDownloadTargetType.SONG
                pendingRemoveDownloadId = song.id
                pendingRemoveDownloadName = song.title
            },
            onToggleFavorite = if (uiState.isOfflineMode) {
                null
            } else {
                { viewModel.toggleSongFavorite(song.id) }
            },
            onAddToPlaylist = if (uiState.isOfflineMode) {
                null
            } else {
                { selectedSongIdForAddToPlaylist = song.id }
            },
            onGoToAlbum = onAlbumClick,
            onGoToArtist = onArtistClick
        )
    }

    val selectedAlbumForOptions = remember(selectedAlbumIdForOptions, uiState.starredAlbums) {
        selectedAlbumIdForOptions?.let { targetId ->
            uiState.starredAlbums.firstOrNull { it.id == targetId }
        }
    }

    selectedAlbumForOptions?.let { album ->
        val isFavorite = starredAlbumIds.contains(album.id)
        val albumDownloadState = albumDownloadStates[album.id] ?: CollectionDownloadState()

        AlbumOptionsBottomSheet(
            album = album,
            isOfflineMode = uiState.isOfflineMode,
            isFavorite = isFavorite,
            hasDownloadedSongs = albumDownloadState.hasDownloadedOrActiveSongs,
            downloadStatus = albumDownloadState.status,
            onDismiss = { selectedAlbumIdForOptions = null },
            onDownloadClick = { viewModel.downloadAlbum(album.id) },
            onRemoveDownloadClick = {
                pendingRemoveDownloadType = RemoveDownloadTargetType.ALBUM
                pendingRemoveDownloadId = album.id
                pendingRemoveDownloadName = album.name
            },
            onToggleFavorite = { viewModel.toggleAlbumFavorite(album.id) },
            onGoToArtist = onArtistClick
        )
    }

    val selectedArtistForOptions = remember(selectedArtistIdForOptions, uiState.starredArtists) {
        selectedArtistIdForOptions?.let { targetId ->
            uiState.starredArtists.firstOrNull { it.id == targetId }
        }
    }

    selectedArtistForOptions?.let { artist ->
        val isFavorite = starredArtistIds.contains(artist.id)
        val artistDownloadState = artistDownloadStates[artist.id] ?: CollectionDownloadState()

        ArtistOptionsBottomSheet(
            artist = artist,
            isOfflineMode = uiState.isOfflineMode,
            isFavorite = isFavorite,
            hasDownloadedSongs = artistDownloadState.hasDownloadedOrActiveSongs,
            downloadStatus = artistDownloadState.status,
            onDismiss = { selectedArtistIdForOptions = null },
            onDownloadClick = { viewModel.downloadArtist(artist.id) },
            onRemoveDownloadClick = {
                pendingRemoveDownloadType = RemoveDownloadTargetType.ARTIST
                pendingRemoveDownloadId = artist.id
                pendingRemoveDownloadName = artist.name
            },
            onToggleFavorite = { viewModel.toggleArtistFavorite(artist.id) }
        )
    }

    val selectedSongForAddToPlaylist = remember(selectedSongIdForAddToPlaylist, uiState.starredSongs) {
        selectedSongIdForAddToPlaylist?.let { targetId ->
            uiState.starredSongs.firstOrNull { it.id == targetId }
        }
    }

    selectedSongForAddToPlaylist?.let { targetSong ->
        val containingPlaylistIds by remember(targetSong.id) {
            viewModel.observePlaylistIdsContainingSong(targetSong.id)
        }.collectAsStateWithLifecycle(initialValue = emptySet())

        AddToPlaylistBottomSheet(
            song = targetSong,
            playlists = playlists,
            containingPlaylistIds = containingPlaylistIds,
            isLoading = uiState.isSyncingPlaylists && playlists.isEmpty(),
            onDismiss = { selectedSongIdForAddToPlaylist = null },
            onCreateNewPlaylistClick = {
                viewModel.openCreatePlaylistDialog(targetSong.id)
            },
            onPlaylistSelect = { targetPlaylist ->
                if (containingPlaylistIds.contains(targetPlaylist.id)) {
                    pendingRemovePlaylistId = targetPlaylist.id
                    pendingRemovePlaylistName = targetPlaylist.name
                    pendingRemoveSongIdFromPlaylist = targetSong.id
                    pendingRemoveSongTitleFromPlaylist = targetSong.title
                } else {
                    viewModel.addSongToPlaylist(targetPlaylist, targetSong.id)
                }
            }
        )
    }

    val targetRemovePlaylistId = pendingRemovePlaylistId
    val targetRemoveSongId = pendingRemoveSongIdFromPlaylist
    if (targetRemovePlaylistId != null && targetRemoveSongId != null) {
        RemoveSongFromPlaylistDialog(
            songTitle = pendingRemoveSongTitleFromPlaylist,
            playlistName = pendingRemovePlaylistName,
            onConfirm = {
                viewModel.removeSongFromPlaylist(
                    playlistId = targetRemovePlaylistId,
                    playlistName = pendingRemovePlaylistName,
                    songId = targetRemoveSongId
                )
                pendingRemovePlaylistId = null
                pendingRemovePlaylistName = ""
                pendingRemoveSongIdFromPlaylist = null
                pendingRemoveSongTitleFromPlaylist = ""
            },
            onDismiss = {
                pendingRemovePlaylistId = null
                pendingRemovePlaylistName = ""
                pendingRemoveSongIdFromPlaylist = null
                pendingRemoveSongTitleFromPlaylist = ""
            }
        )
    }

    if (uiState.isCreatePlaylistDialogOpen) {
        CreatePlaylistDialog(
            isLoading = uiState.isCreatingPlaylist,
            onConfirm = viewModel::createPlaylist,
            onDismiss = viewModel::dismissCreatePlaylistDialog
        )
    }

    val targetRemoveType = pendingRemoveDownloadType
    val targetRemoveId = pendingRemoveDownloadId
    if (targetRemoveType != null && targetRemoveId != null) {
        RemoveDownloadDialog(
            itemName = pendingRemoveDownloadName,
            onConfirm = {
                when (targetRemoveType) {
                    RemoveDownloadTargetType.SONG -> viewModel.deleteDownloadedSong(targetRemoveId)
                    RemoveDownloadTargetType.ALBUM -> viewModel.deleteDownloadedAlbum(targetRemoveId)
                    RemoveDownloadTargetType.ARTIST -> viewModel.deleteDownloadedArtist(targetRemoveId)
                }
                pendingRemoveDownloadType = null
                pendingRemoveDownloadId = null
                pendingRemoveDownloadName = ""
            },
            onDismiss = {
                pendingRemoveDownloadType = null
                pendingRemoveDownloadId = null
                pendingRemoveDownloadName = ""
            }
        )
    }

    if (showTurnOffOfflineDialog) {
        TurnOffOfflineDialog(
            onConfirm = viewModel::switchToOnlineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }

    if (uiState.isGeneratingInstantMix) {
        ActionLoadingDialog(message = stringResource(R.string.loading_instant_mix))
    }
}

/**
 * Stateless content composable displaying starred items categorized with Material 3 Filter Chips.
 *
 * @param uiState Current UI state containing starred lists, selected filter, and status flags.
 * @param songTasksById Map of song ID to simplified [DownloadTaskEntity].
 * @param downloadedSongIds Set of locally downloaded song IDs.
 * @param albumDownloadStates Map of album ID to its [CollectionDownloadState].
 * @param artistDownloadStates Map of artist ID to its [CollectionDownloadState].
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when back navigation is requested.
 * @param onRetryClick Callback triggered when retrying data load after error.
 * @param onSwitchToOfflineClick Callback triggered to switch to offline mode.
 * @param onOfflineClick Callback triggered when the offline indicator icon is tapped.
 * @param onSearchQueryChange Callback triggered on search text input.
 * @param onSearchToggle Callback triggered to toggle search mode.
 * @param onSortClick Callback triggered to open sort sheet.
 * @param onFilterSelect Callback triggered when a filter chip is selected.
 * @param onPlayQueue Callback triggered to play songs queue starting at index.
 * @param onSongOptionsClick Callback triggered to open the options sheet for a song.
 * @param onAlbumClick Callback triggered when a starred album is clicked.
 * @param onAlbumOptionsClick Callback triggered to open the options sheet for an album.
 * @param onArtistClick Callback triggered when a starred artist is clicked.
 * @param onArtistOptionsClick Callback triggered to open the options sheet for an artist.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun FavoritesContent(
    uiState: FavoritesUiState,
    songTasksById: Map<String, DownloadTaskEntity>,
    downloadedSongIds: Set<String>,
    albumDownloadStates: Map<String, CollectionDownloadState>,
    artistDownloadStates: Map<String, CollectionDownloadState>,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchToggle: () -> Unit,
    onSortClick: () -> Unit,
    onFilterSelect: (FavoritesFilter) -> Unit,
    onPlayQueue: (List<Child>, Int) -> Unit,
    onSongOptionsClick: (Child) -> Unit,
    onAlbumClick: (String) -> Unit,
    onAlbumOptionsClick: (Album) -> Unit,
    onArtistClick: (String) -> Unit,
    onArtistOptionsClick: (Artist) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val bottomInset = maxOf(innerPadding.calculateBottomPadding(), safeInsets.calculateBottomPadding())

    val activeItemCount = when (uiState.selectedFilter) {
        FavoritesFilter.ALL -> uiState.filteredSongs.size + uiState.filteredAlbums.size + uiState.filteredArtists.size
        FavoritesFilter.SONGS -> uiState.filteredSongs.size
        FavoritesFilter.ALBUMS -> uiState.filteredAlbums.size
        FavoritesFilter.ARTISTS -> uiState.filteredArtists.size
    }

    val hasAnyStarredItems = uiState.starredSongs.isNotEmpty() ||
        uiState.starredAlbums.isNotEmpty() ||
        uiState.starredArtists.isNotEmpty()
    val isSearchPromptVisible = uiState.isSearchActive && uiState.searchQuery.isBlank()
    val isListVisible = !uiState.isLoading &&
        uiState.error == null &&
        !isSearchPromptVisible &&
        hasAnyStarredItems &&
        activeItemCount > 0

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    val trimmedSearchQuery = uiState.searchQuery.trim()
    val scrollContextKey = "${uiState.isOfflineMode}_${uiState.selectedFilter}_${uiState.isSearchActive}_" +
        "${trimmedSearchQuery}_${uiState.selectedSort.id}_${uiState.isSortAscending}"
    var previousScrollContextKey by rememberSaveable { mutableStateOf(scrollContextKey) }

    LaunchedEffect(scrollContextKey) {
        if (scrollContextKey != previousScrollContextKey) {
            previousScrollContextKey = scrollContextKey
            listState.scrollToItem(0)
        }
    }

    val isScrollToTopVisible by remember(isListVisible) {
        derivedStateOf { isListVisible && listState.firstVisibleItemIndex > SCROLL_TO_TOP_THRESHOLD }
    }

    val isScrolled by remember(isListVisible) {
        derivedStateOf {
            isListVisible && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
        }
    }

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            CategoryTopBar(
                title = stringResource(R.string.library_category_favorites_title),
                onBackClick = onBackClick,
                searchQuery = uiState.searchQuery,
                isSearchActive = uiState.isSearchActive,
                onSearchQueryChange = onSearchQueryChange,
                onSearchToggle = onSearchToggle,
                onSortClick = onSortClick,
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
                        onSwitchToOfflineClick = if (uiState.isOfflineMode) null else onSwitchToOfflineClick,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                isSearchPromptVisible -> {
                    EmptyState(
                        icon = Icons.Default.Search,
                        title = stringResource(R.string.search_prompt_favorites_title),
                        description = stringResource(R.string.search_prompt_favorites_desc),
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                !hasAnyStarredItems -> {
                    val emptyDescription = if (uiState.isOfflineMode) {
                        stringResource(R.string.empty_favorites_offline_desc)
                    } else {
                        stringResource(R.string.empty_favorites_desc)
                    }
                    EmptyState(
                        icon = Icons.Default.Favorite,
                        title = stringResource(R.string.empty_favorites_title),
                        description = emptyDescription,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                else -> {
                    FilterChipsRow(
                        selectedFilter = uiState.selectedFilter,
                        contentPadding = PaddingValues(
                            start = Dimens.paddingMedium + leftInset,
                            end = Dimens.paddingMedium + rightInset
                        ),
                        onFilterSelect = onFilterSelect
                    )

                    if (activeItemCount == 0) {
                        val isSearchNoResults = uiState.isSearchActive && uiState.searchQuery.isNotBlank()
                        val emptyIcon = if (isSearchNoResults) Icons.Default.Search else Icons.Default.Favorite
                        val emptyTitleRes = resolveEmptyTitleRes(
                            isSearchNoResults = isSearchNoResults,
                            selectedFilter = uiState.selectedFilter
                        )
                        val emptyDescRes = resolveEmptyDescriptionRes(
                            isSearchNoResults = isSearchNoResults,
                            isOfflineMode = uiState.isOfflineMode,
                            selectedFilter = uiState.selectedFilter
                        )

                        EmptyState(
                            icon = emptyIcon,
                            title = stringResource(emptyTitleRes),
                            description = stringResource(emptyDescRes),
                            contentPadding = PaddingValues(bottom = bottomInset),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    } else {
                        val unknownTitle = stringResource(R.string.unknown_title)
                        val unknownArtist = stringResource(R.string.unknown_artist)
                        val unknownAlbum = stringResource(R.string.unknown_album)
                        val cdSongOptions = stringResource(R.string.cd_song_options)

                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(
                                bottom = LIST_BOTTOM_FAB_CLEARANCE + bottomInset,
                                start = leftInset,
                                end = rightInset
                            )
                        ) {
                            item(
                                key = KEY_HEADER_ACTIONS,
                                contentType = CONTENT_TYPE_HEADER
                            ) {
                                CategoryHeaderActions(
                                    itemCount = activeItemCount
                                )
                            }

                            val showSongs =
                                (
                                    uiState.selectedFilter == FavoritesFilter.ALL ||
                                        uiState.selectedFilter == FavoritesFilter.SONGS
                                    ) &&
                                    uiState.filteredSongs.isNotEmpty()
                            val showAlbums =
                                (
                                    uiState.selectedFilter == FavoritesFilter.ALL ||
                                        uiState.selectedFilter == FavoritesFilter.ALBUMS
                                    ) &&
                                    uiState.filteredAlbums.isNotEmpty()
                            val showArtists =
                                (
                                    uiState.selectedFilter == FavoritesFilter.ALL ||
                                        uiState.selectedFilter == FavoritesFilter.ARTISTS
                                    ) &&
                                    uiState.filteredArtists.isNotEmpty()

                            if (showSongs) {
                                if (uiState.selectedFilter == FavoritesFilter.ALL) {
                                    stickyHeader(
                                        key = KEY_HEADER_SONGS,
                                        contentType = CONTENT_TYPE_SECTION_HEADER
                                    ) {
                                        SectionHeader(title = stringResource(R.string.favorites_filter_songs))
                                    }
                                }

                                itemsIndexed(
                                    items = uiState.filteredSongs,
                                    key = { index, song -> "$KEY_PREFIX_SONG${index}_${song.id}" },
                                    contentType = { _, _ -> CONTENT_TYPE_SONG }
                                ) { index, song ->
                                    val displayTitle = remember(song.title, unknownTitle) {
                                        song.title.sanitizeForUi(unknownTitle)
                                    }
                                    val displayArtist = remember(song.artist, unknownArtist) {
                                        song.artist.sanitizeForUi(unknownArtist)
                                    }
                                    val displayAlbum = remember(song.album, unknownAlbum) {
                                        song.album.sanitizeForUi(unknownAlbum)
                                    }
                                    val subtitle = stringResource(
                                        R.string.bullet_separated_format,
                                        displayArtist,
                                        displayAlbum
                                    )
                                    val formattedDuration = remember(song.duration) {
                                        DurationFormatter.formatSeconds(song.duration)
                                    }

                                    SongMediaListItem(
                                        song = song,
                                        title = displayTitle,
                                        subtitle = subtitle,
                                        coverArtId = song.coverArt,
                                        placeholderIcon = Icons.Default.MusicNote,
                                        tasksBySongId = songTasksById,
                                        downloadedSongIds = downloadedSongIds,
                                        isQueuePaused = uiState.isDownloadQueuePaused,
                                        onClick = { onPlayQueue(uiState.filteredSongs, index) },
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
                                                IconButton(onClick = { onSongOptionsClick(song) }) {
                                                    Icon(
                                                        imageVector = Icons.Default.MoreVert,
                                                        contentDescription = cdSongOptions,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    )
                                }
                            }

                            if (showAlbums) {
                                if (uiState.selectedFilter == FavoritesFilter.ALL) {
                                    stickyHeader(
                                        key = KEY_HEADER_ALBUMS,
                                        contentType = CONTENT_TYPE_SECTION_HEADER
                                    ) {
                                        SectionHeader(title = stringResource(R.string.favorites_filter_albums))
                                    }
                                }

                                items(
                                    items = uiState.filteredAlbums,
                                    key = { album -> "$KEY_PREFIX_ALBUM${album.id}" },
                                    contentType = { CONTENT_TYPE_ALBUM }
                                ) { album ->
                                    val albumStatus = albumDownloadStates[album.id]?.status
                                        ?: DownloadStatus.NOT_DOWNLOADED
                                    val displayTitle = remember(album.name, unknownAlbum) {
                                        album.name.sanitizeForUi(unknownAlbum)
                                    }
                                    val displayArtist = remember(album.artist, unknownArtist) {
                                        album.artist.sanitizeForUi(unknownArtist)
                                    }

                                    MediaListItem(
                                        title = displayTitle,
                                        subtitle = displayArtist,
                                        coverArtId = album.coverArt,
                                        placeholderIcon = Icons.Default.Album,
                                        onClick = { onAlbumClick(album.id) },
                                        onLongClick = { onAlbumOptionsClick(album) },
                                        isDownloaded = albumStatus == DownloadStatus.DOWNLOADED,
                                        isQueuePaused = uiState.isDownloadQueuePaused,
                                        downloadStatus = albumStatus
                                    )
                                }
                            }

                            if (showArtists) {
                                if (uiState.selectedFilter == FavoritesFilter.ALL) {
                                    stickyHeader(
                                        key = KEY_HEADER_ARTISTS,
                                        contentType = CONTENT_TYPE_SECTION_HEADER
                                    ) {
                                        SectionHeader(title = stringResource(R.string.favorites_filter_artists))
                                    }
                                }

                                items(
                                    items = uiState.filteredArtists,
                                    key = { artist -> "$KEY_PREFIX_ARTIST${artist.id}" },
                                    contentType = { CONTENT_TYPE_ARTIST }
                                ) { artist ->
                                    val safeAlbumCount = artist.albumCount.coerceAtLeast(0)
                                    val subtitle = if (safeAlbumCount > 0) {
                                        pluralStringResource(
                                            R.plurals.album_count_format,
                                            safeAlbumCount,
                                            safeAlbumCount
                                        )
                                    } else {
                                        null
                                    }
                                    val displayName = remember(artist.name, unknownArtist) {
                                        artist.name.sanitizeForUi(unknownArtist)
                                    }
                                    val artistStatus = artistDownloadStates[artist.id]?.status
                                        ?: DownloadStatus.NOT_DOWNLOADED

                                    MediaListItem(
                                        title = displayName,
                                        subtitle = subtitle,
                                        coverArtId = artist.coverArt,
                                        placeholderIcon = Icons.Default.Person,
                                        isCircularArtwork = true,
                                        onClick = { onArtistClick(artist.id) },
                                        onLongClick = { onArtistOptionsClick(artist) },
                                        isDownloaded = artistStatus == DownloadStatus.DOWNLOADED,
                                        isQueuePaused = uiState.isDownloadQueuePaused,
                                        downloadStatus = artistStatus
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        ScrollToTopFab(
            visible = isScrollToTopVisible,
            onClick = {
                coroutineScope.launch {
                    listState.animateScrollToItem(0)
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
 * Resolves the localized empty state title resource ID for the active filter and search mode.
 */
@StringRes
private fun resolveEmptyTitleRes(isSearchNoResults: Boolean, selectedFilter: FavoritesFilter): Int = when {
    isSearchNoResults -> R.string.downloads_empty_search_title
    selectedFilter == FavoritesFilter.SONGS -> R.string.empty_songs_title
    selectedFilter == FavoritesFilter.ALBUMS -> R.string.empty_albums_title
    selectedFilter == FavoritesFilter.ARTISTS -> R.string.empty_artists_title
    else -> R.string.empty_favorites_title
}

/**
 * Resolves the localized empty state description resource ID for the active filter, search mode,
 * and offline state.
 */
@StringRes
private fun resolveEmptyDescriptionRes(
    isSearchNoResults: Boolean,
    isOfflineMode: Boolean,
    selectedFilter: FavoritesFilter
): Int = when {
    isSearchNoResults -> when (selectedFilter) {
        FavoritesFilter.ALL -> R.string.empty_favorites_search_desc
        FavoritesFilter.SONGS -> R.string.empty_songs_search_desc
        FavoritesFilter.ALBUMS -> R.string.empty_albums_search_desc
        FavoritesFilter.ARTISTS -> R.string.empty_artists_search_desc
    }

    isOfflineMode -> when (selectedFilter) {
        FavoritesFilter.ALL -> R.string.empty_favorites_offline_desc
        FavoritesFilter.SONGS -> R.string.empty_songs_offline_desc
        FavoritesFilter.ALBUMS -> R.string.empty_albums_offline_desc
        FavoritesFilter.ARTISTS -> R.string.empty_artists_offline_desc
    }

    else -> when (selectedFilter) {
        FavoritesFilter.ALL -> R.string.empty_favorites_desc
        FavoritesFilter.SONGS -> R.string.empty_songs_desc
        FavoritesFilter.ALBUMS -> R.string.empty_albums_desc
        FavoritesFilter.ARTISTS -> R.string.empty_artists_desc
    }
}

/**
 * Maps each [FavoritesFilter] tab to its localized label resource ID.
 */
@StringRes
private fun FavoritesFilter.labelResId(): Int = when (this) {
    FavoritesFilter.ALL -> R.string.favorites_filter_all
    FavoritesFilter.SONGS -> R.string.favorites_filter_songs
    FavoritesFilter.ALBUMS -> R.string.favorites_filter_albums
    FavoritesFilter.ARTISTS -> R.string.favorites_filter_artists
}

/**
 * Horizontal row of Material 3 filter chips for switching between starred content types.
 *
 * @param selectedFilter Currently active [FavoritesFilter].
 * @param contentPadding Padding values for horizontal scroll bounds.
 * @param onFilterSelect Callback triggered when a filter chip is tapped.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun FilterChipsRow(
    selectedFilter: FavoritesFilter,
    contentPadding: PaddingValues,
    onFilterSelect: (FavoritesFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall)
    ) {
        items(
            items = FavoritesFilter.entries,
            key = { filter -> filter.name },
            contentType = { CONTENT_TYPE_FILTER_CHIP }
        ) { filter ->
            FilterChip(
                selected = selectedFilter == filter,
                onClick = { onFilterSelect(filter) },
                label = {
                    Text(
                        text = stringResource(filter.labelResId()),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

/**
 * Sticky section header label for categorized favorite item groups.
 *
 * @param title Section header title text.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(
                horizontal = Dimens.paddingMedium,
                vertical = Dimens.paddingSmall
            )
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false
        )
    }
}
