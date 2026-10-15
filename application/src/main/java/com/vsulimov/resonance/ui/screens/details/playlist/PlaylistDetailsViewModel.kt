package com.vsulimov.resonance.ui.screens.details.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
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
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Timeout in milliseconds to keep shared playlist flows active after UI subscription stops. */
private const val FLOW_STOP_TIMEOUT_MS = 5_000L

/**
 * ViewModel responsible for fetching detailed playlist metadata, resolving download and favorite state,
 * triggering playback, and coordinating track, playlist, and download mutations.
 *
 * @property playlistId The unique ID of the playlist to fetch.
 * @property settingsRepository Repository for checking offline mode toggle and download pause state.
 * @property offlineRepository Repository for querying downloaded song IDs and syncing playlists graph.
 * @property downloadRepository Repository for observing and managing track and playlist downloads.
 * @property favoritesRepository Repository for managing and observing starred track state.
 * @property playlistsRepository Repository for playlist details synchronization, mutations, and observation.
 * @property playerController Audio playback controller used to start and enqueue playback.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistDetailsViewModel(
    private val playlistId: String,
    private val settingsRepository: SettingsRepository,
    private val offlineRepository: OfflineRepository,
    private val downloadRepository: DownloadRepository,
    private val favoritesRepository: FavoritesRepository,
    private val playlistsRepository: PlaylistsRepository,
    private val playerController: PlayerController,
    private val getSubsonicClient: () -> SubsonicClient?
) : ViewModel() {

    /** Tracks the server synchronization status for online playlist details loading. */
    private data class SyncState(val isSyncing: Boolean = false, val error: UiText? = null)

    /** Mutable state flow backing [uiState]. */
    private val _uiState = MutableStateFlow(PlaylistDetailsUiState())

    /** Exposes the immutable UI state for the Playlist Details screen. */
    val uiState: StateFlow<PlaylistDetailsUiState> = _uiState.asStateFlow()

    private val _songTasksById = MutableStateFlow<Map<String, DownloadTaskEntity>>(emptyMap())

    /** Exposes simplified download tasks keyed by song ID for tracks in the loaded playlist. */
    val songTasksById: StateFlow<Map<String, DownloadTaskEntity>> = _songTasksById.asStateFlow()

    private val _downloadedSongIds = MutableStateFlow<Set<String>>(emptySet())

    /** Exposes the set of locally downloaded song IDs among tracks in the loaded playlist. */
    val downloadedSongIds: StateFlow<Set<String>> = _downloadedSongIds.asStateFlow()

    private val _playlistDownloadState = MutableStateFlow(CollectionDownloadState())

    /** Exposes composite download status and local track availability for the loaded playlist. */
    val playlistDownloadState: StateFlow<CollectionDownloadState> = _playlistDownloadState.asStateFlow()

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

    private val _uiEvents = Channel<PlaylistDetailsEvent>(Channel.BUFFERED)

    /** One-shot UI events for snackbar feedback, mutation errors, and back navigation after deletion. */
    val uiEvents: Flow<PlaylistDetailsEvent> = _uiEvents.receiveAsFlow()

    /** Mutable synchronization state combined with reactive Room playlist observation. */
    private val syncState = MutableStateFlow(SyncState())

    /** Tracks the active coroutine job fetching playlist details from the server. */
    private var loadJob: Job? = null
    private var syncPlaylistsJob: Job? = null
    private var instantMixJob: Job? = null
    private var pendingNewPlaylistSongId: String? = null
    private val togglingFavoriteSongIds = HashSet<String>()

    /** Tracks in-flight `(songId, songIndex)` removals to guard against rapid double-taps. */
    private val activeRemovalKeys = HashSet<Pair<String, Int?>>()

    init {
        observePlaylistDetails()
        observeDownloadStates()
    }

    /**
     * Observes offline mode, download queue pause state, and reactive Room playlist details
     * combined with online synchronization state.
     */
    private fun observePlaylistDetails() {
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
                    if (playlistId.isBlank()) {
                        syncState.value = SyncState(isSyncing = false, error = null)
                        _uiState.update {
                            it.copy(
                                isOfflineMode = isOfflineMode,
                                isLoading = false,
                                playlist = null,
                                error = null,
                                isGeneratingInstantMix = false,
                                isSyncingPlaylists = false,
                                isCreatePlaylistDialogOpen = false
                            )
                        }
                        return@flatMapLatest emptyFlow()
                    }

                    _uiState.update { currentState ->
                        currentState.copy(
                            isOfflineMode = isOfflineMode,
                            isLoading = true,
                            playlist = null,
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

                    if (isOfflineMode) {
                        syncState.value = SyncState(isSyncing = false, error = null)
                    } else {
                        loadPlaylistDetails()
                    }

                    combine(
                        playlistsRepository.observePlaylistDetails(playlistId, isOfflineMode),
                        syncState
                    ) { playlist, sync ->
                        Triple(isOfflineMode, playlist, sync)
                    }
                }
                .collect { (isOfflineMode, playlist, sync) ->
                    val resolvedError = if (isOfflineMode) null else sync.error
                    val resolvedLoading = !isOfflineMode &&
                        (playlist == null) &&
                        sync.isSyncing &&
                        (resolvedError == null)
                    _uiState.update {
                        it.copy(
                            isOfflineMode = isOfflineMode,
                            isLoading = resolvedLoading,
                            playlist = playlist,
                            error = resolvedError
                        )
                    }
                }
        }
    }

    /**
     * Observes loaded playlist tracks, active download tasks, and downloaded song IDs on
     * [Dispatchers.Default] to resolve per-song and composite playlist download status off the main thread.
     */
    private fun observeDownloadStates() {
        viewModelScope.launch {
            val playlistTrackInfoFlow = _uiState
                .map { state ->
                    state.playlist?.let { playlist ->
                        PlaylistTrackDownloadInput(
                            songIds = playlist.entries.map { it.id },
                            expectedTotalCount = playlist.songCount
                        )
                    }
                }
                .distinctUntilChanged()

            combine(
                playlistTrackInfoFlow,
                downloadRepository.observeAllTasksSimplified(),
                offlineRepository.observeAllDownloadedSongIds()
            ) { trackInfo, allTasks, allDownloadedIds ->
                if (trackInfo == null) {
                    ResolvedPlaylistDownloadState(
                        tasksBySongId = emptyMap(),
                        downloadedSongIds = emptySet(),
                        playlistDownloadState = CollectionDownloadState()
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
                    ResolvedPlaylistDownloadState(
                        tasksBySongId = filteredTasks,
                        downloadedSongIds = filteredDownloaded,
                        playlistDownloadState = CollectionDownloadState(
                            status = compositeStatus,
                            hasDownloadedOrActiveSongs = hasDownloadedOrActive
                        )
                    )
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { resolved ->
                _songTasksById.value = resolved.tasksBySongId
                _downloadedSongIds.value = resolved.downloadedSongIds
                _playlistDownloadState.value = resolved.playlistDownloadState
            }
        }
    }

    /**
     * Enables strict offline mode and reloads playlist details from local database.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode and reloads playlist details from server.
     */
    fun switchToOnlineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Fetches playlist metadata and entries from the Subsonic server to sync with the local database.
     * Skipped if strict offline mode is enabled or [playlistId] is blank.
     */
    fun loadPlaylistDetails() {
        if (playlistId.isBlank() || settingsRepository.isOfflineModeEnabledState.value) {
            return
        }
        loadJob?.cancel()
        syncState.value = SyncState(isSyncing = true, error = null)
        loadJob = viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) {
                syncState.value = SyncState(isSyncing = false, error = null)
                return@launch
            }
            try {
                when (val result = playlistsRepository.refreshPlaylistDetails(playlistId)) {
                    is SubsonicResult.Success -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            registerStarredFromPlaylist(result.data)
                            syncState.value = SyncState(isSyncing = false, error = null)
                        }
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            syncState.value = SyncState(
                                isSyncing = false,
                                error = ErrorMapper.formatError(result.error)
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    syncState.value = SyncState(
                        isSyncing = false,
                        error = ErrorMapper.formatError(e)
                    )
                }
            }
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
                        _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(error)))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
                }
            } finally {
                togglingFavoriteSongIds.remove(songId)
            }
        }
    }

    /**
     * Enqueues all tracks of the current playlist for offline download when online mode is active.
     */
    fun downloadPlaylist() {
        val targetPlaylistId = _uiState.value.playlist?.id?.takeIf { it.isNotBlank() } ?: playlistId
        if (targetPlaylistId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) return
        viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch
            try {
                downloadRepository.enqueuePlaylist(targetPlaylistId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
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
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
                }
            }
        }
    }

    /**
     * Deletes all downloaded tracks for the specified [targetPlaylistId] from disk and Room metadata.
     *
     * @param targetPlaylistId Unique identifier of the playlist to remove from offline storage.
     */
    fun deleteDownloadedPlaylist(targetPlaylistId: String) {
        if (targetPlaylistId.isBlank()) return
        viewModelScope.launch {
            try {
                downloadRepository.deleteDownloadedPlaylist(targetPlaylistId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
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
                _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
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
                    _uiEvents.trySend(
                        PlaylistDetailsEvent.ShowSnackbar(
                            UiText.StringResource(R.string.error_user_not_authenticated)
                        )
                    )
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
                        _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(result.error)))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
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
                            PlaylistDetailsEvent.ShowSnackbar(
                                UiText.StringResource(
                                    resId = R.string.playlist_song_added,
                                    args = listOf(sanitizePlaylistNameUiText(playlist.name))
                                )
                            )
                        )
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            _uiEvents.trySend(
                                PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(result.error))
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
                }
            }
        }
    }

    /**
     * Removes a track occurrence (or all occurrences if [songIndex] is null) from the specified
     * [targetPlaylistId] on the server and updates local cache, emitting snackbar feedback.
     *
     * @param songId Target song ID to remove from the playlist.
     * @param songIndex Optional 0-based track index in the playlist.
     * @param targetPlaylistId Unique ID of the playlist to modify (defaults to current [playlistId]).
     * @param targetPlaylistName Display name of the playlist for snackbar feedback.
     */
    fun removeSongFromPlaylist(
        songId: String,
        songIndex: Int? = null,
        targetPlaylistId: String = playlistId,
        targetPlaylistName: String = _uiState.value.playlist?.name.orEmpty()
    ) {
        if (targetPlaylistId.isBlank() || songId.isBlank() || settingsRepository.isOfflineModeEnabledSync()) {
            return
        }
        val requestKey = songId to songIndex
        if (targetPlaylistId == playlistId && !activeRemovalKeys.add(requestKey)) {
            return
        }
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                when (
                    val result = playlistsRepository.removeSongFromPlaylist(
                        playlistId = targetPlaylistId,
                        songId = songId,
                        songIndex = songIndex
                    )
                ) {
                    is SubsonicResult.Success -> {
                        _uiEvents.trySend(
                            PlaylistDetailsEvent.ShowSnackbar(
                                UiText.StringResource(
                                    resId = R.string.playlist_song_removed,
                                    args = listOf(sanitizePlaylistNameUiText(targetPlaylistName))
                                )
                            )
                        )
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            _uiEvents.trySend(
                                PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(result.error))
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
                }
            } finally {
                if (targetPlaylistId == playlistId) {
                    activeRemovalKeys.remove(requestKey)
                }
            }
        }
    }

    /**
     * Deletes the current playlist from the Subsonic server and local database,
     * navigating back when deletion succeeds.
     */
    fun deletePlaylist() {
        val targetPlaylistId = _uiState.value.playlist?.id?.takeIf { it.isNotBlank() } ?: playlistId
        if (
            targetPlaylistId.isBlank() ||
            _uiState.value.isDeletingPlaylist ||
            settingsRepository.isOfflineModeEnabledSync()
        ) {
            return
        }

        _uiState.update { it.copy(isDeletingPlaylist = true) }
        viewModelScope.launch {
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                when (val result = playlistsRepository.deletePlaylist(targetPlaylistId)) {
                    is SubsonicResult.Success -> {
                        _uiEvents.trySend(PlaylistDetailsEvent.NavigateBack)
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            _uiEvents.trySend(
                                PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(result.error))
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
                }
            } finally {
                _uiState.update { it.copy(isDeletingPlaylist = false) }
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
                                PlaylistDetailsEvent.ShowSnackbar(
                                    UiText.StringResource(
                                        resId = R.string.playlist_song_added,
                                        args = listOf(sanitizePlaylistNameUiText(trimmedName))
                                    )
                                )
                            )
                        }
                    }

                    is SubsonicResult.Failure -> {
                        if (!settingsRepository.isOfflineModeEnabledSync()) {
                            _uiEvents.trySend(
                                PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(result.error))
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiEvents.trySend(PlaylistDetailsEvent.ShowSnackbar(ErrorMapper.formatError(e)))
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
     * Registers starred status of tracks in [playlist] in [favoritesRepository] atomically.
     */
    private fun registerStarredFromPlaylist(playlist: Playlist) {
        val starredSongIds = buildList {
            for (song in playlist.entries) {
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
     * Lightweight key representing the loaded playlist's track IDs and expected total track count.
     */
    private data class PlaylistTrackDownloadInput(val songIds: List<String>, val expectedTotalCount: Int)

    /**
     * Bundled output of background download-state resolution for a playlist.
     */
    private data class ResolvedPlaylistDownloadState(
        val tasksBySongId: Map<String, DownloadTaskEntity>,
        val downloadedSongIds: Set<String>,
        val playlistDownloadState: CollectionDownloadState
    )

    companion object {
        /**
         * Returns a [ViewModelProvider.Factory] parameterized with [playlistId].
         *
         * @param playlistId Unique identifier of the target playlist.
         * @return Configured [ViewModelProvider.Factory].
         */
        fun provideFactory(playlistId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                PlaylistDetailsViewModel(
                    playlistId = playlistId,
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
