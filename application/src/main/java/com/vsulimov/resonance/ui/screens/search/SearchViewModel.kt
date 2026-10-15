package com.vsulimov.resonance.ui.screens.search

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.di.AppContainer
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.domain.repository.PlaylistsRepository
import com.vsulimov.resonance.player.PlayerController
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Logcat tag for [SearchViewModel]. */
private const val TAG = "SearchViewModel"

/** Delay in milliseconds before executing a search request after user input changes. */
private const val SEARCH_DEBOUNCE_MS = 300L

/** Maximum number of results requested per category from the Subsonic server. */
private const val SEARCH_RESULT_LIMIT = 30

/** Timeout in milliseconds to keep shared playlist flows active after UI subscription stops. */
private const val FLOW_STOP_TIMEOUT_MS = 5_000L

/**
 * ViewModel responsible for managing search input, debounced server/offline queries, download
 * status resolution, playback triggers, and track/playlist mutations on the Search screen.
 *
 * @property settingsRepository Repository for checking offline mode and download queue pause state.
 * @property offlineRepository Repository for querying offline Room search results and downloaded songs.
 * @property downloadRepository Repository for observing and managing track downloads.
 * @property favoritesRepository Repository for managing and observing starred status state.
 * @property playlistsRepository Repository for playlist observation and mutations.
 * @property database Main Room database for reading album track metadata.
 * @property playerController Audio playback controller used to start and enqueue playback.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val favoritesRepository: FavoritesRepository,
    private val playlistsRepository: PlaylistsRepository,
    private val database: ResonanceDatabase,
    private val playerController: PlayerController,
    private val getSubsonicClient: () -> SubsonicClient?
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())

    /** Exposes immutable UI state for the Search screen. */
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private val _songTasksById = MutableStateFlow<Map<String, DownloadTaskEntity>>(emptyMap())

    /** Exposes simplified download tasks keyed by song ID for displayed search result songs. */
    val songTasksById: StateFlow<Map<String, DownloadTaskEntity>> = _songTasksById.asStateFlow()

    private val _downloadedSongIds = MutableStateFlow<Set<String>>(emptySet())

    /** Exposes the set of locally downloaded song IDs among displayed search result songs. */
    val downloadedSongIds: StateFlow<Set<String>> = _downloadedSongIds.asStateFlow()

    private val _albumDownloadStates = MutableStateFlow<Map<String, CollectionDownloadState>>(emptyMap())

    /** Exposes download statuses and local track availability per displayed album ID. */
    val albumDownloadStates: StateFlow<Map<String, CollectionDownloadState>> =
        _albumDownloadStates.asStateFlow()

    /** Observable set of starred song IDs managed by [favoritesRepository]. */
    val starredSongIds: StateFlow<Set<String>> = favoritesRepository.starredSongIds

    /** Observable list of user playlists available in online mode for "Add to Playlist". */
    val playlists: StateFlow<List<Playlist>> = flow {
        settingsRepository.ensureLoaded()
        emitAll(
            settingsRepository.isOfflineModeEnabledState.flatMapLatest { isOffline ->
                if (isOffline) {
                    flowOf(emptyList())
                } else {
                    playlistsRepository.observePlaylists(isOfflineMode = false)
                }
            }
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS),
        initialValue = emptyList()
    )

    private val _uiEvents = Channel<UiText>(Channel.BUFFERED)

    /** One-shot localized snackbar messages for feedback and mutation errors. */
    val uiEvents: Flow<UiText> = _uiEvents.receiveAsFlow()

    private val displayedAlbumsState =
        MutableStateFlow<Pair<List<Album>, Boolean>>(emptyList<Album>() to false)

    private var searchJob: Job? = null
    private var syncPlaylistsJob: Job? = null
    private var instantMixJob: Job? = null
    private var pendingNewPlaylistSongId: String? = null
    private var lastScheduledQuery: String? = null
    private val togglingFavoriteIds = HashSet<String>()

    init {
        observeSettings()
        observeSongDownloadStates()
        observeAlbumDownloadStates()
    }

    /**
     * Observes offline mode and download queue pause settings, restarting search only on
     * genuine online/offline transitions and cancelling online-only mutations on offline entry.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            var previousOfflineMode: Boolean? = null
            settingsRepository.isOfflineModeEnabledState.collect { isOffline ->
                if (isOffline) {
                    syncPlaylistsJob?.cancel()
                    instantMixJob?.cancel()
                    pendingNewPlaylistSongId = null
                    _uiState.update { currentState ->
                        currentState.copy(
                            isOfflineMode = true,
                            isGeneratingInstantMix = false,
                            isSyncingPlaylists = false,
                            isCreatePlaylistDialogOpen = false
                        )
                    }
                } else {
                    _uiState.update { it.copy(isOfflineMode = false) }
                }

                if (previousOfflineMode != null && previousOfflineMode != isOffline) {
                    restartSearchForModeChange(isOffline)
                }
                previousOfflineMode = isOffline
            }
        }
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            settingsRepository.isDownloadQueuePausedState.collect { isPaused ->
                _uiState.update { it.copy(isDownloadQueuePaused = isPaused) }
            }
        }
    }

    /**
     * Observes displayed song IDs, active download tasks, and downloaded song IDs on
     * [Dispatchers.Default] to keep per-song download state resolution off the main thread.
     */
    private fun observeSongDownloadStates() {
        viewModelScope.launch {
            val songIdsFlow = _uiState
                .map { state ->
                    if (state.songs.isEmpty()) {
                        emptySet()
                    } else {
                        state.songs.mapTo(HashSet(state.songs.size)) { it.id }
                    }
                }
                .distinctUntilChanged()

            combine(
                songIdsFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { songIds, allTasks, allDownloadedIds ->
                if (songIds.isEmpty()) {
                    emptyMap<String, DownloadTaskEntity>() to emptySet()
                } else {
                    val filteredTasks = buildMap {
                        for (task in allTasks) {
                            if (task.songId in songIds) {
                                put(task.songId, task)
                            }
                        }
                    }
                    val filteredDownloaded = buildSet {
                        for (id in allDownloadedIds) {
                            if (id in songIds) {
                                add(id)
                            }
                        }
                    }
                    filteredTasks to filteredDownloaded
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { (tasksMap, downloadedSet) ->
                _songTasksById.value = tasksMap
                _downloadedSongIds.value = downloadedSet
            }
        }
    }

    /**
     * Observes displayed search result albums, active download tasks, downloaded song IDs, and
     * Room album track metadata on [Dispatchers.Default] to resolve [CollectionDownloadState].
     */
    private fun observeAlbumDownloadStates() {
        viewModelScope.launch {
            combine(
                displayedAlbumsState,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { albumsPair, downloadTasks, downloadedSongIds ->
                Triple(albumsPair, downloadTasks, downloadedSongIds)
            }.mapLatest { (albumsPair, downloadTasks, downloadedSongIds) ->
                val (albums, isOfflineData) = albumsPair
                if (albums.isEmpty()) return@mapLatest emptyMap()

                if (isOfflineData) {
                    return@mapLatest buildMap(albums.size) {
                        for (album in albums) {
                            put(
                                album.id,
                                CollectionDownloadState(
                                    status = DownloadStatus.DOWNLOADED,
                                    hasDownloadedOrActiveSongs = true
                                )
                            )
                        }
                    }
                }

                if (downloadTasks.isEmpty() && downloadedSongIds.isEmpty()) {
                    return@mapLatest emptyMap()
                }

                val albumIds = albums.map { it.id }
                val dbSongsMap = withContext(Dispatchers.IO) {
                    database.songDao()
                        .getSongsByAlbumIds(albumIds)
                        .groupBy { it.albumId }
                }

                val tasksBySongId = downloadTasks.associateBy { it.songId }

                buildMap(albums.size) {
                    for (album in albums) {
                        val dbSongs = dbSongsMap[album.id].orEmpty()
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
                            album.id,
                            CollectionDownloadState(
                                status = status,
                                hasDownloadedOrActiveSongs = hasDownloadedOrActive
                            )
                        )
                    }
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { states ->
                _albumDownloadStates.value = states
            }
        }
    }

    /**
     * Updates active search query and triggers a debounced search request when the trimmed query changes.
     *
     * @param query The new search query string.
     */
    fun onSearchQueryChanged(query: String) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            searchJob?.cancel()
            lastScheduledQuery = null
            displayedAlbumsState.value = emptyList<Album>() to _uiState.value.isOfflineMode
            _uiState.update {
                it.copy(
                    searchQuery = "",
                    isLoading = false,
                    songs = emptyList(),
                    albums = emptyList(),
                    artists = emptyList(),
                    error = null
                )
            }
            return
        }

        val currentState = _uiState.value
        if (trimmedQuery == lastScheduledQuery && currentState.error == null) {
            if (query != currentState.searchQuery) {
                _uiState.update { it.copy(searchQuery = query) }
            }
            return
        }

        searchJob?.cancel()
        lastScheduledQuery = trimmedQuery
        _uiState.update {
            it.copy(
                searchQuery = query,
                isLoading = true,
                error = null
            )
        }

        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS.milliseconds)
            executeSearch(trimmedQuery)
        }
    }

    /** Clears active search query and resets search results. */
    fun clearQuery() {
        searchJob?.cancel()
        lastScheduledQuery = null
        displayedAlbumsState.value = emptyList<Album>() to _uiState.value.isOfflineMode
        _uiState.update {
            it.copy(
                searchQuery = "",
                isLoading = false,
                songs = emptyList(),
                albums = emptyList(),
                artists = emptyList(),
                error = null
            )
        }
    }

    /**
     * Updates active filter selection.
     *
     * @param filter The new filter to apply to search results.
     */
    fun selectFilter(filter: SearchFilter) {
        if (filter == _uiState.value.selectedFilter) return
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    /** Retries search for current active query while ignoring duplicate triggers during loading. */
    fun retry() {
        val currentState = _uiState.value
        if (currentState.isLoading) return
        val trimmedQuery = currentState.searchQuery.trim()
        if (trimmedQuery.isEmpty()) return
        searchJob?.cancel()
        lastScheduledQuery = trimmedQuery
        searchJob = viewModelScope.launch {
            executeSearch(trimmedQuery)
        }
    }

    /**
     * Cancels any active search job and re-executes the current query after an offline/online transition.
     */
    private fun restartSearchForModeChange(isOffline: Boolean) {
        searchJob?.cancel()
        val trimmedQuery = _uiState.value.searchQuery.trim()
        if (trimmedQuery.isEmpty()) {
            lastScheduledQuery = null
            displayedAlbumsState.value = emptyList<Album>() to isOffline
            _uiState.update {
                it.copy(
                    isLoading = false,
                    songs = emptyList(),
                    albums = emptyList(),
                    artists = emptyList(),
                    error = null
                )
            }
            return
        }

        lastScheduledQuery = trimmedQuery
        searchJob = viewModelScope.launch {
            executeSearch(trimmedQuery)
        }
    }

    /** Enables strict offline mode and re-executes search query locally. */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /** Disables strict offline mode and re-executes search query on server. */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Observes the set of playlist IDs currently containing [songId].
     *
     * @param songId Target song unique ID.
     * @return [Flow] emitting the set of containing playlist IDs.
     */
    fun observePlaylistIdsContainingSong(songId: String): Flow<Set<String>> =
        playlistsRepository.observePlaylistIdsContainingSong(songId)

    /**
     * Starts playback of [songs] beginning at [startIndex].
     *
     * @param songs Queue of tracks to play.
     * @param startIndex Zero-based starting track index.
     */
    fun playQueue(songs: List<Child>, startIndex: Int) {
        playerController.playQueue(songs, startIndex)
    }

    /**
     * Queues [song] to play immediately after the currently playing track.
     *
     * @param song Target [Child] song to queue next.
     */
    fun playNext(song: Child) {
        playerController.playNext(song)
    }

    /**
     * Appends [song] to the end of the active playback queue.
     *
     * @param song Target [Child] song to append.
     */
    fun addToQueue(song: Child) {
        playerController.addToQueue(song)
    }

    /**
     * Toggles the favorite (starred) status for a song when online mode is active.
     *
     * @param songId Target song unique ID.
     */
    fun toggleSongFavorite(songId: String) {
        if (songId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        if (!togglingFavoriteIds.add(songId)) return
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                favoritesRepository.toggleSongFavorite(songId).onFailure { error ->
                    if (!settingsRepository.isOfflineModeEnabledSync()) {
                        _uiEvents.trySend(ErrorMapper.formatError(error))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            } finally {
                togglingFavoriteIds.remove(songId)
            }
        }
    }

    /**
     * Enqueues a single [song] for offline download when online mode is active.
     *
     * @param song Target [Child] song to download.
     */
    fun downloadSong(song: Child) {
        if (song.id.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueueSong(song)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            }
        }
    }

    /**
     * Deletes a downloaded song from disk and Room metadata.
     *
     * @param songId Target song unique ID.
     */
    fun deleteDownloadedSong(songId: String) {
        if (songId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedSong(songId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiEvents.trySend(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Fetches similar songs for [song] and starts playback as an Instant Mix queue.
     *
     * @param song Seed [Child] song for the mix.
     */
    fun startInstantMix(song: Child) {
        if (
            song.id.isBlank() ||
            _uiState.value.isGeneratingInstantMix ||
            settingsRepository.isOfflineModeEnabledSync()
        ) {
            return
        }

        _uiState.update { it.copy(isGeneratingInstantMix = true) }
        instantMixJob?.cancel()
        instantMixJob = viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val client = withContext(Dispatchers.IO) { getSubsonicClient() }
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                if (client == null) {
                    _uiEvents.trySend(UiText.StringResource(R.string.error_user_not_authenticated))
                    return@launch
                }

                val result = withContext(Dispatchers.IO) {
                    if (settingsRepository.isOfflineModeEnabledSync()) return@withContext null
                    client.getSimilarSongs(song.id, count = Constants.INSTANT_MIX_TRACK_COUNT)
                } ?: return@launch
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                if (getSubsonicClient() !== client) return@launch

                when (result) {
                    is SubsonicResult.Success -> {
                        val similarSongs = result.data.songs.filter { it.id != song.id }
                        val queue = listOf(song) + similarSongs
                        playerController.playQueue(queue, 0)
                    }

                    is SubsonicResult.Failure -> {
                        _uiEvents.trySend(ErrorMapper.formatError(result.error))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            } finally {
                _uiState.update { it.copy(isGeneratingInstantMix = false) }
            }
        }
    }

    /**
     * Synchronizes playlist metadata and song membership when opening the Add-to-Playlist sheet.
     */
    fun syncPlaylistsForAddSheet() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        syncPlaylistsJob?.cancel()
        syncPlaylistsJob = viewModelScope.launch {
            _uiState.update { it.copy(isSyncingPlaylists = true) }
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                offlineRepository.syncPlaylistsGraph {
                    if (settingsRepository.isOfflineModeEnabledSync()) null else getSubsonicClient()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            } finally {
                _uiState.update { it.copy(isSyncingPlaylists = false) }
            }
        }
    }

    /**
     * Adds [songId] to [playlist] on the server and updates local cache, emitting snackbar feedback.
     *
     * @param playlist Target [Playlist] to modify.
     * @param songId Target song unique ID.
     */
    fun addSongToPlaylist(playlist: Playlist, songId: String) {
        if (playlist.id.isBlank() || songId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                when (val result = playlistsRepository.addSongToPlaylist(playlist.id, songId)) {
                    is SubsonicResult.Success -> {
                        _uiEvents.trySend(
                            UiText.StringResource(
                                resId = R.string.playlist_song_added,
                                args = listOf(sanitizePlaylistNameUiText(playlist.name))
                            )
                        )
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            _uiEvents.trySend(ErrorMapper.formatError(result.error))
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            }
        }
    }

    /**
     * Removes [songId] from the playlist identified by [playlistId] on the server and updates local cache,
     * emitting snackbar feedback.
     *
     * @param playlistId Target playlist unique ID.
     * @param playlistName Display name of the playlist for snackbar feedback.
     * @param songId Target song unique ID.
     */
    fun removeSongFromPlaylist(playlistId: String, playlistName: String, songId: String) {
        if (playlistId.isBlank() || songId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                when (val result = playlistsRepository.removeSongFromPlaylist(playlistId, songId)) {
                    is SubsonicResult.Success -> {
                        _uiEvents.trySend(
                            UiText.StringResource(
                                resId = R.string.playlist_song_removed,
                                args = listOf(sanitizePlaylistNameUiText(playlistName))
                            )
                        )
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            _uiEvents.trySend(ErrorMapper.formatError(result.error))
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            }
        }
    }

    /**
     * Opens the create playlist dialog idempotently while retaining [songId] for initial inclusion.
     *
     * @param songId Optional song ID to add to the newly created playlist.
     */
    fun openCreatePlaylistDialog(songId: String?) {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        pendingNewPlaylistSongId = songId?.takeIf { it.isNotBlank() }
        _uiState.update { currentState ->
            if (currentState.isCreatePlaylistDialogOpen) {
                currentState
            } else {
                currentState.copy(isCreatePlaylistDialogOpen = true)
            }
        }
    }

    /**
     * Dismisses the create playlist dialog idempotently unless a creation request is in progress.
     */
    fun dismissCreatePlaylistDialog() {
        if (_uiState.value.isCreatingPlaylist) return
        pendingNewPlaylistSongId = null
        _uiState.update { currentState ->
            if (!currentState.isCreatePlaylistDialogOpen) {
                currentState
            } else {
                currentState.copy(isCreatePlaylistDialogOpen = false)
            }
        }
    }

    /**
     * Creates a new playlist named [name] containing any retained target song ID and emits feedback.
     *
     * @param name Desired name for the new playlist.
     */
    fun createPlaylist(name: String) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty() || _uiState.value.isCreatingPlaylist ||
            settingsRepository.isOfflineModeEnabledSync()
        ) {
            return
        }

        val targetSongIds = pendingNewPlaylistSongId?.let { listOf(it) } ?: emptyList()
        _uiState.update { it.copy(isCreatingPlaylist = true) }

        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                when (val result = playlistsRepository.createPlaylist(trimmedName, targetSongIds)) {
                    is SubsonicResult.Success -> {
                        if (targetSongIds.isNotEmpty()) {
                            _uiEvents.trySend(
                                UiText.StringResource(
                                    resId = R.string.playlist_song_added,
                                    args = listOf(sanitizePlaylistNameUiText(trimmedName))
                                )
                            )
                        }
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            _uiEvents.trySend(ErrorMapper.formatError(result.error))
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            } finally {
                pendingNewPlaylistSongId = null
                _uiState.update { currentState ->
                    currentState.copy(
                        isCreatingPlaylist = false,
                        isCreatePlaylistDialogOpen = false
                    )
                }
            }
        }
    }

    /**
     * Executes search call to Subsonic server or local Room database if offline mode is enabled.
     *
     * @param trimmedQuery Non-empty trimmed search query string.
     */
    private suspend fun executeSearch(trimmedQuery: String) {
        if (trimmedQuery.isEmpty()) return
        settingsRepository.ensureLoaded()
        val isOffline = settingsRepository.isOfflineModeEnabledState.value
        displayedAlbumsState.value = emptyList<Album>() to isOffline
        _uiState.update {
            it.copy(
                isLoading = true,
                isOfflineMode = isOffline,
                songs = emptyList(),
                albums = emptyList(),
                artists = emptyList(),
                error = null
            )
        }

        if (isOffline) {
            try {
                val songsFlow = offlineRepository.searchSongs(trimmedQuery)
                val albumsFlow = offlineRepository.searchAlbums(trimmedQuery)
                val artistsFlow = offlineRepository.searchArtists(trimmedQuery)
                combine(songsFlow, albumsFlow, artistsFlow) { songs, albums, artists ->
                    DeduplicatedSearchResults(
                        songs = deduplicateSongs(songs),
                        albums = deduplicateAlbums(albums),
                        artists = deduplicateArtists(artists)
                    )
                }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { results ->
                    displayedAlbumsState.value = results.albums to true
                    _uiState.update { currentState ->
                        currentState.copy(
                            isLoading = false,
                            songs = results.songs,
                            albums = results.albums,
                            artists = results.artists,
                            error = null
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Offline search failed", e)
                displayedAlbumsState.value = emptyList<Album>() to true
                _uiState.update { currentState ->
                    currentState.copy(
                        isLoading = false,
                        songs = emptyList(),
                        albums = emptyList(),
                        artists = emptyList(),
                        error = null
                    )
                }
            }
            return
        }

        val client = withContext(Dispatchers.IO) { getSubsonicClient() }
        if (settingsRepository.isOfflineModeEnabledState.value) return
        if (client == null) {
            lastScheduledQuery = null
            displayedAlbumsState.value = emptyList<Album>() to false
            _uiState.update {
                it.copy(
                    isLoading = false,
                    songs = emptyList(),
                    albums = emptyList(),
                    artists = emptyList(),
                    error = UiText.StringResource(R.string.error_user_not_authenticated)
                )
            }
            return
        }

        try {
            val outcome = withContext(Dispatchers.IO) {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    return@withContext SearchFetchOutcome.AbortedOffline
                }
                when (
                    val result = client.search(
                        query = trimmedQuery,
                        artistCount = SEARCH_RESULT_LIMIT,
                        albumCount = SEARCH_RESULT_LIMIT,
                        songCount = SEARCH_RESULT_LIMIT
                    )
                ) {
                    is SubsonicResult.Success -> SearchFetchOutcome.Success(
                        DeduplicatedSearchResults(
                            songs = deduplicateSongs(result.data.songs),
                            albums = deduplicateAlbums(result.data.albums),
                            artists = deduplicateArtists(result.data.artists)
                        )
                    )

                    is SubsonicResult.Failure -> SearchFetchOutcome.Failure(ErrorMapper.formatError(result.error))
                }
            }

            if (settingsRepository.isOfflineModeEnabledState.value) return

            when (outcome) {
                is SearchFetchOutcome.Success -> {
                    val data = outcome.results
                    displayedAlbumsState.value = data.albums to false
                    _uiState.update { currentState ->
                        currentState.copy(
                            isLoading = false,
                            songs = data.songs,
                            albums = data.albums,
                            artists = data.artists,
                            error = null
                        )
                    }
                }

                is SearchFetchOutcome.Failure -> {
                    lastScheduledQuery = null
                    displayedAlbumsState.value = emptyList<Album>() to false
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            songs = emptyList(),
                            albums = emptyList(),
                            artists = emptyList(),
                            error = outcome.error
                        )
                    }
                }

                SearchFetchOutcome.AbortedOffline -> Unit
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (settingsRepository.isOfflineModeEnabledState.value) return
            lastScheduledQuery = null
            displayedAlbumsState.value = emptyList<Album>() to false
            _uiState.update {
                it.copy(
                    isLoading = false,
                    songs = emptyList(),
                    albums = emptyList(),
                    artists = emptyList(),
                    error = ErrorMapper.formatError(e)
                )
            }
        }
    }

    /**
     * Filters out songs with blank IDs and deduplicates by [Child.id] preserving first appearance.
     */
    private fun deduplicateSongs(songs: List<Child>): List<Child> {
        val seenIds = HashSet<String>(songs.size)
        return songs.filter { song -> song.id.isNotBlank() && seenIds.add(song.id) }
    }

    /**
     * Filters out albums with blank IDs and deduplicates by [Album.id] preserving first appearance.
     */
    private fun deduplicateAlbums(albums: List<Album>): List<Album> {
        val seenIds = HashSet<String>(albums.size)
        return albums.filter { album -> album.id.isNotBlank() && seenIds.add(album.id) }
    }

    /**
     * Filters out artists with blank IDs and deduplicates by [Artist.id] preserving first appearance.
     */
    private fun deduplicateArtists(artists: List<Artist>): List<Artist> {
        val seenIds = HashSet<String>(artists.size)
        return artists.filter { artist -> artist.id.isNotBlank() && seenIds.add(artist.id) }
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

    /**
     * Deduplicated bundle of search result songs, albums, and artists.
     */
    private data class DeduplicatedSearchResults(
        val songs: List<Child>,
        val albums: List<Album>,
        val artists: List<Artist>
    )

    /**
     * Outcome wrapper for a background Subsonic search call.
     */
    private sealed interface SearchFetchOutcome {
        /** Search succeeded with deduplicated results. */
        data class Success(val results: DeduplicatedSearchResults) : SearchFetchOutcome

        /** Search failed with a localized [UiText] error. */
        data class Failure(val error: UiText) : SearchFetchOutcome

        /** Search was aborted because strict offline mode became active before or during execution. */
        data object AbortedOffline : SearchFetchOutcome
    }

    /**
     * ViewModel factory providing dependencies from [AppContainer].
     */
    companion object {
        /** [ViewModelProvider.Factory] instance for creating [SearchViewModel]. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                SearchViewModel(
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    downloadRepository = appContainer.downloadRepository,
                    favoritesRepository = appContainer.favoritesRepository,
                    playlistsRepository = appContainer.playlistsRepository,
                    database = appContainer.database,
                    playerController = appContainer.playerController,
                    getSubsonicClient = { appContainer.getAuthenticatedSubsonicClient() }
                )
            }
        }
    }
}
