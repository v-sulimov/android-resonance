package com.vsulimov.resonance.player

import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.core.utils.md5Hex
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.data.storage.OfflineStorageManager
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.player.model.PlaybackState
import com.vsulimov.resonance.player.model.RepeatMode
import com.vsulimov.resonance.player.service.ResonanceMediaService
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Log tag used for MediaController connection and background playback diagnostics. */
private const val TAG = "DefaultPlayerController"

/** Interval in milliseconds between periodic playback position and scrobble progress polls. */
private const val POSITION_UPDATE_INTERVAL_MS = 500L

/** Elapsed playback threshold in milliseconds after which [DefaultPlayerController.skipToPrevious] restarts the current track. */
private const val RESTART_THRESHOLD_MS = 3_000L

/** Accumulated play time threshold in milliseconds used to detect an explicit restart to the beginning. */
private const val RESTART_PLAYTIME_THRESHOLD_MS = 10_000L

/** Position threshold in milliseconds defining the start window of a track for scrobble reset detection. */
private const val RESTART_POSITION_THRESHOLD_MS = 2_000L

/** Maximum elapsed play time threshold in milliseconds required to submit a track scrobble. */
private const val MAX_SCROBBLE_DURATION_THRESHOLD_MS = 240_000L

/** Minimum elapsed play time threshold in milliseconds required to submit a short-track scrobble. */
private const val MIN_SCROBBLE_DURATION_THRESHOLD_MS = 1_000L

/** Fallback Subsonic child type used when reconstructing metadata from a [MediaItem]. */
private const val FALLBACK_CHILD_TYPE = "music"

/**
 * Default implementation of [PlayerController] backed by a Media3 [MediaController]
 * connected asynchronously to [ResonanceMediaService].
 *
 * @param context Application context for creating session token.
 * @param offlineStorageManager Manager for checking local downloaded audio files.
 * @param settingsRepository Repository for checking offline mode and scrobbling preferences.
 * @param offlineRepository Repository for observing downloaded song IDs.
 * @param getSubsonicClient Provider function returning an authenticated [SubsonicClient].
 */
class DefaultPlayerController(
    context: Context,
    private val offlineStorageManager: OfflineStorageManager? = null,
    private val settingsRepository: SettingsRepository? = null,
    private val offlineRepository: OfflineRepository? = null,
    private val getSubsonicClient: () -> SubsonicClient?
) : PlayerController {

    private val applicationContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _currentPositionMs = MutableStateFlow(0L)
    override val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    private var mediaController: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controllerDeferred = CompletableDeferred<MediaController?>()

    private val childCache = ConcurrentHashMap<String, Child>()
    private var cachedQueue: List<Child> = emptyList()
    private var positionUpdateJob: Job? = null
    private var activePlayQueueJob: Job? = null
    private var queueGeneration: Long = 0L

    private var lastTrackId: String? = null
    private var nowPlayingSentForTrackId: String? = null
    private var isCurrentTrackScrobbled: Boolean = false
    private var accumulatedPlayTimeMs: Long = 0L
    private var playSessionStartElapsedMs: Long? = null

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val timelineChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
            val metadataChanged = events.contains(Player.EVENT_MEDIA_METADATA_CHANGED)
            val isPositionDiscontinuity = events.contains(Player.EVENT_POSITION_DISCONTINUITY)
            if (timelineChanged) {
                cleanupCache(player)
            }
            syncStateWithPlayer(
                player = player,
                forceRebuildQueue = timelineChanged || metadataChanged,
                isPositionDiscontinuity = isPositionDiscontinuity
            )
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError()
        }
    }

    init {
        runOnMainThread {
            ensureControllerConnected()
        }
        observeOfflineMode()
        observeScrobblingSetting()
    }

    override fun playQueue(songs: List<Child>, startIndex: Int) {
        if (songs.isEmpty()) return

        runOnMainThread {
            val targetGeneration = ++queueGeneration
            activePlayQueueJob?.cancel()
            activePlayQueueJob = scope.launch {
                val resolvedItems = buildMediaItemsAsync(songs)
                if (targetGeneration != queueGeneration || resolvedItems.isEmpty()) return@launch

                val validIndex = resolvedItems.indexOfFirst { it.originalIndex >= startIndex }
                    .let { if (it >= 0) it else 0 }

                val controller = awaitController() ?: return@launch
                if (targetGeneration != queueGeneration) return@launch

                resolvedItems.forEach { childCache[it.song.id] = it.song }
                controller.setMediaItems(resolvedItems.map { it.mediaItem }, validIndex, 0L)
                controller.prepare()
                controller.play()
            }
        }
    }

    override fun playInstantMix(seedSong: Child, similarSongs: List<Child>) {
        if (seedSong.id.isBlank()) return

        runOnMainThread {
            val targetGeneration = ++queueGeneration
            activePlayQueueJob?.cancel()
            activePlayQueueJob = scope.launch {
                var resolvedMix = buildInstantMixQueueAsync(seedSong, similarSongs)
                if ((targetGeneration != queueGeneration) || resolvedMix.allMediaItems.isEmpty()) return@launch

                val controller = awaitController() ?: return@launch
                if (targetGeneration != queueGeneration) return@launch

                if (!resolvedMix.builtWhileOffline && settingsRepository?.isOfflineModeEnabledSync() == true) {
                    resolvedMix = buildInstantMixQueueAsync(seedSong, similarSongs)
                    if ((targetGeneration != queueGeneration) || resolvedMix.allMediaItems.isEmpty()) return@launch
                }

                val currentIndex = controller.currentMediaItemIndex
                if (resolvedMix.hasResolvedSeed && isTrackActivelyPlaying(controller, currentIndex, seedSong.id)) {
                    replaceQueueAroundActiveTrack(
                        controller = controller,
                        currentIndex = currentIndex,
                        seedSong = seedSong,
                        similarSongs = resolvedMix.similarSongs,
                        similarMediaItems = resolvedMix.similarMediaItems
                    )
                } else {
                    resolvedMix.allSongs.forEach { song -> childCache[song.id] = song }
                    controller.setMediaItems(resolvedMix.allMediaItems, 0, 0L)
                    controller.prepare()
                    controller.play()
                }
            }
        }
    }

    /**
     * Returns true when [songId] is the active timeline item at [currentIndex] and playback is
     * currently playing or buffering to play.
     */
    private fun isTrackActivelyPlaying(controller: MediaController, currentIndex: Int, songId: String): Boolean {
        val isMatchingCurrentItem = (currentIndex in 0 until controller.mediaItemCount) &&
            (controller.getMediaItemAt(currentIndex).mediaId == songId)
        val isPlayingOrBufferingToPlay = controller.isPlaying ||
            (controller.playWhenReady && (controller.playbackState == Player.STATE_BUFFERING))
        return isMatchingCurrentItem && isPlayingOrBufferingToPlay
    }

    /**
     * Replaces all queue entries before and after [currentIndex] with [similarMediaItems] without
     * interrupting or restarting the actively playing [seedSong].
     */
    private fun replaceQueueAroundActiveTrack(
        controller: MediaController,
        currentIndex: Int,
        seedSong: Child,
        similarSongs: List<Child>,
        similarMediaItems: List<MediaItem>
    ) {
        childCache[seedSong.id] = seedSong
        val itemCount = controller.mediaItemCount
        if (currentIndex + 1 < itemCount) {
            controller.removeMediaItems(currentIndex + 1, itemCount)
        }
        if (currentIndex > 0) {
            controller.removeMediaItems(0, currentIndex)
        }
        similarSongs.forEach { song -> childCache[song.id] = song }
        if (similarMediaItems.isNotEmpty()) {
            controller.addMediaItems(similarMediaItems)
        }
    }

    override fun addToQueue(song: Child) {
        addSongsToQueue(listOf(song))
    }

    /**
     * Appends [songs] to the active queue, or starts playback if the queue is empty.
     */
    private fun addSongsToQueue(songs: List<Child>) {
        if (songs.isEmpty()) return

        runOnMainThread {
            val targetGeneration = queueGeneration
            scope.launch {
                val resolvedItems = buildMediaItemsAsync(songs)
                if (targetGeneration != queueGeneration || resolvedItems.isEmpty()) return@launch

                val controller = awaitController() ?: return@launch
                if (targetGeneration != queueGeneration) return@launch

                resolvedItems.forEach { childCache[it.song.id] = it.song }
                val mediaItems = resolvedItems.map { it.mediaItem }
                if (controller.mediaItemCount == 0) {
                    controller.setMediaItems(mediaItems, 0, 0L)
                    controller.prepare()
                    controller.play()
                } else {
                    controller.addMediaItems(mediaItems)
                }
            }
        }
    }

    override fun playNext(song: Child) {
        playSongsNext(listOf(song))
    }

    /**
     * Inserts [songs] immediately after the current track, or starts playback if the queue is empty.
     */
    private fun playSongsNext(songs: List<Child>) {
        if (songs.isEmpty()) return

        runOnMainThread {
            val targetGeneration = queueGeneration
            scope.launch {
                val resolvedItems = buildMediaItemsAsync(songs)
                if (targetGeneration != queueGeneration || resolvedItems.isEmpty()) return@launch

                val controller = awaitController() ?: return@launch
                if (targetGeneration != queueGeneration) return@launch

                resolvedItems.forEach { childCache[it.song.id] = it.song }
                val mediaItems = resolvedItems.map { it.mediaItem }
                if (controller.mediaItemCount == 0) {
                    controller.setMediaItems(mediaItems, 0, 0L)
                    controller.prepare()
                    controller.play()
                } else {
                    val insertIndex = (controller.currentMediaItemIndex + 1)
                        .coerceIn(0, controller.mediaItemCount)
                    controller.addMediaItems(insertIndex, mediaItems)
                }
            }
        }
    }

    override fun removeFromQueue(index: Int) {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        if (index !in 0 until controller.mediaItemCount) return
        controller.removeMediaItem(index)
    }

    override fun togglePlayPause() {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        if (controller.mediaItemCount == 0) return

        val isPlayingOrBufferingToPlay = controller.isPlaying ||
            (controller.playWhenReady && controller.playbackState == Player.STATE_BUFFERING)
        if (isPlayingOrBufferingToPlay) {
            controller.pause()
        } else {
            if (controller.playbackState == Player.STATE_ENDED) {
                controller.seekTo(0, 0L)
                controller.prepare()
            } else if (controller.playbackState == Player.STATE_IDLE) {
                controller.prepare()
            }
            controller.play()
        }
    }

    override fun seekTo(positionMs: Long) {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        controller.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun skipToQueueIndex(index: Int) {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        if (index !in 0 until controller.mediaItemCount) return
        controller.seekTo(index, 0L)
        if (controller.playbackState == Player.STATE_IDLE) {
            controller.prepare()
        }
    }

    override fun skipToNext() {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        if (controller.hasNextMediaItem()) {
            controller.seekToNextMediaItem()
            if (controller.playbackState == Player.STATE_IDLE) {
                controller.prepare()
            }
        }
    }

    override fun skipToPrevious() {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        if (controller.currentPosition > RESTART_THRESHOLD_MS) {
            controller.seekTo(0L)
        } else if (controller.hasPreviousMediaItem()) {
            controller.seekToPreviousMediaItem()
        } else {
            controller.seekTo(0L)
        }
        if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount > 0) {
            controller.prepare()
        }
    }

    override fun toggleShuffle() {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        controller.shuffleModeEnabled = !controller.shuffleModeEnabled
    }

    override fun toggleRepeat() {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        val nextMode = when (controller.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        controller.repeatMode = nextMode
    }

    override fun stop() {
        runOnMainThread {
            queueGeneration++
            activePlayQueueJob?.cancel()
            activePlayQueueJob = null
            resetScrobbleState()
            val controller = mediaController?.takeIf { it.isConnected }
            if (controller != null) {
                controller.stop()
                controller.clearMediaItems()
            }
            stopPositionUpdates()
            childCache.clear()
            cachedQueue = emptyList()
            _currentPositionMs.value = 0L
            _playbackState.value = PlaybackState()
        }
    }

    override fun release() {
        runOnMainThread {
            queueGeneration++
            activePlayQueueJob?.cancel()
            activePlayQueueJob = null
            stopPositionUpdates()
            resetScrobbleState()

            val controller = mediaController
            mediaController = null
            if (controller != null) {
                controller.removeListener(playerListener)
                if (controller.isConnected) {
                    controller.stop()
                    controller.clearMediaItems()
                }
            }

            controllerFuture?.let { MediaController.releaseFuture(it) }
            controllerFuture = null

            if (!controllerDeferred.isCompleted) {
                controllerDeferred.complete(null)
            }
            controllerDeferred = CompletableDeferred()

            childCache.clear()
            cachedQueue = emptyList()
            _currentPositionMs.value = 0L
            _playbackState.value = PlaybackState()
        }
    }

    /**
     * Dispatches [action] immediately on the main thread, or posts it to [mainHandler] otherwise.
     */
    private fun runOnMainThread(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    /**
     * Suspends until a connected [MediaController] is available, reconnecting lazily if needed.
     */
    private suspend fun awaitController(): MediaController? {
        mediaController?.takeIf { it.isConnected }?.let { return it }
        ensureControllerConnected()
        return controllerDeferred.await()?.takeIf { it.isConnected }
    }

    /**
     * Initiates an asynchronous connection to [ResonanceMediaService] if none is currently active.
     */
    private fun ensureControllerConnected() {
        if (mediaController?.isConnected == true) return
        if (controllerFuture != null && !controllerDeferred.isCompleted) return

        if (controllerDeferred.isCompleted) {
            controllerDeferred = CompletableDeferred()
        }
        initializeMediaController()
    }

    /**
     * Observes strict Offline Mode transitions and downloaded song set changes to keep the active
     * playback queue restricted exclusively to playable local files when offline.
     */
    private fun observeOfflineMode() {
        scope.launch {
            val isOfflineFlow = settingsRepository?.isOfflineModeEnabledState ?: return@launch
            val downloadedSongIdsFlow = offlineRepository?.observeAllDownloadedSongIds()

            isOfflineFlow.collectLatest { isOffline ->
                if (!isOffline) return@collectLatest
                if (downloadedSongIdsFlow != null) {
                    downloadedSongIdsFlow.distinctUntilChanged().collectLatest { downloadedSongIds ->
                        onOfflineModeUpdated(downloadedSongIds)
                    }
                } else {
                    onOfflineModeUpdated(emptySet())
                }
            }
        }
    }

    /**
     * Observes Subsonic scrobbling preference changes to immediately reset transient tracking
     * when disabled or start fresh tracking for the active playing track when re-enabled.
     */
    private fun observeScrobblingSetting() {
        scope.launch {
            val isScrobblingFlow = settingsRepository?.isScrobblingEnabledState ?: return@launch
            isScrobblingFlow.collect { isEnabled ->
                if (!isEnabled) {
                    resetScrobbleState()
                } else {
                    val controller = mediaController?.takeIf { it.isConnected } ?: return@collect
                    if (controller.isPlaying) {
                        val currentSong = resolveCurrentSong(controller)
                        val position = controller.currentPosition.coerceAtLeast(0L)
                        handleScrobbleOnTrackUpdate(
                            song = currentSong,
                            isPlaying = true,
                            positionMs = position,
                            isPositionDiscontinuity = false
                        )
                    }
                }
            }
        }
    }

    /**
     * Called when strict Offline Mode is enabled or when downloaded song IDs change.
     * Filters and rewrites the active queue so only local `file://` tracks remain, preserving
     * position and pause state without interrupting playback when the active track is already local.
     *
     * @param downloadedSongIds The set of currently downloaded song IDs in Room DB.
     */
    private suspend fun onOfflineModeUpdated(downloadedSongIds: Set<String>) {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        val itemCount = controller.mediaItemCount
        if (itemCount == 0) return

        val storageManager = offlineStorageManager
        if (storageManager == null) {
            stop()
            return
        }

        val currentQueue = if (cachedQueue.size == itemCount) cachedQueue else rebuildQueue(controller)
        val currentIndex = controller.currentMediaItemIndex
        val itemsAreLocal = BooleanArray(itemCount) { index ->
            controller.getMediaItemAt(index).localConfiguration?.uri?.scheme == ContentResolver.SCHEME_FILE
        }
        val targetGeneration = queueGeneration

        val localFilesByIndex = withContext(Dispatchers.IO) {
            currentQueue.map { song ->
                ensureActive()
                val isRegistered = (offlineRepository == null) || downloadedSongIds.contains(song.id)
                if (!isRegistered) {
                    null
                } else {
                    storageManager.getAudioFile(song.id, song.suffix).takeIf { file ->
                        file.isFile && file.length() > 0L
                    }
                }
            }
        }

        if (targetGeneration != queueGeneration) return
        if (settingsRepository?.isOfflineModeEnabledSync() != true) return
        val activeController = mediaController?.takeIf { it.isConnected } ?: return
        if (activeController.mediaItemCount != localFilesByIndex.size) {
            onOfflineModeUpdated(downloadedSongIds)
            return
        }

        val hasAnyLocalTrack = localFilesByIndex.any { it != null }
        if (!hasAnyLocalTrack) {
            stop()
            return
        }

        val allAlreadyLocal = localFilesByIndex.indices.all { index ->
            localFilesByIndex[index] != null && itemsAreLocal[index]
        }
        if (allAlreadyLocal) return

        val isCurrentAlreadyLocal = (currentIndex in localFilesByIndex.indices) &&
            itemsAreLocal[currentIndex] &&
            (localFilesByIndex[currentIndex] != null)

        if (isCurrentAlreadyLocal) {
            for (index in localFilesByIndex.lastIndex downTo 0) {
                val localFile = localFilesByIndex[index]
                if (localFile == null) {
                    activeController.removeMediaItem(index)
                } else if (!itemsAreLocal[index]) {
                    val song = currentQueue[index]
                    childCache[song.id] = song
                    activeController.replaceMediaItem(
                        index,
                        buildMediaItem(song = song, mediaUri = Uri.fromFile(localFile), isLocalFile = true)
                    )
                }
            }
            return
        }

        val wasPlayWhenReady = activeController.playWhenReady
        val isCurrentPlayable = (currentIndex in localFilesByIndex.indices) && (localFilesByIndex[currentIndex] != null)
        val savedPositionMs = if (isCurrentPlayable) activeController.currentPosition.coerceAtLeast(0L) else 0L

        val localMediaItems = ArrayList<MediaItem>(localFilesByIndex.size)
        var newStartIndex = 0
        for (index in currentQueue.indices) {
            val localFile = localFilesByIndex[index] ?: continue
            val song = currentQueue[index]
            if (isCurrentPlayable && index == currentIndex) {
                newStartIndex = localMediaItems.size
            }
            childCache[song.id] = song
            localMediaItems.add(
                buildMediaItem(song = song, mediaUri = Uri.fromFile(localFile), isLocalFile = true)
            )
        }

        if (localMediaItems.isEmpty()) {
            stop()
            return
        }

        activeController.setMediaItems(localMediaItems, newStartIndex, savedPositionMs)
        activeController.prepare()
        activeController.playWhenReady = wasPlayWhenReady
    }

    /**
     * Connects asynchronously to [ResonanceMediaService] via Media3 [MediaController].
     */
    private fun initializeMediaController() {
        val sessionToken = SessionToken(
            applicationContext,
            ComponentName(applicationContext, ResonanceMediaService::class.java)
        )

        val future = MediaController.Builder(applicationContext, sessionToken)
            .setListener(
                object : MediaController.Listener {
                    override fun onDisconnected(controller: MediaController) {
                        handleControllerDisconnected(controller)
                    }
                }
            )
            .buildAsync()
        controllerFuture = future

        future.addListener(
            {
                if (controllerFuture !== future) {
                    MediaController.releaseFuture(future)
                    return@addListener
                }
                try {
                    val controller = future.get()
                    controller.addListener(playerListener)
                    mediaController = controller
                    syncStateWithPlayer(
                        player = controller,
                        forceRebuildQueue = true,
                        isPositionDiscontinuity = false
                    )
                    if (!controllerDeferred.isCompleted) {
                        controllerDeferred.complete(controller)
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) {
                        if (!controllerDeferred.isCompleted) {
                            controllerDeferred.completeExceptionally(e)
                        }
                        throw e
                    }
                    Log.w(TAG, "Failed to connect MediaController: ${e::class.simpleName}")
                    controllerFuture = null
                    if (!controllerDeferred.isCompleted) {
                        controllerDeferred.complete(null)
                    }
                }
            },
            ContextCompat.getMainExecutor(applicationContext)
        )
    }

    /**
     * Cleans up references and resets playback state when [ResonanceMediaService] disconnects.
     */
    private fun handleControllerDisconnected(disconnectedController: MediaController) {
        runOnMainThread {
            disconnectedController.removeListener(playerListener)
            if (mediaController === disconnectedController) {
                mediaController = null
            }
            controllerFuture?.let { MediaController.releaseFuture(it) }
            controllerFuture = null
            if (!controllerDeferred.isCompleted) {
                controllerDeferred.complete(null)
            }
            controllerDeferred = CompletableDeferred()
            stopPositionUpdates()
            resetScrobbleState()
            childCache.clear()
            cachedQueue = emptyList()
            _currentPositionMs.value = 0L
            _playbackState.value = PlaybackState()
        }
    }

    /**
     * Recovers from playback failures when a stale local file URI becomes unreadable in online mode
     * by replacing that single queue item with its authenticated Subsonic stream URI.
     */
    private fun handlePlayerError() {
        val controller = mediaController?.takeIf { it.isConnected } ?: return
        val failedIndex = controller.currentMediaItemIndex
        if (failedIndex !in 0 until controller.mediaItemCount) return

        val failedItem = controller.getMediaItemAt(failedIndex)
        if (failedItem.localConfiguration?.uri?.scheme != ContentResolver.SCHEME_FILE) return
        if (settingsRepository?.isOfflineModeEnabledSync() == true) return

        val targetGeneration = queueGeneration
        val wasPlayWhenReady = controller.playWhenReady
        val failedMediaId = failedItem.mediaId
        val fallbackSong = childCache[failedMediaId] ?: buildFallbackChild(failedItem)

        scope.launch {
            val streamUri = withContext(Dispatchers.IO) {
                if (settingsRepository?.isOfflineModeEnabledSync() == true) {
                    null
                } else {
                    val client = getSubsonicClient()
                    val url = try {
                        client?.streamUrl(id = failedMediaId) ?: ""
                    } catch (_: IllegalStateException) {
                        ""
                    }
                    if (url.isNotBlank()) url.toUri() else null
                }
            } ?: return@launch

            if (targetGeneration != queueGeneration) return@launch
            val activeController = mediaController?.takeIf { it.isConnected } ?: return@launch
            if (failedIndex !in 0 until activeController.mediaItemCount) return@launch
            if (activeController.getMediaItemAt(failedIndex).mediaId != failedMediaId) return@launch

            childCache[failedMediaId] = fallbackSong
            val streamMediaItem = buildMediaItem(
                song = fallbackSong,
                mediaUri = streamUri,
                isLocalFile = false
            )
            activeController.replaceMediaItem(failedIndex, streamMediaItem)
            activeController.seekTo(failedIndex, 0L)
            activeController.prepare()
            activeController.playWhenReady = wasPlayWhenReady
        }
    }

    /**
     * Constructs playable Media3 [MediaItem] entries from [songs] on [Dispatchers.IO],
     * omitting unplayable tracks and avoiding DiskReadViolations on the main thread.
     */
    private suspend fun buildMediaItemsAsync(songs: List<Child>): List<ResolvedMediaItem> =
        withContext(Dispatchers.IO) {
            resolveMediaItems(songs)
        }

    /**
     * Filters [similarSongs], resolves playable Media3 [MediaItem] entries, and pre-slices both
     * full and similar-only lists on [Dispatchers.IO] so the main thread performs zero list work.
     */
    private suspend fun buildInstantMixQueueAsync(seedSong: Child, similarSongs: List<Child>): ResolvedInstantMixQueue =
        withContext(Dispatchers.IO) {
            val builtWhileOffline = settingsRepository?.isOfflineModeEnabledSync() == true
            val inputSongs = ArrayList<Child>(similarSongs.size + 1).apply {
                add(seedSong)
                for (song in similarSongs) {
                    if (song.id != seedSong.id) {
                        add(song)
                    }
                }
            }
            val resolvedItems = resolveMediaItems(inputSongs)
            val allSongs = ArrayList<Child>(resolvedItems.size)
            val allMediaItems = ArrayList<MediaItem>(resolvedItems.size)
            val resolvedSimilarSongs = ArrayList<Child>(resolvedItems.size)
            val resolvedSimilarMediaItems = ArrayList<MediaItem>(resolvedItems.size)
            var hasResolvedSeed = false

            for (item in resolvedItems) {
                allSongs.add(item.song)
                allMediaItems.add(item.mediaItem)
                if (item.originalIndex == 0) {
                    hasResolvedSeed = true
                } else {
                    resolvedSimilarSongs.add(item.song)
                    resolvedSimilarMediaItems.add(item.mediaItem)
                }
            }

            ResolvedInstantMixQueue(
                allSongs = allSongs,
                allMediaItems = allMediaItems,
                similarSongs = resolvedSimilarSongs,
                similarMediaItems = resolvedSimilarMediaItems,
                hasResolvedSeed = hasResolvedSeed,
                builtWhileOffline = builtWhileOffline
            )
        }

    /**
     * Resolves playable [MediaItem] instances for [songs] within the caller's IO coroutine scope.
     */
    private fun CoroutineScope.resolveMediaItems(songs: List<Child>): List<ResolvedMediaItem> {
        val isOffline = settingsRepository?.isOfflineModeEnabledSync() == true
        val client = if (isOffline) null else getSubsonicClient()
        val resolved = ArrayList<ResolvedMediaItem>(songs.size)

        songs.forEachIndexed { index, song ->
            ensureActive()
            val offlineFile = offlineStorageManager?.getAudioFile(song.id, song.suffix)
            val isLocalFile = offlineFile != null && offlineFile.isFile && offlineFile.length() > 0L

            val mediaUri = if (isLocalFile) {
                Uri.fromFile(offlineFile)
            } else if (isOffline) {
                null
            } else {
                val streamUrl = try {
                    client?.streamUrl(id = song.id) ?: ""
                } catch (_: IllegalStateException) {
                    ""
                }
                if (streamUrl.isNotBlank()) streamUrl.toUri() else null
            }

            if (mediaUri != null) {
                resolved.add(
                    ResolvedMediaItem(
                        originalIndex = index,
                        song = song,
                        mediaItem = buildMediaItem(
                            song = song,
                            mediaUri = mediaUri,
                            isLocalFile = isLocalFile
                        )
                    )
                )
            }
        }
        return resolved
    }

    /**
     * Builds a Media3 [MediaItem] with anonymized cache keys for remote HTTP streams.
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun buildMediaItem(song: Child, mediaUri: Uri, isLocalFile: Boolean): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setArtworkUri(MediaMetadataExtras.buildCoverArtUri(song.coverArt))
            .setExtras(
                Bundle().apply {
                    song.coverArt?.let { putString(MediaMetadataExtras.EXTRA_COVER_ART_ID, it) }
                }
            )
            .build()

        val builder = MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(mediaUri)
            .setMediaMetadata(metadata)

        if (!isLocalFile) {
            builder.setCustomCacheKey(md5Hex(song.id))
        }

        return builder.build()
    }

    /**
     * Rebuilds the queue by mapping active Timeline MediaItems back to [Child] instances.
     * Uses memory cache to avoid data loss on async operations or service reconnection.
     */
    private fun rebuildQueue(player: Player): List<Child> {
        val count = player.mediaItemCount
        if (count == 0) return emptyList()
        val newQueue = ArrayList<Child>(count)
        for (i in 0 until count) {
            val mediaItem = player.getMediaItemAt(i)
            val mediaId = mediaItem.mediaId
            val cached = childCache[mediaId]
            if (cached != null) {
                newQueue.add(cached)
            } else {
                val fallbackChild = buildFallbackChild(mediaItem)
                childCache[mediaId] = fallbackChild
                newQueue.add(fallbackChild)
            }
        }
        return newQueue
    }

    /**
     * Resolves the currently active [Child] in $O(1)$ without allocating a full queue snapshot.
     */
    private fun resolveCurrentSong(player: Player): Child? {
        val index = player.currentMediaItemIndex
        if (index !in 0 until player.mediaItemCount) return null
        val cached = cachedQueue.getOrNull(index)
        val mediaItem = player.getMediaItemAt(index)
        if (cached != null && cached.id == mediaItem.mediaId) {
            return cached
        }
        return childCache[mediaItem.mediaId] ?: buildFallbackChild(mediaItem)
    }

    /**
     * Reconstructs a minimal [Child] model from a Media3 [MediaItem] when full metadata is not cached.
     */
    private fun buildFallbackChild(mediaItem: MediaItem): Child {
        val metadata = mediaItem.mediaMetadata
        return Child(
            id = mediaItem.mediaId,
            parent = null,
            isDir = false,
            title = metadata.title?.toString() ?: "",
            album = metadata.albumTitle?.toString() ?: "",
            artist = metadata.artist?.toString() ?: "",
            track = null,
            year = null,
            genre = null,
            coverArt = metadata.extras?.getString(MediaMetadataExtras.EXTRA_COVER_ART_ID),
            size = null,
            contentType = null,
            suffix = null,
            duration = null,
            bitRate = null,
            path = null,
            albumId = null,
            artistId = null,
            type = FALLBACK_CHILD_TYPE
        )
    }

    /**
     * Removes items from cache that are no longer present in the ExoPlayer timeline.
     */
    private fun cleanupCache(player: Player) {
        val count = player.mediaItemCount
        if (count == 0) {
            childCache.clear()
            return
        }
        val activeIds = HashSet<String>(count)
        for (i in 0 until count) {
            activeIds.add(player.getMediaItemAt(i).mediaId)
        }
        childCache.keys.retainAll(activeIds)
    }

    /**
     * Synchronizes current [PlaybackState] values with player property states.
     *
     * @param player Active [Player] instance.
     * @param forceRebuildQueue Whether timeline or metadata changes require rebuilding [cachedQueue].
     * @param isPositionDiscontinuity Whether the player reported an explicit seek or track loop.
     */
    private fun syncStateWithPlayer(player: Player, forceRebuildQueue: Boolean, isPositionDiscontinuity: Boolean) {
        val queue = if (forceRebuildQueue || cachedQueue.size != player.mediaItemCount) {
            rebuildQueue(player).also { cachedQueue = it }
        } else {
            cachedQueue
        }
        val index = player.currentMediaItemIndex.takeIf { it in queue.indices } ?: -1
        val currentSong = queue.getOrNull(index)
        val isPlaying = player.isPlaying
        val playWhenReady = player.playWhenReady
        val isBuffering = player.playbackState == Player.STATE_BUFFERING

        val rawDuration = player.duration
        val duration = if (rawDuration == C.TIME_UNSET) 0L else rawDuration.coerceAtLeast(0L)
        val position = player.currentPosition.coerceAtLeast(0L)

        val repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
            else -> RepeatMode.OFF
        }

        handleScrobbleOnTrackUpdate(
            song = currentSong,
            isPlaying = isPlaying,
            positionMs = position,
            isPositionDiscontinuity = isPositionDiscontinuity
        )
        checkAndSendScrobbleSubmission(song = currentSong, durationMs = duration)

        _currentPositionMs.value = position
        _playbackState.update { state ->
            state.copy(
                currentSong = currentSong,
                isPlaying = isPlaying,
                playWhenReady = playWhenReady,
                isBuffering = isBuffering,
                durationMs = duration,
                queue = queue,
                queueIndex = index,
                shuffleModeEnabled = player.shuffleModeEnabled,
                repeatMode = repeatMode
            )
        }

        if (isPlaying) {
            startPositionUpdates()
        } else {
            stopPositionUpdates()
        }
    }

    /**
     * Starts a periodic coroutine polling player position updates and monotonic play time.
     */
    private fun startPositionUpdates() {
        if (positionUpdateJob?.isActive == true) return

        var pollingJob: Job? = null
        pollingJob = scope.launch {
            try {
                while (true) {
                    delay(POSITION_UPDATE_INTERVAL_MS.milliseconds)
                    val controller = mediaController?.takeIf { it.isConnected } ?: break
                    if (!controller.isPlaying) break

                    val position = controller.currentPosition.coerceAtLeast(0L)
                    val rawDuration = controller.duration
                    val duration = if (rawDuration == C.TIME_UNSET) 0L else rawDuration.coerceAtLeast(0L)

                    if (isScrobblingEnabled()) {
                        flushAccumulatedPlayTime(isPlaying = true)

                        val currentSong = resolveCurrentSong(controller)
                        checkAndSendScrobbleSubmission(song = currentSong, durationMs = duration)
                    }

                    _currentPositionMs.value = position
                    _playbackState.update { state ->
                        if (state.durationMs == duration) {
                            state
                        } else {
                            state.copy(durationMs = duration)
                        }
                    }
                }
            } finally {
                if (positionUpdateJob === pollingJob) {
                    positionUpdateJob = null
                }
            }
        }
        positionUpdateJob = pollingJob
    }

    /**
     * Cancels the active position polling coroutine job.
     */
    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }

    /**
     * Accumulates elapsed monotonic playback time since [playSessionStartElapsedMs] and updates
     * the session anchor according to [isPlaying].
     */
    private fun flushAccumulatedPlayTime(isPlaying: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val sessionStart = playSessionStartElapsedMs
        if (sessionStart != null) {
            accumulatedPlayTimeMs += (now - sessionStart).coerceAtLeast(0L)
        }
        playSessionStartElapsedMs = if (isPlaying) now else null
    }

    /**
     * Returns whether Subsonic scrobbling is currently enabled based on the in-memory preference state.
     */
    private fun isScrobblingEnabled(): Boolean = settingsRepository?.isScrobblingEnabledState?.value != false

    /**
     * Handles track updates and triggers Now Playing scrobble notification if applicable.
     */
    private fun handleScrobbleOnTrackUpdate(
        song: Child?,
        isPlaying: Boolean,
        positionMs: Long,
        isPositionDiscontinuity: Boolean
    ) {
        if ((song == null) || !isScrobblingEnabled()) {
            resetScrobbleState()
            return
        }

        if (song.id != lastTrackId) {
            lastTrackId = song.id
            nowPlayingSentForTrackId = null
            isCurrentTrackScrobbled = false
            accumulatedPlayTimeMs = 0L
            playSessionStartElapsedMs = if (isPlaying) SystemClock.elapsedRealtime() else null
        } else {
            flushAccumulatedPlayTime(isPlaying)
            val restartedFromBeginning = isPositionDiscontinuity &&
                (positionMs < RESTART_POSITION_THRESHOLD_MS) &&
                (isCurrentTrackScrobbled || (accumulatedPlayTimeMs > RESTART_PLAYTIME_THRESHOLD_MS))
            if (restartedFromBeginning) {
                nowPlayingSentForTrackId = null
                isCurrentTrackScrobbled = false
                accumulatedPlayTimeMs = 0L
                playSessionStartElapsedMs = if (isPlaying) SystemClock.elapsedRealtime() else null
            }
        }

        if (isPlaying && (nowPlayingSentForTrackId != song.id)) {
            nowPlayingSentForTrackId = song.id
            sendNowPlayingScrobble(song.id)
        }
    }

    /**
     * Checks if accumulated real playback duration meets scrobbling submission criteria.
     */
    private fun checkAndSendScrobbleSubmission(song: Child?, durationMs: Long) {
        if ((song == null) || isCurrentTrackScrobbled || !isScrobblingEnabled()) return

        val targetScrobbleDurationMs = if (durationMs > 0) {
            (durationMs / 2).coerceAtMost(
                MAX_SCROBBLE_DURATION_THRESHOLD_MS
            ).coerceAtLeast(MIN_SCROBBLE_DURATION_THRESHOLD_MS)
        } else {
            MAX_SCROBBLE_DURATION_THRESHOLD_MS
        }

        if (accumulatedPlayTimeMs >= targetScrobbleDurationMs) {
            isCurrentTrackScrobbled = true
            sendSubmissionScrobble(song.id)
        }
    }

    /**
     * Sends background Now Playing scrobble notification (`submission = false`).
     */
    private fun sendNowPlayingScrobble(songId: String) {
        scope.launch(Dispatchers.IO) {
            if (settingsRepository?.isOfflineModeEnabledSync() == true) return@launch
            if (settingsRepository?.isScrobblingEnabledSync() == false) return@launch
            val client = getSubsonicClient() ?: return@launch
            try {
                client.scrobble(
                    ids = listOf(songId),
                    submission = false
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Now playing scrobble failed: ${e::class.simpleName}")
            }
        }
    }

    /**
     * Sends background track completion scrobble submission (`submission = true`).
     */
    private fun sendSubmissionScrobble(songId: String) {
        val timestamp = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            if (settingsRepository?.isOfflineModeEnabledSync() == true) return@launch
            if (settingsRepository?.isScrobblingEnabledSync() == false) return@launch
            val client = getSubsonicClient() ?: return@launch
            try {
                client.scrobble(
                    ids = listOf(songId),
                    times = listOf(timestamp),
                    submission = true
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Submission scrobble failed: ${e::class.simpleName}")
            }
        }
    }

    /**
     * Resets transient scrobbling state variables for a new playback session.
     */
    private fun resetScrobbleState() {
        lastTrackId = null
        nowPlayingSentForTrackId = null
        isCurrentTrackScrobbled = false
        accumulatedPlayTimeMs = 0L
        playSessionStartElapsedMs = null
    }

    /**
     * Pairs a playable [MediaItem] with its original index in the input list and [Child] metadata.
     */
    private data class ResolvedMediaItem(val originalIndex: Int, val song: Child, val mediaItem: MediaItem)

    /**
     * Pre-built full and similar-only Instant Mix lists prepared off the main thread.
     */
    private data class ResolvedInstantMixQueue(
        val allSongs: List<Child>,
        val allMediaItems: List<MediaItem>,
        val similarSongs: List<Child>,
        val similarMediaItems: List<MediaItem>,
        val hasResolvedSeed: Boolean,
        val builtWhileOffline: Boolean
    )
}
