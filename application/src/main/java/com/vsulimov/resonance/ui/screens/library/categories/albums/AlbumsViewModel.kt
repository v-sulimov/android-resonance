package com.vsulimov.resonance.ui.screens.library.categories.albums

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.lists.AlbumListType
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Number of albums to fetch per pagination request. */
private const val ALBUM_PAGE_SIZE = 100

/** Delay in milliseconds before executing a search request. */
private const val SEARCH_DEBOUNCE_MS = 300L

/** Zero count passed for non-album entity types in Subsonic album search queries. */
private const val SEARCH_IGNORED_ENTITY_COUNT = 0

/**
 * ViewModel responsible for fetching, paginating, searching (online via Subsonic or locally via Room),
 * and observing download statuses for albums.
 *
 * @property settingsRepository Repository for checking offline mode and download queue pause state.
 * @property offlineRepository Repository for querying offline Room albums.
 * @property downloadRepository Repository for active download tasks.
 * @property favoritesRepository Repository for managing and observing starred album IDs.
 * @property database Main Room database for reading album song IDs.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 */
class AlbumsViewModel(
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val favoritesRepository: FavoritesRepository,
    private val database: ResonanceDatabase,
    private val getSubsonicClient: () -> SubsonicClient?
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlbumsUiState())

    /** Exposes the immutable UI state for the Albums screen. */
    val uiState: StateFlow<AlbumsUiState> = _uiState.asStateFlow()

    private val _albumDownloadStates = MutableStateFlow<Map<String, CollectionDownloadState>>(emptyMap())

    /** Exposes download statuses and local track availability per displayed album ID. */
    val albumDownloadStates: StateFlow<Map<String, CollectionDownloadState>> = _albumDownloadStates.asStateFlow()

    /** Observable set of starred album IDs managed by [favoritesRepository]. */
    val starredAlbumIds: StateFlow<Set<String>> = favoritesRepository.starredAlbumIds

    private val _errorEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 1)

    /** One-shot localized error events surfaced via transient snackbars (e.g., pagination errors). */
    val errorEvents: SharedFlow<UiText> = _errorEvents.asSharedFlow()

    private var searchJob: Job? = null
    private var loadJob: Job? = null
    private var paginationJob: Job? = null
    private var nextOffset: Int = 0
    private var loadedQuery: String? = null

    init {
        observeSettings()
        observeAlbumDownloadStates()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeAlbumDownloadStates() {
        viewModelScope.launch {
            val albumsByIdFlow = _uiState
                .map { state -> state.albums }
                .distinctUntilChanged()
                .map { albums ->
                    buildMap(albums.size) {
                        for (album in albums) {
                            putIfAbsent(album.id, album)
                        }
                    }
                }
                .flowOn(Dispatchers.Default)

            combine(
                albumsByIdFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { albumsById, downloadTasks, downloadedSongIds ->
                Triple(albumsById, downloadTasks, downloadedSongIds)
            }.mapLatest { (albumsById, downloadTasks, downloadedSongIds) ->
                if (albumsById.isEmpty()) return@mapLatest emptyMap()

                val albumIds = albumsById.keys.toList()
                val dbSongsMap = withContext(Dispatchers.IO) {
                    database.songDao()
                        .getSongsByAlbumIds(albumIds)
                        .groupBy { it.albumId }
                }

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

    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            settingsRepository.isOfflineModeEnabledState.collect { isOffline ->
                searchJob?.cancel()
                paginationJob?.cancel()
                _uiState.update { it.copy(isOfflineMode = isOffline) }
                loadAlbums()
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
     * Enables strict offline mode and reloads albums from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads albums from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /** Loads initial page of albums or executes online/offline search if query is non-blank. */
    fun loadAlbums() {
        loadJob?.cancel()
        paginationJob?.cancel()
        nextOffset = 0

        val trimmedQuery = _uiState.value.searchQuery.trim()
        if (_uiState.value.isSearchActive && trimmedQuery.isEmpty()) {
            loadedQuery = null
            _uiState.update { currentState ->
                currentState.copy(
                    isLoading = false,
                    isPaginationLoading = false,
                    canPaginate = false,
                    albums = emptyList(),
                    error = null
                )
            }
            return
        }

        loadedQuery = trimmedQuery

        loadJob = viewModelScope.launch {
            settingsRepository.ensureLoaded()
            val isOffline = settingsRepository.isOfflineModeEnabledState.value
            _uiState.update { currentState ->
                currentState.copy(
                    isLoading = true,
                    isPaginationLoading = false,
                    canPaginate = false,
                    isOfflineMode = isOffline,
                    albums = emptyList(),
                    error = null
                )
            }

            if (isOffline) {
                val offlineFlow = if (trimmedQuery.isEmpty()) {
                    offlineRepository.observeAllAlbums()
                } else {
                    offlineRepository.searchAlbums(trimmedQuery)
                }
                offlineFlow.collect { albums ->
                    _uiState.update { currentState ->
                        currentState.copy(
                            isLoading = false,
                            isPaginationLoading = false,
                            canPaginate = false,
                            isOfflineMode = true,
                            albums = albums,
                            error = null
                        )
                    }
                }
                return@launch
            }

            val client = withContext(Dispatchers.IO) { getSubsonicClient() }
            if (client == null) {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        canPaginate = false,
                        error = UiText.StringResource(R.string.error_user_not_authenticated)
                    )
                }
                return@launch
            }

            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val result = fetchAlbumPage(
                    client = client,
                    query = trimmedQuery,
                    offset = 0
                )
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch

                when (result) {
                    is SubsonicResult.Success -> {
                        val rawPage = result.data
                        val deduplicatedAlbums = withContext(Dispatchers.Default) {
                            val seenIds = HashSet<String>(rawPage.size)
                            rawPage.filter { album ->
                                album.id.isNotBlank() && seenIds.add(album.id)
                            }
                        }
                        nextOffset = rawPage.size
                        _uiState.update { currentState ->
                            currentState.copy(
                                isLoading = false,
                                canPaginate = rawPage.size >= ALBUM_PAGE_SIZE && deduplicatedAlbums.isNotEmpty(),
                                albums = deduplicatedAlbums,
                                error = null
                            )
                        }
                    }

                    is SubsonicResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                canPaginate = false,
                                error = ErrorMapper.formatError(result.error)
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        canPaginate = false,
                        error = ErrorMapper.formatError(e)
                    )
                }
            }
        }
    }

    /** Fetches subsequent page of albums (or server search results) and appends deduplicated results. */
    fun loadMoreAlbums() {
        val currentState = _uiState.value
        if (
            currentState.isLoading ||
            currentState.isPaginationLoading ||
            !currentState.canPaginate ||
            currentState.isOfflineMode ||
            settingsRepository.isOfflineModeEnabledSync()
        ) {
            return
        }

        _uiState.update { it.copy(isPaginationLoading = true) }

        val requestOffset = nextOffset
        val requestQuery = currentState.searchQuery.trim()

        paginationJob?.cancel()
        paginationJob = viewModelScope.launch {
            val client = withContext(Dispatchers.IO) { getSubsonicClient() }
            if (client == null) {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    _uiState.update { it.copy(isPaginationLoading = false, canPaginate = false) }
                    return@launch
                }
                _uiState.update { it.copy(isPaginationLoading = false) }
                _errorEvents.tryEmit(UiText.StringResource(R.string.error_user_not_authenticated))
                return@launch
            }

            try {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    _uiState.update { it.copy(isPaginationLoading = false, canPaginate = false) }
                    return@launch
                }

                val result = fetchAlbumPage(
                    client = client,
                    query = requestQuery,
                    offset = requestOffset
                )

                if (settingsRepository.isOfflineModeEnabledSync()) {
                    _uiState.update { it.copy(isPaginationLoading = false, canPaginate = false) }
                    return@launch
                }

                when (result) {
                    is SubsonicResult.Success -> {
                        val rawPage = result.data
                        val existingAlbums = _uiState.value.albums
                        val newItems = withContext(Dispatchers.Default) {
                            val existingIds = existingAlbums.mapTo(HashSet(existingAlbums.size)) { it.id }
                            rawPage.filter { album ->
                                album.id.isNotBlank() && existingIds.add(album.id)
                            }
                        }
                        nextOffset = requestOffset + rawPage.size
                        val hasMore = rawPage.size >= ALBUM_PAGE_SIZE && newItems.isNotEmpty()
                        _uiState.update { state ->
                            state.copy(
                                isPaginationLoading = false,
                                canPaginate = hasMore,
                                albums = state.albums + newItems
                            )
                        }
                    }

                    is SubsonicResult.Failure -> {
                        _uiState.update { it.copy(isPaginationLoading = false) }
                        _errorEvents.tryEmit(ErrorMapper.formatError(result.error))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    _uiState.update { it.copy(isPaginationLoading = false, canPaginate = false) }
                    return@launch
                }
                _uiState.update { it.copy(isPaginationLoading = false) }
                _errorEvents.tryEmit(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Fetches a single page of albums from the server using either alphabetical listing or search.
     *
     * @param client Authenticated [SubsonicClient].
     * @param query Trimmed search query, or empty string for full album list.
     * @param offset Zero-based item offset for pagination.
     * @return [SubsonicResult] containing the fetched [Album] list.
     */
    private suspend fun fetchAlbumPage(
        client: SubsonicClient,
        query: String,
        offset: Int
    ): SubsonicResult<List<Album>> = withContext(Dispatchers.IO) {
        if (query.isEmpty()) {
            when (
                val result = client.getAlbumList(
                    type = AlbumListType.ALPHABETICAL_BY_NAME,
                    size = ALBUM_PAGE_SIZE,
                    offset = offset
                )
            ) {
                is SubsonicResult.Success -> SubsonicResult.Success(result.data.albums)
                is SubsonicResult.Failure -> result
            }
        } else {
            when (
                val result = client.search(
                    query = query,
                    artistCount = SEARCH_IGNORED_ENTITY_COUNT,
                    albumCount = ALBUM_PAGE_SIZE,
                    albumOffset = offset,
                    songCount = SEARCH_IGNORED_ENTITY_COUNT
                )
            ) {
                is SubsonicResult.Success -> SubsonicResult.Success(result.data.albums)
                is SubsonicResult.Failure -> result
            }
        }
    }

    /** Updates active search query and executes debounced online or offline search. */
    fun setSearchQuery(query: String) {
        if (query == _uiState.value.searchQuery) return
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()

        val trimmed = query.trim()
        if (trimmed.isEmpty() && _uiState.value.isSearchActive) {
            loadJob?.cancel()
            paginationJob?.cancel()
            nextOffset = 0
            loadedQuery = null
            _uiState.update { currentState ->
                currentState.copy(
                    isLoading = false,
                    isPaginationLoading = false,
                    canPaginate = false,
                    albums = emptyList(),
                    error = null
                )
            }
            return
        }

        if (trimmed == loadedQuery && _uiState.value.error == null) {
            return
        }

        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS.milliseconds)
            loadAlbums()
        }
    }

    /** Toggles search input mode and reloads full album list if search results were displayed. */
    fun toggleSearch() {
        searchJob?.cancel()
        val currentState = _uiState.value
        val wasActive = currentState.isSearchActive
        val needsFullReload = wasActive && (loadedQuery != "" || currentState.error != null)

        _uiState.update { state ->
            state.copy(
                isSearchActive = !wasActive,
                searchQuery = if (wasActive) "" else state.searchQuery
            )
        }

        if (needsFullReload) {
            loadAlbums()
        }
    }

    /** Toggles between Grid and List display modes. */
    fun toggleViewMode() {
        _uiState.update { it.copy(isGridMode = !it.isGridMode) }
    }

    /**
     * Toggles favorite status for an album and surfaces any server failure via [errorEvents].
     *
     * @param albumId Unique album ID.
     */
    fun toggleAlbumFavorite(albumId: String) {
        if (albumId.isBlank()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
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
     * ViewModel factory providing dependencies from [com.vsulimov.resonance.core.di.AppContainer].
     */
    companion object {
        /** [ViewModelProvider.Factory] instance for creating [AlbumsViewModel]. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                AlbumsViewModel(
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    downloadRepository = appContainer.downloadRepository,
                    favoritesRepository = appContainer.favoritesRepository,
                    database = appContainer.database,
                    getSubsonicClient = { appContainer.getAuthenticatedSubsonicClient() }
                )
            }
        }
    }
}
