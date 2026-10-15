package com.vsulimov.resonance.ui.screens.details.playlist

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.DurationFormatter
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.ui.components.ActionLoadingDialog
import com.vsulimov.resonance.ui.components.AddToPlaylistBottomSheet
import com.vsulimov.resonance.ui.components.CreatePlaylistDialog
import com.vsulimov.resonance.ui.components.DeletePlaylistDialog
import com.vsulimov.resonance.ui.components.DetailsActionButtons
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.PlaylistOptionsBottomSheet
import com.vsulimov.resonance.ui.components.RemoveDownloadDialog
import com.vsulimov.resonance.ui.components.RemoveSongFromPlaylistDialog
import com.vsulimov.resonance.ui.components.SongMediaListItem
import com.vsulimov.resonance.ui.components.SongOptionsBottomSheet
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens

/** Fractional width allocated to the playlist artwork card in portrait header layout. */
private const val PORTRAIT_ARTWORK_WIDTH_FRACTION = 0.5f

/** Maximum number of lines for the playlist title in landscape header layout. */
private const val PLAYLIST_TITLE_LANDSCAPE_MAX_LINES = 2

/** Maximum number of lines for the playlist title in portrait header layout. */
private const val PLAYLIST_TITLE_PORTRAIT_MAX_LINES = 2

/** Maximum number of lines for the playlist comment description. */
private const val PLAYLIST_COMMENT_MAX_LINES = 2

/** Maximum number of lines for the playlist track count and duration summary line. */
private const val PLAYLIST_SUBTITLE_MAX_LINES = 2

/** LazyColumn item key for the playlist header section. */
private const val KEY_PLAYLIST_HEADER = "playlist_header"

/** LazyColumn item key for the tracks section header. */
private const val KEY_TRACKS_HEADER = "tracks_header"

/** LazyColumn item key prefix for playlist entry rows. */
private const val KEY_PREFIX_ENTRY = "entry_"

/** LazyColumn content type for the playlist header section. */
private const val CONTENT_TYPE_HEADER = "playlist_header"

/** LazyColumn content type for section title rows. */
private const val CONTENT_TYPE_SECTION_HEADER = "playlist_section_header"

/** LazyColumn content type for individual song rows. */
private const val CONTENT_TYPE_SONG = "playlist_song"

/** Target entity type used when confirming deletion of offline downloaded content. */
private enum class RemoveDownloadTargetType {
    PLAYLIST,
    SONG
}

/**
 * Stateful entry screen displaying detailed information about a playlist and its track entries.
 *
 * @param playlistId Unique identifier for the target playlist.
 * @param innerPadding Outer scaffold content padding.
 * @param onBackClick Callback triggered when user taps back navigation button.
 * @param modifier The modifier to be applied to the layout.
 * @param onAlbumClick Callback triggered when album link is clicked.
 * @param onArtistClick Callback triggered when artist link is clicked.
 * @param viewModel ViewModel holding and managing state for this playlist.
 */
@Composable
fun PlaylistDetailsScreen(
    playlistId: String,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    onAlbumClick: (String) -> Unit = {},
    onArtistClick: (String) -> Unit = {},
    viewModel: PlaylistDetailsViewModel = viewModel(
        key = playlistId,
        factory = PlaylistDetailsViewModel.provideFactory(playlistId)
    )
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val songTasksById by viewModel.songTasksById.collectAsStateWithLifecycle()
    val downloadedSongIds by viewModel.downloadedSongIds.collectAsStateWithLifecycle()
    val playlistDownloadState by viewModel.playlistDownloadState.collectAsStateWithLifecycle()
    val starredSongIds by viewModel.starredSongIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()

    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current
    val currentOnBackClick by rememberUpdatedState(onBackClick)

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.uiEvents.collect { event ->
            when (event) {
                is PlaylistDetailsEvent.ShowSnackbar -> {
                    snackbarHostState.showSnackbar(event.message.asString(context))
                }

                PlaylistDetailsEvent.NavigateBack -> {
                    currentOnBackClick()
                }
            }
        }
    }

    var selectedSongIndexForOptions by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedSongIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSongIdForAddToPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistName by rememberSaveable { mutableStateOf("") }
    var pendingRemoveSongIdFromPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveSongTitleFromPlaylist by rememberSaveable { mutableStateOf("") }
    var showPlaylistOptions by rememberSaveable { mutableStateOf(false) }
    var showDeletePlaylistDialog by rememberSaveable { mutableStateOf(false) }
    var pendingRemoveDownloadType by rememberSaveable { mutableStateOf<RemoveDownloadTargetType?>(null) }
    var pendingRemoveDownloadId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveDownloadName by rememberSaveable { mutableStateOf("") }
    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            selectedSongIndexForOptions = null
            selectedSongIdForOptions = null
            showPlaylistOptions = false
            if (uiState.isOfflineMode) {
                selectedSongIdForAddToPlaylist = null
                pendingRemovePlaylistId = null
                pendingRemovePlaylistName = ""
                pendingRemoveSongIdFromPlaylist = null
                pendingRemoveSongTitleFromPlaylist = ""
                showDeletePlaylistDialog = false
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

    val onSongOptionsClick = remember<(Int, Child) -> Unit> {
        { index, song ->
            selectedSongIndexForOptions = index
            selectedSongIdForOptions = song.id
        }
    }
    val onPlaylistOptionsClick = remember { { showPlaylistOptions = true } }
    val onOfflineClick = remember { { showTurnOffOfflineDialog = true } }

    PlaylistDetailsContent(
        uiState = uiState,
        songTasksById = songTasksById,
        downloadedSongIds = downloadedSongIds,
        playlistDownloadState = playlistDownloadState,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onPlayQueue = viewModel::playQueue,
        onSongOptionsClick = onSongOptionsClick,
        onPlaylistOptionsClick = onPlaylistOptionsClick,
        onRetryClick = viewModel::loadPlaylistDetails,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        modifier = modifier
    )

    val loadedPlaylist = uiState.playlist
    if (showPlaylistOptions && loadedPlaylist != null) {
        PlaylistOptionsBottomSheet(
            playlist = loadedPlaylist,
            onDismiss = { showPlaylistOptions = false },
            isOfflineMode = uiState.isOfflineMode,
            hasDownloadedSongs = playlistDownloadState.hasDownloadedOrActiveSongs,
            downloadStatus = playlistDownloadState.status,
            onDownloadClick = if (uiState.isOfflineMode) {
                null
            } else {
                viewModel::downloadPlaylist
            },
            onRemoveDownloadClick = {
                pendingRemoveDownloadType = RemoveDownloadTargetType.PLAYLIST
                pendingRemoveDownloadId = loadedPlaylist.id
                pendingRemoveDownloadName = loadedPlaylist.name
            },
            onDeletePlaylistClick = if (uiState.isOfflineMode) {
                null
            } else {
                { showDeletePlaylistDialog = true }
            }
        )
    }

    if (showDeletePlaylistDialog && !uiState.isOfflineMode && loadedPlaylist != null) {
        DeletePlaylistDialog(
            playlistName = loadedPlaylist.name,
            onConfirm = {
                showDeletePlaylistDialog = false
                viewModel.deletePlaylist()
            },
            onDismiss = { showDeletePlaylistDialog = false }
        )
    }

    val selectedEntryForOptions = remember(selectedSongIndexForOptions, selectedSongIdForOptions, loadedPlaylist) {
        val targetIndex = selectedSongIndexForOptions
        val targetId = selectedSongIdForOptions
        if (targetIndex != null && targetId != null) {
            loadedPlaylist?.entries
                ?.getOrNull(targetIndex)
                ?.takeIf { it.id == targetId }
                ?.let { targetIndex to it }
        } else {
            null
        }
    }

    selectedEntryForOptions?.let { (songIndex, song) ->
        val isSongFavorite = starredSongIds.contains(song.id)
        val (songStatus, _) = DownloadUtils.resolveSongDownloadState(
            songId = song.id,
            tasksBySongId = songTasksById,
            downloadedSongIds = downloadedSongIds
        )

        SongOptionsBottomSheet(
            song = song,
            onDismiss = {
                selectedSongIndexForOptions = null
                selectedSongIdForOptions = null
            },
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
            onDownloadClick = if (uiState.isOfflineMode) {
                null
            } else {
                { viewModel.downloadSong(song) }
            },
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
            onRemoveFromPlaylist = if (uiState.isOfflineMode) {
                null
            } else {
                {
                    viewModel.removeSongFromPlaylist(
                        songId = song.id,
                        songIndex = songIndex
                    )
                }
            },
            onGoToAlbum = onAlbumClick,
            onGoToArtist = onArtistClick
        )
    }

    val selectedSongForAddToPlaylist = remember(selectedSongIdForAddToPlaylist, loadedPlaylist) {
        selectedSongIdForAddToPlaylist?.let { targetId ->
            loadedPlaylist?.entries?.firstOrNull { it.id == targetId }
        }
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
            isLoading = uiState.isSyncingPlaylists && playlists.isEmpty()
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
                    songId = targetRemoveSongId,
                    songIndex = null,
                    targetPlaylistId = targetRemovePlaylistId,
                    targetPlaylistName = pendingRemovePlaylistName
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

    val targetRemoveType = pendingRemoveDownloadType
    val targetRemoveId = pendingRemoveDownloadId
    if (targetRemoveType != null && targetRemoveId != null) {
        RemoveDownloadDialog(
            itemName = pendingRemoveDownloadName,
            onConfirm = {
                when (targetRemoveType) {
                    RemoveDownloadTargetType.PLAYLIST -> viewModel.deleteDownloadedPlaylist(targetRemoveId)
                    RemoveDownloadTargetType.SONG -> viewModel.deleteDownloadedSong(targetRemoveId)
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
 * Stateless content layout for displaying playlist header artwork, track entries, and play actions.
 *
 * @param uiState Current UI state containing playlist metadata and track entries.
 * @param songTasksById Map of song IDs to simplified [DownloadTaskEntity] records.
 * @param downloadedSongIds Set of locally downloaded song IDs.
 * @param playlistDownloadState Composite download state of the playlist collection.
 * @param innerPadding Outer scaffold content padding.
 * @param onBackClick Callback triggered when user taps back navigation button.
 * @param onPlayQueue Callback triggered to play songs queue starting at index.
 * @param onSongOptionsClick Callback triggered when the overflow menu button on a track is tapped.
 * @param onPlaylistOptionsClick Callback triggered when the playlist overflow menu button is tapped.
 * @param onRetryClick Callback triggered on error retry button tap.
 * @param onSwitchToOfflineClick Callback triggered to switch to strict offline mode.
 * @param onOfflineClick Callback triggered when offline mode cloud icon is tapped.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun PlaylistDetailsContent(
    uiState: PlaylistDetailsUiState,
    songTasksById: Map<String, DownloadTaskEntity>,
    downloadedSongIds: Set<String>,
    playlistDownloadState: CollectionDownloadState,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onPlayQueue: (List<Child>, Int) -> Unit,
    onSongOptionsClick: (Int, Child) -> Unit,
    onPlaylistOptionsClick: () -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val defaultPlaylistTitle = stringResource(R.string.playlist_details_title)
    val title = remember(uiState.playlist?.name, defaultPlaylistTitle) {
        uiState.playlist?.name?.sanitizeForUi(defaultPlaylistTitle) ?: defaultPlaylistTitle
    }
    val hasLoadedPlaylist = uiState.playlist != null && !uiState.isLoading && uiState.error == null

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            PlaylistDetailsTopBar(
                title = title,
                onBackClick = onBackClick,
                isOfflineMode = uiState.isOfflineMode,
                onOfflineClick = onOfflineClick,
                onMoreClick = if (hasLoadedPlaylist && !uiState.isDeletingPlaylist) {
                    onPlaylistOptionsClick
                } else {
                    null
                }
            )
        }
    ) { scaffoldPadding ->
        when {
            uiState.isLoading -> {
                LoadingState(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            top = scaffoldPadding.calculateTopPadding(),
                            bottom = innerPadding.calculateBottomPadding()
                        )
                )
            }

            uiState.error != null -> {
                ErrorState(
                    message = uiState.error.asString(),
                    onRetryClick = onRetryClick,
                    onSwitchToOfflineClick = onSwitchToOfflineClick,
                    contentPadding = PaddingValues(
                        top = scaffoldPadding.calculateTopPadding(),
                        bottom = innerPadding.calculateBottomPadding()
                    ),
                    modifier = Modifier.fillMaxSize()
                )
            }

            uiState.playlist != null -> {
                val playlist = uiState.playlist
                val safeDrawingInsets = WindowInsets.safeDrawing.asPaddingValues()
                val unknownTitle = stringResource(R.string.unknown_title)
                val unknownArtist = stringResource(R.string.unknown_artist)
                val unknownAlbum = stringResource(R.string.unknown_album)
                val cdSongOptions = stringResource(R.string.cd_song_options)
                val playlistCoverFallback = remember(playlist.coverArt) {
                    playlist.coverArt?.takeIf { it.isNotBlank() }
                }
                val onPlayAllClick = remember(playlist.entries, onPlayQueue) {
                    { onPlayQueue(playlist.entries, 0) }
                }
                val onShuffleClick = remember(playlist.entries, onPlayQueue) {
                    { onPlayQueue(playlist.entries.shuffled(), 0) }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = safeDrawingInsets.calculateLeftPadding(LayoutDirection.Ltr),
                        top = scaffoldPadding.calculateTopPadding() + Dimens.paddingMedium,
                        end = safeDrawingInsets.calculateRightPadding(LayoutDirection.Ltr),
                        bottom = innerPadding.calculateBottomPadding() + Dimens.paddingLarge
                    ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.paddingSmall)
                ) {
                    item(
                        key = KEY_PLAYLIST_HEADER,
                        contentType = CONTENT_TYPE_HEADER
                    ) {
                        PlaylistHeader(
                            playlist = playlist,
                            downloadStatus = playlistDownloadState.status,
                            onPlayAllClick = onPlayAllClick,
                            onShuffleClick = onShuffleClick,
                            modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                        )
                    }

                    if (playlist.entries.isNotEmpty()) {
                        item(
                            key = KEY_TRACKS_HEADER,
                            contentType = CONTENT_TYPE_SECTION_HEADER
                        ) {
                            Spacer(modifier = Modifier.height(Dimens.paddingMedium))
                            Text(
                                text = stringResource(R.string.section_tracks),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    horizontal = Dimens.paddingMedium,
                                    vertical = Dimens.paddingSmall
                                )
                            )
                        }

                        itemsIndexed(
                            items = playlist.entries,
                            key = { index, song -> "$KEY_PREFIX_ENTRY${index}_${song.id}" },
                            contentType = { _, _ -> CONTENT_TYPE_SONG }
                        ) { index, song ->
                            val displayTitle = remember(song.title, unknownTitle) {
                                song.title.sanitizeForUi(unknownTitle)
                            }
                            val artistName = remember(song.artist, unknownArtist) {
                                song.artist.sanitizeForUi(unknownArtist)
                            }
                            val albumName = remember(song.album, unknownAlbum) {
                                song.album.sanitizeForUi(unknownAlbum)
                            }
                            val subtitleText = stringResource(
                                R.string.bullet_separated_format,
                                artistName,
                                albumName
                            )
                            val coverArtId = remember(song.coverArt, playlistCoverFallback) {
                                song.coverArt?.takeIf { it.isNotBlank() } ?: playlistCoverFallback
                            }
                            val formattedDuration = remember(song.duration) {
                                DurationFormatter.formatSeconds(song.duration)
                            }
                            val onSongClick = remember(playlist.entries, index, onPlayQueue) {
                                { onPlayQueue(playlist.entries, index) }
                            }
                            val onOptionsClick = remember(index, song, onSongOptionsClick) {
                                { onSongOptionsClick(index, song) }
                            }

                            SongMediaListItem(
                                song = song,
                                title = displayTitle,
                                subtitle = subtitleText,
                                coverArtId = coverArtId,
                                placeholderIcon = Icons.Default.MusicNote,
                                tasksBySongId = songTasksById,
                                downloadedSongIds = downloadedSongIds,
                                isQueuePaused = uiState.isDownloadQueuePaused,
                                onClick = onSongClick,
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
                }
            }

            else -> {
                EmptyState(
                    icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                    title = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.playlist_empty_offline_title
                        } else {
                            R.string.playlist_empty_not_found_title
                        }
                    ),
                    description = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.playlist_empty_offline_desc
                        } else {
                            R.string.playlist_empty_not_found_desc
                        }
                    ),
                    contentPadding = PaddingValues(
                        top = scaffoldPadding.calculateTopPadding(),
                        bottom = innerPadding.calculateBottomPadding()
                    ),
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/**
 * Top app bar component for Playlist Details screen with title, back navigation, and options menu.
 *
 * @param title Resolved screen or playlist title string.
 * @param onBackClick Callback triggered when user taps back button.
 * @param modifier The modifier to be applied to the layout.
 * @param isOfflineMode True if app is in strict Offline Mode.
 * @param onOfflineClick Callback triggered when offline mode cloud icon is tapped.
 * @param onMoreClick Optional callback triggered when user taps overflow menu icon, or null to hide.
 */
@Composable
private fun PlaylistDetailsTopBar(
    title: String,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    isOfflineMode: Boolean = false,
    onOfflineClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null
) {
    TopAppBar(
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
        },
        navigationIcon = {
            IconButton(onClick = onBackClick) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back)
                )
            }
        },
        actions = {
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
            if (onMoreClick != null) {
                IconButton(onClick = onMoreClick) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        modifier = modifier
    )
}

/**
 * Header section component displaying playlist cover art, title, comment, track count, duration, and play/shuffle actions.
 *
 * @param playlist Target playlist data object.
 * @param downloadStatus Current download status of playlist collection.
 * @param onPlayAllClick Callback triggered on Play button tap.
 * @param onShuffleClick Callback triggered on Shuffle button tap.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun PlaylistHeader(
    playlist: Playlist,
    downloadStatus: DownloadStatus,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val unknownTitle = stringResource(R.string.unknown_title)
    val displayTitle = remember(playlist.name, unknownTitle) {
        playlist.name.sanitizeForUi(unknownTitle)
    }
    val sanitizedComment = remember(playlist.comment) {
        playlist.comment?.sanitizeForUi("")?.takeIf { it.isNotEmpty() }
    }
    val coverArtId = remember(playlist.coverArt, playlist.entries.size) {
        playlist.coverArt?.takeIf { playlist.entries.isNotEmpty() && it.isNotBlank() }.orEmpty()
    }
    val displaySongCount = remember(playlist.entries.size, playlist.songCount) {
        (if (playlist.entries.isNotEmpty()) playlist.entries.size else playlist.songCount).coerceAtLeast(0)
    }
    val formattedDuration = remember(playlist.duration) {
        DurationFormatter.formatSeconds(playlist.duration)
    }
    val subtitle = stringResource(
        R.string.bullet_separated_format,
        pluralStringResource(R.plurals.song_count_format, displaySongCount, displaySongCount),
        formattedDuration
    )
    val hasPlayableEntries = playlist.entries.isNotEmpty()

    if (isLandscape) {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.paddingLarge)
        ) {
            PlaylistArtworkCard(
                coverArtId = coverArtId,
                modifier = Modifier.size(Dimens.artworkSizeDetailsHeaderLandscape)
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = PLAYLIST_TITLE_LANDSCAPE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (downloadStatus == DownloadStatus.DOWNLOADED) {
                        Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = stringResource(R.string.cd_downloaded),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(Dimens.iconSmall)
                        )
                    }
                }

                if (sanitizedComment != null) {
                    Text(
                        text = sanitizedComment,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = PLAYLIST_COMMENT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = Dimens.paddingExtraSmall)
                    )
                }

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = PLAYLIST_SUBTITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Dimens.paddingSmall)
                )

                DetailsActionButtons(
                    onPlayAllClick = onPlayAllClick,
                    onShuffleClick = onShuffleClick,
                    enabled = hasPlayableEntries,
                    modifier = Modifier.padding(top = Dimens.paddingMedium)
                )
            }
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PlaylistArtworkCard(
                coverArtId = coverArtId,
                modifier = Modifier
                    .sizeIn(
                        maxWidth = Dimens.artworkSizeDetailsHeaderPortraitMax,
                        maxHeight = Dimens.artworkSizeDetailsHeaderPortraitMax
                    )
                    .fillMaxWidth(PORTRAIT_ARTWORK_WIDTH_FRACTION)
                    .aspectRatio(1f)
            )

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            val isDownloaded = downloadStatus == DownloadStatus.DOWNLOADED
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isDownloaded) {
                    Spacer(modifier = Modifier.width(Dimens.iconSmall + Dimens.paddingSmall))
                }

                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = PLAYLIST_TITLE_PORTRAIT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                if (isDownloaded) {
                    Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = stringResource(R.string.cd_downloaded),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(Dimens.iconSmall)
                    )
                }
            }

            if (sanitizedComment != null) {
                Text(
                    text = sanitizedComment,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = PLAYLIST_COMMENT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Dimens.paddingExtraSmall)
                )
            }

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = PLAYLIST_SUBTITLE_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Dimens.paddingSmall)
            )

            DetailsActionButtons(
                onPlayAllClick = onPlayAllClick,
                onShuffleClick = onShuffleClick,
                enabled = hasPlayableEntries,
                modifier = Modifier.padding(top = Dimens.paddingMedium)
            )
        }
    }
}

/**
 * Artwork card rendering the playlist cover image or unified playlist placeholder icon.
 *
 * @param coverArtId Subsonic cover art identifier or empty string when unavailable.
 * @param modifier The modifier controlling card dimensions.
 */
@Composable
private fun PlaylistArtworkCard(coverArtId: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium
    ) {
        CoverImage(
            coverArtId = coverArtId,
            size = Constants.COVER_ART_THUMBNAIL_SIZE,
            contentDescription = stringResource(R.string.cd_playlist_cover),
            placeholderIcon = Icons.AutoMirrored.Filled.PlaylistPlay,
            modifier = Modifier.fillMaxSize()
        )
    }
}
