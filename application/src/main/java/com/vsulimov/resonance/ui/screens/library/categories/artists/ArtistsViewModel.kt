package com.vsulimov.resonance.ui.screens.library.categories.artists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.ArtistIndex
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.ui.components.SortOption
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Fallback section header for numeric, symbolic, or unsorted artist groupings. */
private const val DEFAULT_INDEX_HEADER = "#"

/**
 * ViewModel responsible for fetching, filtering, sorting, and resolving download statuses for artists.
 *
 * @property settingsRepository Repository for checking offline mode and download queue pause state.
 * @property offlineRepository Repository for querying offline Room artists.
 * @property downloadRepository Repository for active download tasks.
 * @property database Main Room database for reading artist, album, and song metadata.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArtistsViewModel(
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val database: ResonanceDatabase,
    private val getSubsonicClient: () -> SubsonicClient?
) : ViewModel() {

    private val _uiState = MutableStateFlow(ArtistsUiState())

    /** Exposes the immutable UI state for the Artists screen. */
    val uiState: StateFlow<ArtistsUiState> = _uiState.asStateFlow()

    private val _artistStatuses = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())

    /** Exposes per-artist [DownloadStatus] values separated from screen list state. */
    val artistStatuses: StateFlow<Map<String, DownloadStatus>> = _artistStatuses.asStateFlow()

    private val rawArtistsState = MutableStateFlow(RawArtistsState())

    private var loadJob: Job? = null

    private val artistNameAscComparator = compareBy<Artist>(
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val artistNameDescComparator = compareByDescending<Artist> {
        it.name.trim().lowercase(Locale.ROOT)
    }.thenByDescending { it.id }

    private val artistAlbumCountAscComparator = compareBy<Artist>(
        { it.albumCount },
        { it.name.trim().lowercase(Locale.ROOT) },
        { it.id }
    )

    private val artistAlbumCountDescComparator = compareByDescending<Artist> {
        it.albumCount
    }.thenBy { it.name.trim().lowercase(Locale.ROOT) }
        .thenBy { it.id }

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
        observeFilteredArtists()
        observeArtistStatuses()
    }

    /**
     * Combines raw loaded artists with active search and sort criteria on [Dispatchers.Default]
     * to avoid main-thread sorting/filtering work and keep list transitions atomic.
     */
    private fun observeFilteredArtists() {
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
                rawArtistsState,
                filterSortParamsFlow
            ) { rawState, params ->
                rawState to params
            }.mapLatest { (rawState, params) ->
                val filteredIndexes = if (rawState.artists.isEmpty()) {
                    emptyList()
                } else {
                    applyFilterAndSort(
                        artists = rawState.artists,
                        query = params.searchQuery,
                        sortOption = params.selectedSort,
                        isAscending = params.isSortAscending
                    )
                }
                rawState to filteredIndexes
            }.flowOn(Dispatchers.Default).collect { (rawState, filteredIndexes) ->
                _uiState.update { currentState ->
                    currentState.copy(
                        isLoading = rawState.isLoading,
                        filteredArtistIndexes = filteredIndexes,
                        error = rawState.error
                    )
                }
            }
        }
    }

    /**
     * Observes loaded artists, download tasks, downloaded song IDs, and Room metadata
     * to compute and emit each artist's [DownloadStatus].
     */
    private fun observeArtistStatuses() {
        viewModelScope.launch {
            val loadedArtistsFlow = rawArtistsState
                .map { state -> state.artists to state.isOfflineModeData }
                .distinctUntilChanged()

            combine(
                loadedArtistsFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds(),
                roomDataFlow
            ) { artistsPair, downloadTasks, downloadedSongIds, roomData ->
                Quadruple(artistsPair.first, artistsPair.second, downloadTasks, downloadedSongIds) to roomData
            }.mapLatest { (input, roomData) ->
                val (artists, isOfflineModeData, downloadTasks, downloadedSongIds) = input
                if (artists.isEmpty()) return@mapLatest emptyMap()

                if (isOfflineModeData) {
                    return@mapLatest buildMap(artists.size) {
                        for (artist in artists) {
                            put(artist.id, DownloadStatus.DOWNLOADED)
                        }
                    }
                }

                if (downloadTasks.isEmpty() && downloadedSongIds.isEmpty()) {
                    return@mapLatest emptyMap()
                }

                val tasksBySongId = downloadTasks.associateBy { it.songId }

                buildMap(artists.size) {
                    for (artist in artists) {
                        put(
                            artist.id,
                            resolveOnlineArtistStatus(
                                artist = artist,
                                roomData = roomData,
                                tasksBySongId = tasksBySongId,
                                downloadedSongIds = downloadedSongIds
                            )
                        )
                    }
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { statusMap ->
                _artistStatuses.value = statusMap
            }
        }
    }

    /**
     * Resolves the composite [DownloadStatus] for an artist in online mode without false positives
     * for partially downloaded discographies.
     */
    private fun resolveOnlineArtistStatus(
        artist: Artist,
        roomData: CachedRoomData,
        tasksBySongId: Map<String, com.vsulimov.resonance.data.db.entity.DownloadTaskEntity>,
        downloadedSongIds: Set<String>
    ): DownloadStatus {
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

        if (isFullyDownloaded) {
            return DownloadStatus.DOWNLOADED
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

        if (allArtistSongIds.isEmpty()) {
            return DownloadStatus.NOT_DOWNLOADED
        }

        val partialStatus = DownloadUtils.resolveCollectionDownloadStatus(
            songIds = allArtistSongIds,
            tasksBySongId = tasksBySongId,
            downloadedSongIds = downloadedSongIds,
            expectedTotalCount = allArtistSongIds.size
        )

        return when (partialStatus) {
            DownloadStatus.DOWNLOADING,
            DownloadStatus.QUEUED,
            DownloadStatus.FAILED -> partialStatus

            DownloadStatus.DOWNLOADED,
            DownloadStatus.NOT_DOWNLOADED -> DownloadStatus.NOT_DOWNLOADED
        }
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
     * Observes offline mode and download queue pause settings, reloading artists on offline mode transitions.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            settingsRepository.isOfflineModeEnabledState.collect { isOffline ->
                _uiState.update { it.copy(isOfflineMode = isOffline) }
                loadArtists()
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
     * Enables strict offline mode and reloads artists from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads artists from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Loads the list of artists from the offline Room database when offline mode is active,
     * or from the Subsonic server otherwise.
     */
    fun loadArtists() {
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
            rawArtistsState.value = RawArtistsState(
                isLoading = true,
                artists = emptyList(),
                isOfflineModeData = isOffline,
                error = null
            )

            if (isOffline) {
                offlineRepository.observeAllArtists().collect { artists ->
                    val deduplicatedArtists = deduplicateArtists(artists)
                    rawArtistsState.value = RawArtistsState(
                        isLoading = false,
                        artists = deduplicatedArtists,
                        isOfflineModeData = true,
                        error = null
                    )
                }
                return@launch
            }

            val client = withContext(Dispatchers.IO) { getSubsonicClient() }
            if (client == null) {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                rawArtistsState.value = RawArtistsState(
                    isLoading = false,
                    artists = emptyList(),
                    isOfflineModeData = false,
                    error = UiText.StringResource(R.string.error_user_not_authenticated)
                )
                return@launch
            }

            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val result = withContext(Dispatchers.IO) {
                    client.getArtists()
                }
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch

                when (result) {
                    is SubsonicResult.Success -> {
                        val deduplicatedArtists = withContext(Dispatchers.Default) {
                            val rawArtists = result.data.artists.flatMap { it.artists }
                            deduplicateArtists(rawArtists)
                        }
                        rawArtistsState.value = RawArtistsState(
                            isLoading = false,
                            artists = deduplicatedArtists,
                            isOfflineModeData = false,
                            error = null
                        )
                    }

                    is SubsonicResult.Failure -> {
                        rawArtistsState.value = RawArtistsState(
                            isLoading = false,
                            artists = emptyList(),
                            isOfflineModeData = false,
                            error = ErrorMapper.formatError(result.error)
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                rawArtistsState.value = RawArtistsState(
                    isLoading = false,
                    artists = emptyList(),
                    isOfflineModeData = false,
                    error = ErrorMapper.formatError(e)
                )
            }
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

    /** Updates active search query; filtering runs asynchronously via [observeFilteredArtists]. */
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
    fun setSortOption(option: SortOption<ArtistSortCriteria>) {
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
     * Applies search filtering, deterministic sorting, and alphabetical index grouping to [artists].
     *
     * @param artists Deduplicated list of artists.
     * @param query Search query string.
     * @param sortOption Selected sorting option.
     * @param isAscending True for ascending order, false for descending.
     * @return Filtered and sorted list of [ArtistIndex] groups.
     */
    private fun applyFilterAndSort(
        artists: List<Artist>,
        query: String,
        sortOption: SortOption<ArtistSortCriteria>,
        isAscending: Boolean
    ): List<ArtistIndex> {
        val trimmedQuery = query.trim()
        val filtered = if (trimmedQuery.isEmpty()) {
            artists
        } else {
            artists.filter { it.name.contains(trimmedQuery, ignoreCase = true) }
        }

        if (filtered.isEmpty()) {
            return emptyList()
        }

        val comparator = when (sortOption.id) {
            ArtistSortCriteria.NAME -> if (isAscending) {
                artistNameAscComparator
            } else {
                artistNameDescComparator
            }

            ArtistSortCriteria.ALBUM_COUNT -> if (isAscending) {
                artistAlbumCountAscComparator
            } else {
                artistAlbumCountDescComparator
            }
        }

        val sorted = filtered.sortedWith(comparator)

        if (sortOption.id == ArtistSortCriteria.ALBUM_COUNT) {
            return listOf(ArtistIndex(name = DEFAULT_INDEX_HEADER, artists = sorted))
        }

        val grouped = LinkedHashMap<String, MutableList<Artist>>()
        for (artist in sorted) {
            val firstChar = artist.name.trim().firstOrNull()?.uppercaseChar()
            val indexName = if (firstChar != null && firstChar.isLetter()) {
                firstChar.toString()
            } else {
                DEFAULT_INDEX_HEADER
            }
            grouped.getOrPut(indexName) { ArrayList() }.add(artist)
        }

        return grouped.map { (indexName, artistList) ->
            ArtistIndex(name = indexName, artists = artistList)
        }
    }

    /**
     * Internal snapshot of loaded artists before search/sort projection.
     */
    private data class RawArtistsState(
        val isLoading: Boolean = true,
        val artists: List<Artist> = emptyList(),
        val isOfflineModeData: Boolean = false,
        val error: UiText? = null
    )

    /**
     * Tuple of UI filter and sort inputs driving reactive projection.
     */
    private data class FilterSortParams(
        val searchQuery: String,
        val selectedSort: SortOption<ArtistSortCriteria>,
        val isSortAscending: Boolean
    )

    /**
     * Tuple wrapper for combining four status inputs before pairing with Room metadata.
     */
    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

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
     * ViewModel factory providing dependencies from [com.vsulimov.resonance.core.di.AppContainer].
     */
    companion object {
        /** [ViewModelProvider.Factory] instance for creating [ArtistsViewModel]. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                ArtistsViewModel(
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    downloadRepository = appContainer.downloadRepository,
                    database = appContainer.database,
                    getSubsonicClient = { appContainer.getAuthenticatedSubsonicClient() }
                )
            }
        }
    }
}
