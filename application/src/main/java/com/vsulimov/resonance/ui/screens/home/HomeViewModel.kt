package com.vsulimov.resonance.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.lists.AlbumListType
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.data.credentials.CredentialsRepository
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.player.PlayerController
import java.util.Calendar
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel responsible for managing the Home screen state, discovery carousels,
 * shuffle-all playback, and reactive download/favorite indicators.
 *
 * @property credentialsRepository Repository providing the current authenticated session credentials.
 * @property settingsRepository Repository managing offline mode and download queue pause flags.
 * @property offlineRepository Repository providing reactive offline album and playlist data from Room.
 * @property downloadRepository Repository exposing active download task counts and queue building state.
 * @property getSubsonicClient Provider returning the active [SubsonicClient], or `null` if unauthenticated.
 * @property playerController Controller used to enqueue and start playback.
 * @property favoritesRepository Repository managing starred albums across online screens.
 * @property database Main Room database used to resolve per-album song download statuses.
 */
class HomeViewModel(
    private val credentialsRepository: CredentialsRepository,
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val getSubsonicClient: () -> SubsonicClient?,
    private val playerController: PlayerController,
    private val favoritesRepository: FavoritesRepository,
    private val database: ResonanceDatabase
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())

    /** The UI state of the home screen, including carousels data. */
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _albumDownloadStates = MutableStateFlow<Map<String, AlbumDownloadState>>(emptyMap())

    /** Download status and local-track availability per displayed album ID. */
    val albumDownloadStates: StateFlow<Map<String, AlbumDownloadState>> = _albumDownloadStates.asStateFlow()

    private val _errorEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 1)

    /** One-shot localized error events surfaced via transient snackbars. */
    val errorEvents: SharedFlow<UiText> = _errorEvents.asSharedFlow()

    /** Exposes starred album IDs set for instant UI state checks. */
    val starredAlbumIds: StateFlow<Set<String>> = favoritesRepository.starredAlbumIds

    private var loadJob: Job? = null
    private var syncPlaylistsJob: Job? = null
    private var shuffleJob: Job? = null

    init {
        observeSettings()
        observeDownloadTasks()
        observeFavorites()
        observeAlbumDownloadStates()
    }

    /**
     * Ensures persistent settings and credentials are loaded on [Dispatchers.IO] before observing
     * offline mode changes and triggering home screen refreshes.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            credentialsRepository.ensureLoaded()
            settingsRepository.isOfflineModeEnabledState.collect {
                loadData()
            }
        }
    }

    /**
     * Enables strict offline mode and reloads home screen data from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads home screen data from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Calculates the appropriate greeting part (morning, afternoon, etc.) based on the device time.
     *
     * @return The [TimeOfDay] bucket corresponding to the current local hour.
     */
    fun getGreetingTimeOfDay(): TimeOfDay = when (Calendar.getInstance()[Calendar.HOUR_OF_DAY]) {
        in MORNING_START_HOUR..MORNING_END_HOUR -> TimeOfDay.MORNING
        in AFTERNOON_START_HOUR..AFTERNOON_END_HOUR -> TimeOfDay.AFTERNOON
        in EVENING_START_HOUR..EVENING_END_HOUR -> TimeOfDay.EVENING
        else -> TimeOfDay.NIGHT
    }

    /**
     * Loads or refreshes the data for the Home screen, parallelizing the requests.
     *
     * @param isPullToRefresh True if triggered by user pull gesture.
     */
    fun loadData(isPullToRefresh: Boolean = false) {
        loadJob?.cancel()
        val startMark = TimeSource.Monotonic.markNow()

        loadJob = viewModelScope.launch {
            settingsRepository.ensureLoaded()
            credentialsRepository.ensureLoaded()

            val isOffline = settingsRepository.isOfflineModeEnabledState.value
            val creds = credentialsRepository.getCredentials()
            if (creds == null) {
                _uiState.update {
                    it.copy(
                        isOfflineMode = isOffline,
                        isLoading = false,
                        isRefreshing = false,
                        error = null
                    )
                }
                return@launch
            }

            if (isPullToRefresh) {
                _uiState.update {
                    it.copy(
                        username = creds.username,
                        isOfflineMode = isOffline,
                        isRefreshing = true,
                        error = null
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        username = creds.username,
                        isOfflineMode = isOffline,
                        isLoading = true,
                        isRefreshing = false,
                        error = null
                    )
                }
            }

            if (isOffline) {
                syncPlaylistsJob?.cancel()
                shuffleJob?.cancel()
                loadOfflineData(creds.username)
                return@launch
            }

            val client = getSubsonicClient()
            if (client == null) {
                _uiState.update {
                    it.copy(
                        isOfflineMode = false,
                        isLoading = false,
                        isRefreshing = false,
                        error = null
                    )
                }
                return@launch
            }

            if (syncPlaylistsJob?.isActive != true) {
                syncPlaylistsJob = viewModelScope.launch {
                    offlineRepository.syncPlaylistsGraph(getSubsonicClient)
                }
            }

            loadOnlineData(
                client = client,
                username = creds.username,
                isPullToRefresh = isPullToRefresh,
                startMark = startMark
            )
        }
    }

    /**
     * Toggles favorite status for an album and surfaces any server failure via [errorEvents].
     *
     * @param albumId Unique album ID.
     */
    fun toggleAlbumFavorite(albumId: String) {
        viewModelScope.launch {
            favoritesRepository.toggleAlbumFavorite(albumId).onFailure { error ->
                _errorEvents.tryEmit(ErrorMapper.formatError(error))
            }
        }
    }

    /**
     * Enqueues all tracks of [albumId] for offline download when online mode is active.
     *
     * @param albumId Unique album ID.
     */
    fun downloadAlbum(albumId: String) {
        if (albumId.isBlank()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueueAlbum(albumId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errorEvents.tryEmit(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Deletes all downloaded tracks and tasks associated with [albumId] from offline storage.
     *
     * @param albumId Unique album ID.
     */
    fun deleteDownloadedAlbum(albumId: String) {
        if (albumId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedAlbum(albumId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errorEvents.tryEmit(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Triggers the "Shuffle All" action by fetching random songs from server or local storage in offline mode.
     * Ignores rapid duplicate invocations while an active shuffle request is running.
     */
    fun shuffleAll() {
        if (shuffleJob?.isActive == true) return
        shuffleJob = viewModelScope.launch {
            settingsRepository.ensureLoaded()
            if (settingsRepository.isOfflineModeEnabledState.value) {
                val songs = withContext(Dispatchers.Default) {
                    offlineRepository.observeAllDownloadedSongs().first().shuffled()
                }
                if (songs.isNotEmpty() && settingsRepository.isOfflineModeEnabledState.value) {
                    playerController.playQueue(songs, startIndex = 0)
                }
                return@launch
            }

            val client = getSubsonicClient() ?: return@launch
            try {
                val result = withContext(Dispatchers.IO) {
                    client.getRandomSongs(size = SHUFFLE_ALL_SONGS_LIMIT)
                }
                if (settingsRepository.isOfflineModeEnabledState.value) return@launch
                when (result) {
                    is SubsonicResult.Success -> {
                        if (result.data.songs.isNotEmpty()) {
                            playerController.playQueue(result.data.songs, startIndex = 0)
                        }
                    }

                    is SubsonicResult.Failure -> {
                        _errorEvents.tryEmit(ErrorMapper.formatError(result.error))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errorEvents.tryEmit(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Observes strictly downloaded offline albums and starred albums on [Dispatchers.Default].
     */
    private suspend fun loadOfflineData(username: String) {
        combine(
            offlineRepository.observeAllAlbums(),
            offlineRepository.observeStarredAlbums()
        ) { albums, starred ->
            albums to starred
        }.distinctUntilChanged()
            .map { (albums, starred) ->
                OfflineHomeSections(
                    recentlyAdded = albums.take(Constants.HOME_CAROUSEL_ITEM_COUNT),
                    recentlyPlayed = emptyList(),
                    mostPlayed = emptyList(),
                    randomAlbums = if (albums.size > 1) {
                        albums.shuffled().take(Constants.HOME_CAROUSEL_ITEM_COUNT)
                    } else {
                        emptyList()
                    },
                    starredAlbums = starred.take(Constants.HOME_CAROUSEL_ITEM_COUNT)
                )
            }
            .flowOn(Dispatchers.Default)
            .collect { sections ->
                _uiState.update {
                    it.copy(
                        username = username,
                        isLoading = false,
                        isRefreshing = false,
                        isOfflineMode = true,
                        recentlyAdded = sections.recentlyAdded,
                        recentlyPlayed = sections.recentlyPlayed,
                        mostPlayed = sections.mostPlayed,
                        randomAlbums = sections.randomAlbums,
                        starredAlbums = sections.starredAlbums,
                        error = null
                    )
                }
            }
    }

    /**
     * Fetches all five home carousels concurrently from [client] on [Dispatchers.IO],
     * sanitizing album IDs and preserving existing content when a pull-to-refresh fails.
     */
    private suspend fun loadOnlineData(
        client: SubsonicClient,
        username: String,
        isPullToRefresh: Boolean,
        startMark: TimeMark
    ) {
        try {
            val fetchOutcome = withContext(Dispatchers.IO) {
                val recentDef = async {
                    client.getAlbumList(AlbumListType.NEWEST, size = Constants.HOME_CAROUSEL_ITEM_COUNT)
                }
                val playedDef = async {
                    client.getAlbumList(AlbumListType.RECENT, size = Constants.HOME_CAROUSEL_ITEM_COUNT)
                }
                val frequentDef = async {
                    client.getAlbumList(AlbumListType.FREQUENT, size = Constants.HOME_CAROUSEL_ITEM_COUNT)
                }
                val randomDef = async {
                    client.getAlbumList(AlbumListType.RANDOM, size = Constants.HOME_CAROUSEL_ITEM_COUNT)
                }
                val starredDef = async {
                    client.getAlbumList(AlbumListType.STARRED, size = Constants.HOME_CAROUSEL_ITEM_COUNT)
                }

                val recentRes = recentDef.await()
                val playedRes = playedDef.await()
                val frequentRes = frequentDef.await()
                val randomRes = randomDef.await()
                val starredRes = starredDef.await()

                val allFailed = (recentRes is SubsonicResult.Failure) &&
                    (playedRes is SubsonicResult.Failure) &&
                    (frequentRes is SubsonicResult.Failure) &&
                    (randomRes is SubsonicResult.Failure) &&
                    (starredRes is SubsonicResult.Failure)

                val failureError = if (allFailed) ErrorMapper.formatError(recentRes.error) else null

                OnlineFetchOutcome(
                    recent = if (recentRes is SubsonicResult.Success) {
                        recentRes.data.albums.sanitizeAlbums()
                    } else {
                        emptyList()
                    },
                    played = if (playedRes is SubsonicResult.Success) {
                        playedRes.data.albums.sanitizeAlbums()
                    } else {
                        emptyList()
                    },
                    frequent = if (frequentRes is SubsonicResult.Success) {
                        frequentRes.data.albums.sanitizeAlbums()
                    } else {
                        emptyList()
                    },
                    random = if (randomRes is SubsonicResult.Success) {
                        randomRes.data.albums.sanitizeAlbums()
                    } else {
                        emptyList()
                    },
                    starred = if (starredRes is SubsonicResult.Success) {
                        starredRes.data.albums.sanitizeAlbums()
                    } else {
                        emptyList()
                    },
                    allFailedError = failureError
                )
            }

            if (isPullToRefresh) {
                ensureMinRefreshDuration(startMark)
            }

            val allFailedError = fetchOutcome.allFailedError
            if (allFailedError != null) {
                applyOnlineFailure(
                    username = username,
                    isPullToRefresh = isPullToRefresh,
                    formattedError = allFailedError
                )
                return
            }

            _uiState.update {
                it.copy(
                    username = username,
                    isLoading = false,
                    isRefreshing = false,
                    isOfflineMode = false,
                    recentlyAdded = fetchOutcome.recent,
                    recentlyPlayed = fetchOutcome.played,
                    mostPlayed = fetchOutcome.frequent,
                    randomAlbums = fetchOutcome.random,
                    starredAlbums = fetchOutcome.starred,
                    error = null
                )
            }
            favoritesRepository.registerStarredAlbums(fetchOutcome.starred.map { it.id })
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (isPullToRefresh) {
                ensureMinRefreshDuration(startMark)
            }
            applyOnlineFailure(
                username = username,
                isPullToRefresh = isPullToRefresh,
                formattedError = ErrorMapper.formatError(e)
            )
        }
    }

    /**
     * Applies consistent failure handling for both Subsonic API errors and unexpected exceptions.
     * Preserves visible carousels and emits a transient snackbar during pull-to-refresh when
     * content is already displayed, or transitions to [HomeUiState.error] otherwise.
     */
    private fun applyOnlineFailure(username: String, isPullToRefresh: Boolean, formattedError: UiText) {
        val preserveExistingContent = isPullToRefresh && _uiState.value.hasCarouselContent()
        if (preserveExistingContent) {
            _uiState.update {
                it.copy(
                    username = username,
                    isLoading = false,
                    isRefreshing = false,
                    isOfflineMode = false,
                    error = null
                )
            }
            _errorEvents.tryEmit(formattedError)
        } else {
            _uiState.update {
                it.copy(
                    username = username,
                    isLoading = false,
                    isRefreshing = false,
                    isOfflineMode = false,
                    recentlyAdded = emptyList(),
                    recentlyPlayed = emptyList(),
                    mostPlayed = emptyList(),
                    randomAlbums = emptyList(),
                    starredAlbums = emptyList(),
                    error = formattedError
                )
            }
        }
    }

    /**
     * Observes active download count, queue resolution state, and pause state with deduplication.
     */
    private fun observeDownloadTasks() {
        viewModelScope.launch {
            combine(
                downloadRepository.observeActiveTaskCount(),
                downloadRepository.isBuildingQueueState,
                settingsRepository.isDownloadQueuePausedState
            ) { activeTaskCount, isBuilding, isPaused ->
                val hasActive = isBuilding || activeTaskCount > 0
                hasActive to isPaused
            }.distinctUntilChanged().collect { (hasActive, isPaused) ->
                _uiState.update {
                    it.copy(
                        hasActiveDownloads = hasActive,
                        isDownloadQueuePaused = isPaused
                    )
                }
            }
        }
    }

    /**
     * Observes download statuses and local song availability for all albums displayed on Home,
     * computing results off the main thread without forcing full-screen recompositions.
     */
    private fun observeAlbumDownloadStates() {
        viewModelScope.launch {
            val displayedAlbumsFlow = _uiState.map { state ->
                buildMap {
                    for (album in state.recentlyAdded) putIfAbsent(album.id, album)
                    for (album in state.recentlyPlayed) putIfAbsent(album.id, album)
                    for (album in state.mostPlayed) putIfAbsent(album.id, album)
                    for (album in state.randomAlbums) putIfAbsent(album.id, album)
                    for (album in state.starredAlbums) putIfAbsent(album.id, album)
                }
            }.distinctUntilChanged()

            combine(
                displayedAlbumsFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { albumsById, downloadTasks, downloadedSongIds ->
                if (albumsById.isEmpty()) return@combine emptyMap()
                withContext(Dispatchers.IO) {
                    val albumIds = albumsById.keys.toList()
                    val dbSongsMap = database.songDao()
                        .getSongsByAlbumIds(albumIds)
                        .groupBy { it.albumId }
                    val tasksBySongId = downloadTasks.associateBy { it.songId }

                    buildMap(albumsById.size) {
                        for ((albumId, album) in albumsById) {
                            val dbSongs = dbSongsMap[albumId].orEmpty()
                            val songIds = when {
                                album.songs.isNotEmpty() && dbSongs.isEmpty() -> album.songs.map { it.id }

                                album.songs.isEmpty() -> dbSongs.map { it.id }

                                else -> (album.songs.asSequence().map { it.id } + dbSongs.asSequence().map { it.id })
                                    .distinct()
                                    .toList()
                            }
                            val status = DownloadUtils.resolveCollectionDownloadStatus(
                                songIds = songIds,
                                tasksBySongId = tasksBySongId,
                                downloadedSongIds = downloadedSongIds,
                                expectedTotalCount = album.songCount ?: album.songs.size
                            )
                            val hasDownloadedOrActive = DownloadUtils.hasDownloadedOrActiveSongs(
                                songIds = songIds,
                                tasksBySongId = tasksBySongId,
                                downloadedSongIds = downloadedSongIds
                            )
                            put(
                                albumId,
                                AlbumDownloadState(
                                    status = status,
                                    hasDownloadedOrActiveSongs = hasDownloadedOrActive
                                )
                            )
                        }
                    }
                }
            }.flowOn(Dispatchers.Default).collect { states ->
                _albumDownloadStates.value = states
            }
        }
    }

    /**
     * Observes online starred album ID changes using set-delta diffs and cancellable `collectLatest`
     * so toggling into Offline Mode cancels any pending metadata request and single-album favorites
     * update the Home carousel with at most one network call.
     */
    private fun observeFavorites() {
        viewModelScope.launch {
            var previousStarredIds: Set<String>? = null
            combine(
                settingsRepository.isOfflineModeEnabledState,
                favoritesRepository.starredAlbumIds
            ) { isOffline, starredIds ->
                isOffline to starredIds
            }.distinctUntilChanged().collectLatest { (isOffline, starredIds) ->
                if (isOffline) {
                    previousStarredIds = null
                    return@collectLatest
                }

                val previous = previousStarredIds
                if (previous == null) {
                    previousStarredIds = starredIds
                    return@collectLatest
                }

                val removedIds = previous - starredIds
                if (removedIds.isNotEmpty()) {
                    _uiState.update { state ->
                        if (state.isOfflineMode) {
                            state
                        } else {
                            state.copy(starredAlbums = state.starredAlbums.filter { it.id !in removedIds })
                        }
                    }
                }

                val addedIds = starredIds - previous
                if (addedIds.isNotEmpty()) {
                    val currentState = _uiState.value
                    val currentStarredIdSet = currentState.starredAlbums.mapTo(HashSet()) { it.id }
                    val missingAddedIds = addedIds.filter { it !in currentStarredIdSet }

                    if (missingAddedIds.size == 1) {
                        val targetId = missingAddedIds.first()
                        val resolvedAlbum = findAlbumInCarousels(currentState, targetId)
                            ?: fetchSingleAlbumIfOnline(targetId)
                        if (resolvedAlbum != null) {
                            _uiState.update { state ->
                                if (state.isOfflineMode || targetId !in favoritesRepository.starredAlbumIds.value) {
                                    state
                                } else {
                                    val updated = (listOf(resolvedAlbum) + state.starredAlbums)
                                        .distinctBy { it.id }
                                        .take(Constants.HOME_CAROUSEL_ITEM_COUNT)
                                    state.copy(starredAlbums = updated)
                                }
                            }
                        }
                    } else if (
                        missingAddedIds.size > 1 &&
                        !currentState.isLoading &&
                        currentState.starredAlbums.size < Constants.HOME_CAROUSEL_ITEM_COUNT
                    ) {
                        val refreshedStarred = fetchStarredAlbumsIfOnline()
                        if (refreshedStarred != null) {
                            _uiState.update { state ->
                                if (state.isOfflineMode) {
                                    state
                                } else {
                                    state.copy(starredAlbums = refreshedStarred)
                                }
                            }
                        }
                    }
                }

                previousStarredIds = starredIds
            }
        }
    }

    /**
     * Searches already-loaded Home carousels for an album matching [albumId] without network I/O.
     */
    private fun findAlbumInCarousels(state: HomeUiState, albumId: String): Album? =
        state.recentlyAdded.firstOrNull { it.id == albumId }
            ?: state.recentlyPlayed.firstOrNull { it.id == albumId }
            ?: state.mostPlayed.firstOrNull { it.id == albumId }
            ?: state.randomAlbums.firstOrNull { it.id == albumId }

    /**
     * Fetches a single [Album] from the server on [Dispatchers.IO] when online mode is active.
     */
    private suspend fun fetchSingleAlbumIfOnline(albumId: String): Album? {
        if (settingsRepository.isOfflineModeEnabledSync()) return null
        val client = getSubsonicClient() ?: return null
        return try {
            val result = withContext(Dispatchers.IO) { client.getAlbum(albumId) }
            if (result is SubsonicResult.Success && result.data.album.id.isNotBlank()) {
                result.data.album
            } else {
                null
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
    }

    /**
     * Fetches the top starred albums carousel from the server on [Dispatchers.IO] when online mode is active.
     */
    private suspend fun fetchStarredAlbumsIfOnline(): List<Album>? {
        if (settingsRepository.isOfflineModeEnabledSync()) return null
        val client = getSubsonicClient() ?: return null
        return try {
            val result = withContext(Dispatchers.IO) {
                client.getAlbumList(AlbumListType.STARRED, size = Constants.HOME_CAROUSEL_ITEM_COUNT)
            }
            if (result is SubsonicResult.Success) {
                result.data.albums.sanitizeAlbums()
            } else {
                null
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
    }

    /**
     * Delays until [MIN_PULL_TO_REFRESH_DURATION_MS] has elapsed since [startMark] so the refresh
     * indicator does not flicker on fast responses.
     */
    private suspend fun ensureMinRefreshDuration(startMark: TimeMark) {
        val elapsed = startMark.elapsedNow()
        val minDuration = MIN_PULL_TO_REFRESH_DURATION_MS.milliseconds
        if (elapsed < minDuration) {
            delay(minDuration - elapsed)
        }
    }

    /**
     * Filters out albums with blank IDs and removes duplicates while preserving order.
     */
    private fun List<Album>.sanitizeAlbums(): List<Album> = buildList(size) {
        val seenIds = HashSet<String>(this@sanitizeAlbums.size)
        for (album in this@sanitizeAlbums) {
            if ((album.id.isNotBlank()) && seenIds.add(album.id)) {
                add(album)
            }
        }
    }

    /**
     * Returns true if at least one Home carousel currently holds items.
     */
    private fun HomeUiState.hasCarouselContent(): Boolean = recentlyAdded.isNotEmpty() ||
        recentlyPlayed.isNotEmpty() ||
        mostPlayed.isNotEmpty() ||
        randomAlbums.isNotEmpty() ||
        starredAlbums.isNotEmpty()

    /** Snapshot of pre-sliced Home carousels generated off the main thread in offline mode. */
    private data class OfflineHomeSections(
        val recentlyAdded: List<Album>,
        val recentlyPlayed: List<Album>,
        val mostPlayed: List<Album>,
        val randomAlbums: List<Album>,
        val starredAlbums: List<Album>
    )

    /** Result bundle from parallel online carousel fetches. */
    private data class OnlineFetchOutcome(
        val recent: List<Album>,
        val played: List<Album>,
        val frequent: List<Album>,
        val random: List<Album>,
        val starred: List<Album>,
        val allFailedError: UiText?
    )

    /** Constants and factory for [HomeViewModel]. */
    companion object {
        private const val MIN_PULL_TO_REFRESH_DURATION_MS = 500L
        private const val SHUFFLE_ALL_SONGS_LIMIT = 50
        private const val MORNING_START_HOUR = 5
        private const val MORNING_END_HOUR = 11
        private const val AFTERNOON_START_HOUR = 12
        private const val AFTERNOON_END_HOUR = 16
        private const val EVENING_START_HOUR = 17
        private const val EVENING_END_HOUR = 22

        /**
         * Returns a [ViewModelProvider.Factory] for [HomeViewModel].
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                HomeViewModel(
                    credentialsRepository = appContainer.credentialsRepository,
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    downloadRepository = appContainer.downloadRepository,
                    getSubsonicClient = { appContainer.getAuthenticatedSubsonicClient() },
                    playerController = appContainer.playerController,
                    favoritesRepository = appContainer.favoritesRepository,
                    database = appContainer.database
                )
            }
        }
    }
}
