package com.vsulimov.resonance.ui.screens.library.categories.favorites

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
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.db.mapper.toAlbum
import com.vsulimov.resonance.data.db.mapper.toArtist
import com.vsulimov.resonance.data.db.mapper.toChild
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.domain.repository.PlaylistsRepository
import com.vsulimov.resonance.player.PlayerController
import com.vsulimov.resonance.ui.components.SortOption
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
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

/** Maximum number of newly starred items to fetch individually before doing a full starred refresh. */
private const val INCREMENTAL_FETCH_THRESHOLD = 3

/** Timeout in milliseconds to keep shared playlist flows active after UI subscription stops. */
private const val FLOW_STOP_TIMEOUT_MS = 5_000L

/**
 * ViewModel responsible for fetching, filtering, sorting, and resolving download statuses
 * for starred items (favorites).
 *
 * @property settingsRepository Repository for checking offline mode and download queue pause state.
 * @property offlineRepository Repository for querying offline Room starred items.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 * @property favoritesRepository Repository for managing and observing starred status state.
 * @property downloadRepository Repository for observing active download tasks.
 * @property playlistsRepository Repository for playlist observation and mutations.
 * @property database Main Room database for reading artist, album, and song metadata.
 * @property playerController Audio playback controller used to control playback and resolve queued tracks locally.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesViewModel(
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val getSubsonicClient: () -> SubsonicClient?,
    private val favoritesRepository: FavoritesRepository,
    private val downloadRepository: DownloadRepository,
    private val playlistsRepository: PlaylistsRepository,
    private val database: ResonanceDatabase,
    private val playerController: PlayerController
) : ViewModel() {

    private val _uiState = MutableStateFlow(FavoritesUiState())

    /** Exposes the immutable UI state for the Favorites screen. */
    val uiState: StateFlow<FavoritesUiState> = _uiState.asStateFlow()

    private val _songTasksById = MutableStateFlow<Map<String, DownloadTaskEntity>>(emptyMap())

    /** Exposes simplified download tasks keyed by song ID for displayed starred songs. */
    val songTasksById: StateFlow<Map<String, DownloadTaskEntity>> = _songTasksById.asStateFlow()

    private val _downloadedSongIds = MutableStateFlow<Set<String>>(emptySet())

    /** Exposes the set of locally downloaded song IDs among displayed starred songs. */
    val downloadedSongIds: StateFlow<Set<String>> = _downloadedSongIds.asStateFlow()

    private val _albumDownloadStates = MutableStateFlow<Map<String, CollectionDownloadState>>(emptyMap())

    /** Exposes download statuses and local track availability per displayed album ID. */
    val albumDownloadStates: StateFlow<Map<String, CollectionDownloadState>> =
        _albumDownloadStates.asStateFlow()

    private val _artistDownloadStates = MutableStateFlow<Map<String, CollectionDownloadState>>(emptyMap())

    /** Exposes download statuses and local track availability per displayed artist ID. */
    val artistDownloadStates: StateFlow<Map<String, CollectionDownloadState>> =
        _artistDownloadStates.asStateFlow()

    /** Observable set of starred song IDs. */
    val starredSongIds: StateFlow<Set<String>> = favoritesRepository.starredSongIds

    /** Observable set of starred album IDs. */
    val starredAlbumIds: StateFlow<Set<String>> = favoritesRepository.starredAlbumIds

    /** Observable set of starred artist IDs. */
    val starredArtistIds: StateFlow<Set<String>> = favoritesRepository.starredArtistIds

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

    private val rawFavoritesState = MutableStateFlow(RawFavoritesState())

    private var loadJob: Job? = null
    private var syncPlaylistsJob: Job? = null
    private var instantMixJob: Job? = null
    private var pendingNewPlaylistSongId: String? = null
    private val togglingFavoriteIds = HashSet<String>()

    private val songNameAscComparator = compareBy<Child>(
        { it.title.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val songNameDescComparator = compareByDescending<Child> {
        it.title.trim().lowercase(Locale.ROOT)
    }.thenByDescending { it.id }

    private val songArtistAscComparator = compareBy<Child>(
        { (it.artist ?: "").trim().lowercase(Locale.ROOT) },
        { it.title.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val songArtistDescComparator = compareByDescending<Child> {
        (it.artist ?: "").trim().lowercase(Locale.ROOT)
    }.thenBy { it.title.trim().lowercase(Locale.ROOT) }
        .thenBy { it.id }

    private val albumNameAscComparator = compareBy<Album>(
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val albumNameDescComparator = compareByDescending<Album> {
        it.name.trim().lowercase(Locale.ROOT)
    }.thenByDescending { it.id }

    private val albumArtistAscComparator = compareBy<Album>(
        { (it.artist ?: "").trim().lowercase(Locale.ROOT) },
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val albumArtistDescComparator = compareByDescending<Album> {
        (it.artist ?: "").trim().lowercase(Locale.ROOT)
    }.thenBy { it.name.trim().lowercase(Locale.ROOT) }
        .thenBy { it.id }

    private val artistNameAscComparator = compareBy<Artist>(
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val artistNameDescComparator = compareByDescending<Artist> {
        it.name.trim().lowercase(Locale.ROOT)
    }.thenByDescending { it.id }

    private val roomDataFlow: Flow<CachedRoomData> = combine(
        database.artistDao().observeAllArtists(),
        database.albumDao().observeAllAlbums(),
        database.songDao().observeAllSongs()
    ) { artists, albums, songs ->
        val artistsMap = HashMap<String, OfflineArtistEntity>(artists.size)
        val artistsByNameMap = HashMap<String, MutableList<OfflineArtistEntity>>()
        for (artist in artists) {
            artistsMap[artist.id] = artist
            val cleanName = artist.name.trim().lowercase(Locale.ROOT)
            if (cleanName.isNotEmpty()) {
                artistsByNameMap.getOrPut(cleanName) { ArrayList() }.add(artist)
            }
        }

        val albumsByArtistIdMap = HashMap<String, MutableList<OfflineAlbumEntity>>()
        val albumsByArtistNameMap = HashMap<String, MutableList<OfflineAlbumEntity>>()
        for (album in albums) {
            val artistId = album.artistId
            if (!artistId.isNullOrBlank()) {
                albumsByArtistIdMap.getOrPut(artistId) { ArrayList() }.add(album)
            }
            val cleanArtistName = album.artist?.trim()?.lowercase(Locale.ROOT)
            if (!cleanArtistName.isNullOrEmpty()) {
                albumsByArtistNameMap.getOrPut(cleanArtistName) { ArrayList() }.add(album)
            }
        }

        val songsByArtistIdMap = HashMap<String, MutableList<OfflineSongEntity>>()
        val songsByArtistNameMap = HashMap<String, MutableList<OfflineSongEntity>>()
        val songsByAlbumIdMap = HashMap<String, MutableList<OfflineSongEntity>>()
        for (song in songs) {
            val artistId = song.artistId
            if (!artistId.isNullOrBlank()) {
                songsByArtistIdMap.getOrPut(artistId) { ArrayList() }.add(song)
            }
            val cleanArtistName = song.artist?.trim()?.lowercase(Locale.ROOT)
            if (!cleanArtistName.isNullOrEmpty()) {
                songsByArtistNameMap.getOrPut(cleanArtistName) { ArrayList() }.add(song)
            }
            val albumId = song.albumId
            if (!albumId.isNullOrBlank()) {
                songsByAlbumIdMap.getOrPut(albumId) { ArrayList() }.add(song)
            }
        }

        CachedRoomData(
            artistsMap = artistsMap,
            artistsByNameMap = artistsByNameMap,
            albumsByArtistIdMap = albumsByArtistIdMap,
            albumsByArtistNameMap = albumsByArtistNameMap,
            songsByArtistIdMap = songsByArtistIdMap,
            songsByArtistNameMap = songsByArtistNameMap,
            songsByAlbumIdMap = songsByAlbumIdMap
        )
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    init {
        observeSettings()
        observeFilteredFavorites()
        observeFavorites()
        observeSongDownloadStates()
        observeCollectionDownloadStates()
    }

    /**
     * Combines raw loaded favorites with active search and sort criteria on [Dispatchers.Default]
     * to avoid main-thread sorting/filtering work and keep list transitions atomic.
     */
    private fun observeFilteredFavorites() {
        val filterSortParamsFlow = _uiState
            .map { state ->
                FilterSortParams(
                    searchQuery = state.searchQuery,
                    selectedSort = state.selectedSort,
                    isSortAscending = state.isSortAscending
                )
            }
            .distinctUntilChanged()

        viewModelScope.launch {
            combine(
                rawFavoritesState,
                filterSortParamsFlow
            ) { rawState, params ->
                rawState to params
            }.mapLatest { (rawState, params) ->
                val filtered = if (
                    rawState.songs.isEmpty() &&
                    rawState.albums.isEmpty() &&
                    rawState.artists.isEmpty()
                ) {
                    SanitizedFavorites()
                } else {
                    applyFilterAndSort(
                        songs = rawState.songs,
                        albums = rawState.albums,
                        artists = rawState.artists,
                        query = params.searchQuery,
                        sortOption = params.selectedSort,
                        isAscending = params.isSortAscending
                    )
                }
                rawState to filtered
            }.flowOn(Dispatchers.Default).collect { (rawState, filtered) ->
                _uiState.update { currentState ->
                    currentState.copy(
                        isLoading = rawState.isLoading,
                        starredSongs = rawState.songs,
                        starredAlbums = rawState.albums,
                        starredArtists = rawState.artists,
                        filteredSongs = filtered.songs,
                        filteredAlbums = filtered.albums,
                        filteredArtists = filtered.artists,
                        error = rawState.error
                    )
                }
            }
        }
    }

    /**
     * Observes raw loaded albums and artists, active download tasks, downloaded song IDs, and Room
     * metadata on [Dispatchers.Default] to emit isolated [CollectionDownloadState] maps.
     */
    private fun observeCollectionDownloadStates() {
        viewModelScope.launch {
            val collectionsFlow = rawFavoritesState
                .map { state ->
                    Triple(state.albums, state.artists, state.isOfflineModeData)
                }
                .distinctUntilChanged()

            combine(
                collectionsFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds(),
                roomDataFlow
            ) { collections, downloadTasks, downloadedSongIds, roomData ->
                CollectionStatusInput(
                    albums = collections.first,
                    artists = collections.second,
                    isOfflineModeData = collections.third,
                    downloadTasks = downloadTasks,
                    downloadedSongIds = downloadedSongIds,
                    roomData = roomData
                )
            }.mapLatest { input ->
                if (input.albums.isEmpty() && input.artists.isEmpty()) {
                    return@mapLatest emptyMap<String, CollectionDownloadState>() to emptyMap()
                }

                if (input.isOfflineModeData) {
                    val offlineAlbumsMap = buildMap(input.albums.size) {
                        for (album in input.albums) {
                            put(
                                album.id,
                                CollectionDownloadState(
                                    status = DownloadStatus.DOWNLOADED,
                                    hasDownloadedOrActiveSongs = true
                                )
                            )
                        }
                    }
                    val offlineArtistsMap = buildMap(input.artists.size) {
                        for (artist in input.artists) {
                            put(
                                artist.id,
                                CollectionDownloadState(
                                    status = DownloadStatus.DOWNLOADED,
                                    hasDownloadedOrActiveSongs = true
                                )
                            )
                        }
                    }
                    return@mapLatest offlineAlbumsMap to offlineArtistsMap
                }

                if (input.downloadTasks.isEmpty() && input.downloadedSongIds.isEmpty()) {
                    return@mapLatest emptyMap<String, CollectionDownloadState>() to emptyMap()
                }

                val tasksBySongId = input.downloadTasks.associateBy { it.songId }

                val albumsMap = buildMap(input.albums.size) {
                    for (album in input.albums) {
                        val dbSongs = input.roomData.songsByAlbumIdMap[album.id].orEmpty()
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
                            downloadedSongIds = input.downloadedSongIds,
                            expectedTotalCount = album.songCount ?: album.songs.size
                        )
                        val hasDownloadedOrActive = DownloadUtils.hasDownloadedOrActiveSongs(
                            songIds = songIds,
                            tasksBySongId = tasksBySongId,
                            downloadedSongIds = input.downloadedSongIds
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

                val artistsMap = buildMap(input.artists.size) {
                    for (artist in input.artists) {
                        put(
                            artist.id,
                            resolveOnlineArtistDownloadState(
                                artist = artist,
                                roomData = input.roomData,
                                tasksBySongId = tasksBySongId,
                                downloadedSongIds = input.downloadedSongIds
                            )
                        )
                    }
                }

                albumsMap to artistsMap
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { (albumsMap, artistsMap) ->
                _albumDownloadStates.value = albumsMap
                _artistDownloadStates.value = artistsMap
            }
        }
    }

    /**
     * Resolves the composite [CollectionDownloadState] for an artist in online mode without false positives
     * for partially downloaded discographies.
     */
    private fun resolveOnlineArtistDownloadState(
        artist: Artist,
        roomData: CachedRoomData,
        tasksBySongId: Map<String, DownloadTaskEntity>,
        downloadedSongIds: Set<String>
    ): CollectionDownloadState {
        val cleanName = artist.name.trim().lowercase(Locale.ROOT)
        val offlineArtist = roomData.artistsMap[artist.id]
            ?: if (cleanName.isNotEmpty()) roomData.artistsByNameMap[cleanName]?.firstOrNull() else null

        val artistAlbums = (
            roomData.albumsByArtistIdMap[artist.id].orEmpty() +
                if (cleanName.isNotEmpty()) roomData.albumsByArtistNameMap[cleanName].orEmpty() else emptyList()
            ).distinctBy { it.id }

        val directArtistSongs = (
            roomData.songsByArtistIdMap[artist.id].orEmpty() +
                if (cleanName.isNotEmpty()) roomData.songsByArtistNameMap[cleanName].orEmpty() else emptyList()
            ).distinctBy { it.id }

        val expectedAlbumCount = artist.albumCount.takeIf { it > 0 } ?: (offlineArtist?.albumCount ?: 0)
        val hasAllAlbums =
            expectedAlbumCount > 0 && artistAlbums.isNotEmpty() && artistAlbums.size >= expectedAlbumCount

        val isFullyDownloaded = hasAllAlbums && artistAlbums.all { album ->
            val albumSongs = resolveAlbumSongs(album, directArtistSongs, roomData)
            val albumSongIds = albumSongs.map { it.id }
            val status = DownloadUtils.resolveCollectionDownloadStatus(
                songIds = albumSongIds,
                tasksBySongId = tasksBySongId,
                downloadedSongIds = downloadedSongIds,
                expectedTotalCount = album.songCount
            )
            status == DownloadStatus.DOWNLOADED
        }

        val allArtistSongIds = buildSet {
            for (song in directArtistSongs) {
                add(song.id)
            }
            for (album in artistAlbums) {
                val albumSongs = roomData.songsByAlbumIdMap[album.id].orEmpty()
                for (song in albumSongs) {
                    add(song.id)
                }
            }
        }.toList()

        val hasDownloadedOrActive = DownloadUtils.hasDownloadedOrActiveSongs(
            songIds = allArtistSongIds,
            tasksBySongId = tasksBySongId,
            downloadedSongIds = downloadedSongIds
        )

        if (isFullyDownloaded) {
            return CollectionDownloadState(
                status = DownloadStatus.DOWNLOADED,
                hasDownloadedOrActiveSongs = true
            )
        }

        if (allArtistSongIds.isEmpty()) {
            return CollectionDownloadState(
                status = DownloadStatus.NOT_DOWNLOADED,
                hasDownloadedOrActiveSongs = false
            )
        }

        val partialStatus = DownloadUtils.resolveCollectionDownloadStatus(
            songIds = allArtistSongIds,
            tasksBySongId = tasksBySongId,
            downloadedSongIds = downloadedSongIds,
            expectedTotalCount = allArtistSongIds.size
        )

        val resolvedStatus = when (partialStatus) {
            DownloadStatus.DOWNLOADING,
            DownloadStatus.QUEUED,
            DownloadStatus.FAILED -> partialStatus

            DownloadStatus.DOWNLOADED,
            DownloadStatus.NOT_DOWNLOADED -> DownloadStatus.NOT_DOWNLOADED
        }

        return CollectionDownloadState(
            status = resolvedStatus,
            hasDownloadedOrActiveSongs = hasDownloadedOrActive
        )
    }

    /**
     * Resolves cached Room songs belonging to [album] in O(1) via album ID index, falling back to
     * matching [OfflineSongEntity.album] within the artist's own tracks when album ID is absent.
     */
    private fun resolveAlbumSongs(
        album: OfflineAlbumEntity,
        directArtistSongs: List<OfflineSongEntity>,
        roomData: CachedRoomData
    ): List<OfflineSongEntity> {
        val byId = roomData.songsByAlbumIdMap[album.id]
        if (!byId.isNullOrEmpty()) return byId

        val cleanAlbumName = album.name.trim()
        if (cleanAlbumName.isEmpty()) return emptyList()
        return directArtistSongs.filter { song ->
            song.albumId.isNullOrBlank() && song.album?.trim().equals(cleanAlbumName, ignoreCase = true)
        }
    }

    /**
     * Observes offline mode and download queue pause settings, reloading favorites on offline mode transitions.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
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
                loadFavorites()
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
     * Observes raw loaded songs, active download tasks, and downloaded song IDs on [Dispatchers.Default]
     * so search/sort changes never re-subscribe to Room flows.
     */
    private fun observeSongDownloadStates() {
        viewModelScope.launch {
            val rawSongIdsFlow = rawFavoritesState
                .map { state ->
                    if (state.songs.isEmpty()) {
                        emptySet()
                    } else {
                        state.songs.mapTo(HashSet(state.songs.size)) { it.id }
                    }
                }
                .distinctUntilChanged()

            combine(
                rawSongIdsFlow,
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
     * Enables strict offline mode and reloads favorites from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads favorites from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /** Updates the active filter mode if changed. */
    fun selectFilter(filter: FavoritesFilter) {
        if (filter == _uiState.value.selectedFilter) return
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    /** Loads starred items from the Subsonic server or Room database if offline mode is active. */
    fun loadFavorites() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            settingsRepository.ensureLoaded()
            val isOffline = settingsRepository.isOfflineModeEnabledState.value
            _uiState.update { currentState ->
                currentState.copy(
                    isLoading = true,
                    isOfflineMode = isOffline,
                    error = null
                )
            }
            rawFavoritesState.value = RawFavoritesState(
                isLoading = true,
                isOfflineModeData = isOffline,
                error = null
            )

            if (isOffline) {
                combine(
                    offlineRepository.observeStarredSongs(),
                    offlineRepository.observeStarredAlbums(),
                    offlineRepository.observeStarredArtists()
                ) { songs, albums, artists ->
                    Triple(songs, albums, artists)
                }.distinctUntilChanged().collect { (songs, albums, artists) ->
                    rawFavoritesState.value = RawFavoritesState(
                        isLoading = false,
                        songs = songs,
                        albums = albums,
                        artists = artists,
                        isOfflineModeData = true,
                        error = null
                    )
                }
                return@launch
            }

            val client = withContext(Dispatchers.IO) { getSubsonicClient() }
            if (client == null) {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                rawFavoritesState.value = RawFavoritesState(
                    isLoading = false,
                    isOfflineModeData = false,
                    error = UiText.StringResource(R.string.error_user_not_authenticated)
                )
                return@launch
            }

            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val result = withContext(Dispatchers.IO) {
                    client.getStarred()
                }
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                if (getSubsonicClient() !== client) return@launch

                when (result) {
                    is SubsonicResult.Success -> {
                        val sanitized = withContext(Dispatchers.Default) {
                            SanitizedFavorites(
                                songs = deduplicateSongs(result.data.songs),
                                albums = deduplicateAlbums(result.data.albums),
                                artists = deduplicateArtists(result.data.artists)
                            )
                        }

                        favoritesRepository.syncStarredIds(
                            songIds = sanitized.songs.map { it.id },
                            albumIds = sanitized.albums.map { it.id },
                            artistIds = sanitized.artists.map { it.id }
                        )

                        if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                        if (getSubsonicClient() !== client) return@launch

                        rawFavoritesState.value = RawFavoritesState(
                            isLoading = false,
                            songs = sanitized.songs,
                            albums = sanitized.albums,
                            artists = sanitized.artists,
                            isOfflineModeData = false,
                            error = null
                        )
                    }

                    is SubsonicResult.Failure -> {
                        if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                        rawFavoritesState.value = RawFavoritesState(
                            isLoading = false,
                            isOfflineModeData = false,
                            error = ErrorMapper.formatError(result.error)
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                rawFavoritesState.value = RawFavoritesState(
                    isLoading = false,
                    isOfflineModeData = false,
                    error = ErrorMapper.formatError(e)
                )
            }
        }
    }

    /** Updates active search query; filtering runs asynchronously via [observeFilteredFavorites]. */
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
    fun setSortOption(option: SortOption<FavoritesSortCriteria>) {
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

    /**
     * Filters out songs with blank IDs and deduplicates by [Child.id] preserving first appearance.
     */
    private fun deduplicateSongs(songs: List<Child>): List<Child> {
        val seenIds = HashSet<String>(songs.size)
        return songs.filter { song ->
            song.id.isNotBlank() && seenIds.add(song.id)
        }
    }

    /**
     * Filters out albums with blank IDs and deduplicates by [Album.id] preserving first appearance.
     */
    private fun deduplicateAlbums(albums: List<Album>): List<Album> {
        val seenIds = HashSet<String>(albums.size)
        return albums.filter { album ->
            album.id.isNotBlank() && seenIds.add(album.id)
        }
    }

    /**
     * Filters out artists with blank IDs and deduplicates by [Artist.id] preserving first appearance.
     */
    private fun deduplicateArtists(artists: List<Artist>): List<Artist> {
        val seenIds = HashSet<String>(artists.size)
        return artists.filter { artist ->
            artist.id.isNotBlank() && seenIds.add(artist.id)
        }
    }

    /**
     * Applies text search filtering and deterministic sorting to current lists.
     *
     * @param songs Raw list of songs.
     * @param albums Raw list of albums.
     * @param artists Raw list of artists.
     * @param query Search query string.
     * @param sortOption Target sorting option criteria.
     * @param isAscending Sort direction (true for ascending).
     * @return [SanitizedFavorites] containing filtered and sorted songs, albums, and artists.
     */
    private fun applyFilterAndSort(
        songs: List<Child>,
        albums: List<Album>,
        artists: List<Artist>,
        query: String,
        sortOption: SortOption<FavoritesSortCriteria>,
        isAscending: Boolean
    ): SanitizedFavorites {
        val trimmedQuery = query.trim()
        val fSongs = if (trimmedQuery.isEmpty()) {
            songs
        } else {
            songs.filter {
                it.title.contains(trimmedQuery, ignoreCase = true) ||
                    (it.artist?.contains(trimmedQuery, ignoreCase = true) == true) ||
                    (it.album?.contains(trimmedQuery, ignoreCase = true) == true)
            }
        }

        val fAlbums = if (trimmedQuery.isEmpty()) {
            albums
        } else {
            albums.filter {
                it.name.contains(trimmedQuery, ignoreCase = true) ||
                    (it.artist?.contains(trimmedQuery, ignoreCase = true) == true)
            }
        }

        val fArtists = if (trimmedQuery.isEmpty()) {
            artists
        } else {
            artists.filter {
                it.name.contains(trimmedQuery, ignoreCase = true)
            }
        }

        val songComparator = when (sortOption.id) {
            FavoritesSortCriteria.NAME -> if (isAscending) songNameAscComparator else songNameDescComparator
            FavoritesSortCriteria.ARTIST -> if (isAscending) songArtistAscComparator else songArtistDescComparator
        }

        val albumComparator = when (sortOption.id) {
            FavoritesSortCriteria.NAME -> if (isAscending) albumNameAscComparator else albumNameDescComparator
            FavoritesSortCriteria.ARTIST -> if (isAscending) albumArtistAscComparator else albumArtistDescComparator
        }

        val artistComparator = if (isAscending) artistNameAscComparator else artistNameDescComparator

        return SanitizedFavorites(
            songs = fSongs.sortedWith(songComparator),
            albums = fAlbums.sortedWith(albumComparator),
            artists = fArtists.sortedWith(artistComparator)
        )
    }

    /**
     * Observes online starred ID changes using set-delta diffs and cancellable `collectLatest`
     * so toggling into Offline Mode cancels any pending metadata request and single-item favorite
     * changes update the Favorites lists without triggering an N+1 request storm.
     */
    private fun observeFavorites() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            var previousStarredState: FavoritesStateTuple? = null

            combine(
                settingsRepository.isOfflineModeEnabledState,
                favoritesRepository.starredSongIds,
                favoritesRepository.starredAlbumIds,
                favoritesRepository.starredArtistIds
            ) { isOffline, songIds, albumIds, artistIds ->
                FavoritesStateTuple(isOffline, songIds, albumIds, artistIds)
            }.distinctUntilChanged().collectLatest { current ->
                if (current.isOffline) {
                    previousStarredState = null
                    return@collectLatest
                }

                val previous = previousStarredState
                previousStarredState = current
                if (previous == null) {
                    return@collectLatest
                }

                val snapshot = rawFavoritesState.value
                if (snapshot.isLoading || snapshot.isOfflineModeData || snapshot.error != null) {
                    return@collectLatest
                }

                val currentSongIds = snapshot.songs.mapTo(HashSet(snapshot.songs.size)) { it.id }
                val currentAlbumIds = snapshot.albums.mapTo(HashSet(snapshot.albums.size)) { it.id }
                val currentArtistIds = snapshot.artists.mapTo(HashSet(snapshot.artists.size)) { it.id }

                val missingSongIds = current.songIds.filter { it.isNotBlank() && it !in currentSongIds }
                val missingAlbumIds = current.albumIds.filter { it.isNotBlank() && it !in currentAlbumIds }
                val missingArtistIds = current.artistIds.filter { it.isNotBlank() && it !in currentArtistIds }
                val hasRemovals = currentSongIds.any { it !in current.songIds } ||
                    currentAlbumIds.any { it !in current.albumIds } ||
                    currentArtistIds.any { it !in current.artistIds }

                if (missingSongIds.isEmpty() && missingAlbumIds.isEmpty() && missingArtistIds.isEmpty()) {
                    if (hasRemovals) {
                        rawFavoritesState.update { state ->
                            if (state.isLoading || state.isOfflineModeData || state.error != null) {
                                state
                            } else {
                                state.copy(
                                    songs = state.songs.filter { it.id in current.songIds },
                                    albums = state.albums.filter { it.id in current.albumIds },
                                    artists = state.artists.filter { it.id in current.artistIds }
                                )
                            }
                        }
                    }
                    return@collectLatest
                }

                val totalMissingCount = missingSongIds.size + missingAlbumIds.size + missingArtistIds.size
                if (totalMissingCount > INCREMENTAL_FETCH_THRESHOLD) {
                    refreshOnlineFavoritesFromServer()
                    return@collectLatest
                }

                val resolved = resolveMissingItems(
                    missingSongIds = missingSongIds,
                    missingAlbumIds = missingAlbumIds,
                    missingArtistIds = missingArtistIds
                ) ?: return@collectLatest

                if (settingsRepository.isOfflineModeEnabledSync()) return@collectLatest

                rawFavoritesState.update { state ->
                    if (state.isLoading || state.isOfflineModeData || state.error != null) {
                        state
                    } else {
                        val latestSongIds = favoritesRepository.starredSongIds.value
                        val latestAlbumIds = favoritesRepository.starredAlbumIds.value
                        val latestArtistIds = favoritesRepository.starredArtistIds.value

                        val mergedSongs = (resolved.songs.asSequence() + state.songs.asSequence())
                            .filter { it.id.isNotBlank() && it.id in latestSongIds }
                            .distinctBy { it.id }
                            .toList()
                        val mergedAlbums = (resolved.albums.asSequence() + state.albums.asSequence())
                            .filter { it.id.isNotBlank() && it.id in latestAlbumIds }
                            .distinctBy { it.id }
                            .toList()
                        val mergedArtists = (resolved.artists.asSequence() + state.artists.asSequence())
                            .filter { it.id.isNotBlank() && it.id in latestArtistIds }
                            .distinctBy { it.id }
                            .toList()

                        state.copy(
                            songs = mergedSongs,
                            albums = mergedAlbums,
                            artists = mergedArtists
                        )
                    }
                }
            }
        }
    }

    /**
     * Resolves a small delta of newly starred songs, albums, and artists from the playback queue,
     * Room cache, or Subsonic server on background dispatchers while respecting Offline Mode.
     */
    private suspend fun resolveMissingItems(
        missingSongIds: List<String>,
        missingAlbumIds: List<String>,
        missingArtistIds: List<String>
    ): SanitizedFavorites? {
        val client = withContext(Dispatchers.IO) { getSubsonicClient() }
        if (settingsRepository.isOfflineModeEnabledSync()) return null

        val queueById = if (missingSongIds.isNotEmpty()) {
            val queue = playerController.playbackState.value.queue
            if (queue.isEmpty()) emptyMap() else queue.associateBy { it.id }
        } else {
            emptyMap()
        }

        val resolvedSongs = ArrayList<Child>(missingSongIds.size)
        val songIdsForDb = ArrayList<String>()
        for (songId in missingSongIds) {
            val queuedSong = queueById[songId]
            if (queuedSong != null) {
                resolvedSongs.add(queuedSong)
            } else {
                songIdsForDb.add(songId)
            }
        }

        if (songIdsForDb.isNotEmpty()) {
            val dbSongsById = withContext(Dispatchers.IO) {
                database.songDao().getSongsByIds(songIdsForDb).associateBy { it.id }
            }
            for (songId in songIdsForDb) {
                val dbSong = dbSongsById[songId]?.toChild()
                if (dbSong != null) {
                    resolvedSongs.add(dbSong)
                } else if (client != null && !settingsRepository.isOfflineModeEnabledSync()) {
                    try {
                        val result = withContext(Dispatchers.IO) { client.getSong(songId) }
                        if (settingsRepository.isOfflineModeEnabledSync()) return null
                        if (result is SubsonicResult.Success && result.data.song.id.isNotBlank()) {
                            resolvedSongs.add(result.data.song)
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    }
                }
            }
        }

        val resolvedAlbums = ArrayList<Album>(missingAlbumIds.size)
        if (missingAlbumIds.isNotEmpty()) {
            val dbAlbumsById = withContext(Dispatchers.IO) {
                database.albumDao().getAlbumsByIds(missingAlbumIds).associateBy { it.id }
            }
            for (albumId in missingAlbumIds) {
                val dbAlbum = dbAlbumsById[albumId]?.toAlbum()
                if (dbAlbum != null) {
                    resolvedAlbums.add(dbAlbum)
                } else if (client != null && !settingsRepository.isOfflineModeEnabledSync()) {
                    try {
                        val result = withContext(Dispatchers.IO) { client.getAlbum(albumId) }
                        if (settingsRepository.isOfflineModeEnabledSync()) return null
                        if (result is SubsonicResult.Success && result.data.album.id.isNotBlank()) {
                            resolvedAlbums.add(result.data.album)
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    }
                }
            }
        }

        val resolvedArtists = ArrayList<Artist>(missingArtistIds.size)
        if (missingArtistIds.isNotEmpty()) {
            val dbArtistsById = withContext(Dispatchers.IO) {
                database.artistDao().getArtistsByIds(missingArtistIds).associateBy { it.id }
            }
            for (artistId in missingArtistIds) {
                val dbArtist = dbArtistsById[artistId]?.toArtist()
                if (dbArtist != null) {
                    resolvedArtists.add(dbArtist)
                } else if (client != null && !settingsRepository.isOfflineModeEnabledSync()) {
                    try {
                        val result = withContext(Dispatchers.IO) { client.getArtist(artistId) }
                        if (settingsRepository.isOfflineModeEnabledSync()) return null
                        if (result is SubsonicResult.Success && result.data.artist.id.isNotBlank()) {
                            resolvedArtists.add(result.data.artist)
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    }
                }
            }
        }

        return SanitizedFavorites(
            songs = resolvedSongs,
            albums = resolvedAlbums,
            artists = resolvedArtists
        )
    }

    /**
     * Performs a single `getStarred()` refresh when a large external favorite delta arrives.
     */
    private suspend fun refreshOnlineFavoritesFromServer() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        val client = withContext(Dispatchers.IO) { getSubsonicClient() } ?: return
        if (settingsRepository.isOfflineModeEnabledSync()) return

        try {
            val result = withContext(Dispatchers.IO) { client.getStarred() }
            if (settingsRepository.isOfflineModeEnabledSync()) return
            if (getSubsonicClient() !== client) return

            if (result is SubsonicResult.Success) {
                val sanitized = withContext(Dispatchers.Default) {
                    SanitizedFavorites(
                        songs = deduplicateSongs(result.data.songs),
                        albums = deduplicateAlbums(result.data.albums),
                        artists = deduplicateArtists(result.data.artists)
                    )
                }
                if (settingsRepository.isOfflineModeEnabledSync()) return
                rawFavoritesState.update { state ->
                    if (state.isLoading || state.isOfflineModeData || state.error != null) {
                        state
                    } else {
                        state.copy(
                            songs = sanitized.songs,
                            albums = sanitized.albums,
                            artists = sanitized.artists
                        )
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
        }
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
        val lockKey = "song_$songId"
        if (!togglingFavoriteIds.add(lockKey)) return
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
                togglingFavoriteIds.remove(lockKey)
            }
        }
    }

    /**
     * Toggles the favorite (starred) status for an album when online mode is active.
     *
     * @param albumId Target album unique ID.
     */
    fun toggleAlbumFavorite(albumId: String) {
        if (albumId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        val lockKey = "album_$albumId"
        if (!togglingFavoriteIds.add(lockKey)) return
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                favoritesRepository.toggleAlbumFavorite(albumId).onFailure { error ->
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
                togglingFavoriteIds.remove(lockKey)
            }
        }
    }

    /**
     * Toggles the favorite (starred) status for an artist when online mode is active.
     *
     * @param artistId Target artist unique ID.
     */
    fun toggleArtistFavorite(artistId: String) {
        if (artistId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        val lockKey = "artist_$artistId"
        if (!togglingFavoriteIds.add(lockKey)) return
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                favoritesRepository.toggleArtistFavorite(artistId).onFailure { error ->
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
                togglingFavoriteIds.remove(lockKey)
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
     * Enqueues all tracks of [albumId] for offline download when online mode is active.
     *
     * @param albumId Target album unique ID.
     */
    fun downloadAlbum(albumId: String) {
        if (albumId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueueAlbum(albumId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            }
        }
    }

    /**
     * Enqueues all albums and tracks of [artistId] for offline download when online mode is active.
     *
     * @param artistId Target artist unique ID.
     */
    fun downloadArtist(artistId: String) {
        if (artistId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueueArtist(artistId)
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
     * Deletes all downloaded tracks of an album from disk and Room metadata.
     *
     * @param albumId Target album unique ID.
     */
    fun deleteDownloadedAlbum(albumId: String) {
        if (albumId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedAlbum(albumId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiEvents.trySend(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Deletes all downloaded tracks of an artist from disk and Room metadata.
     *
     * @param artistId Target artist unique ID.
     */
    fun deleteDownloadedArtist(artistId: String) {
        if (artistId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedArtist(artistId)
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
                        playerController.playInstantMix(song, similarSongs)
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
     * Internal snapshot of loaded favorites before search/sort projection.
     */
    private data class RawFavoritesState(
        val isLoading: Boolean = true,
        val songs: List<Child> = emptyList(),
        val albums: List<Album> = emptyList(),
        val artists: List<Artist> = emptyList(),
        val isOfflineModeData: Boolean = false,
        val error: UiText? = null
    )

    /**
     * Deduplicated and/or filtered bundle of starred songs, albums, and artists.
     */
    private data class SanitizedFavorites(
        val songs: List<Child> = emptyList(),
        val albums: List<Album> = emptyList(),
        val artists: List<Artist> = emptyList()
    )

    /**
     * Tuple of UI filter and sort inputs driving reactive projection.
     */
    private data class FilterSortParams(
        val searchQuery: String,
        val selectedSort: SortOption<FavoritesSortCriteria>,
        val isSortAscending: Boolean
    )

    /**
     * Input bundle for resolving collection download states on [Dispatchers.Default].
     */
    private data class CollectionStatusInput(
        val albums: List<Album>,
        val artists: List<Artist>,
        val isOfflineModeData: Boolean,
        val downloadTasks: List<DownloadTaskEntity>,
        val downloadedSongIds: Set<String>,
        val roomData: CachedRoomData
    )

    /**
     * Holds cached Room database data for offline status resolution.
     *
     * @property artistsMap Map of artist ID to [OfflineArtistEntity].
     * @property artistsByNameMap Map of lowercase artist name to list of [OfflineArtistEntity].
     * @property albumsByArtistIdMap Map of artist ID to list of [OfflineAlbumEntity].
     * @property albumsByArtistNameMap Map of lowercase artist name to list of [OfflineAlbumEntity].
     * @property songsByArtistIdMap Map of artist ID to list of [OfflineSongEntity].
     * @property songsByArtistNameMap Map of lowercase artist name to list of [OfflineSongEntity].
     * @property songsByAlbumIdMap Map of album ID to list of [OfflineSongEntity].
     */
    private data class CachedRoomData(
        val artistsMap: Map<String, OfflineArtistEntity>,
        val artistsByNameMap: Map<String, List<OfflineArtistEntity>>,
        val albumsByArtistIdMap: Map<String, List<OfflineAlbumEntity>>,
        val albumsByArtistNameMap: Map<String, List<OfflineAlbumEntity>>,
        val songsByArtistIdMap: Map<String, List<OfflineSongEntity>>,
        val songsByArtistNameMap: Map<String, List<OfflineSongEntity>>,
        val songsByAlbumIdMap: Map<String, List<OfflineSongEntity>>
    )

    /**
     * ViewModel factory providing dependencies from [AppContainer].
     */
    companion object {
        /** [ViewModelProvider.Factory] instance for creating [FavoritesViewModel]. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                FavoritesViewModel(
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    getSubsonicClient = { appContainer.getAuthenticatedSubsonicClient() },
                    favoritesRepository = appContainer.favoritesRepository,
                    downloadRepository = appContainer.downloadRepository,
                    playlistsRepository = appContainer.playlistsRepository,
                    database = appContainer.database,
                    playerController = appContainer.playerController
                )
            }
        }
    }
}

/**
 * Tuple to hold combined states for observing global starred item IDs.
 *
 * @property isOffline True if strict offline mode is active.
 * @property songIds Set of starred song IDs.
 * @property albumIds Set of starred album IDs.
 * @property artistIds Set of starred artist IDs.
 */
private data class FavoritesStateTuple(
    val isOffline: Boolean,
    val songIds: Set<String>,
    val albumIds: Set<String>,
    val artistIds: Set<String>
)
