package com.vsulimov.resonance.data.download

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.libsubsonic.data.result.error.SubsonicErrorCode
import com.vsulimov.resonance.MainActivity
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.di.AppContainer
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.getAppContainer
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.storage.OfflineStorageManager
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Notification ID used for the active download foreground notification. */
private const val NOTIFICATION_ID = 1002

/** Notification channel ID for offline music downloads. */
private const val CHANNEL_ID = "resonance_download_channel"

/** Intent action to start or resume processing the download queue. */
private const val ACTION_START = "com.vsulimov.resonance.ACTION_START_DOWNLOADS"

/** Intent action to pause processing the download queue. */
private const val ACTION_PAUSE = "com.vsulimov.resonance.ACTION_PAUSE_DOWNLOADS"

/** Intent action triggered from the notification to cancel all queued and active downloads. */
private const val ACTION_CANCEL_ALL = "com.vsulimov.resonance.ACTION_CANCEL_ALL_DOWNLOADS"

/** PendingIntent request code for opening the main application UI. */
private const val REQUEST_CODE_CONTENT = 100

/** PendingIntent request code for pausing downloads. */
private const val REQUEST_CODE_PAUSE = 101

/** PendingIntent request code for cancelling all downloads. */
private const val REQUEST_CODE_CANCEL_ALL = 102

/** Minimum interval in milliseconds between Room byte-progress updates during streaming. */
private const val PROGRESS_UPDATE_THROTTLE_MS = 250L

/** WakeLock diagnostic tag identifying background library download sessions. */
private const val WAKE_LOCK_TAG = "resonance:DownloadWakeLock"

/** Bounded WakeLock acquisition timeout per track (30 minutes) to prevent indefinite battery drain. */
private const val WAKE_LOCK_TIMEOUT_MS = 30L * 60L * 1000L

/** Custom exception to signal that a task was deleted from the database during download. */
private class TaskDeletedException : RuntimeException("Task was removed from database")

/**
 * Returns true if this [SubsonicErrorCode] indicates invalid or rejected authentication credentials.
 */
private fun SubsonicErrorCode.isAuthError(): Boolean = this == SubsonicErrorCode.WRONG_CREDENTIALS_LEGACY ||
    this == SubsonicErrorCode.WRONG_CREDENTIALS ||
    this == SubsonicErrorCode.NOT_AUTHORIZED

/**
 * Sanitizes an optional cover art or entity ID and rejects blank or synthetic `"name_"` identifiers.
 */
private fun String?.toValidServerCoverId(): String? =
    this?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith(Constants.SYNTHETIC_NAME_PREFIX) }

/**
 * Foreground service managing background music downloads with notification progress.
 */
class DownloadForegroundService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private val workerLock = Any()
    private val workerMutex = Mutex()

    @Volatile
    private var currentDownloadJob: Job? = null

    @Volatile
    private var isPaused = false

    @Volatile
    private var isNotificationCancelInProgress = false

    @Volatile
    private var latestStartId = 0

    private lateinit var appContainer: AppContainer
    private lateinit var database: ResonanceDatabase
    private lateinit var storageManager: OfflineStorageManager
    private var notificationManager: NotificationManager? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        appContainer = applicationContext.getAppContainer()
        database = appContainer.database
        storageManager = appContainer.offlineStorageManager
        notificationManager = ContextCompat.getSystemService(this, NotificationManager::class.java)
        wakeLock = ContextCompat.getSystemService(this, PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            ?.apply { setReferenceCounted(false) }
        createNotificationChannel()
        observeOfflineModeChanges()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId

        when (intent?.action) {
            ACTION_PAUSE -> {
                handlePause(startId = startId)
            }

            ACTION_CANCEL_ALL -> {
                handleNotificationCancelAll(startId = startId)
            }

            ACTION_START, null -> {
                if (!startForegroundWithNotification()) {
                    isPaused = true
                    stopSelfResult(startId)
                    return START_NOT_STICKY
                }
                if (appContainer.settingsRepository.isLoaded() &&
                    appContainer.settingsRepository.isOfflineModeEnabledState.value
                ) {
                    isPaused = true
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelfResult(startId)
                    return START_NOT_STICKY
                }
                isPaused = false
                startDownloadWorker(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Handles the Android 15+ `dataSync` foreground service execution time limit by pausing the queue,
     * releasing the foreground state and WakeLock, and stopping the service immediately to prevent
     * a system `RemoteServiceException`.
     *
     * @param startId The start ID passed to [onStartCommand].
     * @param fgsType The foreground service type that reached its timeout.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        isPaused = true
        synchronized(workerLock) {
            currentDownloadJob?.cancel()
        }
        releaseWakeLock()
        appContainer.settingsRepository.setDownloadQueuePaused(true)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    /**
     * Observes strict offline mode changes and halts active downloads immediately when offline mode is enabled.
     */
    private fun observeOfflineModeChanges() {
        serviceScope.launch {
            appContainer.settingsRepository.isOfflineModeEnabledState.collect { offlineEnabled ->
                if (offlineEnabled) {
                    handleOfflineStop()
                }
            }
        }
    }

    /**
     * Pauses active downloads, removes the foreground notification, and stops the service.
     *
     * @param startId Optional start ID to stop via [stopSelfResult], or null to stop unconditionally.
     */
    private fun handlePause(startId: Int?) {
        isPaused = true
        val jobToCancel = synchronized(workerLock) { currentDownloadJob }
        jobToCancel?.cancel()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        serviceScope.launch {
            appContainer.settingsRepository.ensureLoaded()
            appContainer.settingsRepository.setDownloadQueuePaused(true)
            jobToCancel?.join()
            if (isPaused) {
                if (startId != null) {
                    stopSelfResult(startId)
                } else {
                    stopSelf()
                }
            }
        }
    }

    /**
     * Stops active downloads when strict offline mode becomes enabled during service execution.
     */
    private fun handleOfflineStop() {
        isPaused = true
        val jobToCancel = synchronized(workerLock) { currentDownloadJob }
        jobToCancel?.cancel()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        serviceScope.launch {
            appContainer.settingsRepository.ensureLoaded()
            appContainer.settingsRepository.setDownloadQueuePaused(true)
            jobToCancel?.join()
            if (isPaused) {
                stopSelf()
            }
        }
    }

    /**
     * Cancels all downloads from the notification action button via the download repository
     * and stops the service once cleanup completes.
     *
     * @param startId Start ID from [onStartCommand].
     */
    private fun handleNotificationCancelAll(startId: Int) {
        isPaused = true
        isNotificationCancelInProgress = true
        val jobToCancel = synchronized(workerLock) { currentDownloadJob }
        jobToCancel?.cancel()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        serviceScope.launch {
            try {
                withContext(NonCancellable) {
                    jobToCancel?.join()
                    appContainer.downloadRepository.cancelAllDownloads()
                }
            } finally {
                isNotificationCancelInProgress = false
                stopSelfResult(startId)
            }
        }
    }

    /**
     * Cancels and awaits any active worker job, removes foreground state, and optionally stops the service.
     */
    private suspend fun stopWorkerAndAwaitInternal() {
        isPaused = true
        val jobToCancel = synchronized(workerLock) {
            val job = currentDownloadJob
            currentDownloadJob = null
            job
        }
        jobToCancel?.cancelAndJoin()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!isNotificationCancelInProgress) {
            stopSelf()
        }
    }

    /**
     * Starts the worker coroutine that processes the download queue sequentially under [workerMutex].
     *
     * @param startId The start ID associated with this command invocation.
     */
    private fun startDownloadWorker(startId: Int) {
        synchronized(workerLock) {
            if (currentDownloadJob?.isActive == true) return
            val previousJob = currentDownloadJob

            currentDownloadJob = serviceScope.launch {
                previousJob?.cancelAndJoin()
                workerMutex.withLock {
                    appContainer.settingsRepository.ensureLoaded()
                    if (appContainer.settingsRepository.isOfflineModeEnabledSync() || isPaused) {
                        ServiceCompat.stopForeground(
                            this@DownloadForegroundService,
                            ServiceCompat.STOP_FOREGROUND_REMOVE
                        )
                        stopSelfResult(latestStartId)
                        return@withLock
                    }

                    appContainer.settingsRepository.setDownloadQueuePaused(false)
                    database.downloadTaskDao().resetDownloadingTasksToQueued(
                        downloadingStatus = DownloadStatus.DOWNLOADING,
                        queuedStatus = DownloadStatus.QUEUED,
                        updatedAt = System.currentTimeMillis()
                    )

                    try {
                        processDownloadQueue()
                    } finally {
                        releaseWakeLock()
                    }

                    val hasMoreQueued = !isPaused &&
                        !appContainer.settingsRepository.isOfflineModeEnabledSync() &&
                        database.downloadTaskDao().getNextTaskByStatus(DownloadStatus.QUEUED) != null

                    if (!hasMoreQueued) {
                        ServiceCompat.stopForeground(
                            this@DownloadForegroundService,
                            ServiceCompat.STOP_FOREGROUND_REMOVE
                        )
                        stopSelfResult(maxOf(startId, latestStartId))
                    }
                }
            }
        }
    }

    /**
     * Executes sequential downloads for all queued tasks until the queue is drained, paused,
     * cancelled, or interrupted by offline mode or authentication errors.
     */
    private suspend fun processDownloadQueue() {
        while (currentCoroutineContext().isActive && !isPaused) {
            if (appContainer.settingsRepository.isOfflineModeEnabledSync()) {
                isPaused = true
                appContainer.settingsRepository.setDownloadQueuePaused(true)
                break
            }

            val task = database.downloadTaskDao().getNextTaskByStatus(DownloadStatus.QUEUED) ?: break
            val song = database.songDao().getSongById(task.songId)
            if (song == null) {
                database.downloadTaskDao().deleteTaskById(task.id)
                continue
            }

            val remainingCount = database.downloadTaskDao().getTaskCountByStatus(DownloadStatus.QUEUED)
                .coerceAtLeast(1)
            val songTitle = song.title.sanitizeForUi(getString(R.string.unknown_title))
            updateNotificationDownloading(songTitle, remainingCount)

            val fallbackTotalBytes = (song.size ?: 0L).coerceAtLeast(0L)
            database.downloadTaskDao().markTaskDownloading(
                id = task.id,
                downloadingStatus = DownloadStatus.DOWNLOADING,
                fallbackTotalBytes = fallbackTotalBytes,
                updatedAt = System.currentTimeMillis()
            )

            val client: SubsonicClient? = appContainer.getAuthenticatedSubsonicClient()
            if (client == null) {
                database.downloadTaskDao().updateStatusAndError(
                    id = task.id,
                    status = DownloadStatus.FAILED,
                    errorMessage = ErrorMapper.encodeUiText(
                        UiText.StringResource(R.string.status_error_auth_failed)
                    ),
                    updatedAt = System.currentTimeMillis()
                )
                isPaused = true
                appContainer.settingsRepository.setDownloadQueuePaused(true)
                break
            }

            acquireWakeLock()
            var isAudioCommitted = false

            try {
                var lastProgressUpdateElapsedMs = 0L
                var taskDeletedDuringStream = false
                var cancelledDuringStream = false
                var streamFailure: Exception? = null
                var savedFile: File? = null

                val downloadResult = client.download(task.songId) { inputStream ->
                    try {
                        inputStream.use { stream ->
                            savedFile = storageManager.saveAudioStream(
                                songId = task.songId,
                                suffix = song.suffix,
                                inputStream = stream,
                                onProgress = { bytesWritten ->
                                    if (isPaused || appContainer.settingsRepository.isOfflineModeEnabledSync()) {
                                        throw CancellationException("Download paused or offline mode enabled")
                                    }
                                    val nowElapsed = SystemClock.elapsedRealtime()
                                    if (nowElapsed - lastProgressUpdateElapsedMs >= PROGRESS_UPDATE_THROTTLE_MS) {
                                        lastProgressUpdateElapsedMs = nowElapsed
                                        val updatedRows = database.downloadTaskDao().updateBytesDownloaded(
                                            id = task.id,
                                            downloadingStatus = DownloadStatus.DOWNLOADING,
                                            bytesDownloaded = bytesWritten,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                        if (updatedRows == 0) {
                                            throw TaskDeletedException()
                                        }
                                    }
                                }
                            )
                        }
                    } catch (e: TaskDeletedException) {
                        taskDeletedDuringStream = true
                        throw e
                    } catch (e: CancellationException) {
                        cancelledDuringStream = true
                        throw e
                    } catch (e: Exception) {
                        streamFailure = e
                        throw e
                    }
                }

                if (taskDeletedDuringStream) {
                    continue
                }

                if (cancelledDuringStream ||
                    !currentCoroutineContext().isActive ||
                    isPaused ||
                    appContainer.settingsRepository.isOfflineModeEnabledSync()
                ) {
                    withContext(NonCancellable) {
                        database.downloadTaskDao().resetTaskToQueued(
                            id = task.id,
                            queuedStatus = DownloadStatus.QUEUED,
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                    if (!currentCoroutineContext().isActive) {
                        throw CancellationException("Download cancelled")
                    }
                    break
                }

                when (downloadResult) {
                    is SubsonicResult.Success -> {
                        val audioFile = savedFile ?: storageManager.getAudioFile(task.songId, song.suffix)
                        val finalSize = audioFile.length()

                        val committed = database.withTransaction {
                            val stillExists = database.downloadTaskDao().getTaskById(task.id) != null
                            if (!stillExists) {
                                return@withTransaction false
                            }
                            val now = System.currentTimeMillis()
                            database.songDao().markSongDownloaded(
                                id = song.id,
                                localFilePath = audioFile.absolutePath,
                                downloadedAt = now
                            )
                            database.downloadTaskDao().markTaskCompleted(
                                id = task.id,
                                completedStatus = DownloadStatus.DOWNLOADED,
                                finalBytes = finalSize,
                                updatedAt = now
                            )
                            true
                        }

                        if (!committed) {
                            storageManager.deleteAudioFile(song.id, song.suffix)
                            continue
                        }

                        isAudioCommitted = true
                        downloadMissingCoversForSong(client = client, song = song)
                    }

                    is SubsonicResult.Failure -> {
                        val failureUiText = streamFailure?.let { ErrorMapper.formatError(it) }
                            ?: ErrorMapper.formatError(downloadResult.error)
                        database.downloadTaskDao().updateStatusAndError(
                            id = task.id,
                            status = DownloadStatus.FAILED,
                            errorMessage = ErrorMapper.encodeUiText(failureUiText),
                            updatedAt = System.currentTimeMillis()
                        )
                        if (streamFailure == null && downloadResult.error.code.isAuthError()) {
                            isPaused = true
                            appContainer.settingsRepository.setDownloadQueuePaused(true)
                            break
                        }
                    }
                }
            } catch (_: TaskDeletedException) {
                continue
            } catch (e: CancellationException) {
                if (!isAudioCommitted) {
                    withContext(NonCancellable) {
                        database.downloadTaskDao().resetTaskToQueued(
                            id = task.id,
                            queuedStatus = DownloadStatus.QUEUED,
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                }
                throw e
            } catch (e: Exception) {
                if (!isAudioCommitted) {
                    database.downloadTaskDao().updateStatusAndError(
                        id = task.id,
                        status = DownloadStatus.FAILED,
                        errorMessage = ErrorMapper.encodeUiText(ErrorMapper.formatError(e)),
                        updatedAt = System.currentTimeMillis()
                    )
                }
            }
        }
    }

    /**
     * Downloads permanent offline cover art associated with [song], its album, artist, and containing playlists.
     *
     * @param client Active authenticated [SubsonicClient].
     * @param song Song entity whose associated cover art IDs should be persisted.
     */
    private suspend fun downloadMissingCoversForSong(client: SubsonicClient, song: OfflineSongEntity) {
        val coverIdsToDownload = LinkedHashSet<String>()

        song.coverArt.toValidServerCoverId()?.let { coverIdsToDownload.add(it) }

        song.albumId?.takeIf { it.isNotBlank() }?.let { albumId ->
            val album = database.albumDao().getAlbumById(albumId)
            val albumCover = album?.coverArt.toValidServerCoverId() ?: albumId.toValidServerCoverId()
            albumCover?.let { coverIdsToDownload.add(it) }
        }

        song.artistId?.takeIf { it.isNotBlank() }?.let { artistId ->
            val artist = database.artistDao().getArtistById(artistId)
            val artistCover = artist?.coverArt.toValidServerCoverId() ?: artistId.toValidServerCoverId()
            artistCover?.let { coverIdsToDownload.add(it) }
        }

        val playlistIds = database.playlistDao().getPlaylistIdsContainingSong(song.id)
        if (playlistIds.isNotEmpty()) {
            val playlists = database.playlistDao().getPlaylistsByIds(playlistIds)
            playlists.forEach { playlist ->
                val playlistCover = playlist.coverArt.toValidServerCoverId() ?: playlist.id.toValidServerCoverId()
                playlistCover?.let { coverIdsToDownload.add(it) }
            }
        }

        for (coverId in coverIdsToDownload) {
            currentCoroutineContext().ensureActive()
            if (isPaused || appContainer.settingsRepository.isOfflineModeEnabledSync()) {
                break
            }
            if (!storageManager.hasOfflineCover(coverId)) {
                var cancelledCover = false
                try {
                    client.getCoverArt(id = coverId, size = null) { coverStream ->
                        try {
                            coverStream.use { stream ->
                                storageManager.saveOfflineCoverStream(coverId, stream)
                            }
                        } catch (e: CancellationException) {
                            cancelledCover = true
                            throw e
                        }
                    }
                    if (cancelledCover) {
                        throw CancellationException("Cover download cancelled")
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
            }
        }
    }

    /**
     * Acquires or refreshes the bounded partial WakeLock to keep downloads progressing with the screen off.
     */
    private fun acquireWakeLock() {
        val lock = wakeLock ?: return
        try {
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (_: RuntimeException) {
        }
    }

    /**
     * Releases the partial WakeLock safely if currently held.
     */
    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        try {
            if (lock.isHeld) {
                lock.release()
            }
        } catch (_: RuntimeException) {
        }
    }

    /**
     * Starts the service in the foreground and displays the active downloading notification.
     * Gracefully absorbs Android 12+ [ForegroundServiceStartNotAllowedException] when background start is blocked.
     *
     * @return True if foreground promotion succeeded, false if denied by OS background restrictions.
     */
    private fun startForegroundWithNotification(): Boolean {
        val notification = buildNotification(
            title = getString(R.string.download_notification_title_downloading),
            contentText = null
        )

        return try {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
            true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                false
            } else {
                throw e
            }
        }
    }

    /**
     * Updates the notification to reflect the currently downloading song and remaining count.
     *
     * @param title The sanitized title of the song being downloaded.
     * @param remainingCount The number of remaining songs in the queue.
     */
    private fun updateNotificationDownloading(title: String, remainingCount: Int) {
        val text = resources.getQuantityString(
            R.plurals.download_notification_progress_format,
            remainingCount,
            title,
            remainingCount
        )
        val notification = buildNotification(
            title = getString(R.string.download_notification_title_downloading),
            contentText = text
        )
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    /**
     * Builds the notification for the active download service.
     *
     * @param title The notification title.
     * @param contentText Optional notification content text.
     * @return The constructed [Notification].
     */
    private fun buildNotification(title: String, contentText: String?): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(createContentPendingIntent())

        if (!contentText.isNullOrBlank()) {
            builder.setContentText(contentText)
        }

        builder.addAction(
            0,
            getString(R.string.download_notification_action_pause),
            createServiceActionPendingIntent(ACTION_PAUSE, REQUEST_CODE_PAUSE)
        )

        builder.addAction(
            0,
            getString(R.string.download_notification_action_cancel),
            createServiceActionPendingIntent(ACTION_CANCEL_ALL, REQUEST_CODE_CANCEL_ALL)
        )

        return builder.build()
    }

    /**
     * Creates a pending intent that opens the Offline & Downloads screen in [MainActivity]
     * when the active download notification is tapped.
     *
     * @return A [PendingIntent] launching [MainActivity] targeted at Offline & Downloads.
     */
    private fun createContentPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_NOTIFICATION_TARGET, MainActivity.NOTIFICATION_TARGET_DOWNLOADS)
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_CODE_CONTENT,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Creates a pending intent to trigger a specific service control action from the notification.
     *
     * @param action The action string to deliver to [DownloadForegroundService].
     * @param requestCode Unique request code identifying the action.
     * @return A [PendingIntent] targeting [DownloadForegroundService].
     */
    private fun createServiceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, DownloadForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Creates the notification channel required for foreground services on Android O and above.
     */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.download_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.download_notification_channel_description)
                setShowBadge(false)
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    companion object {
        @Volatile
        private var activeInstance: DownloadForegroundService? = null

        /**
         * Starts the download foreground service when strict offline mode is disabled.
         * Gracefully ignores Android 12+ [ForegroundServiceStartNotAllowedException] if background
         * service promotion is blocked.
         *
         * @param context Application or UI context used to start the service.
         */
        fun start(context: Context) {
            val appContext = context.applicationContext
            if (appContext.getAppContainer().settingsRepository.isOfflineModeEnabledSync()) {
                return
            }
            val intent = Intent(appContext, DownloadForegroundService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    e !is ForegroundServiceStartNotAllowedException
                ) {
                    throw e
                }
            }
        }

        /**
         * Pauses active downloads if the service is currently running, without starting a new service instance.
         *
         * @param context Application or UI context.
         */
        fun pause(context: Context) {
            context.applicationContext.getAppContainer().settingsRepository.setDownloadQueuePaused(true)
            activeInstance?.handlePause(startId = null)
        }

        /**
         * Signals any running service instance to pause/stop without launching a background service.
         *
         * @param context Application or UI context.
         */
        fun cancelAll(context: Context) {
            context.applicationContext.getAppContainer().settingsRepository.setDownloadQueuePaused(false)
            val instance = activeInstance ?: return
            instance.isPaused = true
            instance.currentDownloadJob?.cancel()
            instance.releaseWakeLock()
            ServiceCompat.stopForeground(instance, ServiceCompat.STOP_FOREGROUND_REMOVE)
            instance.stopSelf()
        }

        /**
         * Deterministically stops the active worker coroutine, awaits its completion, removes foreground state,
         * and stops the service before callers mutate offline storage or database tables.
         *
         * @param context Application or UI context.
         */
        suspend fun stopAndAwait(context: Context) {
            context.applicationContext.getAppContainer().settingsRepository.setDownloadQueuePaused(false)
            activeInstance?.stopWorkerAndAwaitInternal()
        }
    }
}
