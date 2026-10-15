package com.vsulimov.resonance.ui.screens.library.categories.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.domain.repository.PlaylistsRepository
import com.vsulimov.resonance.ui.components.SortOption
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Timeout in milliseconds to keep shared Room flows active after UI subscription stops. */
private const val FLOW_STOP_TIMEOUT_MS = 5_000L

/**
 * ViewModel responsible for fetching, filtering, sorting, and resolving download statuses for user playlists.
 *
 * @property settingsRepository Repository for checking offline mode and download queue pause state.
 * @property offlineRepository Repository for querying offline Room playlists.
 * @property downloadRepository Repository for observing active download tasks.
 * @property playlistsRepository Repository for playlist mutations (creation, deletion, observation).
 * @property database Main Room database for reading playlist song IDs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistsViewModel(
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val playlistsRepository: PlaylistsRepository,
    private val database: ResonanceDatabase
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlaylistsUiState())

    /** Exposes the immutable UI state for the Playlists screen. */
    val uiState: StateFlow<PlaylistsUiState> = _uiState.asStateFlow()

    private val _playlistDownloadStates = MutableStateFlow<Map<String, CollectionDownloadState>>(emptyMap())

    /** Exposes download statuses and local track availability per displayed playlist ID. */
    val playlistDownloadStates: StateFlow<Map<String, CollectionDownloadState>> =
        _playlistDownloadStates.asStateFlow()

    private val _errorEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 1)

    /** One-shot localized error events surfaced via transient snackbars (e.g., mutation failures). */
    val errorEvents: SharedFlow<UiText> = _errorEvents.asSharedFlow()

    private val syncState = MutableStateFlow(SyncState())

    private var loadJob: Job? = null
    private val deletingPlaylistIds = HashSet<String>()

    private val playlistNameAscComparator = compareBy<Playlist>(
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val playlistNameDescComparator = compareByDescending<Playlist> {
        it.name.trim().lowercase(Locale.ROOT)
    }.thenByDescending { it.id }

    private val playlistSongCountAscComparator = compareBy<Playlist>(
        { it.songCount },
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val playlistSongCountDescComparator = compareByDescending<Playlist> {
        it.songCount
    }.thenBy { it.name.trim().lowercase(Locale.ROOT) }
        .thenBy { it.id }

    private val playlistDurationAscComparator = compareBy<Playlist>(
        { it.duration },
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val playlistDurationDescComparator = compareByDescending<Playlist> {
        it.duration
    }.thenBy { it.name.trim().lowercase(Locale.ROOT) }
        .thenBy { it.id }

    private val rawPlaylistsFlow = flow {
        settingsRepository.ensureLoaded()
        emitAll(
            settingsRepository.isOfflineModeEnabledState.flatMapLatest { isOffline ->
                playlistsRepository.observePlaylists(isOffline).map { playlists ->
                    isOffline to playlists
                }
            }
        )
    }.shareIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS),
        replay = 1
    )

    init {
        observeSettings()
        observeFilteredPlaylists()
        observePlaylistDownloadStates()
    }

    /**
     * Observes offline mode and download queue pause settings, cancelling active online fetches
     * when offline mode is enabled and refreshing playlists from the server in online mode.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            settingsRepository.isOfflineModeEnabledState.collect { isOfflineMode ->
                _uiState.update { currentState ->
                    currentState.copy(
                        isOfflineMode = isOfflineMode,
                        isCreatePlaylistDialogOpen = !isOfflineMode && currentState.isCreatePlaylistDialogOpen
                    )
                }
                if (isOfflineMode) {
                    loadJob?.cancel()
                    syncState.value = SyncState(isInitialized = true, isSyncing = false, error = null)
                } else {
                    loadPlaylists()
                }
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
     * Enables strict offline mode and reloads playlists from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads playlists from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Combines observed Room playlists with active search, sort criteria, and sync state on [Dispatchers.Default]
     * to avoid main-thread sorting/filtering and Room re-subscriptions on keystrokes.
     */
    private fun observeFilteredPlaylists() {
        val filterSortParamsFlow = _uiState
            .map { state ->
                PlaylistFilterParams(
                    query = state.searchQuery,
                    sortOption = state.selectedSort,
                    isAscending = state.isSortAscending
                )
            }
            .distinctUntilChanged()

        viewModelScope.launch {
            combine(
                rawPlaylistsFlow,
                filterSortParamsFlow,
                syncState
            ) { modeAndPlaylists, params, currentSyncState ->
                Triple(modeAndPlaylists, params, currentSyncState)
            }.mapLatest { (modeAndPlaylists, params, currentSyncState) ->
                val (isOffline, playlists) = modeAndPlaylists
                val filtered = if (playlists.isEmpty()) {
                    emptyList()
                } else {
                    applyFilterAndSort(
                        playlists = playlists,
                        query = params.query,
                        sortOption = params.sortOption,
                        isAscending = params.isAscending
                    )
                }
                val isLoading = if (isOffline) {
                    !currentSyncState.isInitialized
                } else {
                    val showSyncSpinner = currentSyncState.isSyncing &&
                        (playlists.isEmpty() || currentSyncState.showSpinnerWhileSyncing)
                    !currentSyncState.isInitialized || showSyncSpinner
                }
                val error = if (isOffline) null else currentSyncState.error
                Triple(isLoading, filtered, error)
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { (isLoading, filtered, error) ->
                _uiState.update { currentState ->
                    currentState.copy(
                        isLoading = isLoading,
                        filteredPlaylists = filtered,
                        error = error
                    )
                }
            }
        }
    }

    /**
     * Observes displayed playlists, download tasks, and downloaded song IDs to compute and emit
     * each playlist's [CollectionDownloadState] outside [PlaylistsUiState].
     */
    private fun observePlaylistDownloadStates() {
        viewModelScope.launch {
            combine(
                rawPlaylistsFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { modeAndPlaylists, downloadTasks, downloadedSongIds ->
                Triple(modeAndPlaylists, downloadTasks, downloadedSongIds)
            }.mapLatest { (modeAndPlaylists, downloadTasks, downloadedSongIds) ->
                val (isOffline, playlists) = modeAndPlaylists
                if (playlists.isEmpty()) return@mapLatest emptyMap()

                if (isOffline) {
                    return@mapLatest buildMap(playlists.size) {
                        for (playlist in playlists) {
                            put(
                                playlist.id,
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

                val playlistIds = playlists.map { it.id }
                val crossRefsMap = withContext(Dispatchers.IO) {
                    database.playlistDao().getPlaylistSongCrossRefs(playlistIds)
                }.groupBy { it.playlistId }
                val tasksBySongId = downloadTasks.associateBy { it.songId }

                buildMap(playlists.size) {
                    for (playlist in playlists) {
                        val songIds = crossRefsMap[playlist.id]?.map { it.songId }.orEmpty()
                        val status = DownloadUtils.resolveCollectionDownloadStatus(
                            songIds = songIds,
                            tasksBySongId = tasksBySongId,
                            downloadedSongIds = downloadedSongIds,
                            expectedTotalCount = playlist.songCount
                        )
                        val hasDownloadedOrActive = DownloadUtils.hasDownloadedOrActiveSongs(
                            songIds = songIds,
                            tasksBySongId = tasksBySongId,
                            downloadedSongIds = downloadedSongIds
                        )
                        put(
                            playlist.id,
                            CollectionDownloadState(
                                status = status,
                                hasDownloadedOrActiveSongs = hasDownloadedOrActive
                            )
                        )
                    }
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { statusMap ->
                _playlistDownloadStates.value = statusMap
            }
        }
    }

    /** Loads user playlists from the Subsonic server when online mode is active. */
    fun loadPlaylists() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            settingsRepository.ensureLoaded()
            if (settingsRepository.isOfflineModeEnabledSync()) {
                syncState.value = SyncState(isInitialized = true, isSyncing = false, error = null)
                return@launch
            }

            val hadError = syncState.value.error != null
            syncState.value = SyncState(
                isInitialized = true,
                isSyncing = true,
                error = null,
                showSpinnerWhileSyncing = hadError
            )

            try {
                val result = playlistsRepository.refreshPlaylists()
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    syncState.value = SyncState(isInitialized = true, isSyncing = false, error = null)
                    return@launch
                }

                when (result) {
                    is SubsonicResult.Success -> {
                        syncState.value = SyncState(isInitialized = true, isSyncing = false, error = null)
                    }

                    is SubsonicResult.Failure -> {
                        syncState.value = SyncState(
                            isInitialized = true,
                            isSyncing = false,
                            error = ErrorMapper.formatError(result.error)
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    syncState.value = SyncState(isInitialized = true, isSyncing = false, error = null)
                    return@launch
                }
                syncState.value = SyncState(
                    isInitialized = true,
                    isSyncing = false,
                    error = ErrorMapper.formatError(e)
                )
            }
        }
    }

    /** Opens the create playlist dialog idempotently when online mode is active. */
    fun openCreatePlaylistDialog() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        _uiState.update { currentState ->
            if (currentState.isCreatePlaylistDialogOpen) {
                currentState
            } else {
                currentState.copy(isCreatePlaylistDialogOpen = true)
            }
        }
    }

    /** Dismisses the create playlist dialog idempotently unless a creation request is in progress. */
    fun dismissCreatePlaylistDialog() {
        _uiState.update { currentState ->
            if (!currentState.isCreatePlaylistDialogOpen || currentState.isCreatingPlaylist) {
                currentState
            } else {
                currentState.copy(isCreatePlaylistDialogOpen = false)
            }
        }
    }

    /**
     * Creates a new playlist on the Subsonic server and persists it in Room.
     *
     * @param name Desired playlist name.
     */
    fun createPlaylist(name: String) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty() || _uiState.value.isCreatingPlaylist ||
            settingsRepository.isOfflineModeEnabledSync()
        ) {
            return
        }

        _uiState.update { it.copy(isCreatingPlaylist = true) }
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    return@launch
                }
                when (val result = playlistsRepository.createPlaylist(trimmedName)) {
                    is SubsonicResult.Success -> Unit

                    is SubsonicResult.Failure -> {
                        _errorEvents.tryEmit(ErrorMapper.formatError(result.error))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _errorEvents.tryEmit(ErrorMapper.formatError(e))
                }
            } finally {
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
     * Deletes a playlist from the Subsonic server and local storage.
     *
     * @param playlistId Target playlist unique ID.
     */
    fun deletePlaylist(playlistId: String) {
        if (
            playlistId.isBlank() ||
            settingsRepository.isOfflineModeEnabledSync() ||
            !deletingPlaylistIds.add(playlistId)
        ) {
            return
        }

        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    return@launch
                }
                when (val result = playlistsRepository.deletePlaylist(playlistId)) {
                    is SubsonicResult.Success -> Unit

                    is SubsonicResult.Failure -> {
                        _errorEvents.tryEmit(ErrorMapper.formatError(result.error))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _errorEvents.tryEmit(ErrorMapper.formatError(e))
                }
            } finally {
                deletingPlaylistIds.remove(playlistId)
            }
        }
    }

    /**
     * Enqueues all tracks of [playlistId] for offline download when online mode is active.
     *
     * @param playlistId Unique playlist ID.
     */
    fun downloadPlaylist(playlistId: String) {
        if (playlistId.isBlank()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueuePlaylist(playlistId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errorEvents.tryEmit(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Deletes all downloaded tracks and active download tasks associated with [playlistId] from offline storage.
     *
     * @param playlistId Unique playlist ID.
     */
    fun deleteDownloadedPlaylist(playlistId: String) {
        if (playlistId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedPlaylist(playlistId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errorEvents.tryEmit(ErrorMapper.formatError(e))
            }
        }
    }

    /** Updates active search query; filtering runs asynchronously via [observeFilteredPlaylists]. */
    fun setSearchQuery(query: String) {
        if (query == _uiState.value.searchQuery) return
        _uiState.update { it.copy(searchQuery = query) }
    }

    /** Toggles search mode visibility and clears the query when collapsing search. */
    fun toggleSearch() {
        _uiState.update { currentState ->
            val isNowActive = !currentState.isSearchActive
            currentState.copy(
                isSearchActive = isNowActive,
                searchQuery = if (isNowActive) currentState.searchQuery else ""
            )
        }
    }

    /** Sets selected sorting option if changed. */
    fun setSortOption(option: SortOption<PlaylistSortCriteria>) {
        if (option == _uiState.value.selectedSort) return
        _uiState.update { it.copy(selectedSort = option) }
    }

    /** Toggles sorting direction. */
    fun toggleSortDirection() {
        _uiState.update { currentState ->
            currentState.copy(isSortAscending = !currentState.isSortAscending)
        }
    }

    /** Opens the sort bottom sheet idempotently. */
    fun openSortSheet() {
        _uiState.update { currentState ->
            if (currentState.isSortSheetOpen) currentState else currentState.copy(isSortSheetOpen = true)
        }
    }

    /** Dismisses the sort bottom sheet idempotently. */
    fun dismissSortSheet() {
        _uiState.update { currentState ->
            if (!currentState.isSortSheetOpen) currentState else currentState.copy(isSortSheetOpen = false)
        }
    }

    /** Toggles between List and Grid display modes. */
    fun toggleViewMode() {
        _uiState.update { it.copy(isGridMode = !it.isGridMode) }
    }

    /**
     * Filters [playlists] by trimmed [query] and sorts deterministically using [sortOption] and [isAscending].
     *
     * @param playlists Source playlist list.
     * @param query Search query string.
     * @param sortOption Selected sorting option.
     * @param isAscending True for ascending order, false for descending.
     * @return Filtered and sorted list of playlists.
     */
    private fun applyFilterAndSort(
        playlists: List<Playlist>,
        query: String,
        sortOption: SortOption<PlaylistSortCriteria>,
        isAscending: Boolean
    ): List<Playlist> {
        val trimmedQuery = query.trim()
        val filtered = if (trimmedQuery.isEmpty()) {
            playlists
        } else {
            playlists.filter {
                it.name.contains(trimmedQuery, ignoreCase = true) ||
                    (it.comment?.contains(trimmedQuery, ignoreCase = true) == true)
            }
        }

        if (filtered.isEmpty()) {
            return emptyList()
        }

        val comparator = when (sortOption.id) {
            PlaylistSortCriteria.NAME -> if (isAscending) {
                playlistNameAscComparator
            } else {
                playlistNameDescComparator
            }

            PlaylistSortCriteria.SONG_COUNT -> if (isAscending) {
                playlistSongCountAscComparator
            } else {
                playlistSongCountDescComparator
            }

            PlaylistSortCriteria.DURATION -> if (isAscending) {
                playlistDurationAscComparator
            } else {
                playlistDurationDescComparator
            }
        }

        return filtered.sortedWith(comparator)
    }

    /**
     * Tuple of UI filter and sort inputs driving reactive projection.
     */
    private data class PlaylistFilterParams(
        val query: String,
        val sortOption: SortOption<PlaylistSortCriteria>,
        val isAscending: Boolean
    )

    /**
     * Tracks initialization, active server refresh progress, and fetch errors.
     */
    private data class SyncState(
        val isInitialized: Boolean = false,
        val isSyncing: Boolean = false,
        val error: UiText? = null,
        val showSpinnerWhileSyncing: Boolean = false
    )

    /**
     * ViewModel factory providing dependencies from [com.vsulimov.resonance.core.di.AppContainer].
     */
    companion object {
        /**
         * Returns a [ViewModelProvider.Factory] for [PlaylistsViewModel].
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                PlaylistsViewModel(
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    downloadRepository = appContainer.downloadRepository,
                    playlistsRepository = appContainer.playlistsRepository,
                    database = appContainer.database
                )
            }
        }
    }
}
