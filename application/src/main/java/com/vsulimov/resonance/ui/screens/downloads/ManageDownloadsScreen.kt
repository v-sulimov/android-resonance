package com.vsulimov.resonance.ui.screens.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.FileUtils
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens

/** Height of the M3 storage usage linear progress indicator. */
private val STORAGE_PROGRESS_HEIGHT = 8.dp

/** Size of the icon container in empty category placeholders. */
private val EMPTY_STATE_ICON_CONTAINER_SIZE = 64.dp

/** Minimum visible fill ratio on the storage progress bar when offline usage is non-zero. */
private const val MIN_NON_ZERO_STORAGE_RATIO = 0.01f

/** Maximum progress ratio on the storage progress bar. */
private const val MAX_STORAGE_RATIO = 1f

/** Alpha applied to secondary content summary text inside the storage hero card. */
private const val HERO_SUMMARY_ALPHA = 0.8f

/** Maximum number of lines for hero card header and summary labels. */
private const val HERO_TEXT_MAX_LINES = 2

/**
 * Stateful entry composable for the Manage Downloads Sub-Screen.
 *
 * @param innerPadding Padding values provided by outer scaffold.
 * @param onBackClick Callback triggered when back navigation is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel holding screen state.
 */
@Composable
fun ManageDownloadsScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DownloadsViewModel = viewModel(factory = DownloadsViewModel.Factory)
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshStorageInfo(force = true)
    }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    ManageDownloadsContent(
        uiState = uiState,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onTabSelected = viewModel::onTabSelected,
        onSortCriteriaSelected = viewModel::onSortCriteriaSelected,
        onSearchQueryChanged = viewModel::onSearchQueryChanged,
        onToggleArtistExpanded = viewModel::toggleArtistExpanded,
        onToggleAlbumExpanded = viewModel::toggleAlbumExpanded,
        onSetPendingDeleteTarget = viewModel::setPendingDeleteTarget,
        onRemoveAllClick = { viewModel.setRemoveAllDialogOpen(true) },
        onTurnOffOfflineMode = { viewModel.toggleOfflineMode(false) },
        modifier = modifier
    )

    if (uiState.isRemoveAllDialogOpen) {
        RemoveAllDownloadsDialog(
            totalSongCount = uiState.downloadedSongs.size,
            totalStorageBytes = uiState.totalOfflineStorageBytes,
            onConfirm = viewModel::removeAllDownloads,
            onDismiss = { viewModel.setRemoveAllDialogOpen(false) }
        )
    }

    uiState.pendingDeleteTarget?.let { target ->
        DeleteTargetConfirmationDialog(
            target = target,
            onConfirm = viewModel::confirmPendingDelete,
            onDismiss = { viewModel.setPendingDeleteTarget(null) }
        )
    }
}

/**
 * Stateless content composable displaying Hero Storage card, search bar, category chips, and deletion hierarchy.
 *
 * @param uiState The state of the downloads screen.
 * @param innerPadding Padding values provided by the outer scaffold.
 * @param onBackClick Callback triggered when back navigation is tapped.
 * @param onTabSelected Callback to change the active tab.
 * @param onSortCriteriaSelected Callback to change the sort order.
 * @param onSearchQueryChanged Callback triggered when the search query changes.
 * @param onToggleArtistExpanded Callback to toggle the expansion state of an artist row.
 * @param onToggleAlbumExpanded Callback to toggle the expansion state of an album row.
 * @param onSetPendingDeleteTarget Callback to set the target entity for deletion confirmation.
 * @param onRemoveAllClick Callback to show the confirmation dialog to remove all downloads.
 * @param onTurnOffOfflineMode Callback triggered when user confirms disabling Offline Mode.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun ManageDownloadsContent(
    uiState: DownloadsUiState,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onTabSelected: (DownloadedTab) -> Unit,
    onSortCriteriaSelected: (DownloadSortCriteria) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onToggleArtistExpanded: (String) -> Unit,
    onToggleAlbumExpanded: (String) -> Unit,
    onSetPendingDeleteTarget: (DeleteTarget?) -> Unit,
    onRemoveAllClick: () -> Unit,
    onTurnOffOfflineMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val horizontalSystemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val horizontalInsetsPadding = horizontalSystemInsets.asPaddingValues()
    val safeDrawingBottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    val bottomPadding = maxOf(innerPadding.calculateBottomPadding(), safeDrawingBottom) + Dimens.paddingLarge

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var isMenuOpen by remember { mutableStateOf(false) }
    var isSortMenuOpen by remember { mutableStateOf(false) }
    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }

    val hasDownloadedContent = uiState.downloadedSongs.isNotEmpty() ||
        uiState.downloadedAlbums.isNotEmpty() ||
        uiState.downloadedArtists.isNotEmpty() ||
        uiState.downloadedPlaylists.isNotEmpty()
    val hasSearchQuery = uiState.searchQuery.isNotBlank()

    LaunchedEffect(uiState.isOfflineMode) {
        if (!uiState.isOfflineMode) {
            showTurnOffOfflineDialog = false
        }
    }

    LaunchedEffect(uiState.downloadedSongs.isNotEmpty()) {
        if (uiState.downloadedSongs.isEmpty()) {
            isMenuOpen = false
        }
    }

    LaunchedEffect(hasDownloadedContent) {
        if (!hasDownloadedContent) {
            isSortMenuOpen = false
        }
    }

    DisposableEffect(keyboardController) {
        onDispose {
            keyboardController?.hide()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.manage_downloads_screen_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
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
                    if (uiState.isOfflineMode) {
                        IconButton(onClick = { showTurnOffOfflineDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.CloudOff,
                                contentDescription = stringResource(R.string.cd_offline_indicator),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (uiState.downloadedSongs.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { isMenuOpen = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.cd_more_options)
                                )
                            }
                            DropdownMenu(
                                expanded = isMenuOpen,
                                onDismissRequest = { isMenuOpen = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.downloads_menu_remove_all),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        isMenuOpen = false
                                        onRemoveAllClick()
                                    }
                                )
                            }
                        }
                    }
                },
                windowInsets = horizontalSystemInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { scaffoldPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = horizontalInsetsPadding.calculateLeftPadding(LayoutDirection.Ltr),
                top = scaffoldPadding.calculateTopPadding() + Dimens.paddingSmall,
                end = horizontalInsetsPadding.calculateRightPadding(LayoutDirection.Ltr),
                bottom = bottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(Dimens.paddingMedium)
        ) {
            item(key = "storage_hero_card", contentType = "storage_hero_card") {
                StorageHeroCard(
                    totalOfflineStorageBytes = uiState.totalOfflineStorageBytes,
                    freeDiskBytes = uiState.freeDiskBytes,
                    totalDiskBytes = uiState.totalDiskBytes,
                    downloadedSongCount = uiState.downloadedSongs.size,
                    downloadedAlbumCount = uiState.downloadedAlbums.size,
                    downloadedArtistCount = uiState.downloadedArtists.size,
                    modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                )
            }

            if (hasDownloadedContent) {
                item(key = "downloaded_search_bar", contentType = "downloaded_search_bar") {
                    DownloadedSearchBar(
                        searchQuery = uiState.searchQuery,
                        onSearchQueryChanged = onSearchQueryChanged,
                        onSearchSubmit = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        },
                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                    )
                }

                item(key = "downloaded_filter_and_sort", contentType = "downloaded_filter_and_sort") {
                    DownloadedFilterAndSortRow(
                        selectedTab = uiState.selectedTab,
                        selectedSortCriteria = uiState.selectedSortCriteria,
                        isSortMenuOpen = isSortMenuOpen,
                        artistCount = uiState.downloadedArtists.size,
                        albumCount = uiState.downloadedAlbums.size,
                        songCount = uiState.downloadedSongs.size,
                        playlistCount = uiState.downloadedPlaylists.size,
                        onSortMenuOpenChange = { isSortMenuOpen = it },
                        onSortCriteriaSelected = onSortCriteriaSelected,
                        onTabSelected = onTabSelected
                    )
                }

                when (uiState.selectedTab) {
                    DownloadedTab.ARTISTS -> {
                        val filteredArtists = uiState.filteredArtists
                        if (filteredArtists.isEmpty()) {
                            item(key = "empty_artists_tab", contentType = "empty_placeholder") {
                                if (hasSearchQuery) {
                                    EmptySearchPlaceholder(
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                } else {
                                    EmptyCategoryPlaceholder(
                                        icon = Icons.Default.Person,
                                        title = stringResource(R.string.downloads_empty_category_artists_title),
                                        description = stringResource(R.string.downloads_empty_category_artists_desc),
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                }
                            }
                        } else {
                            filteredArtists.forEach { artistItem ->
                                val artistId = artistItem.artist.id
                                val isArtistExpanded = artistId in uiState.expandedArtistIds

                                item(key = "artist_$artistId", contentType = "artist_row") {
                                    DownloadedArtistRow(
                                        artistItem = artistItem,
                                        isExpanded = isArtistExpanded,
                                        onToggleExpand = { onToggleArtistExpanded(artistId) },
                                        onDeleteClick = {
                                            onSetPendingDeleteTarget(DeleteTarget.Artist(artistItem))
                                        },
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                }

                                if (isArtistExpanded) {
                                    val artistAlbums = uiState.albumsByArtistId[artistId].orEmpty()
                                    val looseSongs = uiState.looseSongsByArtistId[artistId].orEmpty()

                                    artistAlbums.forEach { albumItem ->
                                        val albumId = albumItem.album.id
                                        val isAlbumExpanded = albumId in uiState.expandedAlbumIds

                                        item(
                                            key = "nested_album_${artistId}_$albumId",
                                            contentType = "album_row"
                                        ) {
                                            DownloadedAlbumRow(
                                                albumItem = albumItem,
                                                isExpanded = isAlbumExpanded,
                                                isNested = true,
                                                onToggleExpand = { onToggleAlbumExpanded(albumId) },
                                                onDeleteClick = {
                                                    onSetPendingDeleteTarget(DeleteTarget.Album(albumItem))
                                                },
                                                modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                            )
                                        }

                                        if (isAlbumExpanded) {
                                            val albumSongs = uiState.songsByAlbumKey[albumId].orEmpty()
                                            items(
                                                items = albumSongs,
                                                key = { song -> "nested_song_${artistId}_${albumId}_${song.id}" },
                                                contentType = { "song_row" }
                                            ) { song ->
                                                DownloadedSongRow(
                                                    song = song,
                                                    isNested = true,
                                                    onDeleteClick = {
                                                        onSetPendingDeleteTarget(DeleteTarget.Song(song))
                                                    },
                                                    modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                                )
                                            }
                                        }
                                    }

                                    if (looseSongs.isNotEmpty()) {
                                        items(
                                            items = looseSongs,
                                            key = { song -> "nested_loose_song_${artistId}_${song.id}" },
                                            contentType = { "song_row" }
                                        ) { song ->
                                            DownloadedSongRow(
                                                song = song,
                                                isNested = true,
                                                onDeleteClick = {
                                                    onSetPendingDeleteTarget(DeleteTarget.Song(song))
                                                },
                                                modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    DownloadedTab.ALBUMS -> {
                        val filteredAlbums = uiState.filteredAlbums
                        if (filteredAlbums.isEmpty()) {
                            item(key = "empty_albums_tab", contentType = "empty_placeholder") {
                                if (hasSearchQuery) {
                                    EmptySearchPlaceholder(
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                } else {
                                    EmptyCategoryPlaceholder(
                                        icon = Icons.Default.Album,
                                        title = stringResource(R.string.downloads_empty_category_albums_title),
                                        description = stringResource(R.string.downloads_empty_category_albums_desc),
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                }
                            }
                        } else {
                            filteredAlbums.forEach { albumItem ->
                                val albumId = albumItem.album.id
                                val isAlbumExpanded = albumId in uiState.expandedAlbumIds

                                item(key = "album_$albumId", contentType = "album_row") {
                                    DownloadedAlbumRow(
                                        albumItem = albumItem,
                                        isExpanded = isAlbumExpanded,
                                        isNested = false,
                                        onToggleExpand = { onToggleAlbumExpanded(albumId) },
                                        onDeleteClick = {
                                            onSetPendingDeleteTarget(DeleteTarget.Album(albumItem))
                                        },
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                }

                                if (isAlbumExpanded) {
                                    val albumSongs = uiState.songsByAlbumKey[albumId].orEmpty()
                                    items(
                                        items = albumSongs,
                                        key = { song -> "nested_album_song_${albumId}_${song.id}" },
                                        contentType = { "song_row" }
                                    ) { song ->
                                        DownloadedSongRow(
                                            song = song,
                                            isNested = true,
                                            onDeleteClick = {
                                                onSetPendingDeleteTarget(DeleteTarget.Song(song))
                                            },
                                            modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    DownloadedTab.SONGS -> {
                        val filteredSongs = uiState.filteredSongs
                        if (filteredSongs.isEmpty()) {
                            item(key = "empty_songs_tab", contentType = "empty_placeholder") {
                                if (hasSearchQuery) {
                                    EmptySearchPlaceholder(
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                } else {
                                    EmptyCategoryPlaceholder(
                                        icon = Icons.Default.MusicNote,
                                        title = stringResource(R.string.downloads_empty_category_songs_title),
                                        description = stringResource(R.string.downloads_empty_category_songs_desc),
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                }
                            }
                        } else {
                            items(
                                items = filteredSongs,
                                key = { song -> "song_${song.id}" },
                                contentType = { "song_row" }
                            ) { song ->
                                DownloadedSongRow(
                                    song = song,
                                    isNested = false,
                                    onDeleteClick = { onSetPendingDeleteTarget(DeleteTarget.Song(song)) },
                                    modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                )
                            }
                        }
                    }

                    DownloadedTab.PLAYLISTS -> {
                        val filteredPlaylists = uiState.filteredPlaylists
                        if (filteredPlaylists.isEmpty()) {
                            item(key = "empty_playlists_tab", contentType = "empty_placeholder") {
                                if (hasSearchQuery) {
                                    EmptySearchPlaceholder(
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                } else {
                                    EmptyCategoryPlaceholder(
                                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                                        title = stringResource(R.string.downloads_empty_category_playlists_title),
                                        description = stringResource(R.string.downloads_empty_category_playlists_desc),
                                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                    )
                                }
                            }
                        } else {
                            items(
                                items = filteredPlaylists,
                                key = { playlistItem -> "playlist_${playlistItem.playlist.id}" },
                                contentType = { "playlist_row" }
                            ) { playlistItem ->
                                DownloadedPlaylistRow(
                                    playlistItem = playlistItem,
                                    onDeleteClick = {
                                        onSetPendingDeleteTarget(DeleteTarget.Playlist(playlistItem))
                                    },
                                    modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                                )
                            }
                        }
                    }
                }
            } else {
                item(key = "empty_downloaded_state", contentType = "empty_placeholder") {
                    EmptyCategoryPlaceholder(
                        icon = Icons.Default.Storage,
                        title = stringResource(R.string.downloads_empty_downloaded),
                        description = stringResource(R.string.downloads_empty_category_songs_desc),
                        modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                    )
                }
            }
        }
    }

    if (showTurnOffOfflineDialog) {
        TurnOffOfflineDialog(
            onConfirm = onTurnOffOfflineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }
}

/**
 * Hero card displaying offline storage usage, free device memory, and content totals.
 *
 * @param totalOfflineStorageBytes Combined offline storage usage in bytes.
 * @param freeDiskBytes Free internal disk space in bytes.
 * @param totalDiskBytes Total internal disk capacity in bytes.
 * @param downloadedSongCount Number of downloaded songs.
 * @param downloadedAlbumCount Number of downloaded albums.
 * @param downloadedArtistCount Number of downloaded artists.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun StorageHeroCard(
    totalOfflineStorageBytes: Long,
    freeDiskBytes: Long,
    totalDiskBytes: Long,
    downloadedSongCount: Int,
    downloadedAlbumCount: Int,
    downloadedArtistCount: Int,
    modifier: Modifier = Modifier
) {
    val totalUsedText = FileUtils.formatFileSize(totalOfflineStorageBytes).asString()
    val freeText = FileUtils.formatFileSize(freeDiskBytes).asString()

    val storageRatio = if (totalOfflineStorageBytes > 0L && totalDiskBytes > 0L) {
        (totalOfflineStorageBytes.toDouble() / totalDiskBytes.toDouble())
            .toFloat()
            .coerceIn(MIN_NON_ZERO_STORAGE_RATIO, MAX_STORAGE_RATIO)
    } else {
        0f
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.paddingLarge)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.downloads_hero_storage_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = HERO_TEXT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                Icon(
                    imageVector = Icons.Default.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            Text(
                text = totalUsedText,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))

            Text(
                text = stringResource(
                    R.string.downloads_hero_storage_stat_format,
                    totalUsedText,
                    freeText
                ),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = HERO_TEXT_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            LinearProgressIndicator(
                progress = { storageRatio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(STORAGE_PROGRESS_HEIGHT)
                    .clip(MaterialTheme.shapes.small),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            Text(
                text = stringResource(
                    R.string.downloads_hero_content_summary_format,
                    pluralStringResource(
                        R.plurals.plural_song_count,
                        downloadedSongCount,
                        downloadedSongCount
                    ),
                    pluralStringResource(
                        R.plurals.plural_album_count,
                        downloadedAlbumCount,
                        downloadedAlbumCount
                    ),
                    pluralStringResource(
                        R.plurals.plural_artist_count,
                        downloadedArtistCount,
                        downloadedArtistCount
                    )
                ),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = HERO_SUMMARY_ALPHA),
                maxLines = HERO_TEXT_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Search bar input for filtering downloaded artists, albums, songs, and playlists.
 *
 * @param searchQuery Current query text.
 * @param onSearchQueryChanged Callback triggered when the search query changes.
 * @param onSearchSubmit Callback triggered when the IME search action is pressed.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DownloadedSearchBar(
    searchQuery: String,
    onSearchQueryChanged: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChanged,
        modifier = modifier.fillMaxWidth(),
        placeholder = {
            Text(
                text = stringResource(R.string.downloads_search_placeholder),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null
            )
        },
        trailingIcon = {
            if (searchQuery.isNotEmpty()) {
                IconButton(onClick = { onSearchQueryChanged("") }) {
                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = stringResource(R.string.cd_clear_text)
                    )
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
        shape = MaterialTheme.shapes.large
    )
}

/**
 * Horizontal chip row providing sort selection and category tab switching.
 *
 * @param selectedTab Currently active [DownloadedTab].
 * @param selectedSortCriteria Currently selected [DownloadSortCriteria].
 * @param isSortMenuOpen Whether the sort dropdown menu is currently expanded.
 * @param artistCount Total number of downloaded artists.
 * @param albumCount Total number of downloaded albums.
 * @param songCount Total number of downloaded songs.
 * @param playlistCount Total number of downloaded playlists.
 * @param onSortMenuOpenChange Callback to open or close the sort dropdown menu.
 * @param onSortCriteriaSelected Callback to apply a new [DownloadSortCriteria].
 * @param onTabSelected Callback to switch the active [DownloadedTab].
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DownloadedFilterAndSortRow(
    selectedTab: DownloadedTab,
    selectedSortCriteria: DownloadSortCriteria,
    isSortMenuOpen: Boolean,
    artistCount: Int,
    albumCount: Int,
    songCount: Int,
    playlistCount: Int,
    onSortMenuOpenChange: (Boolean) -> Unit,
    onSortCriteriaSelected: (DownloadSortCriteria) -> Unit,
    onTabSelected: (DownloadedTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveSortCriteria = if (
        selectedTab == DownloadedTab.SONGS &&
        selectedSortCriteria == DownloadSortCriteria.SONG_COUNT
    ) {
        DownloadSortCriteria.SIZE_DESC
    } else {
        selectedSortCriteria
    }

    val sortLabelRes = when (effectiveSortCriteria) {
        DownloadSortCriteria.SIZE_DESC -> R.string.sort_size_desc
        DownloadSortCriteria.NAME_ASC -> R.string.sort_name_asc
        DownloadSortCriteria.SONG_COUNT -> R.string.sort_song_count
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall),
        contentPadding = PaddingValues(horizontal = Dimens.paddingMedium),
        modifier = modifier.fillMaxWidth()
    ) {
        item(key = "sort_chip", contentType = "sort_chip") {
            Box {
                FilterChip(
                    selected = true,
                    onClick = { onSortMenuOpenChange(true) },
                    label = {
                        Text(
                            text = stringResource(sortLabelRes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = stringResource(R.string.cd_sort),
                            modifier = Modifier.size(Dimens.iconSmall)
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(Dimens.iconSmall)
                        )
                    }
                )
                DropdownMenu(
                    expanded = isSortMenuOpen,
                    onDismissRequest = { onSortMenuOpenChange(false) }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sort_size_desc)) },
                        onClick = {
                            onSortMenuOpenChange(false)
                            onSortCriteriaSelected(DownloadSortCriteria.SIZE_DESC)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sort_name_asc)) },
                        onClick = {
                            onSortMenuOpenChange(false)
                            onSortCriteriaSelected(DownloadSortCriteria.NAME_ASC)
                        }
                    )
                    if (selectedTab != DownloadedTab.SONGS) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sort_song_count)) },
                            onClick = {
                                onSortMenuOpenChange(false)
                                onSortCriteriaSelected(DownloadSortCriteria.SONG_COUNT)
                            }
                        )
                    }
                }
            }
        }

        item(key = "tab_artists", contentType = "tab_chip") {
            FilterChip(
                selected = selectedTab == DownloadedTab.ARTISTS,
                onClick = { onTabSelected(DownloadedTab.ARTISTS) },
                label = {
                    Text(
                        text = stringResource(R.string.downloads_tab_artists, artistCount),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }

        item(key = "tab_albums", contentType = "tab_chip") {
            FilterChip(
                selected = selectedTab == DownloadedTab.ALBUMS,
                onClick = { onTabSelected(DownloadedTab.ALBUMS) },
                label = {
                    Text(
                        text = stringResource(R.string.downloads_tab_albums, albumCount),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }

        item(key = "tab_songs", contentType = "tab_chip") {
            FilterChip(
                selected = selectedTab == DownloadedTab.SONGS,
                onClick = { onTabSelected(DownloadedTab.SONGS) },
                label = {
                    Text(
                        text = stringResource(R.string.downloads_tab_songs, songCount),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }

        item(key = "tab_playlists", contentType = "tab_chip") {
            FilterChip(
                selected = selectedTab == DownloadedTab.PLAYLISTS,
                onClick = { onTabSelected(DownloadedTab.PLAYLISTS) },
                label = {
                    Text(
                        text = stringResource(R.string.downloads_tab_playlists, playlistCount),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

/**
 * Renders a row for a downloaded artist with expandable nested albums and songs.
 *
 * @param artistItem The artist item containing metadata and sizing.
 * @param isExpanded Whether the nested content for this artist is currently shown.
 * @param onToggleExpand Callback to toggle the expanded state.
 * @param onDeleteClick Callback to trigger deletion of this artist and all its songs.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DownloadedArtistRow(
    artistItem: DownloadedArtistItem,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val artist = artistItem.artist
    val nameText = artist.name.sanitizeForUi(stringResource(R.string.unknown_artist))
    val sizeText = FileUtils.formatFileSize(artistItem.totalBytes).asString()
    val songCountText = pluralStringResource(R.plurals.plural_song_count, artistItem.songCount, artistItem.songCount)
    val subtitleText = if (artistItem.albumCount > 0) {
        stringResource(
            R.string.downloads_artist_subtitle_format,
            pluralStringResource(R.plurals.plural_album_count, artistItem.albumCount, artistItem.albumCount),
            songCountText,
            sizeText
        )
    } else {
        stringResource(
            R.string.downloads_album_subtitle_format,
            songCountText,
            sizeText
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand)
            .padding(vertical = Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DownloadedItemThumbnail(
            coverArtId = "",
            placeholderIcon = Icons.Default.Person
        )

        Spacer(modifier = Modifier.width(Dimens.paddingMedium))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = nameText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(Dimens.paddingSmall))

        Icon(
            imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = if (isExpanded) {
                stringResource(R.string.cd_collapse_item)
            } else {
                stringResource(R.string.cd_expand_item)
            },
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )

        IconButton(onClick = onDeleteClick) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.cd_delete_download),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

/**
 * Renders a row for a downloaded album, which can be top-level or nested under an artist.
 *
 * @param albumItem The album item containing metadata and sizing.
 * @param isExpanded Whether the nested songs for this album are currently shown.
 * @param isNested Whether this row is nested under an artist (applies start padding and omits redundant artist name).
 * @param onToggleExpand Callback to toggle the expanded state.
 * @param onDeleteClick Callback to trigger deletion of this album and all its songs.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DownloadedAlbumRow(
    albumItem: DownloadedAlbumItem,
    isExpanded: Boolean,
    isNested: Boolean,
    onToggleExpand: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val album = albumItem.album
    val nameText = album.name.sanitizeForUi(stringResource(R.string.unknown_album))
    val sizeText = FileUtils.formatFileSize(albumItem.totalBytes).asString()
    val countAndSizeText = stringResource(
        R.string.downloads_album_subtitle_format,
        pluralStringResource(R.plurals.plural_song_count, albumItem.songCount, albumItem.songCount),
        sizeText
    )
    val subtitleText = if (isNested) {
        countAndSizeText
    } else {
        val artistText = album.artist.sanitizeForUi(stringResource(R.string.unknown_artist))
        stringResource(R.string.bullet_separated_format, artistText, countAndSizeText)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = if (isNested) Dimens.paddingLarge else 0.dp)
            .clickable(onClick = onToggleExpand)
            .padding(vertical = Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DownloadedItemThumbnail(
            coverArtId = album.coverArt.orEmpty(),
            placeholderIcon = Icons.Default.Album
        )

        Spacer(modifier = Modifier.width(Dimens.paddingMedium))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = nameText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(Dimens.paddingSmall))

        Icon(
            imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = if (isExpanded) {
                stringResource(R.string.cd_collapse_item)
            } else {
                stringResource(R.string.cd_expand_item)
            },
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )

        IconButton(onClick = onDeleteClick) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.cd_delete_download),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

/**
 * Renders a row for a downloaded song, which can be top-level or nested under an album or artist.
 *
 * @param song The offline song entity.
 * @param isNested Whether this row is nested under an album or artist (applies start padding).
 * @param onDeleteClick Callback to trigger deletion of this song.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DownloadedSongRow(
    song: OfflineSongEntity,
    isNested: Boolean,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val titleText = song.title.sanitizeForUi(stringResource(R.string.unknown_title))
    val artistText = song.artist.sanitizeForUi(stringResource(R.string.unknown_artist))
    val sizeText = song.size?.let { FileUtils.formatFileSize(it).asString() }
    val subtitleText = if (sizeText != null) {
        stringResource(R.string.bullet_separated_format, artistText, sizeText)
    } else {
        artistText
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = if (isNested) Dimens.paddingExtraLarge else 0.dp)
            .clickable(onClick = onDeleteClick)
            .padding(vertical = Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DownloadedItemThumbnail(
            coverArtId = song.coverArt.orEmpty(),
            placeholderIcon = Icons.Default.MusicNote
        )

        Spacer(modifier = Modifier.width(Dimens.paddingMedium))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(Dimens.paddingSmall))

        IconButton(onClick = onDeleteClick) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.cd_delete_download),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

/**
 * Renders a row for a downloaded playlist.
 *
 * @param playlistItem The playlist item containing metadata and sizing.
 * @param onDeleteClick Callback to trigger deletion of this playlist.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DownloadedPlaylistRow(
    playlistItem: DownloadedPlaylistItem,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playlist = playlistItem.playlist
    val nameText = playlist.name.sanitizeForUi(stringResource(R.string.unknown_title))
    val sizeText = FileUtils.formatFileSize(playlistItem.totalBytes).asString()
    val subtitleText = stringResource(
        R.string.downloads_playlist_subtitle_format,
        pluralStringResource(R.plurals.plural_song_count, playlistItem.songCount, playlistItem.songCount),
        sizeText
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onDeleteClick)
            .padding(vertical = Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DownloadedItemThumbnail(
            coverArtId = playlist.coverArt.orEmpty(),
            placeholderIcon = Icons.AutoMirrored.Filled.PlaylistPlay
        )

        Spacer(modifier = Modifier.width(Dimens.paddingMedium))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = nameText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(Dimens.paddingSmall))

        IconButton(onClick = onDeleteClick) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.cd_delete_download),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

/**
 * Uniform rounded-square artwork thumbnail shared across all category rows on Manage Downloads.
 *
 * @param coverArtId Subsonic cover art identifier or empty string when unavailable.
 * @param placeholderIcon Fallback vector icon displayed when cover art is unavailable.
 * @param modifier The modifier to be applied to the thumbnail container.
 */
@Composable
private fun DownloadedItemThumbnail(coverArtId: String, placeholderIcon: ImageVector, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(Dimens.iconExtraLarge)
            .clip(MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center
    ) {
        CoverImage(
            coverArtId = coverArtId,
            size = Constants.COVER_ART_THUMBNAIL_SIZE,
            placeholderIcon = placeholderIcon,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Placeholder shown when a category has no downloaded content.
 *
 * @param icon The vector icon to display in the placeholder.
 * @param title The main title text.
 * @param description The secondary description text.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun EmptyCategoryPlaceholder(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.paddingExtraLarge, horizontal = Dimens.paddingLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(EMPTY_STATE_ICON_CONTAINER_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(Dimens.iconLarge)
            )
        }

        Spacer(modifier = Modifier.height(Dimens.paddingMedium))

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Placeholder shown when a search query yields no results.
 *
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun EmptySearchPlaceholder(modifier: Modifier = Modifier) {
    EmptyCategoryPlaceholder(
        icon = Icons.Default.SearchOff,
        title = stringResource(R.string.downloads_empty_search_title),
        description = stringResource(R.string.downloads_empty_search_desc),
        modifier = modifier
    )
}

/**
 * Confirmation dialog prompting the user before deleting all downloaded audio tracks and offline covers.
 *
 * @param totalSongCount Total number of downloaded tracks to be removed.
 * @param totalStorageBytes Combined offline storage size in bytes to be freed.
 * @param onConfirm Callback triggered when user confirms removing all downloads.
 * @param onDismiss Callback triggered when user dismisses or cancels the dialog.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
internal fun RemoveAllDownloadsDialog(
    totalSongCount: Int,
    totalStorageBytes: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val formattedSize = FileUtils.formatFileSize(totalStorageBytes).asString()
    var hasConfirmed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!hasConfirmed) onDismiss() },
        modifier = modifier,
        title = { Text(stringResource(R.string.dialog_remove_all_title)) },
        text = {
            Text(
                text = pluralStringResource(
                    R.plurals.dialog_remove_all_message,
                    totalSongCount,
                    formattedSize,
                    totalSongCount
                ),
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!hasConfirmed) {
                        hasConfirmed = true
                        onConfirm()
                    }
                },
                enabled = !hasConfirmed,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(stringResource(R.string.dialog_remove_all_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !hasConfirmed
            ) {
                Text(stringResource(R.string.dialog_remove_download_cancel))
            }
        }
    )
}

/**
 * A confirmation dialog shown before deleting a downloaded entity.
 *
 * @param target The target entity to be deleted (Song, Album, Artist, or Playlist).
 * @param onConfirm Callback when the user confirms the deletion.
 * @param onDismiss Callback when the dialog is dismissed or cancelled.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DeleteTargetConfirmationDialog(
    target: DeleteTarget,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title: String
    val message: String
    var hasConfirmed by remember(target) { mutableStateOf(false) }

    when (target) {
        is DeleteTarget.Song -> {
            title = stringResource(R.string.dialog_remove_download_title)
            val songTitle = target.song.title.sanitizeForUi(stringResource(R.string.unknown_title))
            message = stringResource(R.string.dialog_remove_download_message, songTitle)
        }

        is DeleteTarget.Album -> {
            title = stringResource(R.string.dialog_delete_album_title)
            val albumName = target.item.album.name.sanitizeForUi(stringResource(R.string.unknown_album))
            message = pluralStringResource(
                R.plurals.dialog_delete_album_message,
                target.item.songCount,
                albumName,
                FileUtils.formatFileSize(target.item.totalBytes).asString(),
                target.item.songCount
            )
        }

        is DeleteTarget.Artist -> {
            title = stringResource(R.string.dialog_delete_artist_title)
            val artistName = target.item.artist.name.sanitizeForUi(stringResource(R.string.unknown_artist))
            message = pluralStringResource(
                R.plurals.dialog_delete_artist_message,
                target.item.songCount,
                artistName,
                FileUtils.formatFileSize(target.item.totalBytes).asString(),
                target.item.songCount
            )
        }

        is DeleteTarget.Playlist -> {
            title = stringResource(R.string.dialog_delete_playlist_title)
            val playlistName = target.item.playlist.name.sanitizeForUi(stringResource(R.string.unknown_title))
            message = pluralStringResource(
                R.plurals.dialog_delete_playlist_message,
                target.item.songCount,
                playlistName,
                FileUtils.formatFileSize(target.item.totalBytes).asString(),
                target.item.songCount
            )
        }
    }

    AlertDialog(
        onDismissRequest = { if (!hasConfirmed) onDismiss() },
        modifier = modifier,
        title = { Text(title) },
        text = {
            Text(
                text = message,
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!hasConfirmed) {
                        hasConfirmed = true
                        onConfirm()
                    }
                },
                enabled = !hasConfirmed,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(stringResource(R.string.dialog_remove_download_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !hasConfirmed
            ) {
                Text(stringResource(R.string.dialog_remove_download_cancel))
            }
        }
    )
}
