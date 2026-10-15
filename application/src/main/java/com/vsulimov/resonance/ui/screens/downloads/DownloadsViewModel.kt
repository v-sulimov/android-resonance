package com.vsulimov.resonance.ui.screens.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.dao.PlaylistDao
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import com.vsulimov.resonance.data.db.entity.OfflinePlaylistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.data.storage.OfflineStorageManager
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import java.util.Locale
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Minimum interval in milliseconds between throttled offline storage statistics refreshes. */
private const val STORAGE_REFRESH_THROTTLE_MS = 1000L

/** Maximum number of upcoming or failed tasks displayed in the active download preview. */
private const val MAX_PREVIEW_TASKS = 5

/** Fallback key suffix used when grouping downloaded tracks without an album title. */
private const val UNKNOWN_ALBUM_KEY = "unknown"

/** Deterministic descending size comparator for downloaded tracks. */
private val SONG_SIZE_DESC_COMPARATOR: Comparator<OfflineSongEntity> = compareByDescending<OfflineSongEntity> {
    (it.size ?: 0L).coerceAtLeast(0L)
}.thenBy { it.title.trim().lowercase(Locale.ROOT) }.thenBy { it.id }

/** Deterministic alphabetical comparator for downloaded tracks. */
private val SONG_NAME_ASC_COMPARATOR: Comparator<OfflineSongEntity> = compareBy<OfflineSongEntity> {
    it.title.trim().lowercase(Locale.ROOT)
}.thenBy { it.id }

/** Deterministic descending size comparator for downloaded albums. */
private val ALBUM_SIZE_DESC_COMPARATOR: Comparator<DownloadedAlbumItem> = compareByDescending<DownloadedAlbumItem> {
    it.totalBytes
}.thenBy { it.album.name.trim().lowercase(Locale.ROOT) }.thenBy { it.album.id }

/** Deterministic alphabetical comparator for downloaded albums. */
private val ALBUM_NAME_ASC_COMPARATOR: Comparator<DownloadedAlbumItem> = compareBy<DownloadedAlbumItem> {
    it.album.name.trim().lowercase(Locale.ROOT)
}.thenBy { it.album.id }

/** Deterministic descending song-count comparator for downloaded albums. */
private val ALBUM_SONG_COUNT_COMPARATOR: Comparator<DownloadedAlbumItem> = compareByDescending<DownloadedAlbumItem> {
    it.songCount
}.thenByDescending { it.totalBytes }.thenBy { it.album.name.trim().lowercase(Locale.ROOT) }.thenBy { it.album.id }

/** Deterministic descending size comparator for downloaded artists. */
private val ARTIST_SIZE_DESC_COMPARATOR: Comparator<DownloadedArtistItem> = compareByDescending<DownloadedArtistItem> {
    it.totalBytes
}.thenBy { it.artist.name.trim().lowercase(Locale.ROOT) }.thenBy { it.artist.id }

/** Deterministic alphabetical comparator for downloaded artists. */
private val ARTIST_NAME_ASC_COMPARATOR: Comparator<DownloadedArtistItem> = compareBy<DownloadedArtistItem> {
    it.artist.name.trim().lowercase(Locale.ROOT)
}.thenBy { it.artist.id }

/** Deterministic descending song-count comparator for downloaded artists. */
private val ARTIST_SONG_COUNT_COMPARATOR: Comparator<DownloadedArtistItem> = compareByDescending<DownloadedArtistItem> {
    it.songCount
}.thenByDescending { it.totalBytes }.thenBy { it.artist.name.trim().lowercase(Locale.ROOT) }.thenBy { it.artist.id }

/** Deterministic descending size comparator for downloaded playlists. */
private val PLAYLIST_SIZE_DESC_COMPARATOR: Comparator<DownloadedPlaylistItem> =
    compareByDescending<DownloadedPlaylistItem> {
        it.totalBytes
    }.thenBy { it.playlist.name.trim().lowercase(Locale.ROOT) }.thenBy { it.playlist.id }

/** Deterministic alphabetical comparator for downloaded playlists. */
private val PLAYLIST_NAME_ASC_COMPARATOR: Comparator<DownloadedPlaylistItem> = compareBy<DownloadedPlaylistItem> {
    it.playlist.name.trim().lowercase(Locale.ROOT)
}.thenBy { it.playlist.id }

/** Deterministic descending song-count comparator for downloaded playlists. */
private val PLAYLIST_SONG_COUNT_COMPARATOR: Comparator<DownloadedPlaylistItem> =
    compareByDescending<DownloadedPlaylistItem> {
        it.songCount
    }.thenByDescending {
        it.totalBytes
    }.thenBy { it.playlist.name.trim().lowercase(Locale.ROOT) }.thenBy { it.playlist.id }

/**
 * Resolves a deterministic grouping key for a downloaded song's album, matching repository deletion keys.
 */
private fun OfflineSongEntity.resolveAlbumGroupingKey(): String {
    val cleanAlbumId = albumId?.takeIf { it.isNotBlank() }
    if (cleanAlbumId != null) return cleanAlbumId
    val normalizedAlbumName = album?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT) ?: UNKNOWN_ALBUM_KEY
    return "${Constants.SYNTHETIC_NAME_PREFIX}$normalizedAlbumName"
}

/**
 * ViewModel responsible for managing storage usage statistics, active download tasks, and offline content management.
 */
class DownloadsViewModel(
    private val settingsRepository: SettingsRepository,
    private val offlineStorageManager: OfflineStorageManager,
    private val downloadRepository: DownloadRepository,
    private val offlineRepository: OfflineRepository,
    private val database: ResonanceDatabase,
    private val getClient: () -> SubsonicClient?
) : ViewModel() {

    private val _uiState = MutableStateFlow(DownloadsUiState())

    /** Exposes the immutable UI state for the Downloads Screen. */
    val uiState: StateFlow<DownloadsUiState> = _uiState.asStateFlow()

    private val _activeDownloadProgress = MutableStateFlow(ActiveDownloadProgress())

    /** Exposes isolated high-frequency progress updates for the active download queue. */
    val activeDownloadProgress: StateFlow<ActiveDownloadProgress> = _activeDownloadProgress.asStateFlow()

    private val serverLibrarySongCount = MutableStateFlow<Long?>(null)
    private val rawDownloadedContent = MutableStateFlow(DownloadedContentData())

    private val storageRefreshLock = Any()
    private var lastStorageRefreshMark: TimeMark? = null
    private var storageRefreshJob: Job? = null

    private var syncPlaylistsJob: Job? = null
    private var checkLibraryJob: Job? = null
    private var hasSyncedPlaylistsInSession = false

    private var removeAllJob: Job? = null
    private var enqueueLibraryJob: Job? = null
    private var cancelAllJob: Job? = null
    private var retryFailedJob: Job? = null

    private val cancellingSongIdsLock = Any()
    private val cancellingSongIds = HashSet<String>()

    init {
        observeSettings()
        observeDownloadTasks()
        observeDownloadedContent()
        observeFilteredContent()
        refreshStorageInfo(force = true)
    }

    private fun syncPlaylistsGraph() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        if (syncPlaylistsJob?.isActive == true) return
        syncPlaylistsJob = viewModelScope.launch {
            offlineRepository.syncPlaylistsGraph(getClient)
            if (!settingsRepository.isOfflineModeEnabledSync()) {
                hasSyncedPlaylistsInSession = true
            }
        }
    }

    /**
     * Updates the selected tab filter for downloaded content management.
     *
     * @param tab Selected [DownloadedTab].
     */
    fun onTabSelected(tab: DownloadedTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    /**
     * Updates selected sort criteria option for downloaded content.
     *
     * @param criteria Selected [DownloadSortCriteria].
     */
    fun onSortCriteriaSelected(criteria: DownloadSortCriteria) {
        _uiState.update { it.copy(selectedSortCriteria = criteria) }
    }

    /**
     * Updates search query string for filtering downloaded items.
     *
     * @param query Search string entered by user.
     */
    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    /**
     * Toggles expansion state for an artist row in drill-down hierarchy.
     *
     * @param artistId Unique artist ID.
     */
    fun toggleArtistExpanded(artistId: String) {
        _uiState.update { state ->
            val updated = if (artistId in state.expandedArtistIds) {
                state.expandedArtistIds - artistId
            } else {
                state.expandedArtistIds + artistId
            }
            state.copy(expandedArtistIds = updated)
        }
    }

    /**
     * Toggles expansion state for an album row in drill-down hierarchy.
     *
     * @param albumId Unique album ID.
     */
    fun toggleAlbumExpanded(albumId: String) {
        _uiState.update { state ->
            val updated = if (albumId in state.expandedAlbumIds) {
                state.expandedAlbumIds - albumId
            } else {
                state.expandedAlbumIds + albumId
            }
            state.copy(expandedAlbumIds = updated)
        }
    }

    /**
     * Toggles visibility of Remove All Downloads confirmation dialog.
     *
     * @param open True to show dialog.
     */
    fun setRemoveAllDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isRemoveAllDialogOpen = open) }
    }

    /**
     * Deletes all downloaded audio files, permanent offline covers, and clears Room offline metadata.
     */
    fun removeAllDownloads() {
        setRemoveAllDialogOpen(false)
        if (removeAllJob?.isActive == true) return
        removeAllJob = viewModelScope.launch {
            downloadRepository.deleteAllDownloads()
            _uiState.update {
                it.copy(
                    searchQuery = "",
                    expandedArtistIds = emptySet(),
                    expandedAlbumIds = emptySet(),
                    pendingDeleteTarget = null,
                    isLibraryFullyDownloaded = false
                )
            }
            refreshStorageInfo(force = true)
        }
    }

    /**
     * Sets target item selected for deletion or null to dismiss dialog.
     *
     * @param target Selected [DeleteTarget] or null.
     */
    fun setPendingDeleteTarget(target: DeleteTarget?) {
        _uiState.update { it.copy(pendingDeleteTarget = target) }
    }

    /**
     * Confirms and executes deletion of the currently pending delete target.
     */
    fun confirmPendingDelete() {
        var target: DeleteTarget? = null
        _uiState.update { state ->
            target = state.pendingDeleteTarget
            if (target == null) state else state.copy(pendingDeleteTarget = null)
        }
        val confirmedTarget = target ?: return

        viewModelScope.launch {
            when (confirmedTarget) {
                is DeleteTarget.Song -> downloadRepository.deleteDownloadedSong(confirmedTarget.song.id)

                is DeleteTarget.Album -> downloadRepository.deleteDownloadedAlbum(confirmedTarget.item.album.id)

                is DeleteTarget.Artist -> downloadRepository.deleteDownloadedArtist(confirmedTarget.item.artist.id)

                is DeleteTarget.Playlist -> downloadRepository.deleteDownloadedPlaylist(
                    confirmedTarget.item.playlist.id
                )
            }
            refreshStorageInfo(force = true)
        }
    }

    /**
     * Toggles strict offline mode.
     *
     * @param enabled True to activate offline mode.
     */
    fun toggleOfflineMode(enabled: Boolean) {
        settingsRepository.setOfflineModeEnabled(enabled)
    }

    /**
     * Toggles visibility of confirmation dialog for downloading entire library.
     *
     * @param open True to show dialog.
     */
    fun setDownloadLibraryDialogOpen(open: Boolean) {
        if (open && settingsRepository.isOfflineModeEnabledSync()) return
        _uiState.update { it.copy(isDownloadLibraryDialogOpen = open) }
    }

    /**
     * Triggers batch download of the entire server music library.
     */
    fun downloadEntireLibrary() {
        setDownloadLibraryDialogOpen(false)
        if (settingsRepository.isOfflineModeEnabledSync()) return
        if (enqueueLibraryJob?.isActive == true) return
        enqueueLibraryJob = viewModelScope.launch {
            downloadRepository.enqueueEntireLibrary()
        }
    }

    /**
     * Pauses active download worker service.
     */
    fun pauseDownloads() {
        downloadRepository.pauseDownloads()
    }

    /**
     * Resumes active download worker service when strict offline mode is disabled.
     */
    fun resumeDownloads() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        downloadRepository.resumeDownloads()
    }

    /**
     * Cancels a specific download task and deletes partial file.
     *
     * @param songId Unique song ID.
     */
    fun cancelDownload(songId: String) {
        if (songId.isBlank()) return
        synchronized(cancellingSongIdsLock) {
            if (!cancellingSongIds.add(songId)) return
        }
        viewModelScope.launch {
            try {
                downloadRepository.cancelDownload(songId)
                refreshStorageInfo(force = true)
            } finally {
                synchronized(cancellingSongIdsLock) {
                    cancellingSongIds.remove(songId)
                }
            }
        }
    }

    /**
     * Cancels all queued and active download tasks and removes them.
     */
    fun cancelAllDownloads() {
        if (cancelAllJob?.isActive == true) return
        cancelAllJob = viewModelScope.launch {
            downloadRepository.cancelAllDownloads()
            refreshStorageInfo(force = true)
        }
    }

    /**
     * Clears all failed download tasks from the database queue.
     */
    fun clearFailedDownloads() {
        viewModelScope.launch {
            downloadRepository.clearFailedDownloads()
            refreshStorageInfo(force = true)
        }
    }

    /**
     * Retries all failed download tasks in the database queue when offline mode is disabled.
     */
    fun retryFailedDownloads() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        if (retryFailedJob?.isActive == true) return
        retryFailedJob = viewModelScope.launch {
            downloadRepository.retryFailedDownloads()
            refreshStorageInfo(force = true)
        }
    }

    /**
     * Refreshes internal and offline storage usage byte statistics with monotonic throttling.
     *
     * @param force True to bypass throttling and force immediate refresh.
     */
    fun refreshStorageInfo(force: Boolean = false) {
        synchronized(storageRefreshLock) {
            val elapsedMs = lastStorageRefreshMark?.elapsedNow()?.inWholeMilliseconds
            if (!force && elapsedMs != null && elapsedMs < STORAGE_REFRESH_THROTTLE_MS) {
                return
            }
            if (!force && storageRefreshJob?.isActive == true) {
                return
            }
            lastStorageRefreshMark = TimeSource.Monotonic.markNow()
            storageRefreshJob?.cancel()
            storageRefreshJob = viewModelScope.launch(Dispatchers.IO) {
                val audioBytes = offlineStorageManager.getAudioStorageSizeBytes()
                val coversBytes = offlineStorageManager.getCoversStorageSizeBytes()
                val totalBytes = audioBytes + coversBytes
                val freeBytes = offlineStorageManager.getFreeDiskSizeBytes()
                val totalDisk = offlineStorageManager.getTotalDiskSizeBytes()

                _uiState.update {
                    it.copy(
                        audioStorageBytes = audioBytes,
                        coversStorageBytes = coversBytes,
                        totalOfflineStorageBytes = totalBytes,
                        freeDiskBytes = freeBytes,
                        totalDiskBytes = totalDisk
                    )
                }
            }
        }
    }

    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.isOfflineModeEnabledState.collect { enabled ->
                _uiState.update { state ->
                    state.copy(
                        isOfflineMode = enabled,
                        isDownloadLibraryDialogOpen = !enabled && state.isDownloadLibraryDialogOpen
                    )
                }
                if (enabled) {
                    syncPlaylistsJob?.cancel()
                    syncPlaylistsJob = null
                    checkLibraryJob?.cancel()
                    checkLibraryJob = null
                } else {
                    if (!hasSyncedPlaylistsInSession) {
                        syncPlaylistsGraph()
                    }
                    if (serverLibrarySongCount.value == null) {
                        checkIsLibraryFullyDownloaded()
                    }
                }
            }
        }
        viewModelScope.launch {
            settingsRepository.isDownloadQueuePausedState.collect { paused ->
                _uiState.update { it.copy(isQueuePaused = paused) }
            }
        }
    }

    private fun observeDownloadTasks() {
        var cachedSongIds: List<String> = emptyList()
        var cachedSongsMap: Map<String, OfflineSongEntity> = emptyMap()

        viewModelScope.launch {
            combine(
                downloadRepository.observeAllTasks(),
                downloadRepository.isBuildingQueueState,
                downloadRepository.buildingQueueCountState
            ) { tasks, isBuilding, buildingCount ->
                buildRawProgressSnapshot(
                    allTasks = tasks,
                    isBuildingQueue = isBuilding,
                    buildingQueueCount = buildingCount
                )
            }
                .distinctUntilChanged()
                .map { raw ->
                    val songsMap = if (raw.neededSongIds.isEmpty()) {
                        emptyMap()
                    } else if (raw.neededSongIds == cachedSongIds) {
                        cachedSongsMap
                    } else {
                        val loaded = withContext(Dispatchers.IO) {
                            database.songDao().getSongsByIds(raw.neededSongIds).associateBy { it.id }
                        }
                        cachedSongIds = raw.neededSongIds
                        cachedSongsMap = loaded
                        loaded
                    }
                    raw.toResolvedSnapshot(songsMap)
                }
                .flowOn(Dispatchers.Default)
                .collect { snapshot ->
                    _uiState.update {
                        it.copy(
                            hasActiveDownloads = snapshot.hasActiveDownloads
                        )
                    }
                    _activeDownloadProgress.value = snapshot.progress
                    refreshStorageInfo(force = false)
                    if (snapshot.shouldClearCompletedTasks) {
                        clearCompletedDownloadTasksSafely()
                    }
                }
        }
    }

    private suspend fun clearCompletedDownloadTasksSafely() {
        try {
            downloadRepository.clearCompletedDownloadTasks()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
        }
    }

    private fun buildRawProgressSnapshot(
        allTasks: List<DownloadTaskEntity>,
        isBuildingQueue: Boolean,
        buildingQueueCount: Int
    ): RawProgressSnapshot {
        if (isBuildingQueue) {
            return RawProgressSnapshot(
                hasActiveDownloads = true,
                shouldClearCompletedTasks = false,
                isBuildingQueue = true,
                buildingQueueCount = buildingQueueCount,
                totalActiveCount = maxOf(buildingQueueCount, allTasks.size),
                queuedTaskCount = 0,
                activeTaskIndex = 0,
                overallProgress = 0f,
                currentTask = null,
                upcomingEntities = emptyList(),
                failedEntities = emptyList(),
                failedTaskCount = 0,
                neededSongIds = emptyList()
            )
        }

        var activeQueueCount = 0
        var queuedCount = 0
        var downloadedCount = 0
        var failedCount = 0
        var currentTaskEntity: DownloadTaskEntity? = null
        var firstQueuedTask: DownloadTaskEntity? = null
        val upcomingEntities = ArrayList<DownloadTaskEntity>(MAX_PREVIEW_TASKS + 1)
        val failedEntities = ArrayList<DownloadTaskEntity>(MAX_PREVIEW_TASKS)

        for (task in allTasks) {
            when (task.status) {
                DownloadStatus.DOWNLOADING -> {
                    activeQueueCount++
                    if (currentTaskEntity == null) {
                        currentTaskEntity = task
                    }
                }

                DownloadStatus.QUEUED -> {
                    activeQueueCount++
                    queuedCount++
                    if (firstQueuedTask == null) {
                        firstQueuedTask = task
                    }
                    if (upcomingEntities.size < MAX_PREVIEW_TASKS + 1) {
                        upcomingEntities.add(task)
                    }
                }

                DownloadStatus.DOWNLOADED -> downloadedCount++

                DownloadStatus.FAILED -> {
                    failedCount++
                    if (failedEntities.size < MAX_PREVIEW_TASKS) {
                        failedEntities.add(task)
                    }
                }

                DownloadStatus.NOT_DOWNLOADED -> Unit
            }
        }

        val resolvedCurrentTask = currentTaskEntity ?: firstQueuedTask
        if (activeQueueCount == 0 && failedCount == 0) {
            return RawProgressSnapshot(
                hasActiveDownloads = false,
                shouldClearCompletedTasks = downloadedCount > 0,
                isBuildingQueue = false,
                buildingQueueCount = 0,
                totalActiveCount = 0,
                queuedTaskCount = 0,
                activeTaskIndex = 0,
                overallProgress = 0f,
                currentTask = null,
                upcomingEntities = emptyList(),
                failedEntities = emptyList(),
                failedTaskCount = 0,
                neededSongIds = emptyList()
            )
        }

        val filteredUpcoming = upcomingEntities
            .asSequence()
            .filter { it.id != resolvedCurrentTask?.id }
            .take(MAX_PREVIEW_TASKS)
            .toList()
        val activeIndex = if (resolvedCurrentTask != null) downloadedCount + 1 else 0
        val overallProgress = calculateBatchProgress(allTasks, downloadedCount)

        val neededSongIds = buildList(1 + filteredUpcoming.size + failedEntities.size) {
            resolvedCurrentTask?.let { add(it.songId) }
            filteredUpcoming.forEach { add(it.songId) }
            failedEntities.forEach { add(it.songId) }
        }.distinct()

        return RawProgressSnapshot(
            hasActiveDownloads = true,
            shouldClearCompletedTasks = false,
            isBuildingQueue = false,
            buildingQueueCount = 0,
            totalActiveCount = allTasks.size,
            queuedTaskCount = queuedCount,
            activeTaskIndex = activeIndex,
            overallProgress = overallProgress,
            currentTask = resolvedCurrentTask,
            upcomingEntities = filteredUpcoming,
            failedEntities = failedEntities,
            failedTaskCount = failedCount,
            neededSongIds = neededSongIds
        )
    }

    private fun calculateBatchProgress(allTasks: List<DownloadTaskEntity>, downloadedCount: Int): Float {
        if (allTasks.isEmpty()) return 0f

        var allHaveKnownTotalBytes = true
        var totalBytesSum = 0L
        var downloadedBytesSum = 0L
        var currentDownloadingFraction = 0.0

        for (task in allTasks) {
            val safeDownloaded = task.bytesDownloaded.coerceAtLeast(0L)
            val safeTotal = task.totalBytes.coerceAtLeast(0L)
            if (task.status != DownloadStatus.DOWNLOADED && safeTotal <= 0L) {
                allHaveKnownTotalBytes = false
            }
            val effectiveTotal = maxOf(safeTotal, safeDownloaded)
            totalBytesSum += effectiveTotal
            downloadedBytesSum += when (task.status) {
                DownloadStatus.DOWNLOADED -> effectiveTotal
                DownloadStatus.DOWNLOADING -> safeDownloaded.coerceAtMost(effectiveTotal)
                DownloadStatus.QUEUED, DownloadStatus.FAILED, DownloadStatus.NOT_DOWNLOADED -> 0L
            }
            if (task.status == DownloadStatus.DOWNLOADING && safeTotal > 0L) {
                currentDownloadingFraction = (safeDownloaded.toDouble() / safeTotal.toDouble()).coerceIn(0.0, 1.0)
            }
        }

        if (allHaveKnownTotalBytes && totalBytesSum > 0L) {
            return (downloadedBytesSum.toDouble() / totalBytesSum.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
        }

        val weightedCompleted = downloadedCount.toDouble() + currentDownloadingFraction
        return (weightedCompleted / allTasks.size.toDouble())
            .toFloat()
            .coerceIn(0f, 1f)
    }

    private fun observeDownloadedContent() {
        val songDao = database.songDao()
        val albumDao = database.albumDao()
        val artistDao = database.artistDao()
        val playlistDao = database.playlistDao()

        viewModelScope.launch {
            combine(
                songDao.observeAllDownloadedSongs(),
                albumDao.observeAllAlbums(),
                artistDao.observeAllArtists(),
                playlistDao.observeAllPlaylists(),
                serverLibrarySongCount
            ) { downloadedSongs, albums, artists, playlists, serverCount ->
                buildDownloadedContentData(
                    downloadedSongs = downloadedSongs,
                    albums = albums,
                    artists = artists,
                    playlists = playlists,
                    playlistDao = playlistDao,
                    serverCount = serverCount
                )
            }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collect { data ->
                    rawDownloadedContent.value = data
                    refreshStorageInfo(force = true)
                }
        }
    }

    private fun observeFilteredContent() {
        viewModelScope.launch {
            combine(
                rawDownloadedContent,
                _uiState.map { it.searchQuery to it.selectedSortCriteria }.distinctUntilChanged()
            ) { data, (rawQuery, sortCriteria) ->
                filterAndSortContent(
                    data = data,
                    query = rawQuery.trim().lowercase(Locale.ROOT),
                    sortCriteria = sortCriteria
                )
            }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collect { filtered ->
                    _uiState.update {
                        it.copy(
                            downloadedSongs = filtered.raw.songs,
                            downloadedAlbums = filtered.raw.albums,
                            downloadedArtists = filtered.raw.artists,
                            downloadedPlaylists = filtered.raw.playlists,
                            filteredSongs = filtered.songs,
                            filteredAlbums = filtered.albums,
                            filteredArtists = filtered.artists,
                            filteredPlaylists = filtered.playlists,
                            songsByAlbumKey = filtered.raw.songsByAlbumKey,
                            albumsByArtistId = filtered.raw.albumsByArtistId,
                            looseSongsByArtistId = filtered.raw.looseSongsByArtistId,
                            isLibraryFullyDownloaded = filtered.raw.isLibraryFullyDownloaded
                        )
                    }
                }
        }
    }

    private fun filterAndSortContent(
        data: DownloadedContentData,
        query: String,
        sortCriteria: DownloadSortCriteria
    ): FilteredContentData {
        val songComparator = when (sortCriteria) {
            DownloadSortCriteria.SIZE_DESC,
            DownloadSortCriteria.SONG_COUNT -> SONG_SIZE_DESC_COMPARATOR

            DownloadSortCriteria.NAME_ASC -> SONG_NAME_ASC_COMPARATOR
        }
        val albumComparator = when (sortCriteria) {
            DownloadSortCriteria.SIZE_DESC -> ALBUM_SIZE_DESC_COMPARATOR
            DownloadSortCriteria.NAME_ASC -> ALBUM_NAME_ASC_COMPARATOR
            DownloadSortCriteria.SONG_COUNT -> ALBUM_SONG_COUNT_COMPARATOR
        }
        val artistComparator = when (sortCriteria) {
            DownloadSortCriteria.SIZE_DESC -> ARTIST_SIZE_DESC_COMPARATOR
            DownloadSortCriteria.NAME_ASC -> ARTIST_NAME_ASC_COMPARATOR
            DownloadSortCriteria.SONG_COUNT -> ARTIST_SONG_COUNT_COMPARATOR
        }
        val playlistComparator = when (sortCriteria) {
            DownloadSortCriteria.SIZE_DESC -> PLAYLIST_SIZE_DESC_COMPARATOR
            DownloadSortCriteria.NAME_ASC -> PLAYLIST_NAME_ASC_COMPARATOR
            DownloadSortCriteria.SONG_COUNT -> PLAYLIST_SONG_COUNT_COMPARATOR
        }

        val filteredSongs = if (query.isEmpty()) {
            data.songs.sortedWith(songComparator)
        } else {
            data.songs
                .asSequence()
                .filter { song ->
                    song.title.trim().lowercase(Locale.ROOT).contains(query) ||
                        (song.artist?.trim()?.lowercase(Locale.ROOT)?.contains(query) == true) ||
                        (song.album?.trim()?.lowercase(Locale.ROOT)?.contains(query) == true)
                }
                .sortedWith(songComparator)
                .toList()
        }

        val filteredAlbums = if (query.isEmpty()) {
            data.albums.sortedWith(albumComparator)
        } else {
            data.albums
                .asSequence()
                .filter { albumItem ->
                    albumItem.album.name.trim().lowercase(Locale.ROOT).contains(query) ||
                        (albumItem.album.artist?.trim()?.lowercase(Locale.ROOT)?.contains(query) == true)
                }
                .sortedWith(albumComparator)
                .toList()
        }

        val filteredArtists = if (query.isEmpty()) {
            data.artists.sortedWith(artistComparator)
        } else {
            data.artists
                .asSequence()
                .filter { artistItem ->
                    artistItem.artist.name.trim().lowercase(Locale.ROOT).contains(query)
                }
                .sortedWith(artistComparator)
                .toList()
        }

        val filteredPlaylists = if (query.isEmpty()) {
            data.playlists.sortedWith(playlistComparator)
        } else {
            data.playlists
                .asSequence()
                .filter { playlistItem ->
                    playlistItem.playlist.name.trim().lowercase(Locale.ROOT).contains(query)
                }
                .sortedWith(playlistComparator)
                .toList()
        }

        return FilteredContentData(
            raw = data,
            songs = filteredSongs,
            albums = filteredAlbums,
            artists = filteredArtists,
            playlists = filteredPlaylists
        )
    }

    private suspend fun buildDownloadedContentData(
        downloadedSongs: List<OfflineSongEntity>,
        albums: List<OfflineAlbumEntity>,
        artists: List<OfflineArtistEntity>,
        playlists: List<OfflinePlaylistEntity>,
        playlistDao: PlaylistDao,
        serverCount: Long?
    ): DownloadedContentData {
        val (downloadedAlbumItems, songsByAlbumKey) = buildDownloadedAlbumItems(
            downloadedSongs = downloadedSongs,
            albums = albums
        )
        val artistsResult = buildDownloadedArtistItems(
            artists = artists,
            downloadedAlbumItems = downloadedAlbumItems,
            downloadedSongs = downloadedSongs,
            songsByAlbumKey = songsByAlbumKey
        )
        val downloadedPlaylistItems = buildDownloadedPlaylistItems(
            playlists = playlists,
            downloadedSongs = downloadedSongs,
            playlistDao = playlistDao
        )
        val isFullyDownloaded = serverCount != null && serverCount > 0L && downloadedSongs.size.toLong() >= serverCount

        return DownloadedContentData(
            songs = downloadedSongs,
            albums = downloadedAlbumItems,
            artists = artistsResult.artists,
            playlists = downloadedPlaylistItems,
            songsByAlbumKey = songsByAlbumKey,
            albumsByArtistId = artistsResult.albumsByArtistId,
            looseSongsByArtistId = artistsResult.looseSongsByArtistId,
            isLibraryFullyDownloaded = isFullyDownloaded
        )
    }

    private fun buildDownloadedAlbumItems(
        downloadedSongs: List<OfflineSongEntity>,
        albums: List<OfflineAlbumEntity>
    ): Pair<List<DownloadedAlbumItem>, Map<String, List<OfflineSongEntity>>> {
        val albumById = albums.associateBy { it.id }
        val groupedSongs = downloadedSongs.groupBy { it.resolveAlbumGroupingKey() }
        val songsByAlbumKey = groupedSongs.mapValues { (_, albumSongs) ->
            albumSongs.sortedWith(SONG_SIZE_DESC_COMPARATOR)
        }

        val albumItems = songsByAlbumKey.mapNotNull { (albumKey, albumSongs) ->
            val firstSong = albumSongs.firstOrNull() ?: return@mapNotNull null
            val existingAlbum = if (!albumKey.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) {
                albumById[albumKey]
            } else {
                null
            }
            val resolvedAlbum = existingAlbum ?: OfflineAlbumEntity(
                id = albumKey,
                name = firstSong.album?.trim().orEmpty(),
                artist = firstSong.artist?.takeIf { it.isNotBlank() },
                artistId = firstSong.artistId?.takeIf { it.isNotBlank() },
                coverArt = albumSongs.firstOrNull { !it.coverArt.isNullOrBlank() }?.coverArt,
                songCount = albumSongs.size,
                duration = albumSongs.sumOf { it.duration.coerceAtLeast(0) },
                created = firstSong.downloadedAt.toString(),
                year = null,
                genre = null,
                isStarred = false
            )
            val totalBytes = albumSongs.sumOf { (it.size ?: 0L).coerceAtLeast(0L) }
            DownloadedAlbumItem(album = resolvedAlbum, songCount = albumSongs.size, totalBytes = totalBytes)
        }
        return albumItems to songsByAlbumKey
    }

    private fun buildDownloadedArtistItems(
        artists: List<OfflineArtistEntity>,
        downloadedAlbumItems: List<DownloadedAlbumItem>,
        downloadedSongs: List<OfflineSongEntity>,
        songsByAlbumKey: Map<String, List<OfflineSongEntity>>
    ): DownloadedArtistsResult {
        val albumsByArtistIdLookup = HashMap<String, MutableList<DownloadedAlbumItem>>()
        val albumsByArtistNameLookup = HashMap<String, MutableList<DownloadedAlbumItem>>()
        for (item in downloadedAlbumItems) {
            item.album.artistId?.takeIf { it.isNotBlank() }?.let { artistId ->
                albumsByArtistIdLookup.getOrPut(artistId) { ArrayList() }.add(item)
            }
            item.album.artist?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)?.let { normalizedName ->
                albumsByArtistNameLookup.getOrPut(normalizedName) { ArrayList() }.add(item)
            }
        }

        val songsByArtistIdLookup = HashMap<String, MutableList<OfflineSongEntity>>()
        val songsByArtistNameLookup = HashMap<String, MutableList<OfflineSongEntity>>()
        for (song in downloadedSongs) {
            song.artistId?.takeIf { it.isNotBlank() }?.let { artistId ->
                songsByArtistIdLookup.getOrPut(artistId) { ArrayList() }.add(song)
            }
            song.artist?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)?.let { normalizedName ->
                songsByArtistNameLookup.getOrPut(normalizedName) { ArrayList() }.add(song)
            }
        }

        val artistMap = LinkedHashMap<String, OfflineArtistEntity>(artists.size)
        val knownArtistNamesLower = HashSet<String>(artists.size)
        for (artist in artists) {
            artistMap[artist.id] = artist
            val normalizedName = artist.name.trim().lowercase(Locale.ROOT)
            if (normalizedName.isNotEmpty()) {
                knownArtistNamesLower.add(normalizedName)
            }
        }

        fun ensureArtistPresent(
            rawArtistId: String?,
            rawArtistName: String?,
            coverArt: String?,
            initialAlbumCount: Int
        ) {
            val cleanName = rawArtistName?.trim()?.takeIf { it.isNotEmpty() } ?: return
            val normalizedName = cleanName.lowercase(Locale.ROOT)
            val cleanArtistId = rawArtistId?.takeIf { it.isNotBlank() }
            val key = cleanArtistId ?: "${Constants.SYNTHETIC_NAME_PREFIX}$normalizedName"
            if (!artistMap.containsKey(key) && knownArtistNamesLower.add(normalizedName)) {
                artistMap[key] = OfflineArtistEntity(
                    id = key,
                    name = cleanName,
                    coverArt = coverArt,
                    albumCount = initialAlbumCount,
                    isStarred = false
                )
            }
        }

        for (item in downloadedAlbumItems) {
            ensureArtistPresent(
                rawArtistId = item.album.artistId,
                rawArtistName = item.album.artist,
                coverArt = item.album.coverArt,
                initialAlbumCount = 1
            )
        }
        for (song in downloadedSongs) {
            ensureArtistPresent(
                rawArtistId = song.artistId,
                rawArtistName = song.artist,
                coverArt = song.coverArt,
                initialAlbumCount = 0
            )
        }

        val resolvedAlbumsByArtistId = HashMap<String, List<DownloadedAlbumItem>>(artistMap.size)
        val resolvedLooseSongsByArtistId = HashMap<String, List<OfflineSongEntity>>(artistMap.size)
        val artistItems = artistMap.values.mapNotNull { artistEntity ->
            val nameLower = artistEntity.name.trim().lowercase(Locale.ROOT)
            val artistAlbums = (
                albumsByArtistIdLookup[artistEntity.id].orEmpty() +
                    albumsByArtistNameLookup[nameLower].orEmpty()
                ).distinctBy { it.album.id }
                .sortedWith(ALBUM_SIZE_DESC_COMPARATOR)
            val artistAlbumIds = artistAlbums.mapTo(HashSet(artistAlbums.size)) { it.album.id }

            val artistSongsFromIdName = (
                songsByArtistIdLookup[artistEntity.id].orEmpty() +
                    songsByArtistNameLookup[nameLower].orEmpty()
                ).distinctBy { it.id }
            val artistSongsFromAlbums = artistAlbums.flatMap {
                songsByAlbumKey[it.album.id].orEmpty()
            }.distinctBy { it.id }
            val artistSongs = (artistSongsFromIdName + artistSongsFromAlbums).distinctBy { it.id }

            if (artistAlbums.isEmpty() && artistSongs.isEmpty()) {
                return@mapNotNull null
            }

            if (artistAlbums.isNotEmpty()) {
                resolvedAlbumsByArtistId[artistEntity.id] = artistAlbums
            }
            val looseSongs = artistSongsFromIdName
                .filter { it.resolveAlbumGroupingKey() !in artistAlbumIds }
                .sortedWith(SONG_SIZE_DESC_COMPARATOR)
            if (looseSongs.isNotEmpty()) {
                resolvedLooseSongsByArtistId[artistEntity.id] = looseSongs
            }

            val songCount = maxOf(artistSongs.size, artistAlbums.sumOf { it.songCount })
            val totalBytes = if (artistSongs.isNotEmpty()) {
                artistSongs.sumOf { (it.size ?: 0L).coerceAtLeast(0L) }
            } else {
                artistAlbums.sumOf { it.totalBytes }
            }
            DownloadedArtistItem(
                artist = artistEntity,
                albumCount = artistAlbums.size,
                songCount = songCount,
                totalBytes = totalBytes
            )
        }

        return DownloadedArtistsResult(
            artists = artistItems,
            albumsByArtistId = resolvedAlbumsByArtistId,
            looseSongsByArtistId = resolvedLooseSongsByArtistId
        )
    }

    private suspend fun buildDownloadedPlaylistItems(
        playlists: List<OfflinePlaylistEntity>,
        downloadedSongs: List<OfflineSongEntity>,
        playlistDao: PlaylistDao
    ): List<DownloadedPlaylistItem> {
        if (playlists.isEmpty() || downloadedSongs.isEmpty()) return emptyList()

        val downloadedSongsById = downloadedSongs.associateBy { it.id }
        val playlistIds = playlists.map { it.id }
        val allCrossRefs = playlistDao.getPlaylistSongCrossRefs(playlistIds)
        val crossRefsByPlaylistId = allCrossRefs.groupBy { it.playlistId }

        return playlists.mapNotNull { playlist ->
            if (playlist.songCount <= 0) return@mapNotNull null
            val crossRefs = crossRefsByPlaylistId[playlist.id].orEmpty()
            if (crossRefs.isEmpty()) return@mapNotNull null

            val downloadedSongsInPlaylist = crossRefs.mapNotNull { downloadedSongsById[it.songId] }
            val isFullyDownloaded = crossRefs.size >= playlist.songCount &&
                downloadedSongsInPlaylist.size >= playlist.songCount &&
                downloadedSongsInPlaylist.size == crossRefs.size

            if (!isFullyDownloaded) return@mapNotNull null

            val totalBytes = downloadedSongsInPlaylist
                .distinctBy { it.id }
                .sumOf { (it.size ?: 0L).coerceAtLeast(0L) }
            DownloadedPlaylistItem(
                playlist = playlist,
                songCount = downloadedSongsInPlaylist.size,
                totalBytes = totalBytes
            )
        }
    }

    private fun checkIsLibraryFullyDownloaded() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        if (checkLibraryJob?.isActive == true) return
        checkLibraryJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val client = getClient() ?: return@launch
                val scanResult = client.getScanStatus()
                if (scanResult is SubsonicResult.Success) {
                    val serverCount = scanResult.data.scanStatus.count
                    if (serverCount != null && serverCount > 0) {
                        serverLibrarySongCount.value = serverCount
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    companion object {
        /** Factory for creating instances of [DownloadsViewModel]. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                DownloadsViewModel(
                    settingsRepository = appContainer.settingsRepository,
                    offlineStorageManager = appContainer.offlineStorageManager,
                    downloadRepository = appContainer.downloadRepository,
                    offlineRepository = appContainer.offlineRepository,
                    database = appContainer.database,
                    getClient = appContainer::getAuthenticatedSubsonicClient
                )
            }
        }
    }
}

/**
 * Pure intermediate snapshot of active download queue progress before resolving song metadata from Room.
 */
private data class RawProgressSnapshot(
    val hasActiveDownloads: Boolean,
    val shouldClearCompletedTasks: Boolean,
    val isBuildingQueue: Boolean,
    val buildingQueueCount: Int,
    val totalActiveCount: Int,
    val queuedTaskCount: Int,
    val activeTaskIndex: Int,
    val overallProgress: Float,
    val currentTask: DownloadTaskEntity?,
    val upcomingEntities: List<DownloadTaskEntity>,
    val failedEntities: List<DownloadTaskEntity>,
    val failedTaskCount: Int,
    val neededSongIds: List<String>
) {
    fun toResolvedSnapshot(songsMap: Map<String, OfflineSongEntity>): ResolvedProgressSnapshot {
        val progress = if (isBuildingQueue) {
            ActiveDownloadProgress(
                isBuildingQueue = true,
                buildingQueueCount = buildingQueueCount,
                totalActiveCount = totalActiveCount
            )
        } else if (!hasActiveDownloads) {
            ActiveDownloadProgress()
        } else {
            ActiveDownloadProgress(
                isBuildingQueue = false,
                buildingQueueCount = 0,
                totalActiveCount = totalActiveCount,
                queuedTaskCount = queuedTaskCount,
                activeTaskIndex = activeTaskIndex,
                overallProgress = overallProgress,
                currentTask = currentTask?.let { DownloadTaskWithSong(it, songsMap[it.songId]) },
                upcomingTasks = upcomingEntities.map { DownloadTaskWithSong(it, songsMap[it.songId]) },
                failedTasks = failedEntities.map { DownloadTaskWithSong(it, songsMap[it.songId]) },
                failedTaskCount = failedTaskCount
            )
        }
        return ResolvedProgressSnapshot(
            hasActiveDownloads = hasActiveDownloads,
            shouldClearCompletedTasks = shouldClearCompletedTasks,
            progress = progress
        )
    }
}

/**
 * Fully resolved download queue snapshot ready for emission to UI flows.
 */
private data class ResolvedProgressSnapshot(
    val hasActiveDownloads: Boolean,
    val shouldClearCompletedTasks: Boolean,
    val progress: ActiveDownloadProgress
)

/**
 * Aggregated offline content lists, hierarchy lookup maps, and library completion status.
 */
private data class DownloadedContentData(
    val songs: List<OfflineSongEntity> = emptyList(),
    val albums: List<DownloadedAlbumItem> = emptyList(),
    val artists: List<DownloadedArtistItem> = emptyList(),
    val playlists: List<DownloadedPlaylistItem> = emptyList(),
    val songsByAlbumKey: Map<String, List<OfflineSongEntity>> = emptyMap(),
    val albumsByArtistId: Map<String, List<DownloadedAlbumItem>> = emptyMap(),
    val looseSongsByArtistId: Map<String, List<OfflineSongEntity>> = emptyMap(),
    val isLibraryFullyDownloaded: Boolean = false
)

/**
 * Intermediate result bundling resolved artist items with their precomputed album and loose-track maps.
 */
private data class DownloadedArtistsResult(
    val artists: List<DownloadedArtistItem>,
    val albumsByArtistId: Map<String, List<DownloadedAlbumItem>>,
    val looseSongsByArtistId: Map<String, List<OfflineSongEntity>>
)

/**
 * Filtered and sorted content bundle emitted to [DownloadsUiState].
 */
private data class FilteredContentData(
    val raw: DownloadedContentData,
    val songs: List<OfflineSongEntity>,
    val albums: List<DownloadedAlbumItem>,
    val artists: List<DownloadedArtistItem>,
    val playlists: List<DownloadedPlaylistItem>
)
