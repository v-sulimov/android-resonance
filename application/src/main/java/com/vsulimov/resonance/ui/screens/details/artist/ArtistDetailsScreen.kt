package com.vsulimov.resonance.ui.screens.details.artist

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.FavoriteBorder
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.components.ActionLoadingDialog
import com.vsulimov.resonance.ui.components.ArtistOptionsBottomSheet
import com.vsulimov.resonance.ui.components.DetailsActionButtons
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.MediaGridItem
import com.vsulimov.resonance.ui.components.RemoveDownloadDialog
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens

/** Number of album grid columns displayed in portrait orientation. */
private const val PORTRAIT_COLUMN_COUNT = 2

/** Number of album grid columns displayed in wide landscape orientation. */
private const val LANDSCAPE_COLUMN_COUNT = 4

/** Minimum window width threshold required for displaying 4 album columns in landscape. */
private val LANDSCAPE_GRID_MIN_WIDTH = 600.dp

/** Aspect ratio for the circular artist avatar container. */
private const val AVATAR_ASPECT_RATIO = 1f

/** Maximum number of lines for the artist name heading. */
private const val ARTIST_NAME_MAX_LINES = 2

/** LazyVerticalGrid item key for the artist header section. */
private const val KEY_ARTIST_HEADER = "artist_header"

/** LazyVerticalGrid item key for the albums section header. */
private const val KEY_ALBUMS_HEADER = "albums_header"

/** LazyVerticalGrid item key prefix for artist discography album items. */
private const val KEY_PREFIX_ALBUM = "artist_album_"

/** LazyVerticalGrid content type for the artist header section. */
private const val CONTENT_TYPE_HEADER = "artist_header"

/** LazyVerticalGrid content type for section title rows. */
private const val CONTENT_TYPE_SECTION_HEADER = "artist_section_header"

/** LazyVerticalGrid content type for discography album grid items. */
private const val CONTENT_TYPE_ALBUM = "artist_album"

/**
 * Stateful entry screen displaying detailed information about an artist and their discography.
 *
 * @param artistId Unique identifier for the target artist.
 * @param innerPadding Outer scaffold content padding.
 * @param onBackClick Callback triggered when user taps back navigation button.
 * @param modifier The modifier to be applied to the layout.
 * @param onAlbumClick Callback triggered when an album grid item is clicked.
 * @param viewModel ViewModel holding and managing state for this artist.
 */
@Composable
fun ArtistDetailsScreen(
    artistId: String,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    onAlbumClick: (String) -> Unit = {},
    viewModel: ArtistDetailsViewModel = viewModel(
        key = artistId,
        factory = ArtistDetailsViewModel.provideFactory(artistId)
    )
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val albumDownloadStatuses by viewModel.albumDownloadStatuses.collectAsStateWithLifecycle()
    val artistDownloadState by viewModel.artistDownloadState.collectAsStateWithLifecycle()
    val starredArtistIds by viewModel.starredArtistIds.collectAsStateWithLifecycle()

    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.uiEvents.collect { message ->
            snackbarHostState.showSnackbar(message.asString(context))
        }
    }

    var showArtistOptions by rememberSaveable { mutableStateOf(false) }
    var pendingRemoveArtistId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveArtistName by rememberSaveable { mutableStateOf("") }
    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }
    var previousOfflineMode by rememberSaveable { mutableStateOf(uiState.isOfflineMode) }

    LaunchedEffect(uiState.isOfflineMode) {
        if (uiState.isOfflineMode != previousOfflineMode) {
            previousOfflineMode = uiState.isOfflineMode
            showArtistOptions = false
            if (!uiState.isOfflineMode) {
                showTurnOffOfflineDialog = false
            }
        }
    }

    val isArtistFavorite = remember(uiState.artist?.id, starredArtistIds) {
        val loadedArtistId = uiState.artist?.id
        loadedArtistId != null &&
            !loadedArtistId.startsWith(Constants.SYNTHETIC_NAME_PREFIX) &&
            starredArtistIds.contains(loadedArtistId)
    }

    val onArtistOptionsClick = remember { { showArtistOptions = true } }
    val onOfflineClick = remember { { showTurnOffOfflineDialog = true } }

    ArtistDetailsContent(
        uiState = uiState,
        albumDownloadStatuses = albumDownloadStatuses,
        artistDownloadState = artistDownloadState,
        isArtistFavorite = isArtistFavorite,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onAlbumClick = onAlbumClick,
        onPlayAllClick = viewModel::playAllArtistSongs,
        onShuffleClick = viewModel::shuffleAllArtistSongs,
        onArtistOptionsClick = onArtistOptionsClick,
        onToggleArtistFavorite = viewModel::toggleArtistFavorite,
        onRetryClick = viewModel::loadArtistDetails,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        modifier = modifier
    )

    val loadedArtist = uiState.artist
    if (showArtistOptions && loadedArtist != null) {
        val isSyntheticArtist = loadedArtist.id.startsWith(Constants.SYNTHETIC_NAME_PREFIX)
        ArtistOptionsBottomSheet(
            artist = loadedArtist,
            onDismiss = { showArtistOptions = false },
            isOfflineMode = uiState.isOfflineMode,
            isFavorite = isArtistFavorite,
            hasDownloadedSongs = artistDownloadState.hasDownloadedOrActiveSongs,
            downloadStatus = artistDownloadState.status,
            onStartRadio = if (uiState.isOfflineMode) null else viewModel::startArtistRadio,
            onDownloadClick = if (uiState.isOfflineMode || isSyntheticArtist) {
                null
            } else {
                viewModel::downloadArtist
            },
            onRemoveDownloadClick = {
                pendingRemoveArtistId = loadedArtist.id
                pendingRemoveArtistName = loadedArtist.name
            },
            onToggleFavorite = if (uiState.isOfflineMode || isSyntheticArtist) {
                null
            } else {
                viewModel::toggleArtistFavorite
            }
        )
    }

    val targetRemoveArtistId = pendingRemoveArtistId
    if (targetRemoveArtistId != null) {
        val unknownArtist = stringResource(R.string.unknown_artist)
        RemoveDownloadDialog(
            itemName = pendingRemoveArtistName.sanitizeForUi(unknownArtist),
            onConfirm = {
                viewModel.deleteDownloadedArtist(targetRemoveArtistId)
                pendingRemoveArtistId = null
                pendingRemoveArtistName = ""
            },
            onDismiss = {
                pendingRemoveArtistId = null
                pendingRemoveArtistName = ""
            }
        )
    }

    val loadingMessage = uiState.actionLoadingMessage
    if (uiState.isActionLoading && loadingMessage != null) {
        ActionLoadingDialog(message = loadingMessage.asString())
    }

    if (showTurnOffOfflineDialog) {
        TurnOffOfflineDialog(
            onConfirm = viewModel::switchToOnlineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }
}

/**
 * Stateless content layout for displaying artist avatar profile, album discography grid, and loading/error states.
 *
 * @param uiState Current UI state containing artist data and loading status.
 * @param albumDownloadStatuses Map of album IDs to their resolved [DownloadStatus].
 * @param artistDownloadState Composite download state for the artist discography.
 * @param isArtistFavorite True if the displayed artist is currently starred.
 * @param innerPadding Outer scaffold content padding.
 * @param onBackClick Callback triggered when user taps back navigation button.
 * @param onAlbumClick Callback triggered when an album item is clicked.
 * @param onPlayAllClick Callback triggered to play all songs of the artist.
 * @param onShuffleClick Callback triggered to play shuffled songs of the artist.
 * @param onArtistOptionsClick Callback triggered when the artist overflow menu button is tapped.
 * @param onToggleArtistFavorite Callback triggered when user toggles artist favorite status.
 * @param onRetryClick Callback triggered on error retry button tap.
 * @param onSwitchToOfflineClick Callback triggered to switch app into offline mode.
 * @param onOfflineClick Callback triggered when offline mode cloud icon is tapped.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun ArtistDetailsContent(
    uiState: ArtistDetailsUiState,
    albumDownloadStatuses: Map<String, DownloadStatus>,
    artistDownloadState: CollectionDownloadState,
    isArtistFavorite: Boolean,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onAlbumClick: (String) -> Unit,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onArtistOptionsClick: () -> Unit,
    onToggleArtistFavorite: () -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val defaultArtistTitle = stringResource(R.string.artist_details_title)
    val title = remember(uiState.artist?.name, defaultArtistTitle) {
        uiState.artist?.name?.sanitizeForUi(defaultArtistTitle) ?: defaultArtistTitle
    }
    val hasLoadedArtist = uiState.artist != null && !uiState.isLoading && uiState.error == null
    val isSyntheticArtist = uiState.artist?.id?.startsWith(Constants.SYNTHETIC_NAME_PREFIX) == true

    val density = LocalDensity.current
    val windowWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isWideLandscape = isLandscape && (windowWidthDp >= LANDSCAPE_GRID_MIN_WIDTH)
    val columnsCount = if (isWideLandscape) LANDSCAPE_COLUMN_COUNT else PORTRAIT_COLUMN_COUNT

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ArtistDetailsTopBar(
                title = title,
                onBackClick = onBackClick,
                isFavorite = isArtistFavorite,
                onToggleFavorite = if (hasLoadedArtist && !uiState.isOfflineMode && !isSyntheticArtist) {
                    onToggleArtistFavorite
                } else {
                    null
                },
                isOfflineMode = uiState.isOfflineMode,
                onOfflineClick = onOfflineClick,
                onMoreClick = if (hasLoadedArtist) {
                    onArtistOptionsClick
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

            uiState.artist != null -> {
                val currentArtist = uiState.artist
                val safeDrawingInsets = WindowInsets.safeDrawing.asPaddingValues()
                val unknownAlbum = stringResource(R.string.unknown_album)

                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnsCount),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = safeDrawingInsets.calculateLeftPadding(LayoutDirection.Ltr) + Dimens.paddingMedium,
                        top = scaffoldPadding.calculateTopPadding() + Dimens.paddingMedium,
                        end = safeDrawingInsets.calculateRightPadding(LayoutDirection.Ltr) + Dimens.paddingMedium,
                        bottom = innerPadding.calculateBottomPadding() + Dimens.paddingLarge
                    ),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.paddingMedium),
                    verticalArrangement = Arrangement.spacedBy(Dimens.paddingMedium)
                ) {
                    item(
                        key = KEY_ARTIST_HEADER,
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = CONTENT_TYPE_HEADER
                    ) {
                        ArtistHeader(
                            artist = currentArtist,
                            onPlayAllClick = onPlayAllClick,
                            onShuffleClick = onShuffleClick,
                            isActionLoading = uiState.isActionLoading,
                            downloadStatus = artistDownloadState.status
                        )
                    }

                    if (currentArtist.albums.isNotEmpty()) {
                        item(
                            key = KEY_ALBUMS_HEADER,
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = CONTENT_TYPE_SECTION_HEADER
                        ) {
                            Text(
                                text = stringResource(R.string.section_albums),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = Dimens.paddingSmall)
                            )
                        }

                        itemsIndexed(
                            items = currentArtist.albums,
                            key = { index, album -> "$KEY_PREFIX_ALBUM${index}_${album.id}" },
                            contentType = { _, _ -> CONTENT_TYPE_ALBUM }
                        ) { _, album ->
                            val displayTitle = remember(album.name, unknownAlbum) {
                                album.name.sanitizeForUi(unknownAlbum)
                            }
                            val yearText = remember(album.year) {
                                album.year?.takeIf { it > 0 }?.toString()
                            }
                            val displaySongCount = remember(album.songCount, album.songs.size) {
                                (album.songCount?.takeIf { it > 0 } ?: album.songs.size).coerceAtLeast(0)
                            }
                            val albumStatus = albumDownloadStatuses[album.id] ?: DownloadStatus.NOT_DOWNLOADED
                            val onItemClick = remember(album.id, onAlbumClick) {
                                { onAlbumClick(album.id) }
                            }

                            MediaGridItem(
                                title = displayTitle,
                                subtitle = yearText ?: pluralStringResource(
                                    R.plurals.song_count_format,
                                    displaySongCount,
                                    displaySongCount
                                ),
                                coverArtId = album.coverArt,
                                placeholderIcon = Icons.Default.Album,
                                onClick = onItemClick,
                                isDownloaded = albumStatus == DownloadStatus.DOWNLOADED,
                                downloadStatus = albumStatus,
                                isQueuePaused = uiState.isDownloadQueuePaused
                            )
                        }
                    }
                }
            }

            else -> {
                EmptyState(
                    icon = Icons.Default.Person,
                    title = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.artist_empty_offline_title
                        } else {
                            R.string.artist_empty_not_found_title
                        }
                    ),
                    description = stringResource(
                        if (uiState.isOfflineMode) {
                            R.string.artist_empty_offline_desc
                        } else {
                            R.string.artist_empty_not_found_desc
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
 * Top app bar component for Artist Details screen with title, back navigation, favorite action, and options menu.
 *
 * @param title Resolved screen or artist title string.
 * @param onBackClick Callback triggered when user taps back button.
 * @param modifier The modifier to be applied to the layout.
 * @param isFavorite True if the artist is marked as favorite.
 * @param onToggleFavorite Optional callback triggered when user taps favorite icon, or null to hide.
 * @param isOfflineMode True if app is in strict Offline Mode.
 * @param onOfflineClick Optional callback triggered when offline mode cloud icon is tapped.
 * @param onMoreClick Optional callback triggered when user taps overflow menu icon, or null to hide.
 */
@Composable
private fun ArtistDetailsTopBar(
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
 * Header section component displaying artist avatar image, name, album count, and action buttons.
 *
 * @param artist Target artist data object.
 * @param onPlayAllClick Callback triggered on Play button tap.
 * @param onShuffleClick Callback triggered on Shuffle button tap.
 * @param modifier The modifier to be applied to the layout.
 * @param isActionLoading True if artist tracks or radio mix is currently loading.
 * @param downloadStatus Current download status of artist collection.
 */
@Composable
private fun ArtistHeader(
    artist: Artist,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    modifier: Modifier = Modifier,
    isActionLoading: Boolean = false,
    downloadStatus: DownloadStatus = DownloadStatus.NOT_DOWNLOADED
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val unknownArtist = stringResource(R.string.unknown_artist)
    val artistName = remember(artist.name, unknownArtist) {
        artist.name.sanitizeForUi(unknownArtist)
    }
    val displayAlbumCount = remember(artist.albums.size, artist.albumCount) {
        (if (artist.albums.isNotEmpty()) artist.albums.size else artist.albumCount).coerceAtLeast(0)
    }
    val avatarContentDescription = stringResource(R.string.cd_artist_avatar)
    val coverId = artist.coverArt.orEmpty()
    val hasAlbums = artist.albums.isNotEmpty()

    if (isLandscape) {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Card(
                modifier = Modifier.size(Dimens.avatarSizeDetailsHeaderLandscape),
                shape = CircleShape
            ) {
                CoverImage(
                    coverArtId = coverId,
                    size = Constants.COVER_ART_THUMBNAIL_SIZE,
                    contentDescription = avatarContentDescription,
                    placeholderIcon = Icons.Default.Person,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.width(Dimens.paddingMedium))

            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = artistName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = ARTIST_NAME_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Text(
                    text = pluralStringResource(R.plurals.album_count_format, displayAlbumCount, displayAlbumCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (downloadStatus == DownloadStatus.DOWNLOADED) {
                    Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))
                    ArtistDownloadedBadge()
                }

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                DetailsActionButtons(
                    onPlayAllClick = onPlayAllClick,
                    onShuffleClick = onShuffleClick,
                    enabled = hasAlbums,
                    isLoading = isActionLoading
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
                        maxWidth = Dimens.avatarSizeDetailsHeaderPortraitMax,
                        maxHeight = Dimens.avatarSizeDetailsHeaderPortraitMax
                    )
                    .aspectRatio(AVATAR_ASPECT_RATIO),
                shape = CircleShape
            ) {
                CoverImage(
                    coverArtId = coverId,
                    size = Constants.COVER_ART_THUMBNAIL_SIZE,
                    contentDescription = avatarContentDescription,
                    placeholderIcon = Icons.Default.Person,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            Text(
                text = artistName,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = ARTIST_NAME_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            Text(
                text = pluralStringResource(R.plurals.album_count_format, displayAlbumCount, displayAlbumCount),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (downloadStatus == DownloadStatus.DOWNLOADED) {
                Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))
                ArtistDownloadedBadge()
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            DetailsActionButtons(
                onPlayAllClick = onPlayAllClick,
                onShuffleClick = onShuffleClick,
                enabled = hasAlbums,
                isLoading = isActionLoading
            )
        }
    }
}

/**
 * Compact badge indicating that the artist's discography has been downloaded for offline listening.
 *
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun ArtistDownloadedBadge(modifier: Modifier = Modifier) {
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
