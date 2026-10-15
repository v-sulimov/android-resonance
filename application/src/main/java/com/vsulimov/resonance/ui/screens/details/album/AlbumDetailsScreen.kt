package com.vsulimov.resonance.ui.screens.details.album

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Child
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
import com.vsulimov.resonance.ui.components.AlbumOptionsBottomSheet
import com.vsulimov.resonance.ui.components.CreatePlaylistDialog
import com.vsulimov.resonance.ui.components.DetailsActionButtons
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.RemoveDownloadDialog
import com.vsulimov.resonance.ui.components.RemoveSongFromPlaylistDialog
import com.vsulimov.resonance.ui.components.SongMediaListItem
import com.vsulimov.resonance.ui.components.SongOptionsBottomSheet
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens

/** Minimum interactive touch target height enforcing Material 3 accessibility (48.dp). */
private val MIN_TOUCH_TARGET_SIZE = 48.dp

/** Opacity applied to the leading music note icon container in album track rows. */
private const val TRACK_ICON_CONTAINER_ALPHA = 0.4f

/** Opacity applied to horizontal dividers separating album track rows. */
private const val TRACK_DIVIDER_ALPHA = 0.4f

/** Maximum number of lines for the album title in landscape header layout. */
private const val ALBUM_TITLE_LANDSCAPE_MAX_LINES = 2

/** Maximum number of lines for the album title in portrait header layout. */
private const val ALBUM_TITLE_PORTRAIT_MAX_LINES = 3

/** Maximum number of lines for the artist name in portrait header layout. */
private const val ARTIST_PORTRAIT_MAX_LINES = 2

/** Maximum number of lines for the album metadata summary line. */
private const val ALBUM_INFO_MAX_LINES = 2

/** LazyColumn item key for the album header section. */
private const val KEY_ALBUM_HEADER = "album_header"

/** LazyColumn item key for the tracks section header. */
private const val KEY_TRACKS_HEADER = "tracks_header"

/** LazyColumn item key prefix for album track rows. */
private const val KEY_PREFIX_SONG = "album_song_"

/** LazyColumn content type for the album header section. */
private const val CONTENT_TYPE_HEADER = "album_header"

/** LazyColumn content type for section title rows. */
private const val CONTENT_TYPE_SECTION_HEADER = "album_section_header"

/** LazyColumn content type for individual track rows. */
private const val CONTENT_TYPE_SONG = "album_song"

/** Rounded corner shape applied to a single-track album card. */
private val TRACK_SHAPE_SINGLE = RoundedCornerShape(Dimens.cornerRadiusMedium)

/** Rounded corner shape applied to the first track in a multi-track album card. */
private val TRACK_SHAPE_FIRST = RoundedCornerShape(
    topStart = Dimens.cornerRadiusMedium,
    topEnd = Dimens.cornerRadiusMedium
)

/** Rounded corner shape applied to the last track in a multi-track album card. */
private val TRACK_SHAPE_LAST = RoundedCornerShape(
    bottomStart = Dimens.cornerRadiusMedium,
    bottomEnd = Dimens.cornerRadiusMedium
)

/** Target entity type used when confirming deletion of offline downloaded content. */
private enum class RemoveDownloadTargetType {
    ALBUM,
    SONG
}

/**
 * Stateful entry screen displaying detailed information about an album.
 *
 * @param albumId Unique identifier for the target album.
 * @param innerPadding Outer scaffold content padding.
 * @param onBackClick Callback triggered when user taps back navigation button.
 * @param modifier The modifier to be applied to the layout.
 * @param onArtistClick Callback triggered when artist name is clicked to view artist details.
 * @param viewModel ViewModel holding and managing state for this album.
 */
@Composable
fun AlbumDetailsScreen(
    albumId: String,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    onArtistClick: (String) -> Unit = {},
    viewModel: AlbumDetailsViewModel = viewModel(
        key = albumId,
        factory = AlbumDetailsViewModel.provideFactory(albumId)
    )
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val songTasksById by viewModel.songTasksById.collectAsStateWithLifecycle()
    val downloadedSongIds by viewModel.downloadedSongIds.collectAsStateWithLifecycle()
    val albumDownloadState by viewModel.albumDownloadState.collectAsStateWithLifecycle()
    val starredSongIds by viewModel.starredSongIds.collectAsStateWithLifecycle()
    val starredAlbumIds by viewModel.starredAlbumIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()

    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.uiEvents.collect { message ->
            snackbarHostState.showSnackbar(message.asString(context))
        }
    }

    var selectedSongIdForOptions by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSongIdForAddToPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemovePlaylistName by rememberSaveable { mutableStateOf("") }
    var pendingRemoveSongIdFromPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveSongTitleFromPlaylist by rememberSaveable { mutableStateOf("") }
    var showAlbumOptions by rememberSaveable { mutableStateOf(false) }
    var pendingRemoveDownloadType by rememberSaveable { mutableStateOf<RemoveDownloadTargetType?>(null) }
    var pendingRemoveDownloadId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveDownloadName by rememberSaveable { mutableStateOf("") }
    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            selectedSongIdForOptions = null
            showAlbumOptions = false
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

    val isAlbumFavorite = remember(uiState.album?.id, starredAlbumIds) {
        val loadedAlbumId = uiState.album?.id
        loadedAlbumId != null && starredAlbumIds.contains(loadedAlbumId)
    }

    val onSongOptionsClick = remember<(Child) -> Unit> {
        { song -> selectedSongIdForOptions = song.id }
    }
    val onAlbumOptionsClick = remember { { showAlbumOptions = true } }
    val onOfflineClick = remember { { showTurnOffOfflineDialog = true } }

    AlbumDetailsContent(
        uiState = uiState,
        songTasksById = songTasksById,
        downloadedSongIds = downloadedSongIds,
        albumDownloadState = albumDownloadState,
        isAlbumFavorite = isAlbumFavorite,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onArtistClick = onArtistClick,
        onPlayQueue = viewModel::playQueue,
        onSongOptionsClick = onSongOptionsClick,
        onAlbumOptionsClick = onAlbumOptionsClick,
        onToggleAlbumFavorite = viewModel::toggleAlbumFavorite,
        onRetryClick = viewModel::loadAlbumDetails,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        modifier = modifier
    )

    val loadedAlbum = uiState.album
    if (showAlbumOptions && loadedAlbum != null) {
        AlbumOptionsBottomSheet(
            album = loadedAlbum,
            onDismiss = { showAlbumOptions = false },
            isOfflineMode = uiState.isOfflineMode,
            isFavorite = isAlbumFavorite,
            hasDownloadedSongs = albumDownloadState.hasDownloadedOrActiveSongs,
            downloadStatus = albumDownloadState.status,
            onDownloadClick = if (uiState.isOfflineMode) {
                null
            } else {
                viewModel::downloadAlbum
            },
            onRemoveDownloadClick = {
                pendingRemoveDownloadType = RemoveDownloadTargetType.ALBUM
                pendingRemoveDownloadId = loadedAlbum.id
                pendingRemoveDownloadName = loadedAlbum.name
            },
            onToggleFavorite = if (uiState.isOfflineMode) {
                null
            } else {
                viewModel::toggleAlbumFavorite
            },
            onGoToArtist = onArtistClick
        )
    }

    val selectedSongForOptions = remember(selectedSongIdForOptions, loadedAlbum) {
        selectedSongIdForOptions?.let { targetId ->
            loadedAlbum?.songs?.firstOrNull { it.id == targetId }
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
            onGoToArtist = onArtistClick
        )
    }

    val selectedSongForAddToPlaylist = remember(selectedSongIdForAddToPlaylist, loadedAlbum) {
        selectedSongIdForAddToPlaylist?.let { targetId ->
            loadedAlbum?.songs?.firstOrNull { it.id == targetId }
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
                    RemoveDownloadTargetType.ALBUM -> viewModel.deleteDownloadedAlbum(targetRemoveId)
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
 * Stateless content layout for displaying album header artwork, tracklist, and play controls.
 *
 * @param uiState Current UI state containing album metadata and loading status.
 * @param songTasksById Map of song IDs to simplified [DownloadTaskEntity] records.
 * @param downloadedSongIds Set of locally downloaded song IDs.
 * @param albumDownloadState Composite download state of the album collection.
 * @param isAlbumFavorite True if the displayed album is currently starred.
 * @param innerPadding Outer scaffold content padding.
 * @param onBackClick Callback triggered when user taps back navigation button.
 * @param onArtistClick Callback triggered when artist name is clicked.
 * @param onPlayQueue Callback triggered to play songs queue starting at index.
 * @param onSongOptionsClick Callback triggered when the overflow menu button on a track is tapped.
 * @param onAlbumOptionsClick Callback triggered when the album overflow menu button is tapped.
 * @param onToggleAlbumFavorite Callback triggered when user toggles album favorite status.
 * @param onRetryClick Callback triggered on error retry button tap.
 * @param onSwitchToOfflineClick Callback triggered to switch app into offline mode.
 * @param onOfflineClick Callback triggered when the offline indicator icon is tapped.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun AlbumDetailsContent(
    uiState: AlbumDetailsUiState,
    songTasksById: Map<String, DownloadTaskEntity>,
    downloadedSongIds: Set<String>,
    albumDownloadState: CollectionDownloadState,
    isAlbumFavorite: Boolean,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onArtistClick: (String) -> Unit,
    onPlayQueue: (List<Child>, Int) -> Unit,
    onSongOptionsClick: (Child) -> Unit,
    onAlbumOptionsClick: () -> Unit,
    onToggleAlbumFavorite: () -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val defaultAlbumTitle = stringResource(R.string.album_details_title)
    val title = remember(uiState.album?.name, defaultAlbumTitle) {
        uiState.album?.name?.sanitizeForUi(defaultAlbumTitle) ?: defaultAlbumTitle
    }
    val hasLoadedAlbum = uiState.album != null && !uiState.isLoading && uiState.error == null

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            AlbumDetailsTopBar(
                title = title,
                onBackClick = onBackClick,
                isFavorite = isAlbumFavorite,
                onToggleFavorite = if (hasLoadedAlbum && !uiState.isOfflineMode) {
                    onToggleAlbumFavorite
                } else {
                    null
                },
                isOfflineMode = uiState.isOfflineMode,
                onOfflineClick = onOfflineClick,
                onMoreClick = if (hasLoadedAlbum) {
                    onAlbumOptionsClick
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

            uiState.album != null -> {
                val album = uiState.album
                val safeDrawingInsets = WindowInsets.safeDrawing.asPaddingValues()
                val unknownTitle = stringResource(R.string.unknown_title)
                val unknownArtist = stringResource(R.string.unknown_artist)
                val cdSongOptions = stringResource(R.string.cd_song_options)
                val albumArtistSanitized = remember(album.artist) {
                    album.artist.sanitizeForUi("")
                }
                val onPlayAllClick = remember(album.songs, onPlayQueue) {
                    { onPlayQueue(album.songs, 0) }
                }
                val onShuffleClick = remember(album.songs, onPlayQueue) {
                    { onPlayQueue(album.songs.shuffled(), 0) }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = safeDrawingInsets.calculateLeftPadding(LayoutDirection.Ltr),
                        top = scaffoldPadding.calculateTopPadding() + Dimens.paddingMedium,
                        end = safeDrawingInsets.calculateRightPadding(LayoutDirection.Ltr),
                        bottom = innerPadding.calculateBottomPadding() + Dimens.paddingLarge
                    )
                ) {
                    item(
                        key = KEY_ALBUM_HEADER,
                        contentType = CONTENT_TYPE_HEADER
                    ) {
                        AlbumHeader(
                            album = album,
                            onArtistClick = onArtistClick,
                            onPlayAllClick = onPlayAllClick,
                            onShuffleClick = onShuffleClick,
                            modifier = Modifier.padding(horizontal = Dimens.paddingMedium),
                            downloadStatus = albumDownloadState.status
                        )
                    }

                    if (album.songs.isNotEmpty()) {
                        item(
                            key = KEY_TRACKS_HEADER,
                            contentType = CONTENT_TYPE_SECTION_HEADER
                        ) {
                            Text(
                                text = stringResource(R.string.section_tracks),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    start = Dimens.paddingMedium,
                                    end = Dimens.paddingMedium,
                                    top = Dimens.paddingLarge,
                                    bottom = Dimens.paddingSmall
                                )
                            )
                        }

                        itemsIndexed(
                            items = album.songs,
                            key = { index, song -> "$KEY_PREFIX_SONG${index}_${song.id}" },
                            contentType = { _, _ -> CONTENT_TYPE_SONG }
                        ) { index, song ->
                            val itemShape = when {
                                album.songs.size == 1 -> TRACK_SHAPE_SINGLE
                                index == 0 -> TRACK_SHAPE_FIRST
                                index == album.songs.lastIndex -> TRACK_SHAPE_LAST
                                else -> RectangleShape
                            }
                            val displayTitle = remember(song.title, unknownTitle) {
                                song.title.sanitizeForUi(unknownTitle)
                            }
                            val songSubtitle = remember(song.artist, albumArtistSanitized, unknownArtist) {
                                val sanitizedSongArtist = song.artist.sanitizeForUi("")
                                when {
                                    sanitizedSongArtist.isEmpty() -> null
                                    sanitizedSongArtist.equals(albumArtistSanitized, ignoreCase = true) -> null
                                    else -> sanitizedSongArtist.ifEmpty { unknownArtist }
                                }
                            }
                            val formattedDuration = remember(song.duration) {
                                DurationFormatter.formatSeconds(song.duration)
                            }
                            val onSongClick = remember(album.songs, index, onPlayQueue) {
                                { onPlayQueue(album.songs, index) }
                            }
                            val onOptionsClick = remember(song, onSongOptionsClick) {
                                { onSongOptionsClick(song) }
                            }

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Dimens.paddingMedium),
                                shape = itemShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    SongMediaListItem(
                                        song = song,
                                        title = displayTitle,
                                        subtitle = songSubtitle,
                                        onClick = onSongClick,
                                        tasksBySongId = songTasksById,
                                        downloadedSongIds = downloadedSongIds,
                                        coverArtId = null,
                                        placeholderIcon = null,
                                        showArtwork = false,
                                        isQueuePaused = uiState.isDownloadQueuePaused,
                                        leadingContent = {
                                            Box(
                                                modifier = Modifier
                                                    .size(Dimens.trackNumberBoxSize)
                                                    .background(
                                                        color = MaterialTheme.colorScheme.primaryContainer.copy(
                                                            alpha = TRACK_ICON_CONTAINER_ALPHA
                                                        ),
                                                        shape = MaterialTheme.shapes.small
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.MusicNote,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(Dimens.iconMedium)
                                                )
                                            }
                                        },
                                        trailingContent = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = formattedDuration,
                                                    style = MaterialTheme.typography.bodyMedium,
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

                                    if (index < album.songs.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = Dimens.paddingMedium),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(
                                                alpha = TRACK_DIVIDER_ALPHA
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                EmptyState(
                    icon = Icons.Default.Album,
                    title = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.album_empty_offline_title
                        } else {
                            R.string.album_empty_not_found_title
                        }
                    ),
                    description = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.album_empty_offline_desc
                        } else {
                            R.string.album_empty_not_found_desc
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
 * Top app bar component for Album Details screen with title, back navigation, favorite action, and options menu.
 *
 * @param title Resolved screen or album title string.
 * @param onBackClick Callback triggered when user taps back button.
 * @param modifier The modifier to be applied to the layout.
 * @param isFavorite True if the album is marked as favorite.
 * @param onToggleFavorite Optional callback triggered when user taps favorite icon, or null to hide.
 * @param isOfflineMode True if the app is currently in offline mode.
 * @param onOfflineClick Optional callback triggered when user taps offline indicator icon.
 * @param onMoreClick Optional callback triggered when user taps overflow menu icon, or null to hide.
 */
@Composable
private fun AlbumDetailsTopBar(
    title: String,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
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
            if (onToggleFavorite != null) {
                IconButton(onClick = onToggleFavorite) {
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
 * Header section component displaying album artwork, title, artist link, year/tracks metadata, and play buttons.
 *
 * @param album Target album data object.
 * @param onArtistClick Callback triggered on artist name tap.
 * @param onPlayAllClick Callback triggered on Play button tap.
 * @param onShuffleClick Callback triggered on Shuffle button tap.
 * @param modifier The modifier to be applied to the layout.
 * @param downloadStatus Current download status of the album collection.
 */
@Composable
private fun AlbumHeader(
    album: Album,
    onArtistClick: (String) -> Unit,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    modifier: Modifier = Modifier,
    downloadStatus: DownloadStatus = DownloadStatus.NOT_DOWNLOADED
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val unknownAlbum = stringResource(R.string.unknown_album)
    val unknownArtist = stringResource(R.string.unknown_artist)
    val albumTitle = remember(album.name, unknownAlbum) {
        album.name.sanitizeForUi(unknownAlbum)
    }
    val artistName = remember(album.artist, unknownArtist) {
        album.artist.sanitizeForUi(unknownArtist)
    }
    val artistId = album.artistId
    val isArtistClickable = !artistId.isNullOrBlank()

    val yearText = remember(album.year) {
        album.year?.takeIf { it > 0 }?.toString()
    }
    val displaySongCount = remember(album.songs.size, album.songCount) {
        (if (album.songs.isNotEmpty()) album.songs.size else (album.songCount ?: 0)).coerceAtLeast(0)
    }
    val songCountText = pluralStringResource(R.plurals.song_count_format, displaySongCount, displaySongCount)
    val infoText = if (yearText != null) {
        stringResource(R.string.bullet_separated_format, yearText, songCountText)
    } else {
        songCountText
    }
    val coverContentDescription = stringResource(R.string.cd_album_cover)

    if (isLandscape) {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Card(
                modifier = Modifier.size(Dimens.artworkSizeDetailsHeaderLandscape),
                shape = MaterialTheme.shapes.medium
            ) {
                CoverImage(
                    coverArtId = album.coverArt.orEmpty(),
                    size = Constants.COVER_ART_THUMBNAIL_SIZE,
                    contentDescription = coverContentDescription,
                    placeholderIcon = Icons.Default.Album,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.width(Dimens.paddingMedium))

            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = albumTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = ALBUM_TITLE_LANDSCAPE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )

                Box(
                    modifier = Modifier
                        .heightIn(min = MIN_TOUCH_TARGET_SIZE)
                        .clip(MaterialTheme.shapes.small)
                        .clickable(enabled = isArtistClickable) {
                            artistId?.let(onArtistClick)
                        }
                        .padding(vertical = Dimens.paddingExtraSmall),
                    contentAlignment = Alignment.CenterStart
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = infoText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = ALBUM_INFO_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )

                if (downloadStatus == DownloadStatus.DOWNLOADED) {
                    Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))
                    AlbumDownloadedBadge()
                }

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                DetailsActionButtons(
                    onPlayAllClick = onPlayAllClick,
                    onShuffleClick = onShuffleClick,
                    enabled = album.songs.isNotEmpty()
                )
            }
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Card(
                modifier = Modifier
                    .sizeIn(
                        maxWidth = Dimens.artworkSizeDetailsHeaderPortraitMax,
                        maxHeight = Dimens.artworkSizeDetailsHeaderPortraitMax
                    )
                    .aspectRatio(1f),
                shape = MaterialTheme.shapes.large
            ) {
                CoverImage(
                    coverArtId = album.coverArt.orEmpty(),
                    size = Constants.COVER_ART_THUMBNAIL_SIZE,
                    contentDescription = coverContentDescription,
                    placeholderIcon = Icons.Default.Album,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            Text(
                text = albumTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = ALBUM_TITLE_PORTRAIT_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = MIN_TOUCH_TARGET_SIZE)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(enabled = isArtistClickable) {
                        artistId?.let(onArtistClick)
                    }
                    .padding(horizontal = Dimens.paddingSmall, vertical = Dimens.paddingExtraSmall),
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
                    maxLines = ARTIST_PORTRAIT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = infoText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = ALBUM_INFO_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )

            if (downloadStatus == DownloadStatus.DOWNLOADED) {
                Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))
                AlbumDownloadedBadge()
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            DetailsActionButtons(
                onPlayAllClick = onPlayAllClick,
                onShuffleClick = onShuffleClick,
                enabled = album.songs.isNotEmpty()
            )
        }
    }
}

/**
 * Compact badge indicating that the entire album has been downloaded for offline listening.
 *
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun AlbumDownloadedBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(Dimens.iconExtraSmall)
        )
        Spacer(modifier = Modifier.width(Dimens.paddingExtraSmall))
        Text(
            text = stringResource(R.string.download_status_downloaded),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
