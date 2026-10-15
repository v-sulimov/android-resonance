package com.vsulimov.resonance.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.lists.AlbumListType
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.db.mapper.toOfflineEntity
import com.vsulimov.resonance.data.download.DownloadForegroundService
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.data.storage.OfflineStorageManager
import com.vsulimov.resonance.data.utils.SubsonicArtistResolver
import com.vsulimov.resonance.domain.repository.DownloadRepository
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Number of albums fetched per page when enqueuing the entire server library. */
private const val LIBRARY_PAGINATION_SIZE = 100

/** Fallback key segment used when grouping tracks with missing album titles. */
private const val UNKNOWN_ALBUM_KEY = "unknown"

/** Default album count assigned to placeholder artist entities. */
private const val DEFAULT_ALBUM_COUNT = 1

/**
 * Checks whether this [OfflineSongEntity] has a non-blank local file path recorded.
 */
private fun OfflineSongEntity.hasLocalFilePath(): Boolean = !localFilePath.isNullOrBlank()

/**
 * Checks whether this [OfflineSongEntity] is either downloaded on disk or has a pending/failed task.
 */
private fun OfflineSongEntity.isDownloadedOrPending(pendingTaskSongIds: Set<String>): Boolean =
    hasLocalFilePath() || id in pendingTaskSongIds

/**
 * Checks whether this [DownloadTaskEntity] represents an active queued or transferring task.
 */
private fun DownloadTaskEntity.isActiveTransfer(): Boolean =
    status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING

/**
 * Default implementation of [DownloadRepository].
 * Resolves metadata from Subsonic server, persists entities into Room database, and starts [DownloadForegroundService].
 *
 * @property database Room database storing offline metadata and download tasks.
 * @property offlineStorageManager Storage manager handling audio and cover files on disk.
 * @property settingsRepository Settings store controlling offline mode and queue pause flags.
 * @property getClient Provider returning the active [SubsonicClient] or null when unauthenticated.
 */
class DefaultDownloadRepository(
    context: Context,
    private val database: ResonanceDatabase,
    private val offlineStorageManager: OfflineStorageManager,
    private val settingsRepository: SettingsRepository,
    private val getClient: () -> SubsonicClient?
) : DownloadRepository {

    private val appContext: Context = context.applicationContext

    private val repositoryJob = SupervisorJob()
    private val repositoryScope = CoroutineScope(Dispatchers.IO + repositoryJob)

    private val _isBuildingQueueState = MutableStateFlow(false)

    /** Flow emitting true when a download queue is actively being constructed. */
    override val isBuildingQueueState: StateFlow<Boolean> = _isBuildingQueueState.asStateFlow()

    private val _buildingQueueCountState = MutableStateFlow(0)

    /** Flow emitting count of enqueued items so far during active queue construction. */
    override val buildingQueueCountState: StateFlow<Int> = _buildingQueueCountState.asStateFlow()

    private val queueBuilderCount = AtomicInteger(0)
    private val jobStateLock = Any()

    @Volatile
    private var enqueueLibraryJob: Job? = null

    @Volatile
    private var backfillCoversJob: Job? = null

    @Volatile
    private var resumeStartupJob: Job? = null

    /**
     * Executes [block] while safely reference-counting active queue builders.
     *
     * @param block The suspendable block of code to execute.
     */
    private suspend fun executeBuildingQueue(block: suspend () -> Unit) {
        if (queueBuilderCount.getAndIncrement() == 0) {
            _buildingQueueCountState.value = 0
            _isBuildingQueueState.value = true
        }
        try {
            block()
        } finally {
            if (queueBuilderCount.decrementAndGet() <= 0) {
                queueBuilderCount.set(0)
                _isBuildingQueueState.value = false
                _buildingQueueCountState.value = 0
            }
        }
    }

    override fun cancelBuildingQueue() {
        synchronized(jobStateLock) {
            enqueueLibraryJob?.cancel()
            enqueueLibraryJob = null
        }
        settingsRepository.setLibraryEnqueueInProgress(false)
        if (queueBuilderCount.get() == 0) {
            _isBuildingQueueState.value = false
            _buildingQueueCountState.value = 0
        }
    }

    override suspend fun clearCompletedDownloadTasks() {
        withContext(Dispatchers.IO) {
            database.downloadTaskDao().deleteTasksByStatus(DownloadStatus.DOWNLOADED)
        }
    }

    override fun resumeActiveDownloadsOnAppStart() {
        synchronized(jobStateLock) {
            if (resumeStartupJob?.isActive == true) return
            resumeStartupJob = repositoryScope.launch {
                settingsRepository.ensureLoaded()
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val isPaused = settingsRepository.isDownloadQueuePausedState.value

                if (settingsRepository.isLibraryEnqueueInProgress()) {
                    enqueueEntireLibraryInternal(respectExistingPauseState = true)
                } else if (!isPaused && database.downloadTaskDao().getActiveTaskCount() > 0) {
                    DownloadForegroundService.start(appContext)
                }
                launchBackfillMissingOfflineCovers()
            }
        }
    }

    /**
     * Launches single-flight background backfilling of missing permanent offline cover art files.
     */
    private fun launchBackfillMissingOfflineCovers() {
        synchronized(jobStateLock) {
            if (backfillCoversJob?.isActive == true) return
            backfillCoversJob = repositoryScope.launch {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val client = getClient() ?: return@launch

                val downloadedSongs = database.songDao().getAllDownloadedSongs()
                if (downloadedSongs.isEmpty()) return@launch

                val downloadedSongIds = downloadedSongs.mapTo(HashSet(downloadedSongs.size)) { it.id }
                val coverIds = LinkedHashSet<String>()
                for (song in downloadedSongs) {
                    song.coverArt?.takeIf { it.isNotBlank() }?.let { coverIds.add(it) }
                }

                val albumIds = downloadedSongs
                    .asSequence()
                    .mapNotNull { it.albumId?.takeIf { id -> id.isNotBlank() } }
                    .distinct()
                    .toList()
                val albums = database.albumDao().getAlbumsByIds(albumIds)
                for (album in albums) {
                    album.coverArt?.takeIf { it.isNotBlank() }?.let { coverIds.add(it) }
                }

                val artistIds = (
                    downloadedSongs.asSequence().mapNotNull { it.artistId } +
                        albums.asSequence().mapNotNull { it.artistId }
                    ).filter { it.isNotBlank() }.distinct().toList()
                val artists = database.artistDao().getArtistsByIds(artistIds)
                for (artist in artists) {
                    artist.coverArt?.takeIf { it.isNotBlank() }?.let { coverIds.add(it) }
                }

                val allPlaylists = database.playlistDao().getAllPlaylists()
                if (allPlaylists.isNotEmpty()) {
                    val crossRefs = database.playlistDao().getPlaylistSongCrossRefs(allPlaylists.map { it.id })
                    val activePlaylistIds = crossRefs
                        .asSequence()
                        .filter { it.songId in downloadedSongIds }
                        .mapTo(HashSet()) { it.playlistId }
                    for (playlist in allPlaylists) {
                        if (playlist.id in activePlaylistIds) {
                            playlist.coverArt?.takeIf { it.isNotBlank() }?.let { coverIds.add(it) }
                        }
                    }
                }

                for (coverId in coverIds) {
                    currentCoroutineContext().ensureActive()
                    if (settingsRepository.isOfflineModeEnabledSync() || getClient() !== client) {
                        return@launch
                    }
                    if (!offlineStorageManager.hasOfflineCover(coverId)) {
                        runCatching {
                            client.getCoverArt(id = coverId, size = null) { coverStream ->
                                coverStream.use { stream ->
                                    offlineStorageManager.saveOfflineCoverStream(coverId, stream)
                                }
                            }
                        }.onFailure {
                            if (it is CancellationException) throw it
                        }
                    }
                }
            }
        }
    }

    /**
     * Ensures that an artist entity exists in the local database.
     * If not, a default placeholder artist is created based on available data.
     *
     * @param artistId The optional ID of the artist.
     * @param artistName The optional name of the artist.
     * @param coverArt The optional cover art ID for the artist.
     */
    private suspend fun ensureArtistEntityExists(artistId: String?, artistName: String?, coverArt: String?) {
        val cleanName = artistName?.trim()?.takeIf { it.isNotBlank() } ?: return
        val targetId = artistId?.takeIf { it.isNotBlank() }
            ?: "${Constants.SYNTHETIC_NAME_PREFIX}${cleanName.lowercase(Locale.ROOT)}"
        if (database.artistDao().getArtistById(targetId) == null) {
            database.artistDao().insertArtist(
                OfflineArtistEntity(
                    id = targetId,
                    name = cleanName,
                    coverArt = coverArt?.takeIf { it.isNotBlank() },
                    albumCount = DEFAULT_ALBUM_COUNT,
                    isStarred = false
                )
            )
        }
    }

    /**
     * Ensures that artist entities exist in the local database in a batch to prevent N+1 queries.
     *
     * @param artists List of artist tuples (id, name, coverArt).
     */
    private suspend fun ensureArtistEntitiesExist(artists: List<Triple<String?, String?, String?>>) {
        val targets = artists.mapNotNull { (id, name, cover) ->
            val cleanName = name?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val targetId = id?.takeIf { it.isNotBlank() }
                ?: "${Constants.SYNTHETIC_NAME_PREFIX}${cleanName.lowercase(Locale.ROOT)}"
            Triple(targetId, cleanName, cover?.takeIf { it.isNotBlank() })
        }.distinctBy { it.first }

        if (targets.isEmpty()) return

        val targetIds = targets.map { it.first }
        val existingArtists = database.artistDao().getArtistsByIds(targetIds).mapTo(HashSet()) { it.id }

        val missingArtists = targets
            .filter { it.first !in existingArtists }
            .map { (id, name, cover) ->
                OfflineArtistEntity(
                    id = id,
                    name = name,
                    coverArt = cover,
                    albumCount = DEFAULT_ALBUM_COUNT,
                    isStarred = false
                )
            }

        if (missingArtists.isNotEmpty()) {
            database.artistDao().insertArtists(missingArtists)
        }
    }

    /**
     * Inserts or updates [artist] while preserving existing local `isStarred` flags.
     */
    private suspend fun upsertArtistPreservingStarred(artist: Artist) {
        if (artist.id.isBlank()) return
        val existing = database.artistDao().getArtistById(artist.id)
        val actualAlbumCount = if (artist.albums.isNotEmpty()) artist.albums.size else artist.albumCount
        val mapped = artist.toOfflineEntity().copy(albumCount = actualAlbumCount)
        val merged = if (existing != null) {
            mapped.copy(isStarred = mapped.isStarred || existing.isStarred)
        } else {
            mapped
        }
        database.artistDao().insertArtist(merged)
    }

    /**
     * Inserts or updates [album] while preserving existing local `isStarred` flags.
     */
    private suspend fun upsertAlbumPreservingStarred(album: Album) {
        if (album.id.isBlank()) return
        val existing = database.albumDao().getAlbumById(album.id)
        val mapped = album.toOfflineEntity()
        val merged = if (existing != null) {
            mapped.copy(isStarred = mapped.isStarred || existing.isStarred)
        } else {
            mapped
        }
        database.albumDao().insertAlbum(merged)
    }

    /**
     * Inserts a fallback [OfflineAlbumEntity] derived from [song] when server album resolution is unavailable.
     */
    private suspend fun ensureFallbackAlbumExists(albumId: String, song: Child) {
        if (albumId.isBlank() || database.albumDao().getAlbumById(albumId) != null) return
        database.albumDao().insertAlbum(
            OfflineAlbumEntity(
                id = albumId,
                name = song.album?.takeIf { it.isNotBlank() }.orEmpty(),
                artist = song.artist,
                artistId = song.artistId?.takeIf { it.isNotBlank() },
                coverArt = song.coverArt?.takeIf { it.isNotBlank() } ?: albumId,
                songCount = 1,
                duration = (song.duration ?: 0).coerceAtLeast(0),
                year = song.year?.takeIf { it > 0 },
                genre = song.genre,
                created = song.created,
                isStarred = false
            )
        )
    }

    /**
     * Maps a single [Child] into an [OfflineSongEntity], preserving existing local path,
     * download timestamp, disc number, and starred status.
     */
    private fun mapSongPreservingState(child: Child, existing: OfflineSongEntity?): OfflineSongEntity {
        val mapped = child.toOfflineEntity(
            localFilePath = existing?.localFilePath,
            downloadedAt = existing?.downloadedAt ?: 0L
        )
        return if (existing != null) {
            mapped.copy(
                discNumber = existing.discNumber,
                isStarred = mapped.isStarred || existing.isStarred
            )
        } else {
            mapped
        }
    }

    /**
     * Deduplicates [children] by non-blank ID and maps them into [OfflineSongEntity] instances
     * while preserving existing local metadata.
     */
    private fun mapSongsPreservingState(
        children: List<Child>,
        existingSongs: Map<String, OfflineSongEntity>
    ): List<OfflineSongEntity> = children
        .asSequence()
        .filter { it.id.isNotBlank() }
        .distinctBy { it.id }
        .map { child -> mapSongPreservingState(child, existingSongs[child.id]) }
        .toList()

    /**
     * Persists album, artist, and song entities for [album] and enqueues download tasks for its tracks.
     */
    private suspend fun persistAlbumAndEnqueueSongs(album: Album) {
        upsertAlbumPreservingStarred(album)
        ensureArtistEntityExists(album.artistId, album.artist, album.coverArt)
        persistSongsWithoutAlbumRow(album.songs)
    }

    /**
     * Persists artist placeholders and song entities for [songs] and enqueues download tasks without creating
     * an album row in Room.
     */
    private suspend fun persistSongsWithoutAlbumRow(songs: List<Child>) {
        val validSongs = songs.filter { it.id.isNotBlank() }
        if (validSongs.isEmpty()) return

        ensureArtistEntitiesExist(validSongs.map { Triple(it.artistId, it.artist, it.coverArt) })

        val existingSongs = database.songDao()
            .getSongsByIds(validSongs.map { it.id })
            .associateBy { it.id }

        val songEntities = mapSongsPreservingState(validSongs, existingSongs)
        database.songDao().insertSongs(songEntities)
        enqueueTasksForSongs(songEntities)
    }

    /**
     * Starts [DownloadForegroundService] only when strict offline mode is disabled, the queue is not paused,
     * and active tasks remain in the queue.
     */
    private suspend fun startServiceIfQueueReady() {
        if (!settingsRepository.isOfflineModeEnabledSync() &&
            !settingsRepository.isDownloadQueuePausedState.value &&
            database.downloadTaskDao().getActiveTaskCount() > 0
        ) {
            DownloadForegroundService.start(appContext)
        }
    }

    override suspend fun enqueueSong(song: Child) {
        withContext(Dispatchers.IO) {
            if (song.id.isBlank()) return@withContext
            if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
            val client = getClient() ?: return@withContext

            settingsRepository.setDownloadQueuePaused(false)
            executeBuildingQueue {
                val existing = database.songDao().getSongById(song.id)
                val songEntity = mapSongPreservingState(song, existing)
                database.songDao().insertSong(songEntity)
                ensureArtistEntityExists(song.artistId, song.artist, song.coverArt)

                song.albumId?.takeIf { it.isNotBlank() }?.let { albumId ->
                    if (database.albumDao().getAlbumById(albumId) == null) {
                        val albumResult = client.getAlbum(albumId)
                        if (albumResult is SubsonicResult.Success) {
                            val album = albumResult.data.album
                            upsertAlbumPreservingStarred(album)
                            ensureArtistEntityExists(album.artistId, album.artist, album.coverArt)
                        } else {
                            ensureFallbackAlbumExists(albumId, song)
                        }
                    }
                }

                enqueueTasksForSongs(listOf(songEntity))
            }
            startServiceIfQueueReady()
        }
    }

    override suspend fun enqueueAlbum(albumId: String) {
        withContext(Dispatchers.IO) {
            if (albumId.isBlank()) return@withContext
            if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
            val client = getClient() ?: return@withContext

            executeBuildingQueue {
                val result = client.getAlbum(albumId)
                if (result is SubsonicResult.Success) {
                    settingsRepository.setDownloadQueuePaused(false)
                    val album = result.data.album
                    album.artistId?.takeIf { it.isNotBlank() }?.let { artistId ->
                        if (database.artistDao().getArtistById(artistId) == null) {
                            val artistResult = client.getArtist(artistId)
                            if (artistResult is SubsonicResult.Success) {
                                upsertArtistPreservingStarred(artistResult.data.artist)
                            }
                        }
                    }
                    persistAlbumAndEnqueueSongs(album)
                }
            }
            startServiceIfQueueReady()
        }
    }

    override suspend fun enqueueArtist(artistId: String) {
        withContext(Dispatchers.IO) {
            if (artistId.isBlank()) return@withContext
            if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
            val client = getClient() ?: return@withContext

            executeBuildingQueue {
                val artistResult = SubsonicArtistResolver.getArtistWithFallback(client, artistId)
                if (artistResult is SubsonicResult.Success) {
                    settingsRepository.setDownloadQueuePaused(false)
                    val artist = artistResult.data
                    upsertArtistPreservingStarred(artist)

                    for (albumSummary in artist.albums) {
                        currentCoroutineContext().ensureActive()
                        if (settingsRepository.isOfflineModeEnabledSync() || getClient() !== client) {
                            break
                        }
                        if (albumSummary.id.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) {
                            persistSongsWithoutAlbumRow(albumSummary.songs)
                        } else {
                            val albumResult = client.getAlbum(albumSummary.id)
                            if (albumResult is SubsonicResult.Success) {
                                persistAlbumAndEnqueueSongs(albumResult.data.album)
                            } else if (albumSummary.songs.isNotEmpty()) {
                                persistAlbumAndEnqueueSongs(albumSummary)
                            }
                        }
                    }
                }
            }
            startServiceIfQueueReady()
        }
    }

    override suspend fun enqueuePlaylist(playlistId: String) {
        withContext(Dispatchers.IO) {
            if (playlistId.isBlank()) return@withContext
            if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
            val client = getClient() ?: return@withContext

            executeBuildingQueue {
                val playlistResult = client.getPlaylist(playlistId)
                if (playlistResult is SubsonicResult.Success) {
                    settingsRepository.setDownloadQueuePaused(false)
                    val playlist = playlistResult.data.playlist
                    val validEntries = playlist.entries.filter { it.id.isNotBlank() }

                    ensureArtistEntitiesExist(validEntries.map { Triple(it.artistId, it.artist, it.coverArt) })

                    val songIds = validEntries.map { it.id }
                    val existingSongs = database.songDao()
                        .getSongsByIds(songIds.distinct())
                        .associateBy { it.id }

                    val songEntities = mapSongsPreservingState(validEntries, existingSongs)
                    database.withTransaction {
                        database.songDao().insertSongs(songEntities)
                        database.playlistDao().updatePlaylistWithSongIds(
                            playlist = playlist.toOfflineEntity(),
                            songIds = songIds
                        )
                    }
                    enqueueTasksForSongs(songEntities)

                    val uniqueAlbumIds = validEntries
                        .mapNotNull { it.albumId?.takeIf { id -> id.isNotBlank() } }
                        .distinct()
                    if (uniqueAlbumIds.isNotEmpty()) {
                        val existingAlbums = database.albumDao()
                            .getAlbumsByIds(uniqueAlbumIds)
                            .mapTo(HashSet()) { it.id }
                        val missingAlbumIds = uniqueAlbumIds.filter { it !in existingAlbums }
                        val fallbackSongByAlbumId = HashMap<String, Child>()
                        for (entry in validEntries) {
                            val entryAlbumId = entry.albumId?.takeIf { it.isNotBlank() } ?: continue
                            if (!fallbackSongByAlbumId.containsKey(entryAlbumId)) {
                                fallbackSongByAlbumId[entryAlbumId] = entry
                            }
                        }

                        for (albumId in missingAlbumIds) {
                            currentCoroutineContext().ensureActive()
                            if (settingsRepository.isOfflineModeEnabledSync() || getClient() !== client) {
                                break
                            }
                            val albumResult = client.getAlbum(albumId)
                            if (albumResult is SubsonicResult.Success) {
                                val album = albumResult.data.album
                                upsertAlbumPreservingStarred(album)
                                ensureArtistEntityExists(album.artistId, album.artist, album.coverArt)
                            } else {
                                fallbackSongByAlbumId[albumId]?.let { ensureFallbackAlbumExists(albumId, it) }
                            }
                        }
                    }
                }
            }
            startServiceIfQueueReady()
        }
    }

    override suspend fun enqueueEntireLibrary() {
        enqueueEntireLibraryInternal(respectExistingPauseState = false)
    }

    /**
     * Internal implementation for enqueuing the entire library.
     * Performs paginated fetches for albums and schedules their downloads.
     *
     * @param respectExistingPauseState When true, preserves an existing user-paused queue state on startup resume.
     */
    private fun enqueueEntireLibraryInternal(respectExistingPauseState: Boolean) {
        synchronized(jobStateLock) {
            if (enqueueLibraryJob?.isActive == true) {
                return
            }
            enqueueLibraryJob = repositoryScope.launch {
                if (settingsRepository.isOfflineModeEnabledSync()) return@launch
                val client = getClient() ?: return@launch

                settingsRepository.setLibraryEnqueueInProgress(true)
                if (!respectExistingPauseState) {
                    settingsRepository.setDownloadQueuePaused(false)
                }

                var completedAllPages = false
                executeBuildingQueue {
                    var offset = 0
                    val seenAlbumIds = HashSet<String>()

                    while (currentCoroutineContext().isActive) {
                        if (settingsRepository.isOfflineModeEnabledSync() || getClient() !== client) {
                            break
                        }

                        val albumListResult = runCatching {
                            client.getAlbumList(
                                type = AlbumListType.ALPHABETICAL_BY_NAME,
                                size = LIBRARY_PAGINATION_SIZE,
                                offset = offset
                            )
                        }.onFailure {
                            if (it is CancellationException) throw it
                        }.getOrNull()

                        if (albumListResult !is SubsonicResult.Success) break
                        val albums = albumListResult.data.albums
                        if (albums.isEmpty()) {
                            completedAllPages = true
                            break
                        }

                        var newAlbumsOnPage = 0
                        for (albumSummary in albums) {
                            currentCoroutineContext().ensureActive()
                            if (settingsRepository.isOfflineModeEnabledSync() || getClient() !== client) {
                                break
                            }
                            if (albumSummary.id.isBlank() || !seenAlbumIds.add(albumSummary.id)) continue
                            newAlbumsOnPage++

                            runCatching {
                                val fullAlbumResult = client.getAlbum(albumSummary.id)
                                if (fullAlbumResult is SubsonicResult.Success) {
                                    persistAlbumAndEnqueueSongs(fullAlbumResult.data.album)
                                }
                            }.onFailure {
                                if (it is CancellationException) throw it
                            }
                        }

                        if (settingsRepository.isOfflineModeEnabledSync() || getClient() !== client) {
                            break
                        }

                        if (albums.size < LIBRARY_PAGINATION_SIZE || newAlbumsOnPage == 0) {
                            completedAllPages = true
                            break
                        }
                        offset += LIBRARY_PAGINATION_SIZE
                    }
                }

                if (currentCoroutineContext().isActive && completedAllPages) {
                    settingsRepository.setLibraryEnqueueInProgress(false)
                }
                if (currentCoroutineContext().isActive) {
                    startServiceIfQueueReady()
                }
            }
        }
    }

    override suspend fun cancelDownload(songId: String) {
        withContext(Dispatchers.IO) {
            deleteDownloadedSong(songId)
        }
    }

    override suspend fun cancelAllDownloads() {
        withContext(Dispatchers.IO) {
            cancelBackgroundJobs()
            settingsRepository.setLibraryEnqueueInProgress(false)
            DownloadForegroundService.stopAndAwait(appContext)

            val queuedAndActive = database.downloadTaskDao().getTasksByStatus(DownloadStatus.QUEUED) +
                database.downloadTaskDao().getTasksByStatus(DownloadStatus.DOWNLOADING) +
                database.downloadTaskDao().getTasksByStatus(DownloadStatus.FAILED)

            if (queuedAndActive.isEmpty()) return@withContext

            val taskSongIds = queuedAndActive.map { it.songId }.distinct()
            val songs = database.songDao().getSongsByIds(taskSongIds)
            val songsToRemove = songs.filter { song ->
                !song.hasLocalFilePath() || !offlineStorageManager.hasAudioFile(song.id, song.suffix)
            }

            songsToRemove.forEach { song ->
                offlineStorageManager.deleteAudioFile(song.id, song.suffix)
            }

            database.withTransaction {
                database.downloadTaskDao().deleteTasksBySongIds(taskSongIds)
                if (songsToRemove.isNotEmpty()) {
                    removeSongsFromOfflineInternal(songsToRemove)
                }
            }
            if (songsToRemove.isNotEmpty()) {
                cleanupOrphanedCovers()
            }
        }
    }

    override suspend fun clearFailedDownloads() {
        withContext(Dispatchers.IO) {
            val failedTasks = database.downloadTaskDao().getTasksByStatus(DownloadStatus.FAILED)
            if (failedTasks.isEmpty()) return@withContext

            val taskSongIds = failedTasks.map { it.songId }.distinct()
            val songs = database.songDao().getSongsByIds(taskSongIds)
            val songsToRemove = songs.filter { song ->
                !song.hasLocalFilePath() || !offlineStorageManager.hasAudioFile(song.id, song.suffix)
            }

            songsToRemove.forEach { song ->
                offlineStorageManager.deleteAudioFile(song.id, song.suffix)
            }

            database.withTransaction {
                database.downloadTaskDao().deleteTasksBySongIds(taskSongIds)
                if (songsToRemove.isNotEmpty()) {
                    removeSongsFromOfflineInternal(songsToRemove)
                }
            }
            if (songsToRemove.isNotEmpty()) {
                cleanupOrphanedCovers()
            }
        }
    }

    override suspend fun retryFailedDownloads() {
        withContext(Dispatchers.IO) {
            if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
            val failedTasks = database.downloadTaskDao().getTasksByStatus(DownloadStatus.FAILED)
            if (failedTasks.isNotEmpty()) {
                settingsRepository.setDownloadQueuePaused(false)
                database.downloadTaskDao().retryFailedTasks(updatedAt = System.currentTimeMillis())
                DownloadForegroundService.start(appContext)
            }
        }
    }

    override fun pauseDownloads() {
        DownloadForegroundService.pause(appContext)
    }

    override fun resumeDownloads() {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        settingsRepository.setDownloadQueuePaused(false)
        DownloadForegroundService.start(appContext)
    }

    /**
     * Cancels and awaits completion of any active background repository jobs.
     */
    private suspend fun cancelBackgroundJobs() {
        val jobsToCancel = synchronized(jobStateLock) {
            val jobs = listOfNotNull(enqueueLibraryJob, backfillCoversJob, resumeStartupJob)
            enqueueLibraryJob = null
            backfillCoversJob = null
            resumeStartupJob = null
            jobs
        }
        jobsToCancel.forEach { it.cancelAndJoin() }
    }

    /**
     * Clears local file paths for songs that remain referenced by playlists, deletes the remaining songs,
     * and prunes unused album and artist rows. Must be called within a database transaction.
     */
    private suspend fun removeSongsFromOfflineInternal(
        songs: List<OfflineSongEntity>,
        extraAlbumIds: Set<String> = emptySet(),
        extraArtistIds: Set<String> = emptySet()
    ) {
        val uniqueSongs = songs.distinctBy { it.id }
        val songIds = uniqueSongs.map { it.id }
        if (songIds.isNotEmpty()) {
            val inPlaylistIds = database.songDao().getSongIdsInPlaylists(songIds).toHashSet()
            val playlistSongIds = songIds.filter { it in inPlaylistIds }
            val nonPlaylistSongIds = songIds.filter { it !in inPlaylistIds }

            if (playlistSongIds.isNotEmpty()) {
                database.songDao().clearLocalFilePaths(playlistSongIds)
            }
            if (nonPlaylistSongIds.isNotEmpty()) {
                database.songDao().deleteSongsByIds(nonPlaylistSongIds)
            }
        }

        val affectedAlbumIds = buildSet {
            addAll(extraAlbumIds)
            uniqueSongs.mapNotNullTo(this) { it.albumId?.takeIf { id -> id.isNotBlank() } }
        }
        val affectedArtistIds = buildSet {
            addAll(extraArtistIds)
            uniqueSongs.mapNotNullTo(this) { it.artistId?.takeIf { id -> id.isNotBlank() } }
        }
        cleanupUnusedAlbumsAndArtistsInternal(
            affectedAlbumIds = affectedAlbumIds,
            affectedArtistIds = affectedArtistIds
        )
    }

    /**
     * Cleans up orphaned albums and artists after songs have been deleted or cleared.
     * Preserves albums and artists that still own downloaded or pending/failed tracks.
     * Must be called within a database transaction.
     *
     * @param affectedAlbumIds The set of album IDs to check.
     * @param affectedArtistIds The set of artist IDs to check.
     */
    private suspend fun cleanupUnusedAlbumsAndArtistsInternal(
        affectedAlbumIds: Set<String>,
        affectedArtistIds: Set<String>
    ) {
        val pendingTaskSongIds = (
            database.downloadTaskDao().getTasksByStatus(DownloadStatus.QUEUED) +
                database.downloadTaskDao().getTasksByStatus(DownloadStatus.DOWNLOADING) +
                database.downloadTaskDao().getTasksByStatus(DownloadStatus.FAILED)
            ).mapTo(HashSet()) { it.songId }

        val extraArtistIds = HashSet<String>(affectedArtistIds)

        if (affectedAlbumIds.isNotEmpty()) {
            val albumIdList = affectedAlbumIds.toList()
            val albums = database.albumDao().getAlbumsByIds(albumIdList)
            val songsByAlbum = database.songDao()
                .getSongsByAlbumIds(albumIdList)
                .groupBy { it.albumId }
            val emptyAlbumIds = ArrayList<String>()

            for (albumId in albumIdList) {
                val hasRemainingSongs = songsByAlbum[albumId]
                    ?.any { it.isDownloadedOrPending(pendingTaskSongIds) } == true
                if (!hasRemainingSongs) {
                    emptyAlbumIds.add(albumId)
                    albums.firstOrNull { it.id == albumId }
                        ?.artistId
                        ?.takeIf { it.isNotBlank() }
                        ?.let { extraArtistIds.add(it) }
                }
            }
            if (emptyAlbumIds.isNotEmpty()) {
                database.albumDao().deleteAlbumsByIds(emptyAlbumIds)
            }
        }

        if (extraArtistIds.isNotEmpty()) {
            val artistIdList = extraArtistIds.toList()
            val songsByArtist = database.songDao()
                .getSongsByArtistIds(artistIdList)
                .groupBy { it.artistId }
            val albumsByArtist = database.albumDao()
                .getAlbumsByArtistIds(artistIdList)
                .groupBy { it.artistId }

            val unusedArtistIds = artistIdList.filter { artistId ->
                val hasRemainingSongs = songsByArtist[artistId]
                    ?.any { it.isDownloadedOrPending(pendingTaskSongIds) } == true
                val hasRemainingAlbums = albumsByArtist[artistId]?.isNotEmpty() == true
                !hasRemainingSongs && !hasRemainingAlbums
            }
            if (unusedArtistIds.isNotEmpty()) {
                database.artistDao().deleteArtistsByIds(unusedArtistIds)
            }
        }
    }

    override suspend fun deleteDownloadedSong(songId: String) {
        withContext(Dispatchers.IO) {
            if (songId.isBlank()) return@withContext
            val song = database.songDao().getSongById(songId)
            if (song == null) {
                offlineStorageManager.deleteAudioFile(songId, null)
                database.downloadTaskDao().deleteTaskById(songId)
                cleanupOrphanedCovers()
                return@withContext
            }

            offlineStorageManager.deleteAudioFile(song.id, song.suffix)

            database.withTransaction {
                database.downloadTaskDao().deleteTaskById(song.id)
                removeSongsFromOfflineInternal(listOf(song))
            }
            cleanupOrphanedCovers()
        }
    }

    override suspend fun deleteDownloadedAlbum(albumId: String) {
        withContext(Dispatchers.IO) {
            if (albumId.isBlank()) return@withContext
            val album = if (albumId.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) {
                null
            } else {
                database.albumDao().getAlbumById(albumId)
            }
            val songs = if (albumId.startsWith(Constants.SYNTHETIC_NAME_PREFIX)) {
                val targetKey = albumId.removePrefix(Constants.SYNTHETIC_NAME_PREFIX)
                database.songDao().getAllSongs().filter { song ->
                    val normalizedAlbumKey = song.album?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.lowercase(Locale.ROOT)
                        ?: UNKNOWN_ALBUM_KEY
                    song.albumId.isNullOrBlank() && normalizedAlbumKey == targetKey
                }
            } else {
                database.songDao().getSongsByAlbumId(albumId)
            }

            songs.forEach { song ->
                offlineStorageManager.deleteAudioFile(song.id, song.suffix)
            }

            database.withTransaction {
                database.albumDao().deleteAlbumById(albumId)
                database.downloadTaskDao().deleteTasksBySongIds(songs.map { it.id })
                removeSongsFromOfflineInternal(
                    songs = songs,
                    extraAlbumIds = setOf(albumId),
                    extraArtistIds = listOfNotNull(album?.artistId?.takeIf { it.isNotBlank() }).toSet()
                )
            }
            cleanupOrphanedCovers()
        }
    }

    override suspend fun deleteDownloadedArtist(artistId: String) {
        withContext(Dispatchers.IO) {
            if (artistId.isBlank()) return@withContext
            val artistEntity = database.artistDao().getArtistById(artistId)
            val artistName = artistEntity?.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: artistId.removePrefix(Constants.SYNTHETIC_NAME_PREFIX)
                    .takeIf { artistId.startsWith(Constants.SYNTHETIC_NAME_PREFIX) && it.isNotBlank() }

            val allSongs = database.songDao().getAllSongs()
            val allAlbums = database.albumDao().getAllAlbums()
            val allArtists = database.artistDao().getAllArtists()

            val albumsByArtist = allAlbums.filter { album ->
                album.artistId == artistId ||
                    (artistName != null && album.artist?.trim()?.equals(artistName, ignoreCase = true) == true)
            }
            val artistAlbumIds = albumsByArtist.mapTo(HashSet()) { it.id }

            val targetSongs = allSongs.filter { song ->
                song.artistId == artistId ||
                    (artistName != null && song.artist?.trim()?.equals(artistName, ignoreCase = true) == true) ||
                    (song.albumId != null && song.albumId in artistAlbumIds)
            }

            val matchingArtistIds = buildSet {
                add(artistId)
                artistEntity?.id?.let { add(it) }
                if (artistName != null) {
                    allArtists.forEach { artist ->
                        if (artist.name.trim().equals(artistName, ignoreCase = true)) {
                            add(artist.id)
                        }
                    }
                }
            }

            targetSongs.forEach { song ->
                offlineStorageManager.deleteAudioFile(song.id, song.suffix)
            }

            database.withTransaction {
                database.downloadTaskDao().deleteTasksBySongIds(targetSongs.map { it.id })
                removeSongsFromOfflineInternal(
                    songs = targetSongs,
                    extraAlbumIds = artistAlbumIds,
                    extraArtistIds = matchingArtistIds
                )
                database.artistDao().deleteArtistsByIds(matchingArtistIds.toList())
            }
            cleanupOrphanedCovers()
        }
    }

    override suspend fun deleteDownloadedPlaylist(playlistId: String) {
        withContext(Dispatchers.IO) {
            if (playlistId.isBlank()) return@withContext
            val songs = database.playlistDao().getSongsForPlaylist(playlistId).distinctBy { it.id }
            if (songs.isEmpty()) return@withContext

            val songIds = songs.map { it.id }
            val affectedAlbumIds = songs.mapNotNullTo(HashSet()) { it.albumId?.takeIf { id -> id.isNotBlank() } }
            val affectedArtistIds = songs.mapNotNullTo(HashSet()) { it.artistId?.takeIf { id -> id.isNotBlank() } }

            songs.forEach { song ->
                offlineStorageManager.deleteAudioFile(song.id, song.suffix)
            }

            database.withTransaction {
                database.downloadTaskDao().deleteTasksBySongIds(songIds)
                database.songDao().clearLocalFilePaths(songIds)
                cleanupUnusedAlbumsAndArtistsInternal(
                    affectedAlbumIds = affectedAlbumIds,
                    affectedArtistIds = affectedArtistIds
                )
            }
            cleanupOrphanedCovers()
        }
    }

    override suspend fun deleteAllDownloads() {
        withContext(Dispatchers.IO) {
            cancelBackgroundJobs()
            settingsRepository.setLibraryEnqueueInProgress(false)
            DownloadForegroundService.stopAndAwait(appContext)
            database.withTransaction {
                database.downloadTaskDao().clearAll()
                database.songDao().clearAll()
                database.albumDao().clearAll()
                database.artistDao().clearAll()
                database.playlistDao().clearAll()
            }
            offlineStorageManager.clearAllOfflineStorage()
        }
    }

    override fun observeAllTasks(): Flow<List<DownloadTaskEntity>> = database.downloadTaskDao().observeAllTasks()

    override fun observeAllTasksSimplified(): Flow<List<DownloadTaskEntity>> =
        database.downloadTaskDao().observeAllTasks()
            .map { tasks ->
                tasks.map { it.copy(bytesDownloaded = 0L, updatedAt = 0L) }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeTasksForSongIdsSimplified(songIds: List<String>): Flow<List<DownloadTaskEntity>> {
        val validIds = songIds.filter { it.isNotBlank() }
        if (validIds.isEmpty()) return flowOf(emptyList())
        return database.downloadTaskDao().observeTasksForSongIds(validIds)
            .map { tasks ->
                tasks.map { it.copy(bytesDownloaded = 0L, updatedAt = 0L) }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    override fun observeActiveTaskCount(): Flow<Int> = database.downloadTaskDao().observeActiveTaskCount()

    /**
     * Cleans up all orphaned cover art files in offline storage that are no longer referenced
     * by any downloaded or queued/active/failed song, album, artist, or playlist.
     */
    private suspend fun cleanupOrphanedCovers() {
        val downloadedSongs = database.songDao().getAllDownloadedSongs()
        val pendingOrFailedTasks = database.downloadTaskDao().getTasksByStatus(DownloadStatus.QUEUED) +
            database.downloadTaskDao().getTasksByStatus(DownloadStatus.DOWNLOADING) +
            database.downloadTaskDao().getTasksByStatus(DownloadStatus.FAILED)
        val pendingSongIds = pendingOrFailedTasks.mapTo(HashSet()) { it.songId }
        val pendingSongs = database.songDao().getSongsByIds(pendingSongIds.toList())

        val activeSongs = (downloadedSongs + pendingSongs).distinctBy { it.id }
        if (activeSongs.isEmpty()) {
            offlineStorageManager.pruneOfflineCovers(emptySet())
            return
        }

        val activeCoverIds = HashSet<String>()
        for (song in activeSongs) {
            song.coverArt?.takeIf { it.isNotBlank() }?.let { activeCoverIds.add(it) }
            song.albumId?.takeIf { it.isNotBlank() }?.let { activeCoverIds.add(it) }
            song.artistId?.takeIf { it.isNotBlank() }?.let { activeCoverIds.add(it) }
        }

        val activeAlbumIds = activeSongs
            .mapNotNull { it.albumId?.takeIf { id -> id.isNotBlank() } }
            .distinct()
        val activeAlbums = database.albumDao().getAlbumsByIds(activeAlbumIds)
        for (album in activeAlbums) {
            activeCoverIds.add(album.id)
            album.coverArt?.takeIf { it.isNotBlank() }?.let { activeCoverIds.add(it) }
            album.artistId?.takeIf { it.isNotBlank() }?.let { activeCoverIds.add(it) }
        }

        val activeArtistIds = (
            activeSongs.mapNotNull { it.artistId } +
                activeAlbums.mapNotNull { it.artistId }
            ).filter { it.isNotBlank() }.distinct()
        val activeArtists = database.artistDao().getArtistsByIds(activeArtistIds)
        for (artist in activeArtists) {
            activeCoverIds.add(artist.id)
            artist.coverArt?.takeIf { it.isNotBlank() }?.let { activeCoverIds.add(it) }
        }

        val activeSongIds = activeSongs.mapTo(HashSet(activeSongs.size)) { it.id }
        val allPlaylists = database.playlistDao().getAllPlaylists()
        if (allPlaylists.isNotEmpty()) {
            val crossRefs = database.playlistDao().getPlaylistSongCrossRefs(allPlaylists.map { it.id })
            val activePlaylistIds = crossRefs
                .asSequence()
                .filter { it.songId in activeSongIds }
                .mapTo(HashSet()) { it.playlistId }
            for (playlist in allPlaylists) {
                if (playlist.id in activePlaylistIds) {
                    activeCoverIds.add(playlist.id)
                    playlist.coverArt?.takeIf { it.isNotBlank() }?.let { activeCoverIds.add(it) }
                }
            }
        }

        offlineStorageManager.pruneOfflineCovers(activeCoverIds)
    }

    /**
     * Creates and persists download tasks for a list of offline song entities in bulk
     * to prevent N+1 queries.
     * Skips songs that are already downloaded on disk or actively queued/downloading,
     * and repairs stale local paths if the audio file is missing on disk.
     *
     * @param songs The song entities to enqueue for download.
     * @return Number of newly enqueued download tasks.
     */
    private suspend fun enqueueTasksForSongs(songs: List<OfflineSongEntity>): Int {
        val uniqueSongs = songs
            .asSequence()
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .toList()
        if (uniqueSongs.isEmpty()) return 0

        val songIds = uniqueSongs.map { it.id }
        val dbSongs = database.songDao().getSongsByIds(songIds).associateBy { it.id }
        val existingTasks = database.downloadTaskDao().getTasksBySongIds(songIds).associateBy { it.songId }

        val stalePathSongIds = ArrayList<String>()
        val tasksToInsert = ArrayList<DownloadTaskEntity>()
        val now = System.currentTimeMillis()

        for (song in uniqueSongs) {
            val dbSong = dbSongs[song.id]
            val localFilePath = dbSong?.localFilePath ?: song.localFilePath
            val hasFileOnDisk = !localFilePath.isNullOrBlank() &&
                offlineStorageManager.hasAudioFile(song.id, song.suffix)

            if (hasFileOnDisk) continue

            if (!localFilePath.isNullOrBlank()) {
                stalePathSongIds.add(song.id)
            }

            val existingTask = existingTasks[song.id]
            if (existingTask == null || !existingTask.isActiveTransfer()) {
                tasksToInsert.add(
                    DownloadTaskEntity(
                        id = song.id,
                        songId = song.id,
                        status = DownloadStatus.QUEUED,
                        bytesDownloaded = 0L,
                        totalBytes = (song.size ?: 0L).coerceAtLeast(0L),
                        errorMessage = null,
                        addedAt = now,
                        updatedAt = now
                    )
                )
            }
        }

        if (stalePathSongIds.isNotEmpty()) {
            database.songDao().clearLocalFilePaths(stalePathSongIds)
        }

        if (tasksToInsert.isNotEmpty()) {
            database.downloadTaskDao().insertTasks(tasksToInsert)
            if (_isBuildingQueueState.value) {
                _buildingQueueCountState.update { it + tasksToInsert.size }
            }
        }
        return tasksToInsert.size
    }
}
