package com.vsulimov.resonance.ui.screens.search

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.components.rememberKeyboardDismissLauncher
import com.vsulimov.resonance.ui.theme.Dimens
import kotlinx.coroutines.launch

/** Number of list items scrolled before displaying the scroll-to-top floating action button. */
private const val SCROLL_TO_TOP_THRESHOLD = 3

/** Extra bottom clearance so [ScrollToTopFab] never overlaps the last row's action button. */
private val LIST_BOTTOM_FAB_CLEARANCE = 72.dp

/** LazyColumn sticky header key for the songs section. */
private const val KEY_HEADER_SONGS = "header_songs"

/** LazyColumn sticky header key for the albums section. */
private const val KEY_HEADER_ALBUMS = "header_albums"

/** LazyColumn sticky header key for the artists section. */
private const val KEY_HEADER_ARTISTS = "header_artists"

/** LazyColumn key prefix for song rows. */
private const val KEY_PREFIX_SONG = "song_"

/** LazyColumn key prefix for album rows. */
private const val KEY_PREFIX_ALBUM = "album_"

/** LazyColumn key prefix for artist rows. */
private const val KEY_PREFIX_ARTIST = "artist_"

/** LazyColumn content type for sticky category section headers. */
private const val CONTENT_TYPE_SECTION_HEADER = "search_section_header"

/** LazyColumn content type for song rows. */
private const val CONTENT_TYPE_SONG = "search_song"

/** LazyColumn content type for album rows. */
private const val CONTENT_TYPE_ALBUM = "search_album"

/** LazyColumn content type for artist rows. */
private const val CONTENT_TYPE_ARTIST = "search_artist"

/** LazyRow content type for search filter chips. */
private const val CONTENT_TYPE_FILTER_CHIP = "search_filter_chip"

/**
 * Stateful entry composable for the Search Screen.
 *
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onAlbumClick Callback triggered when an album item is tapped.
 * @param onArtistClick Callback triggered when an artist item is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel holding and managing the screen state.
 */
@Composable
fun SearchScreen(
    innerPadding: PaddingValues,
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = viewModel(factory = SearchViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val songTasksById by viewModel.songTasksById.collectAsStateWithLifecycle()
    val downloadedSongIds by viewModel.downloadedSongIds.collectAsStateWithLifecycle()
    val albumDownloadStates by viewModel.albumDownloadStates.collectAsStateWithLifecycle()
    val starredSongIds by viewModel.starredSongIds.collectAsStateWithLifecycle()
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
    var selectedSongIdForAddToPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistName by rememberSaveable { mutableStateOf("") }
    var pendingRemoveSongIdFromPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveSongTitleFromPlaylist by rememberSaveable { mutableStateOf("") }
    var pendingRemoveDownloadId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveDownloadName by rememberSaveable { mutableStateOf("") }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    val keyboardDismissLauncher = rememberKeyboardDismissLauncher()

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            keyboardDismissLauncher.cancelPending()
            selectedSongIdForOptions = null
            if (uiState.isOfflineMode) {
                selectedSongIdForAddToPlaylist = null
                pendingRemovePlaylistId = null
                pendingRemovePlaylistName = ""
                pendingRemoveSongIdFromPlaylist = null
                pendingRemoveSongTitleFromPlaylist = ""
                viewModel.dismissCreatePlaylistDialog()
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

    SearchContent(
        uiState = uiState,
        songTasksById = songTasksById,
        downloadedSongIds = downloadedSongIds,
        albumDownloadStates = albumDownloadStates,
        innerPadding = innerPadding,
        onSearchQueryChange = viewModel::onSearchQueryChanged,
        onClearQuery = viewModel::clearQuery,
        onFilterSelect = viewModel::selectFilter,
        onRetryClick = viewModel::retry,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        onPlayQueue = viewModel::playQueue,
        onSongOptionsClick = onSongOptionsClick,
        onAlbumClick = onAlbumClick,
        onArtistClick = onArtistClick,
        modifier = modifier
    )

    val selectedSongForOptions = remember(selectedSongIdForOptions, uiState.songs) {
        selectedSongIdForOptions?.let { id -> uiState.songs.find { it.id == id } }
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
            onDownloadClick = if (uiState.isOfflineMode) {
                null
            } else {
                { viewModel.downloadSong(song) }
            },
            onRemoveDownloadClick = {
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
            onGoToArtist = onArtistClick,
            isOfflineMode = uiState.isOfflineMode,
            isFavorite = isSongFavorite,
            downloadStatus = songStatus
        )
    }

    val selectedSongForAddToPlaylist = remember(selectedSongIdForAddToPlaylist, uiState.songs) {
        selectedSongIdForAddToPlaylist?.let { id -> uiState.songs.find { it.id == id } }
    }

    selectedSongForAddToPlaylist?.let { targetSong ->
        val containingPlaylistIds by remember(targetSong.id) {
            viewModel.observePlaylistIdsContainingSong(targetSong.id)
        }.collectAsStateWithLifecycle(initialValue = emptySet())

        AddToPlaylistBottomSheet(
            song = targetSong,
            playlists = playlists,
            onDismiss = { selectedSongIdForAddToPlaylist = null },
            onCreateNewPlaylistClick = { viewModel.openCreatePlaylistDialog(targetSong.id) },
            onPlaylistSelect = { targetPlaylist ->
                if (containingPlaylistIds.contains(targetPlaylist.id)) {
                    pendingRemovePlaylistId = targetPlaylist.id
                    pendingRemovePlaylistName = targetPlaylist.name
                    pendingRemoveSongIdFromPlaylist = targetSong.id
                    pendingRemoveSongTitleFromPlaylist = targetSong.title
                } else {
                    viewModel.addSongToPlaylist(targetPlaylist, targetSong.id)
                }
            },
            containingPlaylistIds = containingPlaylistIds,
            isLoading = uiState.isSyncingPlaylists
        )
    }

    val removePlaylistId = pendingRemovePlaylistId
    val removeSongIdFromPlaylist = pendingRemoveSongIdFromPlaylist
    if (removePlaylistId != null && removeSongIdFromPlaylist != null) {
        RemoveSongFromPlaylistDialog(
            songTitle = pendingRemoveSongTitleFromPlaylist,
            playlistName = pendingRemovePlaylistName,
            onConfirm = {
                viewModel.removeSongFromPlaylist(
                    playlistId = removePlaylistId,
                    playlistName = pendingRemovePlaylistName,
                    songId = removeSongIdFromPlaylist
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
            onConfirm = viewModel::createPlaylist,
            onDismiss = viewModel::dismissCreatePlaylistDialog,
            isLoading = uiState.isCreatingPlaylist
        )
    }

    pendingRemoveDownloadId?.let { songId ->
        RemoveDownloadDialog(
            itemName = pendingRemoveDownloadName,
            onConfirm = {
                viewModel.deleteDownloadedSong(songId)
                pendingRemoveDownloadId = null
                pendingRemoveDownloadName = ""
            },
            onDismiss = {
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
 * Stateless content composable for search input, filter chips, and sectioned search results.
 *
 * @param uiState Current UI state containing query, selected filter, and results.
 * @param songTasksById Screen-level map of song IDs to active/failed [DownloadTaskEntity] records.
 * @param downloadedSongIds Screen-level set of locally downloaded song IDs.
 * @param albumDownloadStates Screen-level map of album IDs to [CollectionDownloadState].
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onSearchQueryChange Callback triggered when user types in search bar.
 * @param onClearQuery Callback triggered when clear query icon button is tapped.
 * @param onFilterSelect Callback triggered when a search filter chip is selected.
 * @param onRetryClick Callback triggered on retrying failed search request.
 * @param onSwitchToOfflineClick Callback triggered to switch to offline mode.
 * @param onOfflineClick Callback triggered when offline mode indicator is tapped.
 * @param onPlayQueue Callback triggered to play songs queue starting at index.
 * @param onSongOptionsClick Callback triggered when the overflow menu button on a song row is tapped.
 * @param onAlbumClick Callback triggered when an album result item is clicked.
 * @param onArtistClick Callback triggered when an artist result item is clicked.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun SearchContent(
    uiState: SearchUiState,
    songTasksById: Map<String, DownloadTaskEntity>,
    downloadedSongIds: Set<String>,
    albumDownloadStates: Map<String, CollectionDownloadState>,
    innerPadding: PaddingValues,
    onSearchQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onFilterSelect: (SearchFilter) -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    onPlayQueue: (List<Child>, Int) -> Unit,
    onSongOptionsClick: (Child) -> Unit,
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val topInset = maxOf(innerPadding.calculateTopPadding(), safeInsets.calculateTopPadding())
    val bottomInset = maxOf(innerPadding.calculateBottomPadding(), safeInsets.calculateBottomPadding())

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    DisposableEffect(keyboardController) {
        onDispose {
            keyboardController?.hide()
        }
    }

    val activeResultsCount = when (uiState.selectedFilter) {
        SearchFilter.ALL -> uiState.songs.size + uiState.albums.size + uiState.artists.size
        SearchFilter.SONGS -> uiState.songs.size
        SearchFilter.ALBUMS -> uiState.albums.size
        SearchFilter.ARTISTS -> uiState.artists.size
    }

    val trimmedSearchQuery = uiState.searchQuery.trim()
    val isListVisible = trimmedSearchQuery.isNotEmpty() &&
        !uiState.isLoading &&
        uiState.error == null &&
        activeResultsCount > 0

    val scrollContextKey = "${uiState.isOfflineMode}_${uiState.selectedFilter}_$trimmedSearchQuery"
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

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        val onSearchAction = remember(focusManager, keyboardController) {
            {
                focusManager.clearFocus()
                keyboardController?.hide()
                Unit
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInset + Dimens.paddingSmall)
        ) {
            SearchBarInput(
                query = uiState.searchQuery,
                onQueryChange = onSearchQueryChange,
                onClearClick = onClearQuery,
                onSearchAction = onSearchAction,
                modifier = Modifier.padding(
                    start = Dimens.paddingMedium + leftInset,
                    end = Dimens.paddingMedium + rightInset
                ),
                isOfflineMode = uiState.isOfflineMode,
                onOfflineClick = onOfflineClick
            )

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            SearchFilterChipsRow(
                selectedFilter = uiState.selectedFilter,
                contentPadding = PaddingValues(
                    start = Dimens.paddingMedium + leftInset,
                    end = Dimens.paddingMedium + rightInset
                ),
                onFilterSelect = onFilterSelect
            )

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            when {
                uiState.searchQuery.isBlank() -> {
                    EmptyState(
                        icon = Icons.Default.Search,
                        title = stringResource(R.string.search_empty_prompt_title),
                        description = stringResource(R.string.search_empty_prompt_desc),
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
                        onSwitchToOfflineClick = if (uiState.isOfflineMode) null else onSwitchToOfflineClick,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                activeResultsCount == 0 -> {
                    EmptyState(
                        icon = Icons.Default.SearchOff,
                        title = stringResource(R.string.search_no_results_title),
                        description = stringResource(R.string.search_no_results_desc, trimmedSearchQuery),
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                else -> {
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
                        val showSongs =
                            (
                                uiState.selectedFilter == SearchFilter.ALL ||
                                    uiState.selectedFilter == SearchFilter.SONGS
                                ) &&
                                uiState.songs.isNotEmpty()
                        val showAlbums =
                            (
                                uiState.selectedFilter == SearchFilter.ALL ||
                                    uiState.selectedFilter == SearchFilter.ALBUMS
                                ) &&
                                uiState.albums.isNotEmpty()
                        val showArtists =
                            (
                                uiState.selectedFilter == SearchFilter.ALL ||
                                    uiState.selectedFilter == SearchFilter.ARTISTS
                                ) &&
                                uiState.artists.isNotEmpty()

                        if (showSongs) {
                            if (uiState.selectedFilter == SearchFilter.ALL) {
                                stickyHeader(
                                    key = KEY_HEADER_SONGS,
                                    contentType = CONTENT_TYPE_SECTION_HEADER
                                ) {
                                    SearchSectionHeader(title = stringResource(R.string.search_section_songs))
                                }
                            }

                            itemsIndexed(
                                items = uiState.songs,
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
                                val onSongClick = remember(uiState.songs, index, onPlayQueue) {
                                    { onPlayQueue(uiState.songs, index) }
                                }
                                val onOptionsClick = remember(song, onSongOptionsClick) {
                                    { onSongOptionsClick(song) }
                                }

                                SongMediaListItem(
                                    song = song,
                                    title = displayTitle,
                                    subtitle = subtitle,
                                    onClick = onSongClick,
                                    tasksBySongId = songTasksById,
                                    downloadedSongIds = downloadedSongIds,
                                    coverArtId = song.coverArt,
                                    placeholderIcon = Icons.Default.MusicNote,
                                    isQueuePaused = uiState.isDownloadQueuePaused,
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
                                            IconButton(onClick = onOptionsClick) {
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
                            if (uiState.selectedFilter == SearchFilter.ALL) {
                                stickyHeader(
                                    key = KEY_HEADER_ALBUMS,
                                    contentType = CONTENT_TYPE_SECTION_HEADER
                                ) {
                                    SearchSectionHeader(title = stringResource(R.string.search_section_albums))
                                }
                            }

                            items(
                                items = uiState.albums,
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
                                val onAlbumClickAction = remember(album.id, onAlbumClick) {
                                    { onAlbumClick(album.id) }
                                }

                                MediaListItem(
                                    title = displayTitle,
                                    subtitle = displayArtist,
                                    coverArtId = album.coverArt,
                                    placeholderIcon = Icons.Default.Album,
                                    onClick = onAlbumClickAction,
                                    isDownloaded = albumStatus == DownloadStatus.DOWNLOADED,
                                    isQueuePaused = uiState.isDownloadQueuePaused,
                                    downloadStatus = albumStatus
                                )
                            }
                        }

                        if (showArtists) {
                            if (uiState.selectedFilter == SearchFilter.ALL) {
                                stickyHeader(
                                    key = KEY_HEADER_ARTISTS,
                                    contentType = CONTENT_TYPE_SECTION_HEADER
                                ) {
                                    SearchSectionHeader(title = stringResource(R.string.search_section_artists))
                                }
                            }

                            items(
                                items = uiState.artists,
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
                                val onArtistClickAction = remember(artist.id, onArtistClick) {
                                    { onArtistClick(artist.id) }
                                }

                                MediaListItem(
                                    title = displayName,
                                    subtitle = subtitle,
                                    coverArtId = artist.coverArt,
                                    placeholderIcon = Icons.Default.Person,
                                    isCircularArtwork = true,
                                    onClick = onArtistClickAction
                                )
                            }
                        }
                    }
                }
            }
        }

        val onScrollToTopClick = remember(coroutineScope, listState) {
            {
                coroutineScope.launch {
                    listState.animateScrollToItem(0)
                }
                Unit
            }
        }

        ScrollToTopFab(
            visible = isScrollToTopVisible,
            onClick = onScrollToTopClick,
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
 * Custom search input bar with leading search icon and optional trailing offline/clear buttons.
 *
 * @param query Current text query in the search bar.
 * @param onQueryChange Callback triggered on user text input.
 * @param onClearClick Callback triggered when clear query button is clicked.
 * @param onSearchAction Callback triggered when search keyboard action is executed.
 * @param modifier The modifier to be applied to the layout.
 * @param isOfflineMode True if strict offline mode is active.
 * @param onOfflineClick Callback triggered when offline mode indicator is tapped.
 */
@Composable
private fun SearchBarInput(
    query: String,
    onQueryChange: (String) -> Unit,
    onClearClick: () -> Unit,
    onSearchAction: () -> Unit,
    modifier: Modifier = Modifier,
    isOfflineMode: Boolean = false,
    onOfflineClick: (() -> Unit)? = null
) {
    val hasTrailingIcons = (isOfflineMode && onOfflineClick != null) || query.isNotEmpty()

    OutlinedTextField(
        value = query,
        onValueChange = { input ->
            onQueryChange(input.replace('\n', ' ').replace('\r', ' '))
        },
        placeholder = {
            Text(
                text = stringResource(R.string.search_input_placeholder),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingIcon = if (hasTrailingIcons) {
            {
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
                    if (query.isNotEmpty()) {
                        IconButton(onClick = onClearClick) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = stringResource(R.string.cd_clear_search),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(Dimens.iconSmall)
                            )
                        }
                    }
                }
            }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            imeAction = ImeAction.Search
        ),
        keyboardActions = KeyboardActions(
            onSearch = { onSearchAction() }
        ),
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge
    )
}

/**
 * Maps each [SearchFilter] tab to its localized label string resource ID.
 */
@StringRes
private fun SearchFilter.labelResId(): Int = when (this) {
    SearchFilter.ALL -> R.string.search_filter_all
    SearchFilter.SONGS -> R.string.search_filter_songs
    SearchFilter.ALBUMS -> R.string.search_filter_albums
    SearchFilter.ARTISTS -> R.string.search_filter_artists
}

/**
 * Horizontal row of filter chips for restricting search results by category.
 *
 * @param selectedFilter Currently active [SearchFilter].
 * @param contentPadding Horizontal padding values for row bounds.
 * @param onFilterSelect Callback triggered when a filter chip is tapped.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun SearchFilterChipsRow(
    selectedFilter: SearchFilter,
    contentPadding: PaddingValues,
    onFilterSelect: (SearchFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall)
    ) {
        items(
            items = SearchFilter.entries,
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
 * Sticky section header label for categorized search result groups.
 *
 * @param title Section header title text.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun SearchSectionHeader(title: String, modifier: Modifier = Modifier) {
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
            overflow = TextOverflow.Ellipsis
        )
    }
}
