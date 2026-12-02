package com.vsulimov.resonance.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.MainActivity
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.getAppContainer
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.player.PlayerController
import com.vsulimov.resonance.player.model.PlaybackState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.MiniPlayer
import com.vsulimov.resonance.ui.screens.details.album.AlbumDetailsScreen
import com.vsulimov.resonance.ui.screens.details.artist.ArtistDetailsScreen
import com.vsulimov.resonance.ui.screens.details.playlist.PlaylistDetailsScreen
import com.vsulimov.resonance.ui.screens.downloads.DownloadsScreen
import com.vsulimov.resonance.ui.screens.downloads.ManageDownloadsScreen
import com.vsulimov.resonance.ui.screens.home.HomeScreen
import com.vsulimov.resonance.ui.screens.library.LibraryScreen
import com.vsulimov.resonance.ui.screens.library.categories.albums.AlbumsScreen
import com.vsulimov.resonance.ui.screens.library.categories.artists.ArtistsScreen
import com.vsulimov.resonance.ui.screens.library.categories.favorites.FavoritesScreen
import com.vsulimov.resonance.ui.screens.library.categories.playlists.PlaylistsScreen
import com.vsulimov.resonance.ui.screens.nowplaying.NowPlayingScreen
import com.vsulimov.resonance.ui.screens.search.SearchScreen
import com.vsulimov.resonance.ui.screens.serverscan.ServerScanScreen
import com.vsulimov.resonance.ui.screens.settings.SettingsScreen
import com.vsulimov.resonance.ui.theme.Motion
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Maximum time to wait for MediaController reconnection when expanding Now Playing from a notification. */
private val NOTIFICATION_NOW_PLAYING_WAIT_DURATION = 2.seconds

/** Route prefix matching library category sub-screens. */
private val LIBRARY_SUB_ROUTE_PREFIX = "${Screen.Library.route}/"

/** Animation label for the bottom navigation bar inset spacer color transition. */
private const val SPACER_COLOR_ANIMATION_LABEL = "SpacerColorAnimation"

/**
 * The main application shell that wraps the BottomNavigationBar and the core navigation graph.
 *
 * Uses an Edge-to-Edge aware Scaffold.
 *
 * @param modifier The modifier to be applied to the layout.
 * @param onLogout Callback triggered when user signs out from Settings screen.
 * @param pendingNotificationTarget Optional target route requested by tapping an active system notification.
 * @param onNotificationTargetHandled Callback invoked once a pending notification target has been consumed.
 */
@Composable
fun MainShell(
    modifier: Modifier = Modifier,
    onLogout: () -> Unit = {},
    pendingNotificationTarget: String? = null,
    onNotificationTargetHandled: () -> Unit = {}
) {
    val navController = rememberNavController()
    var homeScrollToTopTrigger by remember { mutableIntStateOf(0) }
    var isNowPlayingExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingExpandNowPlaying by rememberSaveable { mutableStateOf(false) }

    val appContainer = getAppContainer()
    val playerController = appContainer.playerController
    val favoritesRepository = appContainer.favoritesRepository
    val playlistsRepository = appContainer.playlistsRepository
    val offlineRepository = appContainer.offlineRepository
    val settingsRepository = appContainer.settingsRepository
    val context = LocalContext.current

    val isOfflineMode by settingsRepository.isOfflineModeEnabledState.collectAsStateWithLifecycle()

    val playbackStateState = playerController.playbackState.collectAsStateWithLifecycle()
    val currentPositionMsState = playerController.currentPositionMs.collectAsStateWithLifecycle()
    val hasCurrentSong by remember(playbackStateState) {
        derivedStateOf { playbackStateState.value.currentSong != null }
    }
    var hadActiveSongInSession by remember { mutableStateOf(false) }

    val starredSongIdsState = favoritesRepository.starredSongIds.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val nowPlayingSnackbarChannel = remember { Channel<UiText>(Channel.BUFFERED) }
    val nowPlayingSnackbarEvents = remember(nowPlayingSnackbarChannel) {
        nowPlayingSnackbarChannel.receiveAsFlow()
    }
    val currentIsNowPlayingExpanded by rememberUpdatedState(isNowPlayingExpanded)
    val currentOnNotificationTargetHandled by rememberUpdatedState(onNotificationTargetHandled)

    var isSyncingPlaylistsForNowPlaying by remember { mutableStateOf(false) }
    var syncPlaylistsJob by remember { mutableStateOf<Job?>(null) }
    var isNowPlayingCreatePlaylistDialogOpen by rememberSaveable { mutableStateOf(false) }
    var isCreatingPlaylistForNowPlaying by remember { mutableStateOf(false) }
    var pendingNowPlayingNewPlaylistSongId by rememberSaveable { mutableStateOf<String?>(null) }

    val emitNowPlayingFeedback: suspend (UiText) -> Unit = remember(
        nowPlayingSnackbarChannel,
        snackbarHostState,
        context
    ) {
        { message ->
            if (currentIsNowPlayingExpanded) {
                nowPlayingSnackbarChannel.trySend(message)
            } else {
                snackbarHostState.showSnackbar(message.asString(context))
            }
        }
    }

    val onToggleFavorite: (Child) -> Unit = remember(
        coroutineScope,
        favoritesRepository,
        settingsRepository,
        emitNowPlayingFeedback
    ) {
        { targetSong ->
            if (!settingsRepository.isOfflineModeEnabledSync()) {
                coroutineScope.launch {
                    favoritesRepository.toggleSongFavorite(targetSong.id).onFailure { error ->
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            emitNowPlayingFeedback(ErrorMapper.formatError(error))
                        }
                    }
                }
            }
        }
    }

    val onSyncPlaylistsForNowPlaying: () -> Unit = remember(
        coroutineScope,
        settingsRepository,
        offlineRepository,
        appContainer
    ) {
        {
            if (!settingsRepository.isOfflineModeEnabledSync()) {
                syncPlaylistsJob?.cancel()
                syncPlaylistsJob = coroutineScope.launch {
                    isSyncingPlaylistsForNowPlaying = true
                    try {
                        if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                        offlineRepository.syncPlaylistsGraph {
                            if (settingsRepository.isOfflineModeEnabledSync()) {
                                null
                            } else {
                                appContainer.getAuthenticatedSubsonicClient()
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    } finally {
                        isSyncingPlaylistsForNowPlaying = false
                    }
                }
            }
        }
    }

    val onAddSongToPlaylistForNowPlaying: (Playlist, String) -> Unit = remember(
        coroutineScope,
        settingsRepository,
        playlistsRepository,
        emitNowPlayingFeedback
    ) {
        { targetPlaylist, targetSongId ->
            if (
                targetPlaylist.id.isNotBlank() &&
                targetSongId.isNotBlank() &&
                !settingsRepository.isOfflineModeEnabledSync()
            ) {
                coroutineScope.launch {
                    try {
                        if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                        when (val result = playlistsRepository.addSongToPlaylist(targetPlaylist.id, targetSongId)) {
                            is SubsonicResult.Success -> {
                                emitNowPlayingFeedback(
                                    UiText.StringResource(
                                        resId = R.string.playlist_song_added,
                                        args = listOf(sanitizePlaylistNameUiText(targetPlaylist.name))
                                    )
                                )
                            }

                            is SubsonicResult.Failure -> {
                                if (!settingsRepository.isOfflineModeEnabledSync()) {
                                    emitNowPlayingFeedback(ErrorMapper.formatError(result.error))
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            emitNowPlayingFeedback(ErrorMapper.formatError(e))
                        }
                    }
                }
            }
        }
    }

    val onRemoveSongFromPlaylistForNowPlaying: (String, String, String) -> Unit = remember(
        coroutineScope,
        settingsRepository,
        playlistsRepository,
        emitNowPlayingFeedback
    ) {
        { playlistId, playlistName, targetSongId ->
            if (
                playlistId.isNotBlank() &&
                targetSongId.isNotBlank() &&
                !settingsRepository.isOfflineModeEnabledSync()
            ) {
                coroutineScope.launch {
                    try {
                        if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                        when (val result = playlistsRepository.removeSongFromPlaylist(playlistId, targetSongId)) {
                            is SubsonicResult.Success -> {
                                emitNowPlayingFeedback(
                                    UiText.StringResource(
                                        resId = R.string.playlist_song_removed,
                                        args = listOf(sanitizePlaylistNameUiText(playlistName))
                                    )
                                )
                            }

                            is SubsonicResult.Failure -> {
                                if (!settingsRepository.isOfflineModeEnabledSync()) {
                                    emitNowPlayingFeedback(ErrorMapper.formatError(result.error))
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            emitNowPlayingFeedback(ErrorMapper.formatError(e))
                        }
                    }
                }
            }
        }
    }

    val onOpenCreatePlaylistDialogForNowPlaying: (String?) -> Unit = remember(settingsRepository) {
        { targetSongId ->
            if (!settingsRepository.isOfflineModeEnabledSync()) {
                pendingNowPlayingNewPlaylistSongId = targetSongId?.takeIf { it.isNotBlank() }
                isNowPlayingCreatePlaylistDialogOpen = true
            }
        }
    }

    val onDismissCreatePlaylistDialogForNowPlaying: () -> Unit = remember {
        {
            if (!isCreatingPlaylistForNowPlaying) {
                pendingNowPlayingNewPlaylistSongId = null
                isNowPlayingCreatePlaylistDialogOpen = false
            }
        }
    }

    val onCreatePlaylistForNowPlaying: (String) -> Unit = remember(
        coroutineScope,
        settingsRepository,
        playlistsRepository,
        emitNowPlayingFeedback
    ) {
        { rawName ->
            val trimmedName = rawName.trim()
            if (
                trimmedName.isNotEmpty() &&
                !isCreatingPlaylistForNowPlaying &&
                !settingsRepository.isOfflineModeEnabledSync()
            ) {
                val targetSongIds = pendingNowPlayingNewPlaylistSongId?.let { listOf(it) } ?: emptyList()
                isCreatingPlaylistForNowPlaying = true
                coroutineScope.launch {
                    var feedbackMessage: UiText? = null
                    try {
                        if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                        when (val result = playlistsRepository.createPlaylist(trimmedName, targetSongIds)) {
                            is SubsonicResult.Success -> {
                                if (targetSongIds.isNotEmpty()) {
                                    feedbackMessage = UiText.StringResource(
                                        resId = R.string.playlist_song_added,
                                        args = listOf(sanitizePlaylistNameUiText(trimmedName))
                                    )
                                }
                            }

                            is SubsonicResult.Failure -> {
                                if (!settingsRepository.isOfflineModeEnabledSync()) {
                                    feedbackMessage = ErrorMapper.formatError(result.error)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            feedbackMessage = ErrorMapper.formatError(e)
                        }
                    } finally {
                        pendingNowPlayingNewPlaylistSongId = null
                        isCreatingPlaylistForNowPlaying = false
                        isNowPlayingCreatePlaylistDialogOpen = false
                    }
                    feedbackMessage?.let { emitNowPlayingFeedback(it) }
                }
            }
        }
    }

    val observePlaylistsForNowPlaying: (Boolean) -> Flow<List<Playlist>> = remember(playlistsRepository) {
        { offline -> playlistsRepository.observePlaylists(offline) }
    }
    val observePlaylistIdsContainingSongForNowPlaying: (String) -> Flow<Set<String>> = remember(playlistsRepository) {
        { songId -> playlistsRepository.observePlaylistIdsContainingSong(songId) }
    }

    LaunchedEffect(isOfflineMode) {
        if (isOfflineMode) {
            syncPlaylistsJob?.cancel()
            syncPlaylistsJob = null
            isSyncingPlaylistsForNowPlaying = false
            isNowPlayingCreatePlaylistDialogOpen = false
            isCreatingPlaylistForNowPlaying = false
            pendingNowPlayingNewPlaylistSongId = null
        } else {
            favoritesRepository.loadFavorites()
        }
    }

    LaunchedEffect(pendingNotificationTarget) {
        when (pendingNotificationTarget) {
            null -> Unit

            MainActivity.NOTIFICATION_TARGET_DOWNLOADS -> {
                pendingExpandNowPlaying = false
                isNowPlayingExpanded = false
                if (navController.currentDestination?.route != Screen.Downloads.route) {
                    val poppedToDownloads = navController.popBackStack(
                        route = Screen.Downloads.route,
                        inclusive = false
                    )
                    if (!poppedToDownloads) {
                        navController.navigate(Screen.Downloads.route) {
                            launchSingleTop = true
                        }
                    }
                }
                currentOnNotificationTargetHandled()
            }

            MainActivity.NOTIFICATION_TARGET_NOW_PLAYING -> {
                if (navController.currentDestination?.route != Screen.Home.route) {
                    val poppedToHome = navController.popBackStack(
                        route = Screen.Home.route,
                        inclusive = false
                    )
                    if (!poppedToHome) {
                        navController.navigate(Screen.Home.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = false
                            }
                            launchSingleTop = true
                        }
                    }
                }
                if (hasCurrentSong) {
                    isNowPlayingExpanded = true
                    pendingExpandNowPlaying = false
                } else {
                    pendingExpandNowPlaying = true
                }
                currentOnNotificationTargetHandled()
            }

            else -> currentOnNotificationTargetHandled()
        }
    }

    LaunchedEffect(hasCurrentSong, pendingExpandNowPlaying) {
        if (hasCurrentSong) {
            hadActiveSongInSession = true
        }
        if (pendingExpandNowPlaying) {
            if (hasCurrentSong) {
                isNowPlayingExpanded = true
                pendingExpandNowPlaying = false
            } else {
                delay(NOTIFICATION_NOW_PLAYING_WAIT_DURATION)
                pendingExpandNowPlaying = false
            }
        } else if (!hasCurrentSong && isNowPlayingExpanded) {
            if (!hadActiveSongInSession) {
                delay(NOTIFICATION_NOW_PLAYING_WAIT_DURATION)
            }
            isNowPlayingExpanded = false
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val currentRoute = currentDestination?.route

    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                MainBottomBar(
                    currentRoute = currentRoute,
                    currentDestination = currentDestination,
                    playbackStateState = playbackStateState,
                    currentPositionMsState = currentPositionMsState,
                    starredSongIdsState = starredSongIdsState,
                    isOfflineMode = isOfflineMode,
                    onPlayPauseClick = playerController::togglePlayPause,
                    onExpandNowPlaying = { isNowPlayingExpanded = true },
                    onToggleFavorite = onToggleFavorite,
                    onSkipToQueueIndex = playerController::skipToQueueIndex,
                    onNavigateTab = { screen ->
                        if ((screen == Screen.Home) && (currentRoute == Screen.Home.route)) {
                            homeScrollToTopTrigger++
                        } else if ((screen == Screen.Library) &&
                            (currentRoute?.startsWith(LIBRARY_SUB_ROUTE_PREFIX) == true)
                        ) {
                            navController.popBackStack(Screen.Library.route, inclusive = false)
                        } else if (currentRoute != screen.route) {
                            navController.navigate(screen.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                NavHost(
                    navController = navController,
                    startDestination = Screen.Home.route,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = { fadeIn(animationSpec = tween(Motion.DURATION_MEDIUM)) },
                    exitTransition = { fadeOut(animationSpec = tween(Motion.DURATION_MEDIUM)) },
                    popEnterTransition = { fadeIn(animationSpec = tween(Motion.DURATION_MEDIUM)) },
                    popExitTransition = { fadeOut(animationSpec = tween(Motion.DURATION_MEDIUM)) }
                ) {
                    composable(Screen.Home.route) { backStackEntry ->
                        HomeScreen(
                            innerPadding = innerPadding,
                            onProfileClick = { navController.navigateIfResumed(backStackEntry, Screen.Settings.route) },
                            onDownloadsClick = {
                                navController.navigateIfResumed(backStackEntry, Screen.Downloads.route)
                            },
                            onAlbumClick = { albumId ->
                                navController.navigateToAlbumDetails(backStackEntry, albumId)
                            },
                            onArtistClick = { artistId ->
                                navController.navigateToArtistDetails(backStackEntry, artistId)
                            },
                            scrollToTopTrigger = homeScrollToTopTrigger
                        )
                    }
                    composable(
                        route = Screen.Library.route,
                        exitTransition = {
                            if (targetState.destination.route.isLibraryChildRoute()) {
                                slideOutLeft()
                            } else {
                                fadeOut(animationSpec = tween(Motion.DURATION_MEDIUM))
                            }
                        },
                        popEnterTransition = {
                            if (initialState.destination.route.isLibraryChildRoute()) {
                                slideInRight()
                            } else {
                                fadeIn(animationSpec = tween(Motion.DURATION_MEDIUM))
                            }
                        }
                    ) { backStackEntry ->
                        LibraryScreen(
                            innerPadding = innerPadding,
                            onCategoryClick = { destination ->
                                navController.navigateIfResumed(backStackEntry, destination.route)
                            }
                        )
                    }
                    composable(Screen.Search.route) { backStackEntry ->
                        SearchScreen(
                            innerPadding = innerPadding,
                            onAlbumClick = { albumId ->
                                navController.navigateToAlbumDetails(backStackEntry, albumId)
                            },
                            onArtistClick = { artistId ->
                                navController.navigateToArtistDetails(backStackEntry, artistId)
                            }
                        )
                    }

                    composable(
                        route = Screen.Settings.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        SettingsScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onLoggedOut = onLogout,
                            onDownloadsClick = {
                                navController.navigateIfResumed(backStackEntry, Screen.Downloads.route)
                            },
                            onManageDownloadsClick = {
                                navController.navigateIfResumed(backStackEntry, Screen.ManageDownloads.route)
                            },
                            onServerScanClick = {
                                navController.navigateIfResumed(backStackEntry, Screen.ServerScan.route)
                            }
                        )
                    }

                    composable(
                        route = Screen.ServerScan.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        ServerScanScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) }
                        )
                    }

                    composable(
                        route = Screen.Downloads.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        DownloadsScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onManageDownloadsClick = {
                                navController.navigateIfResumed(backStackEntry, Screen.ManageDownloads.route)
                            }
                        )
                    }

                    composable(
                        route = Screen.ManageDownloads.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        ManageDownloadsScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) }
                        )
                    }

                    composable(
                        route = Screen.Albums.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        AlbumsScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onAlbumClick = { albumId ->
                                navController.navigateToAlbumDetails(backStackEntry, albumId)
                            },
                            onArtistClick = { artistId ->
                                navController.navigateToArtistDetails(backStackEntry, artistId)
                            }
                        )
                    }

                    composable(
                        route = Screen.Artists.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        ArtistsScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onArtistClick = { artistId ->
                                navController.navigateToArtistDetails(backStackEntry, artistId)
                            }
                        )
                    }

                    composable(
                        route = Screen.Playlists.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        PlaylistsScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onPlaylistClick = { playlistId ->
                                navController.navigateToPlaylistDetails(backStackEntry, playlistId)
                            }
                        )
                    }

                    composable(
                        route = Screen.Favorites.route,
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        FavoritesScreen(
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onAlbumClick = { albumId ->
                                navController.navigateToAlbumDetails(backStackEntry, albumId)
                            },
                            onArtistClick = { artistId ->
                                navController.navigateToArtistDetails(backStackEntry, artistId)
                            }
                        )
                    }

                    composable(
                        route = Screen.AlbumDetails.route,
                        arguments = listOf(navArgument(Screen.AlbumDetails.ARG_ALBUM_ID) { type = NavType.StringType }),
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        val albumId = backStackEntry.arguments?.getString(Screen.AlbumDetails.ARG_ALBUM_ID) ?: ""
                        AlbumDetailsScreen(
                            albumId = albumId,
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onArtistClick = { artistId ->
                                navController.navigateToArtistDetails(backStackEntry, artistId)
                            }
                        )
                    }

                    composable(
                        route = Screen.ArtistDetails.route,
                        arguments = listOf(
                            navArgument(Screen.ArtistDetails.ARG_ARTIST_ID) {
                                type = NavType.StringType
                            }
                        ),
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        val artistId = backStackEntry.arguments?.getString(Screen.ArtistDetails.ARG_ARTIST_ID) ?: ""
                        ArtistDetailsScreen(
                            artistId = artistId,
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onAlbumClick = { albumId ->
                                navController.navigateToAlbumDetails(backStackEntry, albumId)
                            }
                        )
                    }

                    composable(
                        route = Screen.PlaylistDetails.route,
                        arguments = listOf(
                            navArgument(Screen.PlaylistDetails.ARG_PLAYLIST_ID) {
                                type = NavType.StringType
                            }
                        ),
                        enterTransition = { slideInLeft() },
                        exitTransition = { slideOutLeft() },
                        popEnterTransition = { slideInRight() },
                        popExitTransition = { slideOutRight() }
                    ) { backStackEntry ->
                        val playlistId =
                            backStackEntry.arguments?.getString(Screen.PlaylistDetails.ARG_PLAYLIST_ID) ?: ""
                        PlaylistDetailsScreen(
                            playlistId = playlistId,
                            innerPadding = innerPadding,
                            onBackClick = { navController.popBackIfResumed(backStackEntry) },
                            onAlbumClick = { albumId ->
                                navController.navigateToAlbumDetails(backStackEntry, albumId)
                            },
                            onArtistClick = { artistId ->
                                navController.navigateToArtistDetails(backStackEntry, artistId)
                            }
                        )
                    }
                }

                BackHandler(enabled = isNowPlayingExpanded) {
                    isNowPlayingExpanded = false
                }

                if (isNowPlayingExpanded && hasCurrentSong) {
                    NowPlayingScreenWrapper(
                        playbackStateState = playbackStateState,
                        currentPositionMsState = currentPositionMsState,
                        starredSongIdsState = starredSongIdsState,
                        isOfflineMode = isOfflineMode,
                        playerController = playerController,
                        snackbarEvents = nowPlayingSnackbarEvents,
                        isSyncingPlaylists = isSyncingPlaylistsForNowPlaying,
                        isCreatePlaylistDialogOpen = isNowPlayingCreatePlaylistDialogOpen,
                        isCreatingPlaylist = isCreatingPlaylistForNowPlaying,
                        observePlaylists = observePlaylistsForNowPlaying,
                        observePlaylistIdsContainingSong = observePlaylistIdsContainingSongForNowPlaying,
                        onSyncPlaylists = onSyncPlaylistsForNowPlaying,
                        onAddSongToPlaylist = onAddSongToPlaylistForNowPlaying,
                        onRemoveSongFromPlaylist = onRemoveSongFromPlaylistForNowPlaying,
                        onOpenCreatePlaylistDialog = onOpenCreatePlaylistDialogForNowPlaying,
                        onDismissCreatePlaylistDialog = onDismissCreatePlaylistDialogForNowPlaying,
                        onCreatePlaylist = onCreatePlaylistForNowPlaying,
                        onDismiss = { isNowPlayingExpanded = false },
                        onToggleFavorite = onToggleFavorite,
                        onArtistClick = { artistId ->
                            if (artistId.isNotBlank()) {
                                isNowPlayingExpanded = false
                                val currentArtistId = navBackStackEntry
                                    ?.arguments
                                    ?.getString(Screen.ArtistDetails.ARG_ARTIST_ID)
                                val isAlreadyViewingArtist = (currentRoute == Screen.ArtistDetails.route) &&
                                    (currentArtistId == artistId)
                                if (!isAlreadyViewingArtist) {
                                    navController.navigateToArtistDetails(navBackStackEntry, artistId)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Renders the shell bottom chrome containing the animated [MiniPlayer], the conditional
 * [NavigationBar], and the system navigation-bar inset spacer.
 *
 * @param currentRoute Current active destination route pattern.
 * @param currentDestination Current [NavDestination] for hierarchy selection matching.
 * @param playbackStateState Reactive [PlaybackState] holder isolated to avoid root recompositions.
 * @param currentPositionMsState High-frequency playback position holder in milliseconds.
 * @param starredSongIdsState Reactive set of starred song IDs.
 * @param isOfflineMode True when strict Offline Mode is enabled.
 * @param onPlayPauseClick Callback invoked when play/pause is tapped on the mini-player.
 * @param onExpandNowPlaying Callback invoked to expand the full-screen Now Playing sheet.
 * @param onToggleFavorite Callback invoked to toggle favorite state for a track.
 * @param onSkipToQueueIndex Callback invoked when swiping to a queue index on the mini-player.
 * @param onNavigateTab Callback invoked when tapping a bottom navigation item.
 * @param modifier The modifier to be applied to the bottom chrome container.
 */
@Composable
private fun MainBottomBar(
    currentRoute: String?,
    currentDestination: NavDestination?,
    playbackStateState: State<PlaybackState>,
    currentPositionMsState: State<Long>,
    starredSongIdsState: State<Set<String>>,
    isOfflineMode: Boolean,
    onPlayPauseClick: () -> Unit,
    onExpandNowPlaying: () -> Unit,
    onToggleFavorite: (Child) -> Unit,
    onSkipToQueueIndex: (Int) -> Unit,
    onNavigateTab: (Screen.BottomNavScreen) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentSong by remember(playbackStateState) {
        derivedStateOf { playbackStateState.value.currentSong }
    }
    val isPlaying by remember(playbackStateState) {
        derivedStateOf { playbackStateState.value.isPlaying }
    }
    val playWhenReady by remember(playbackStateState) {
        derivedStateOf { playbackStateState.value.playWhenReady }
    }
    val isBuffering by remember(playbackStateState) {
        derivedStateOf { playbackStateState.value.isBuffering }
    }
    val queue by remember(playbackStateState) {
        derivedStateOf { playbackStateState.value.queue }
    }
    val queueIndex by remember(playbackStateState) {
        derivedStateOf { playbackStateState.value.queueIndex }
    }
    val progressFractionProvider = remember(playbackStateState, currentPositionMsState) {
        {
            val duration = playbackStateState.value.durationMs
            if (duration > 0L) {
                (currentPositionMsState.value.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }

    var lastDisplayedSong by remember { mutableStateOf<Child?>(null) }
    SideEffect {
        if (currentSong != null) {
            lastDisplayedSong = currentSong
        }
    }
    LaunchedEffect(currentSong) {
        if (currentSong == null) {
            delay(Motion.DURATION_MEDIUM.milliseconds)
            lastDisplayedSong = null
        }
    }

    var lastIsBottomBarVisible by rememberSaveable { mutableStateOf(true) }
    val isBottomBarVisible = if (currentRoute == null) {
        lastIsBottomBarVisible
    } else {
        Screen.bottomNavItems.any { it.route == currentRoute }
    }
    SideEffect {
        if (currentRoute != null) {
            lastIsBottomBarVisible = isBottomBarVisible
        }
    }

    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        AnimatedVisibility(
            visible = currentSong != null,
            enter = slideInVertically(
                initialOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_ENTER
                )
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_ENTER
                )
            ),
            exit = slideOutVertically(
                targetOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_EXIT
                )
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_EXIT
                )
            )
        ) {
            (currentSong ?: lastDisplayedSong)?.let { song ->
                val isMiniPlayerPlaying = isPlaying || (playWhenReady && isBuffering)
                MiniPlayer(
                    song = song,
                    isPlaying = isMiniPlayerPlaying,
                    progressFractionProvider = progressFractionProvider,
                    onPlayPauseClick = {
                        if (currentSong != null) {
                            onPlayPauseClick()
                        }
                    },
                    onClick = {
                        if (currentSong != null) {
                            onExpandNowPlaying()
                        }
                    },
                    queue = queue,
                    queueIndex = queueIndex,
                    starredSongIds = starredSongIdsState.value,
                    isOfflineMode = isOfflineMode,
                    onToggleFavorite = { targetSong ->
                        if (currentSong != null) {
                            onToggleFavorite(targetSong)
                        }
                    },
                    onSkipToQueueIndex = { index ->
                        if (currentSong != null) {
                            onSkipToQueueIndex(index)
                        }
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = isBottomBarVisible,
            enter = expandVertically(
                expandFrom = Alignment.Bottom,
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_ENTER
                )
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_ENTER
                )
            ),
            exit = shrinkVertically(
                shrinkTowards = Alignment.Bottom,
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_EXIT
                )
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = Motion.DURATION_MEDIUM,
                    easing = Motion.EASING_EXIT
                )
            )
        ) {
            NavigationBar(
                modifier = Modifier.fillMaxWidth(),
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
            ) {
                Screen.bottomNavItems.forEach { screen ->
                    NavigationBarItem(
                        icon = { Icon(screen.icon, contentDescription = null) },
                        label = {
                            Text(
                                text = stringResource(screen.titleResId),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        selected = currentDestination?.hierarchy?.any { it.route == screen.route } == true,
                        onClick = { onNavigateTab(screen) }
                    )
                }
            }
        }

        val navBarContainerColor = NavigationBarDefaults.containerColor
        val subRouteBarColor = MaterialTheme.colorScheme.surfaceContainer
        val spacerColorState = animateColorAsState(
            targetValue = if (isBottomBarVisible) navBarContainerColor else subRouteBarColor,
            animationSpec = tween(durationMillis = Motion.DURATION_MEDIUM),
            label = SPACER_COLOR_ANIMATION_LABEL
        )

        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.navigationBars)
                .drawBehind { drawRect(spacerColorState.value) }
        )
    }
}

/**
 * Isolates [NowPlayingScreen] state reads from [MainShell] to prevent root recompositions
 * during high-frequency playback updates.
 *
 * @param playbackStateState Reactive [PlaybackState] holder.
 * @param currentPositionMsState High-frequency playback position holder in milliseconds.
 * @param starredSongIdsState Reactive set of starred song IDs.
 * @param isOfflineMode True when strict Offline Mode is enabled.
 * @param playerController Active [PlayerController] handling playback commands.
 * @param snackbarEvents Transient feedback messages emitted while Now Playing is expanded.
 * @param isSyncingPlaylists True while playlists are syncing from the Subsonic server.
 * @param isCreatePlaylistDialogOpen True when the create-playlist dialog is shown.
 * @param isCreatingPlaylist True while a create-playlist API request is running.
 * @param observePlaylists Provider for observing user playlists.
 * @param observePlaylistIdsContainingSong Provider for observing playlist IDs containing a song.
 * @param onSyncPlaylists Callback triggered to sync playlists when opening Add to Playlist.
 * @param onAddSongToPlaylist Callback triggered to add a song to a playlist.
 * @param onRemoveSongFromPlaylist Callback triggered to remove a song from a playlist.
 * @param onOpenCreatePlaylistDialog Callback triggered to open the create-playlist dialog.
 * @param onDismissCreatePlaylistDialog Callback triggered to dismiss the create-playlist dialog.
 * @param onCreatePlaylist Callback triggered to create a playlist.
 * @param onDismiss Callback invoked to close the Now Playing overlay.
 * @param onToggleFavorite Callback invoked to toggle favorite state for a track.
 * @param onArtistClick Callback invoked when user selects an artist from Now Playing.
 */
@Composable
private fun NowPlayingScreenWrapper(
    playbackStateState: State<PlaybackState>,
    currentPositionMsState: State<Long>,
    starredSongIdsState: State<Set<String>>,
    isOfflineMode: Boolean,
    playerController: PlayerController,
    snackbarEvents: Flow<UiText>,
    isSyncingPlaylists: Boolean,
    isCreatePlaylistDialogOpen: Boolean,
    isCreatingPlaylist: Boolean,
    observePlaylists: (Boolean) -> Flow<List<Playlist>>,
    observePlaylistIdsContainingSong: (String) -> Flow<Set<String>>,
    onSyncPlaylists: () -> Unit,
    onAddSongToPlaylist: (Playlist, String) -> Unit,
    onRemoveSongFromPlaylist: (String, String, String) -> Unit,
    onOpenCreatePlaylistDialog: (String?) -> Unit,
    onDismissCreatePlaylistDialog: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDismiss: () -> Unit,
    onToggleFavorite: (Child) -> Unit,
    onArtistClick: (String) -> Unit
) {
    NowPlayingScreen(
        playbackStateProvider = { playbackStateState.value },
        currentPositionMsProvider = { currentPositionMsState.value },
        onDismiss = onDismiss,
        onPlayPauseClick = playerController::togglePlayPause,
        onSkipNextClick = playerController::skipToNext,
        onSkipPreviousClick = playerController::skipToPrevious,
        onSeekTo = playerController::seekTo,
        onToggleShuffle = playerController::toggleShuffle,
        onToggleRepeat = playerController::toggleRepeat,
        onRemoveFromQueue = playerController::removeFromQueue,
        onClearQueue = playerController::stop,
        onPlayQueueItem = playerController::skipToQueueIndex,
        starredSongIds = starredSongIdsState.value,
        onToggleFavorite = onToggleFavorite,
        isOfflineMode = isOfflineMode,
        onArtistClick = onArtistClick,
        snackbarEvents = snackbarEvents,
        isSyncingPlaylists = isSyncingPlaylists,
        isCreatePlaylistDialogOpen = isCreatePlaylistDialogOpen,
        isCreatingPlaylist = isCreatingPlaylist,
        observePlaylists = observePlaylists,
        observePlaylistIdsContainingSong = observePlaylistIdsContainingSong,
        onSyncPlaylists = onSyncPlaylists,
        onAddSongToPlaylist = onAddSongToPlaylist,
        onRemoveSongFromPlaylist = onRemoveSongFromPlaylist,
        onOpenCreatePlaylistDialog = onOpenCreatePlaylistDialog,
        onDismissCreatePlaylistDialog = onDismissCreatePlaylistDialog,
        onCreatePlaylist = onCreatePlaylist
    )
}

/**
 * Formats [rawName] for snackbar display, falling back to [R.string.unknown_title] if blank.
 */
private fun sanitizePlaylistNameUiText(rawName: String): UiText {
    val cleanName = rawName.sanitizeForUi("")
    return if (cleanName.isNotEmpty()) {
        UiText.DynamicString(cleanName)
    } else {
        UiText.StringResource(R.string.unknown_title)
    }
}

/** Returns true if the route belongs to a Library child or Downloads screen. */
private fun String?.isLibraryChildRoute(): Boolean = (this != null) &&
    (startsWith(LIBRARY_SUB_ROUTE_PREFIX) || (this == Screen.Downloads.route))

/**
 * Navigates to [route] only when [entry] is at least [Lifecycle.State.RESUMED] (if provided)
 * and [route] is non-blank, preventing duplicate destinations on rapid double-taps.
 */
private fun NavHostController.navigateIfResumed(entry: NavBackStackEntry?, route: String, singleTop: Boolean = true) {
    val isResumed = entry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true
    if (isResumed && route.isNotBlank()) {
        navigate(route) {
            launchSingleTop = singleTop
        }
    }
}

/**
 * Navigates to album details only when [albumId] is non-blank and [entry] is resumed.
 */
private fun NavHostController.navigateToAlbumDetails(entry: NavBackStackEntry?, albumId: String) {
    if (albumId.isNotBlank()) {
        navigateIfResumed(entry, Screen.AlbumDetails.createRoute(albumId), singleTop = false)
    }
}

/**
 * Navigates to artist details only when [artistId] is non-blank and [entry] is resumed.
 */
private fun NavHostController.navigateToArtistDetails(entry: NavBackStackEntry?, artistId: String) {
    if (artistId.isNotBlank()) {
        navigateIfResumed(entry, Screen.ArtistDetails.createRoute(artistId), singleTop = false)
    }
}

/**
 * Navigates to playlist details only when [playlistId] is non-blank and [entry] is resumed.
 */
private fun NavHostController.navigateToPlaylistDetails(entry: NavBackStackEntry?, playlistId: String) {
    if (playlistId.isNotBlank()) {
        navigateIfResumed(entry, Screen.PlaylistDetails.createRoute(playlistId), singleTop = false)
    }
}

/**
 * Pops the back stack only when [entry] is at least [Lifecycle.State.RESUMED] and a previous
 * destination exists, preventing rapid double-taps from emptying the navigation graph.
 */
private fun NavHostController.popBackIfResumed(entry: NavBackStackEntry) {
    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && (previousBackStackEntry != null)) {
        popBackStack()
    }
}

/** Helper extension creating slide-into-container toward left (entering from right) + fade-in spec. */
private fun AnimatedContentTransitionScope<*>.slideInLeft() = slideIntoContainer(
    towards = AnimatedContentTransitionScope.SlideDirection.Left,
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_EMPHASIZED
    )
) + fadeIn(
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_ENTER
    )
)

/** Helper extension creating slide out to left + fade out animation spec. */
private fun AnimatedContentTransitionScope<*>.slideOutLeft() = slideOutOfContainer(
    towards = AnimatedContentTransitionScope.SlideDirection.Left,
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_EMPHASIZED
    )
) + fadeOut(
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_EXIT
    )
)

/** Helper extension creating slide-into-container toward right (entering from left) + fade-in spec. */
private fun AnimatedContentTransitionScope<*>.slideInRight() = slideIntoContainer(
    towards = AnimatedContentTransitionScope.SlideDirection.Right,
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_EMPHASIZED
    )
) + fadeIn(
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_ENTER
    )
)

/** Helper extension creating slide out to right + fade out animation spec. */
private fun AnimatedContentTransitionScope<*>.slideOutRight() = slideOutOfContainer(
    towards = AnimatedContentTransitionScope.SlideDirection.Right,
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_EMPHASIZED
    )
) + fadeOut(
    animationSpec = tween(
        durationMillis = Motion.DURATION_MEDIUM,
        easing = Motion.EASING_EXIT
    )
)
