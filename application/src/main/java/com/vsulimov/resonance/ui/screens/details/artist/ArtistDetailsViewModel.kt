package com.vsulimov.resonance.ui.screens.details.artist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.data.utils.SubsonicArtistResolver
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.player.PlayerController
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * ViewModel responsible for fetching detailed artist profile, discography, download/favorite states,
 * and coordinating playback and library mutations.
 *
 * @property artistId The unique ID of the artist to fetch.
 * @property settingsRepository Repository for checking offline mode toggle and download pause state.
 * @property offlineRepository Repository for querying offline Room artist profile and downloaded song IDs.
 * @property downloadRepository Repository for observing and managing artist and album downloads.
 * @property favoritesRepository Repository for managing and observing starred artist state.
 * @property database Main Room database for resolving cached artist and album tracks.
 * @property playerController Controller for managing audio playback queues.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArtistDetailsViewModel(
    private val artistId: String,
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val favoritesRepository: FavoritesRepository,
    private val database: ResonanceDatabase,
    private val playerController: PlayerController,
    private val getSubsonicClient: () -> SubsonicClient?
) : ViewModel() {

    /** Internal result for an individual album tracklist fetch. */
    private data class AlbumSongsFetchResult(
        val albumIndex: Int,
        val songs: List<Child>,
        val isSynthetic: Boolean = false,
        val error: UiText? = null
    )

    /** Internal result for aggregating an artist's full discography tracks. */
    private data class ArtistSongsFetchResult(
        val songs: List<Child>,
        val error: UiText? = null,
        val hadFailure: Boolean = false
    )

    /** Internal result for artist radio queue generation. */
    private data class ArtistRadioResult(
        val songs: List<Child>,
        val error: UiText? = null,
        val fetchedArtistSongs: List<Child>? = null
    )

    /** Internal bundled output of background download-state resolution for an artist. */
    private data class ResolvedArtistDownloadState(
        val albumDownloadStatuses: Map<String, DownloadStatus>,
        val artistDownloadState: CollectionDownloadState
    )

    /** Mutable state flow backing [uiState]. */
    private val _uiState = MutableStateFlow(ArtistDetailsUiState())

    /** Exposes the immutable UI state for the Artist Details screen. */
    val uiState: StateFlow<ArtistDetailsUiState> = _uiState.asStateFlow()

    private val _albumDownloadStatuses = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())

    /** Exposes per-album [DownloadStatus] values for the loaded artist's discography. */
    val albumDownloadStatuses: StateFlow<Map<String, DownloadStatus>> = _albumDownloadStatuses.asStateFlow()

    private val _artistDownloadState = MutableStateFlow(CollectionDownloadState())

    /** Exposes composite download status and local track availability for the loaded artist. */
    val artistDownloadState: StateFlow<CollectionDownloadState> = _artistDownloadState.asStateFlow()

    /** Observable set of starred artist IDs managed by [favoritesRepository]. */
    val starredArtistIds: StateFlow<Set<String>> = favoritesRepository.starredArtistIds

    /** Buffered channel for one-shot UI notifications and action errors. */
    private val _uiEvents = Channel<UiText>(Channel.BUFFERED)

    /** Stream of one-shot localized messages to surface via snackbar. */
    val uiEvents: Flow<UiText> = _uiEvents.receiveAsFlow()

    /** Tracks the active coroutine job loading artist metadata. */
    private var loadJob: Job? = null

    /** Tracks the active single-flight coroutine job for Play All, Shuffle All, or Artist Radio. */
    private var actionJob: Job? = null

    /** Guards against concurrent favorite toggle requests for this artist. */
    private var isTogglingFavorite = false

    /** Main-thread-confined in-memory cache of the artist's fetched discography tracks. */
    private var cachedArtistSongs: List<Child>? = null

    init {
        observeSettings()
        observeDownloadStates()
    }

    /**
     * Observes global offline mode and download queue pause settings, reloading artist details
     * cleanly when connectivity mode changes.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            settingsRepository.isDownloadQueuePausedState.collect { isPaused ->
                _uiState.update { it.copy(isDownloadQueuePaused = isPaused) }
            }
        }

        viewModelScope.launch {
            settingsRepository.ensureLoaded()
            settingsRepository.isOfflineModeEnabledState
                .flatMapLatest { isOfflineMode ->
                    loadJob?.cancel()
                    actionJob?.cancel()
                    cachedArtistSongs = null

                    if (artistId.isBlank()) {
                        _uiState.update {
                            it.copy(
                                isOfflineMode = isOfflineMode,
                                isLoading = false,
                                isActionLoading = false,
                                actionLoadingMessage = null,
                                artist = null,
                                error = null
                            )
                        }
                        return@flatMapLatest emptyFlow()
                    }

                    val useLocalRoomSource = isOfflineMode || artistId.startsWith(Constants.SYNTHETIC_NAME_PREFIX)
                    _uiState.update {
                        it.copy(
                            isOfflineMode = isOfflineMode,
                            isLoading = true,
                            isActionLoading = false,
                            actionLoadingMessage = null,
                            artist = null,
                            error = null
                        )
                    }

                    if (useLocalRoomSource) {
                        offlineRepository.observeArtistDetails(artistId).onEach { offlineArtist ->
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    artist = offlineArtist,
                                    error = null
                                )
                            }
                        }
                    } else {
                        fetchOnlineArtistDetails()
                        emptyFlow()
                    }
                }
                .collect {}
        }
    }

    /**
     * Observes the loaded artist, Room tracks, download tasks, and downloaded song IDs on
     * [Dispatchers.Default] to resolve per-album and composite artist download statuses.
     */
    private fun observeDownloadStates() {
        viewModelScope.launch {
            val loadedArtistFlow = _uiState
                .map { it.artist }
                .distinctUntilChanged()

            combine(
                loadedArtistFlow,
                database.songDao().observeAllSongs(),
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { artist, allSongs, allTasks, allDownloadedIds ->
                if (artist == null) {
                    ResolvedArtistDownloadState(
                        albumDownloadStatuses = emptyMap(),
                        artistDownloadState = CollectionDownloadState()
                    )
                } else {
                    resolveArtistDownloadState(
                        artist = artist,
                        allSongs = allSongs,
                        allTasks = allTasks,
                        allDownloadedIds = allDownloadedIds
                    )
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { resolved ->
                _albumDownloadStatuses.value = resolved.albumDownloadStatuses
                _artistDownloadState.value = resolved.artistDownloadState
            }
        }
    }

    /**
     * Resolves per-album [DownloadStatus] and composite [CollectionDownloadState] for [artist]
     * supporting normal albums, compilation tracks, and synthetic `name_`-prefixed entries.
     */
    private fun resolveArtistDownloadState(
        artist: Artist,
        allSongs: List<OfflineSongEntity>,
        allTasks: List<DownloadTaskEntity>,
        allDownloadedIds: Set<String>
    ): ResolvedArtistDownloadState {
        val tasksBySongId = allTasks.associateBy { it.songId }
        val cleanArtistName = artist.name.trim().lowercase(Locale.ROOT)
        val syntheticArtistName = artist.id
            .takeIf { it.startsWith(Constants.SYNTHETIC_NAME_PREFIX) }
            ?.removePrefix(Constants.SYNTHETIC_NAME_PREFIX)
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() }

        val songsByAlbumId = HashMap<String, MutableList<OfflineSongEntity>>()
        val directArtistSongs = ArrayList<OfflineSongEntity>()

        for (song in allSongs) {
            val songAlbumId = song.albumId
            if (!songAlbumId.isNullOrBlank()) {
                songsByAlbumId.getOrPut(songAlbumId) { ArrayList() }.add(song)
            }
            val songArtistName = song.artist?.trim()?.lowercase(Locale.ROOT)
            val matchesArtist = song.artistId == artist.id ||
                (cleanArtistName.isNotEmpty() && songArtistName == cleanArtistName) ||
                (syntheticArtistName != null && songArtistName == syntheticArtistName)
            if (matchesArtist) {
                directArtistSongs.add(song)
            }
        }

        val allArtistSongIds = LinkedHashSet<String>(directArtistSongs.size)
        for (song in directArtistSongs) {
            allArtistSongIds.add(song.id)
        }

        val albumStatusMap = buildMap<String, DownloadStatus>(artist.albums.size) {
            for (album in artist.albums) {
                val songIds = LinkedHashSet<String>(album.songs.size)
                for (song in album.songs) {
                    if (song.id.isNotBlank()) {
                        songIds.add(song.id)
                    }
                }
                if (album.id.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) {
                    val cleanAlbumName = album.name.trim().lowercase(Locale.ROOT)
                    val targetSyntheticKey = album.id.removePrefix(Constants.SYNTHETIC_NAME_PREFIX)
                    for (song in directArtistSongs) {
                        if (song.albumId.isNullOrBlank()) {
                            val songAlbumKey = song.album?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
                            val matchesAlbumName = (cleanAlbumName.isNotEmpty() && songAlbumKey == cleanAlbumName) ||
                                (songAlbumKey != null && songAlbumKey == targetSyntheticKey) ||
                                (cleanAlbumName.isEmpty() && songAlbumKey == null)
                            if (matchesAlbumName) {
                                songIds.add(song.id)
                            }
                        }
                    }
                } else {
                    val roomAlbumSongs = songsByAlbumId[album.id]
                    if (roomAlbumSongs != null) {
                        for (song in roomAlbumSongs) {
                            songIds.add(song.id)
                        }
                    }
                }

                allArtistSongIds.addAll(songIds)

                val songIdList = songIds.toList()
                val expectedCount = album.songCount?.takeIf { it > 0 } ?: songIdList.size
                val status = DownloadUtils.resolveCollectionDownloadStatus(
                    songIds = songIdList,
                    tasksBySongId = tasksBySongId,
                    downloadedSongIds = allDownloadedIds,
                    expectedTotalCount = expectedCount
                )
                put(album.id, status)
            }
        }

        val artistSongIdList = allArtistSongIds.toList()
        val hasDownloadedOrActiveSongs = DownloadUtils.hasDownloadedOrActiveSongs(
            songIds = artistSongIdList,
            tasksBySongId = tasksBySongId,
            downloadedSongIds = allDownloadedIds
        )

        val expectedAlbumCount = artist.albumCount.takeIf { it > 0 } ?: artist.albums.size
        val isAllAlbumsDownloaded = artist.albums.isNotEmpty() &&
            artist.albums.size >= expectedAlbumCount &&
            artist.albums.all { albumStatusMap[it.id] == DownloadStatus.DOWNLOADED }

        val compositeStatus = if (isAllAlbumsDownloaded) {
            DownloadStatus.DOWNLOADED
        } else {
            val looseStatus = if (artistSongIdList.isNotEmpty()) {
                DownloadUtils.resolveCollectionDownloadStatus(
                    songIds = artistSongIdList,
                    tasksBySongId = tasksBySongId,
                    downloadedSongIds = allDownloadedIds,
                    expectedTotalCount = artistSongIdList.size
                )
            } else {
                DownloadStatus.NOT_DOWNLOADED
            }
            when {
                albumStatusMap.values.any { it == DownloadStatus.DOWNLOADING } ||
                    looseStatus == DownloadStatus.DOWNLOADING -> DownloadStatus.DOWNLOADING

                albumStatusMap.values.any { it == DownloadStatus.QUEUED } ||
                    looseStatus == DownloadStatus.QUEUED -> DownloadStatus.QUEUED

                albumStatusMap.values.any { it == DownloadStatus.FAILED } ||
                    looseStatus == DownloadStatus.FAILED -> DownloadStatus.FAILED

                else -> DownloadStatus.NOT_DOWNLOADED
            }
        }

        return ResolvedArtistDownloadState(
            albumDownloadStatuses = albumStatusMap,
            artistDownloadState = CollectionDownloadState(
                status = compositeStatus,
                hasDownloadedOrActiveSongs = hasDownloadedOrActiveSongs
            )
        )
    }

    /**
     * Enables strict offline mode and reloads artist details from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads artist details from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Reloads artist profile and discography from the Subsonic server when in online mode for a
     * non-synthetic artist ID. Local Room sources are observed reactively and skip retry calls.
     */
    fun loadArtistDetails() {
        if (artistId.isBlank()) return
        if (settingsRepository.isOfflineModeEnabledState.value) return
        if (artistId.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) return
        fetchOnlineArtistDetails()
    }

    /**
     * Toggles the favorite (starred) status for the loaded non-synthetic artist in online mode.
     */
    fun toggleArtistFavorite() {
        val targetArtistId = _uiState.value.artist?.id
            ?.takeIf { it.isNotBlank() && !it.startsWith(Constants.SYNTHETIC_NAME_PREFIX) }
            ?: return
        if (settingsRepository.isOfflineModeEnabledSync() || isTogglingFavorite) return
        isTogglingFavorite = true
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                favoritesRepository.toggleArtistFavorite(targetArtistId).onFailure { error ->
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
                isTogglingFavorite = false
            }
        }
    }

    /**
     * Enqueues the loaded non-synthetic artist discography for offline download in online mode.
     */
    fun downloadArtist() {
        val targetArtistId = _uiState.value.artist?.id
            ?.takeIf { it.isNotBlank() && !it.startsWith(Constants.SYNTHETIC_NAME_PREFIX) }
            ?: return
        if (settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueueArtist(targetArtistId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            }
        }
    }

    /**
     * Deletes all downloaded tracks belonging to [targetArtistId] from local storage and Room.
     *
     * @param targetArtistId Unique identifier of the artist to remove from offline storage.
     */
    fun deleteDownloadedArtist(targetArtistId: String) {
        if (targetArtistId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedArtist(targetArtistId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiEvents.trySend(ErrorMapper.formatError(e))
            }
        }
    }

    /**
     * Executes an online Subsonic artist lookup with cancellation, offline-mode, and session guards.
     */
    private fun fetchOnlineArtistDetails() {
        loadJob?.cancel()
        cachedArtistSongs = null
        _uiState.update { it.copy(isLoading = true, artist = null, error = null) }

        loadJob = viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            val client = withContext(Dispatchers.IO) { getSubsonicClient() }
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            if (client == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        artist = null,
                        error = UiText.StringResource(R.string.error_user_not_authenticated)
                    )
                }
                return@launch
            }

            try {
                val result = withContext(Dispatchers.IO) {
                    if (settingsRepository.isOfflineModeEnabledSync()) return@withContext null
                    SubsonicArtistResolver.getArtistWithFallback(client, artistId)
                } ?: return@launch

                if (settingsRepository.isOfflineModeEnabledSync() || getSubsonicClient() !== client) {
                    return@launch
                }

                when (result) {
                    is SubsonicResult.Success -> {
                        val fetchedArtist = result.data
                        if (
                            fetchedArtist.id.isNotBlank() &&
                            !fetchedArtist.id.startsWith(Constants.SYNTHETIC_NAME_PREFIX) &&
                            !fetchedArtist.starred.isNullOrBlank()
                        ) {
                            favoritesRepository.registerStarredArtist(fetchedArtist.id)
                        }
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                artist = fetchedArtist,
                                error = null
                            )
                        }
                    }

                    is SubsonicResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                artist = null,
                                error = ErrorMapper.formatError(result.error)
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (settingsRepository.isOfflineModeEnabledSync() || getSubsonicClient() !== client) {
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        artist = null,
                        error = ErrorMapper.formatError(e)
                    )
                }
            }
        }
    }

    /**
     * Fetches all tracks of the artist across their albums and triggers playback from index 0.
     */
    fun playAllArtistSongs() {
        executeArtistPlayAction(shuffle = false)
    }

    /**
     * Fetches all tracks of the artist across their albums and triggers shuffled playback.
     */
    fun shuffleAllArtistSongs() {
        executeArtistPlayAction(shuffle = true)
    }

    /**
     * Generates a radio queue for the artist and starts playback.
     */
    fun startArtistRadio() {
        if (
            artistId.isBlank() ||
            settingsRepository.isOfflineModeEnabledSync() ||
            _uiState.value.isActionLoading
        ) {
            return
        }
        val artist = _uiState.value.artist ?: return

        actionJob?.cancel()
        val cachedSnapshot = cachedArtistSongs?.takeIf { it.isNotEmpty() }
        actionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isActionLoading = true,
                    actionLoadingMessage = UiText.StringResource(R.string.loading_artist_radio)
                )
            }
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val client = withContext(Dispatchers.IO) { getSubsonicClient() }
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                if (client == null) {
                    _uiEvents.trySend(UiText.StringResource(R.string.error_user_not_authenticated))
                    return@launch
                }

                val radioOutcome = withContext(Dispatchers.IO) {
                    generateArtistRadioQueue(client, artist, cachedSnapshot)
                }
                if (settingsRepository.isOfflineModeEnabledSync() || getSubsonicClient() !== client) {
                    return@launch
                }

                radioOutcome.fetchedArtistSongs?.let { fetched ->
                    cachedArtistSongs = fetched
                }

                if (radioOutcome.songs.isNotEmpty()) {
                    playerController.playQueue(radioOutcome.songs, 0)
                } else {
                    _uiEvents.trySend(
                        radioOutcome.error ?: UiText.StringResource(R.string.empty_songs_title)
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            } finally {
                _uiState.update { it.copy(isActionLoading = false, actionLoadingMessage = null) }
            }
        }
    }

    /**
     * Executes single-flight playback or shuffled playback for all tracks associated with the artist.
     *
     * @param shuffle If true, the fetched track list will be shuffled before playback.
     */
    private fun executeArtistPlayAction(shuffle: Boolean) {
        if (artistId.isBlank() || _uiState.value.isActionLoading) return
        val currentArtist = _uiState.value.artist ?: return

        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(isActionLoading = true, actionLoadingMessage = null) }
            try {
                val useLocalRoomSource = settingsRepository.isOfflineModeEnabledSync() ||
                    artistId.startsWith(Constants.SYNTHETIC_NAME_PREFIX)

                if (useLocalRoomSource) {
                    val localQueue = withContext(Dispatchers.Default) {
                        val rawSongs = currentArtist.albums
                            .asSequence()
                            .flatMap { it.songs.asSequence() }
                            .filter { it.isPlayableTrack() }
                            .distinctBy { it.id }
                            .toList()
                        if (shuffle) rawSongs.shuffled() else rawSongs
                    }
                    if (localQueue.isNotEmpty()) {
                        playerController.playQueue(localQueue, 0)
                    } else {
                        _uiEvents.trySend(UiText.StringResource(R.string.empty_songs_title))
                    }
                    return@launch
                }

                val client = withContext(Dispatchers.IO) { getSubsonicClient() }
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                if (client == null) {
                    _uiEvents.trySend(UiText.StringResource(R.string.error_user_not_authenticated))
                    return@launch
                }

                val cachedSnapshot = cachedArtistSongs?.takeIf { it.isNotEmpty() }
                val fetchOutcome = if (cachedSnapshot != null) {
                    ArtistSongsFetchResult(songs = cachedSnapshot)
                } else {
                    fetchArtistSongsFromServer(client, currentArtist)
                }

                if (settingsRepository.isOfflineModeEnabledSync() || getSubsonicClient() !== client) {
                    return@launch
                }

                if (cachedSnapshot == null && fetchOutcome.songs.isNotEmpty() && !fetchOutcome.hadFailure) {
                    cachedArtistSongs = fetchOutcome.songs
                }

                if (fetchOutcome.songs.isNotEmpty()) {
                    val queue = withContext(Dispatchers.Default) {
                        if (shuffle) fetchOutcome.songs.shuffled() else fetchOutcome.songs
                    }
                    if (!settingsRepository.isOfflineModeEnabledSync() && getSubsonicClient() === client) {
                        playerController.playQueue(queue, 0)
                    }
                } else {
                    _uiEvents.trySend(
                        fetchOutcome.error ?: UiText.StringResource(R.string.empty_songs_title)
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
            } finally {
                _uiState.update { it.copy(isActionLoading = false, actionLoadingMessage = null) }
            }
        }
    }

    /**
     * Fetches the artist's discography tracks across all albums with bounded concurrency,
     * preserving already populated tracks on synthetic `name_` albums and offline-safe guards.
     *
     * @param client Authenticated [SubsonicClient] for network requests.
     * @param artist Loaded [Artist] profile containing the discography album list.
     * @param cachedSnapshot Optional pre-cached track list to bypass redundant network requests.
     * @return [ArtistSongsFetchResult] containing sorted unique tracks and optional failure info.
     */
    private suspend fun fetchArtistSongsFromServer(
        client: SubsonicClient,
        artist: Artist,
        cachedSnapshot: List<Child>? = null
    ): ArtistSongsFetchResult {
        cachedSnapshot?.takeIf { it.isNotEmpty() }?.let {
            return ArtistSongsFetchResult(songs = it)
        }
        if (artist.albums.isEmpty() || settingsRepository.isOfflineModeEnabledSync()) {
            return ArtistSongsFetchResult(songs = emptyList())
        }

        val semaphore = Semaphore(MAX_CONCURRENT_ALBUM_FETCHES)
        val albumResults = coroutineScope {
            artist.albums.mapIndexed { albumIndex, album ->
                async(Dispatchers.IO) {
                    if (album.id.isBlank() || album.id.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) {
                        return@async AlbumSongsFetchResult(
                            albumIndex = albumIndex,
                            songs = album.songs,
                            isSynthetic = true
                        )
                    }
                    semaphore.withPermit {
                        if (settingsRepository.isOfflineModeEnabledSync()) {
                            return@withPermit AlbumSongsFetchResult(albumIndex = albumIndex, songs = emptyList())
                        }
                        try {
                            when (val result = client.getAlbum(album.id)) {
                                is SubsonicResult.Success -> {
                                    AlbumSongsFetchResult(
                                        albumIndex = albumIndex,
                                        songs = result.data.album.songs
                                    )
                                }

                                is SubsonicResult.Failure -> {
                                    if (album.songs.isNotEmpty()) {
                                        AlbumSongsFetchResult(albumIndex = albumIndex, songs = album.songs)
                                    } else {
                                        AlbumSongsFetchResult(
                                            albumIndex = albumIndex,
                                            songs = emptyList(),
                                            error = ErrorMapper.formatError(result.error)
                                        )
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            if (album.songs.isNotEmpty()) {
                                AlbumSongsFetchResult(albumIndex = albumIndex, songs = album.songs)
                            } else {
                                AlbumSongsFetchResult(
                                    albumIndex = albumIndex,
                                    songs = emptyList(),
                                    error = ErrorMapper.formatError(e)
                                )
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        if (settingsRepository.isOfflineModeEnabledSync()) {
            return ArtistSongsFetchResult(songs = emptyList())
        }

        return withContext(Dispatchers.Default) {
            var firstError: UiText? = null
            var hadFailure = false
            val seenSongIds = HashSet<String>()
            val sortedSongs = ArrayList<Child>()

            for (albumResult in albumResults.sortedBy { it.albumIndex }) {
                if (albumResult.error != null) {
                    hadFailure = true
                    if (firstError == null) {
                        firstError = albumResult.error
                    }
                }
                val filteredTracks = albumResult.songs
                    .asSequence()
                    .filter { it.isPlayableTrack() }
                val orderedTracks = if (albumResult.isSynthetic) {
                    filteredTracks.sortedWith(trackOrderComparator)
                } else {
                    filteredTracks
                }
                for (song in orderedTracks) {
                    if (seenSongIds.add(song.id)) {
                        sortedSongs.add(song)
                    }
                }
            }

            ArtistSongsFetchResult(
                songs = sortedSongs,
                error = if (sortedSongs.isEmpty()) firstError else null,
                hadFailure = hadFailure
            )
        }
    }

    /**
     * Generates a radio queue for the artist by combining their top songs, similar songs to a seed
     * track, top songs from similar artists, and fallback tracks from their own top songs and
     * discography when similarity metadata is sparse.
     *
     * @param client Authenticated [SubsonicClient] for network requests.
     * @param artist Seed [Artist] used for generating the queue.
     * @param cachedSnapshot Optional pre-cached discography tracks for the artist.
     * @return [ArtistRadioResult] containing unique playable tracks and optional failure info.
     */
    private suspend fun generateArtistRadioQueue(
        client: SubsonicClient,
        artist: Artist,
        cachedSnapshot: List<Child>?
    ): ArtistRadioResult {
        val queueById = LinkedHashMap<String, Child>(Constants.INSTANT_MIX_TRACK_COUNT)
        var firstError: UiText? = null
        var discographyFetchResult: ArtistSongsFetchResult? = null

        fun addPlayableSongs(songs: List<Child>) {
            for (song in songs) {
                if (queueById.size >= Constants.INSTANT_MIX_TRACK_COUNT) break
                if (song.isPlayableTrack()) {
                    queueById.putIfAbsent(song.id, song)
                }
            }
        }

        val normalizedArtistName = artist.name.trim()
        val topSongs = if (normalizedArtistName.isNotEmpty() && !settingsRepository.isOfflineModeEnabledSync()) {
            try {
                when (val result = client.getTopSongs(normalizedArtistName, count = RADIO_TOP_SONGS_COUNT)) {
                    is SubsonicResult.Success -> result.data.songs.filter { it.isPlayableTrack() }

                    is SubsonicResult.Failure -> {
                        firstError = ErrorMapper.formatError(result.error)
                        emptyList()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                firstError = ErrorMapper.formatError(e)
                emptyList()
            }
        } else {
            emptyList()
        }

        val seedSong = topSongs.firstOrNull() ?: run {
            val fetched = fetchArtistSongsFromServer(client, artist, cachedSnapshot)
            discographyFetchResult = fetched
            if (firstError == null) {
                firstError = fetched.error
            }
            fetched.songs.firstOrNull()
        }

        if (seedSong != null) {
            queueById.putIfAbsent(seedSong.id, seedSong)
            if (!settingsRepository.isOfflineModeEnabledSync()) {
                try {
                    when (
                        val similarResult = client.getSimilarSongs(
                            seedSong.id,
                            count = Constants.INSTANT_MIX_TRACK_COUNT
                        )
                    ) {
                        is SubsonicResult.Success -> addPlayableSongs(similarResult.data.songs)

                        is SubsonicResult.Failure -> {
                            if (firstError == null) {
                                firstError = ErrorMapper.formatError(similarResult.error)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (firstError == null) {
                        firstError = ErrorMapper.formatError(e)
                    }
                }
            }
        }

        if (
            queueById.size < RADIO_MIN_QUEUE_SIZE &&
            !settingsRepository.isOfflineModeEnabledSync() &&
            artist.id.isNotBlank() &&
            !artist.id.startsWith(Constants.SYNTHETIC_NAME_PREFIX)
        ) {
            val artistInfoResult = try {
                client.getArtistInfo(artist.id, count = RADIO_SIMILAR_ARTISTS_FETCH_COUNT)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (firstError == null) {
                    firstError = ErrorMapper.formatError(e)
                }
                null
            }

            if (artistInfoResult is SubsonicResult.Success) {
                val similarArtists = artistInfoResult.data.artistInfo.similarArtists
                    .asSequence()
                    .filter { it.name.trim().isNotEmpty() }
                    .take(RADIO_MAX_SIMILAR_ARTISTS)
                for (similarArtist in similarArtists) {
                    if (
                        queueById.size >= Constants.INSTANT_MIX_TRACK_COUNT ||
                        settingsRepository.isOfflineModeEnabledSync()
                    ) {
                        break
                    }
                    val simTopResult = try {
                        client.getTopSongs(
                            similarArtist.name.trim(),
                            count = RADIO_SIMILAR_ARTIST_TOP_SONGS_COUNT
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        null
                    }
                    if (simTopResult is SubsonicResult.Success) {
                        addPlayableSongs(simTopResult.data.songs)
                    }
                }
            } else if (artistInfoResult is SubsonicResult.Failure && firstError == null) {
                firstError = ErrorMapper.formatError(artistInfoResult.error)
            }
        }

        if (queueById.size < RADIO_MIN_QUEUE_SIZE && topSongs.isNotEmpty()) {
            addPlayableSongs(topSongs)
        }

        if (queueById.size < RADIO_MIN_QUEUE_SIZE && !settingsRepository.isOfflineModeEnabledSync()) {
            val discography = discographyFetchResult ?: fetchArtistSongsFromServer(
                client = client,
                artist = artist,
                cachedSnapshot = cachedSnapshot
            ).also { discographyFetchResult = it }
            if (discography.songs.isNotEmpty()) {
                val shuffledDiscography = withContext(Dispatchers.Default) {
                    discography.songs.shuffled()
                }
                addPlayableSongs(shuffledDiscography)
            } else if (firstError == null) {
                firstError = discography.error
            }
        }

        val cacheableDiscography = discographyFetchResult
            ?.takeIf { cachedSnapshot == null && !it.hadFailure && it.songs.isNotEmpty() }
            ?.songs

        return ArtistRadioResult(
            songs = queueById.values.toList(),
            error = if (queueById.isEmpty()) firstError else null,
            fetchedArtistSongs = cacheableDiscography
        )
    }

    /**
     * Returns true if this [Child] represents a playable audio track with a non-blank ID.
     */
    private fun Child.isPlayableTrack(): Boolean = !isDir && !isVideo && id.isNotBlank()

    companion object {
        /** Number of top songs requested for the target artist when building radio. */
        private const val RADIO_TOP_SONGS_COUNT = 20

        /** Minimum unique radio track count before falling back to similar artists or discography. */
        private const val RADIO_MIN_QUEUE_SIZE = 15

        /** Maximum number of similar artists requested via `getArtistInfo`. */
        private const val RADIO_SIMILAR_ARTISTS_FETCH_COUNT = 10

        /** Maximum number of similar artists queried for top songs. */
        private const val RADIO_MAX_SIMILAR_ARTISTS = 5

        /** Number of top songs fetched per similar artist. */
        private const val RADIO_SIMILAR_ARTIST_TOP_SONGS_COUNT = 10

        /** Maximum concurrent album tracklist requests to avoid overloading self-hosted servers. */
        private const val MAX_CONCURRENT_ALBUM_FETCHES = 6

        /** Deterministic comparator ordering tracks by track number, title, and ID. */
        private val trackOrderComparator = compareBy<Child>(
            { song -> if ((song.track ?: 0) <= 0) 1 else 0 },
            { song -> (song.track ?: 0).coerceAtLeast(0) },
            { song -> song.title },
            { song -> song.id }
        )

        /**
         * Returns a [ViewModelProvider.Factory] parameterized with [artistId].
         *
         * @param artistId Unique identifier of the target artist.
         * @return Configured [ViewModelProvider.Factory].
         */
        fun provideFactory(artistId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                ArtistDetailsViewModel(
                    artistId = artistId,
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    downloadRepository = appContainer.downloadRepository,
                    favoritesRepository = appContainer.favoritesRepository,
                    database = appContainer.database,
                    playerController = appContainer.playerController,
                    getSubsonicClient = appContainer::getAuthenticatedSubsonicClient
                )
            }
        }
    }
}
