package com.vsulimov.resonance.ui.screens.details.album

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.CollectionDownloadState
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.domain.repository.PlaylistsRepository
import com.vsulimov.resonance.player.PlayerController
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Timeout in milliseconds to keep shared playlist flows active after UI subscription stops. */
private const val FLOW_STOP_TIMEOUT_MS = 5_000L

/**
 * ViewModel responsible for fetching album details, resolving download and favorite state,
 * triggering playback, and coordinating track/album/playlist mutations.
 *
 * @property albumId The unique ID of the album to fetch.
 * @property settingsRepository Repository for checking offline mode toggle and download pause state.
 * @property offlineRepository Repository for querying offline Room album details and downloaded song IDs.
 * @property downloadRepository Repository for observing and managing track and album downloads.
 * @property favoritesRepository Repository for managing and observing starred status state.
 * @property playlistsRepository Repository for playlist observation and mutations.
 * @property playerController Audio playback controller used to start and enqueue playback.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AlbumDetailsViewModel(
    private val albumId: String,
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val favoritesRepository: FavoritesRepository,
    private val playlistsRepository: PlaylistsRepository,
    private val playerController: PlayerController,
    private val getSubsonicClient: () -> SubsonicClient?
) : ViewModel() {

    /** Mutable state flow backing the [uiState]. */
    private val _uiState = MutableStateFlow(AlbumDetailsUiState())

    /** Exposes the immutable UI state for the Album Details screen. */
    val uiState: StateFlow<AlbumDetailsUiState> = _uiState.asStateFlow()

    private val _songTasksById = MutableStateFlow<Map<String, DownloadTaskEntity>>(emptyMap())

    /** Exposes simplified download tasks keyed by song ID for tracks in the loaded album. */
    val songTasksById: StateFlow<Map<String, DownloadTaskEntity>> = _songTasksById.asStateFlow()

    private val _downloadedSongIds = MutableStateFlow<Set<String>>(emptySet())

    /** Exposes the set of locally downloaded song IDs among tracks in the loaded album. */
    val downloadedSongIds: StateFlow<Set<String>> = _downloadedSongIds.asStateFlow()

    private val _albumDownloadState = MutableStateFlow(CollectionDownloadState())

    /** Exposes composite download status and local track availability for the loaded album. */
    val albumDownloadState: StateFlow<CollectionDownloadState> = _albumDownloadState.asStateFlow()

    /** Observable set of starred song IDs managed by [favoritesRepository]. */
    val starredSongIds: StateFlow<Set<String>> = favoritesRepository.starredSongIds

    /** Observable set of starred album IDs managed by [favoritesRepository]. */
    val starredAlbumIds: StateFlow<Set<String>> = favoritesRepository.starredAlbumIds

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

    /** Tracks the current ongoing coroutine job for loading online album details. */
    private var loadJob: Job? = null
    private var syncPlaylistsJob: Job? = null
    private var instantMixJob: Job? = null
    private var pendingNewPlaylistSongId: String? = null
    private val togglingFavoriteSongIds = HashSet<String>()
    private var isTogglingAlbumFavorite = false

    init {
        observeSettings()
        observeDownloadStates()
    }

    /**
     * Observes global offline mode and download queue pause settings, reacting cleanly to mode changes
     * without issuing network requests for offline mode, blank IDs, or synthetic name-based album IDs.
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
                    if (isOfflineMode) {
                        syncPlaylistsJob?.cancel()
                        instantMixJob?.cancel()
                        pendingNewPlaylistSongId = null
                    }
                    if (albumId.isBlank()) {
                        _uiState.update {
                            it.copy(
                                isOfflineMode = isOfflineMode,
                                isLoading = false,
                                album = null,
                                error = null,
                                isGeneratingInstantMix = false,
                                isSyncingPlaylists = false,
                                isCreatePlaylistDialogOpen = false
                            )
                        }
                        return@flatMapLatest emptyFlow()
                    }

                    val useLocalRoomSource = isOfflineMode || albumId.startsWith(Constants.SYNTHETIC_NAME_PREFIX)
                    _uiState.update { currentState ->
                        currentState.copy(
                            isOfflineMode = isOfflineMode,
                            isLoading = true,
                            album = null,
                            error = null,
                            isGeneratingInstantMix = if (isOfflineMode) {
                                false
                            } else {
                                currentState.isGeneratingInstantMix
                            },
                            isSyncingPlaylists = if (isOfflineMode) {
                                false
                            } else {
                                currentState.isSyncingPlaylists
                            },
                            isCreatePlaylistDialogOpen = if (isOfflineMode) {
                                false
                            } else {
                                currentState.isCreatePlaylistDialogOpen
                            }
                        )
                    }

                    if (useLocalRoomSource) {
                        offlineRepository.observeAlbumDetails(albumId).onEach { offlineAlbum ->
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    album = offlineAlbum,
                                    error = null
                                )
                            }
                        }
                    } else {
                        fetchOnlineAlbumDetails()
                        emptyFlow()
                    }
                }
                .collect {}
        }
    }

    /**
     * Observes loaded album tracks, active download tasks, and downloaded song IDs on
     * [Dispatchers.Default] to resolve per-song and composite album download status off the main thread.
     */
    private fun observeDownloadStates() {
        viewModelScope.launch {
            val albumTrackInfoFlow = _uiState
                .map { state ->
                    state.album?.let { album ->
                        AlbumTrackDownloadInput(
                            songIds = album.songs.map { it.id },
                            expectedTotalCount = album.songCount ?: album.songs.size
                        )
                    }
                }
                .distinctUntilChanged()

            combine(
                albumTrackInfoFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { trackInfo, allTasks, allDownloadedIds ->
                if (trackInfo == null) {
                    ResolvedAlbumDownloadState(
                        tasksBySongId = emptyMap(),
                        downloadedSongIds = emptySet(),
                        albumDownloadState = CollectionDownloadState()
                    )
                } else {
                    val songIdSet = trackInfo.songIds.toHashSet()
                    val filteredTasks = buildMap {
                        for (task in allTasks) {
                            if (task.songId in songIdSet) {
                                put(task.songId, task)
                            }
                        }
                    }
                    val filteredDownloaded = buildSet {
                        for (id in allDownloadedIds) {
                            if (id in songIdSet) {
                                add(id)
                            }
                        }
                    }
                    val compositeStatus = DownloadUtils.resolveCollectionDownloadStatus(
                        songIds = trackInfo.songIds,
                        tasksBySongId = filteredTasks,
                        downloadedSongIds = filteredDownloaded,
                        expectedTotalCount = trackInfo.expectedTotalCount
                    )
                    val hasDownloadedOrActive = DownloadUtils.hasDownloadedOrActiveSongs(
                        songIds = trackInfo.songIds,
                        tasksBySongId = filteredTasks,
                        downloadedSongIds = filteredDownloaded
                    )
                    ResolvedAlbumDownloadState(
                        tasksBySongId = filteredTasks,
                        downloadedSongIds = filteredDownloaded,
                        albumDownloadState = CollectionDownloadState(
                            status = compositeStatus,
                            hasDownloadedOrActiveSongs = hasDownloadedOrActive
                        )
                    )
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { resolved ->
                _songTasksById.value = resolved.tasksBySongId
                _downloadedSongIds.value = resolved.downloadedSongIds
                _albumDownloadState.value = resolved.albumDownloadState
            }
        }
    }

    /**
     * Enables strict offline mode and reloads album details from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads album details from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Reloads album details from the Subsonic server when in online mode for a non-synthetic album ID.
     * Local Room sources (offline mode or synthetic `name_` album IDs) are observed reactively
     * and do not restart on retry calls.
     */
    fun loadAlbumDetails() {
        if (albumId.isBlank()) return
        if (settingsRepository.isOfflineModeEnabledState.value) return
        if (albumId.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) return
        fetchOnlineAlbumDetails()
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
        if (songs.isEmpty()) return
        playerController.playQueue(songs, startIndex.coerceIn(0, songs.lastIndex))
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
     * Toggles the favorite (starred) status for the current album when online mode is active.
     */
    fun toggleAlbumFavorite() {
        val targetAlbumId = _uiState.value.album?.id?.takeIf { it.isNotBlank() } ?: return
        if (settingsRepository.isOfflineModeEnabledSync() || isTogglingAlbumFavorite) return
        isTogglingAlbumFavorite = true
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                favoritesRepository.toggleAlbumFavorite(targetAlbumId).onFailure { error ->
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
                isTogglingAlbumFavorite = false
            }
        }
    }

    /**
     * Toggles the favorite (starred) status for a song when online mode is active.
     *
     * @param songId Target song unique ID.
     */
    fun toggleSongFavorite(songId: String) {
        if (songId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        if (!togglingFavoriteSongIds.add(songId)) return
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
                togglingFavoriteSongIds.remove(songId)
            }
        }
    }

    /**
     * Enqueues the current album for offline download when online mode is active.
     */
    fun downloadAlbum() {
        val targetAlbumId = _uiState.value.album?.id?.takeIf { it.isNotBlank() } ?: return
        if (settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueueAlbum(targetAlbumId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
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
     * Deletes all downloaded tracks for the specified [targetAlbumId] from disk and Room metadata.
     *
     * @param targetAlbumId Unique identifier of the album to remove from offline storage.
     */
    fun deleteDownloadedAlbum(targetAlbumId: String) {
        if (targetAlbumId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedAlbum(targetAlbumId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiEvents.trySend(ErrorMapper.formatError(e))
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
        if (
            trimmedName.isEmpty() ||
            _uiState.value.isCreatingPlaylist ||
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
     * Executes an online Subsonic `getAlbum` fetch with cancellation, offline-mode, and session guards.
     */
    private fun fetchOnlineAlbumDetails() {
        loadJob?.cancel()
        _uiState.update { it.copy(isLoading = true, album = null, error = null) }

        loadJob = viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            val client = withContext(Dispatchers.IO) { getSubsonicClient() }
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            if (client == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        album = null,
                        error = UiText.StringResource(R.string.error_user_not_authenticated)
                    )
                }
                return@launch
            }

            try {
                val result = withContext(Dispatchers.IO) {
                    if (settingsRepository.isOfflineModeEnabledSync()) return@withContext null
                    client.getAlbum(albumId)
                } ?: return@launch

                if (settingsRepository.isOfflineModeEnabledSync() || getSubsonicClient() !== client) {
                    return@launch
                }

                when (result) {
                    is SubsonicResult.Success -> {
                        val fetchedAlbum = result.data.album
                        registerStarredFromAlbum(fetchedAlbum)
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                album = fetchedAlbum,
                                error = null
                            )
                        }
                    }

                    is SubsonicResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                album = null,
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
                        album = null,
                        error = ErrorMapper.formatError(e)
                    )
                }
            }
        }
    }

    /**
     * Registers starred status of [album] and its starred tracks in [favoritesRepository] atomically.
     */
    private fun registerStarredFromAlbum(album: Album) {
        if (!album.starred.isNullOrBlank()) {
            favoritesRepository.registerStarredAlbum(album.id)
        }
        val starredSongIds = buildList {
            for (song in album.songs) {
                if (song.id.isNotBlank() && !song.starred.isNullOrBlank()) {
                    add(song.id)
                }
            }
        }
        if (starredSongIds.isNotEmpty()) {
            favoritesRepository.registerStarredSongs(starredSongIds)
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
     * Lightweight key representing the loaded album's track IDs and expected total track count.
     */
    private data class AlbumTrackDownloadInput(val songIds: List<String>, val expectedTotalCount: Int)

    /**
     * Bundled output of background download-state resolution for an album.
     */
    private data class ResolvedAlbumDownloadState(
        val tasksBySongId: Map<String, DownloadTaskEntity>,
        val downloadedSongIds: Set<String>,
        val albumDownloadState: CollectionDownloadState
    )

    companion object {
        /**
         * Returns a [ViewModelProvider.Factory] parameterized with [albumId].
         *
         * @param albumId Unique identifier of the target album.
         * @return Configured [ViewModelProvider.Factory].
         */
        fun provideFactory(albumId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                AlbumDetailsViewModel(
                    albumId = albumId,
                    settingsRepository = appContainer.settingsRepository,
                    offlineRepository = appContainer.offlineRepository,
                    downloadRepository = appContainer.downloadRepository,
                    favoritesRepository = appContainer.favoritesRepository,
                    playlistsRepository = appContainer.playlistsRepository,
                    playerController = appContainer.playerController,
                    getSubsonicClient = appContainer::getAuthenticatedSubsonicClient
                )
            }
        }
    }
}
