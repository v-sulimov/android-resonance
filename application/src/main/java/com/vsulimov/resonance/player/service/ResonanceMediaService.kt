package com.vsulimov.resonance.player.service

import android.app.PendingIntent
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.os.ConfigurationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.vsulimov.resonance.MainActivity
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ResonanceApplication
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.utils.md5Hex
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.player.notification.NotificationArtworkFallback
import com.vsulimov.resonance.player.notification.NotificationThemeColors
import com.vsulimov.resonance.player.notification.ResonanceMediaNotificationProvider
import com.vsulimov.resonance.player.notification.SubsonicMediaBitmapLoader
import com.vsulimov.resonance.player.notification.resolveNotificationThemeColors
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Log tag for [ResonanceMediaService] diagnostics. */
private const val TAG = "ResonanceMediaService"

/** Request code for the [PendingIntent] attached to the active media session notification. */
private const val SESSION_ACTIVITY_REQUEST_CODE = 0

/** Custom Media3 session command action toggling favorite status for the currently playing track. */
private const val ACTION_TOGGLE_FAVORITE = "com.vsulimov.resonance.ACTION_TOGGLE_FAVORITE"

/** Reusable [SessionCommand] instance representing the Favorite toggle action. */
private val COMMAND_TOGGLE_FAVORITE = SessionCommand(ACTION_TOGGLE_FAVORITE, Bundle.EMPTY)

/** Query parameters carrying volatile Subsonic auth tokens or credentials excluded from cache keys. */
private val EXCLUDED_CACHE_KEY_QUERY_PARAMS = setOf(
    "u",
    "t",
    "s",
    "p",
    "password",
    "token",
    "salt",
    "username",
    "apiKey"
)

/**
 * Foreground service for managing background audio playback and system media controls via Media3.
 *
 * Exposes a [MediaSession] backed by an [ExoPlayer] instance with automatic audio focus,
 * \"becoming noisy\" handling (unplugged headphones), network wake lock management, HTTP-only
 * stream caching, themed Resonance media notifications with album cover art and fallback branding,
 * and live-synced Favorite toggle controls.
 */
class ResonanceMediaService : MediaSessionService() {

    /**
     * Service-scoped coroutine scope bound to the main thread for MediaSession updates and
     * repository observation, cancelled deterministically in [onDestroy].
     */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Active ExoPlayer instance backing the media session.
     */
    private var player: ExoPlayer? = null

    /**
     * Media3 MediaSession exposing playback controls to the system.
     */
    private var mediaSession: MediaSession? = null

    /**
     * Custom notification provider styling the media notification with Resonance theme tokens.
     */
    @UnstableApi
    private var notificationProvider: ResonanceMediaNotificationProvider? = null

    /**
     * Custom session bitmap loader backed by [com.vsulimov.resonance.core.imageloader.SubsonicImageLoader].
     */
    @UnstableApi
    private var mediaBitmapLoader: SubsonicMediaBitmapLoader? = null

    /**
     * Generator and cache for the themed fallback cover art bitmap.
     */
    private var artworkFallback: NotificationArtworkFallback? = null

    /**
     * Active background job pre-warming the themed fallback artwork bitmap off the main thread.
     */
    private var fallbackPrewarmJob: Job? = null

    /**
     * Listener tracking active track changes to keep notification Favorite state synchronized.
     */
    private var playerListener: Player.Listener? = null

    /**
     * Repository providing theme and Offline Mode preferences.
     */
    private var settingsRepository: SettingsRepository? = null

    /**
     * Repository providing reactive starred song state and Favorite toggle mutations.
     */
    private var favoritesRepository: FavoritesRepository? = null

    /**
     * Last resolved [NotificationThemeColors] snapshot used by the notification and fallback artwork.
     */
    @Volatile
    private var currentThemeColors: NotificationThemeColors? = null

    /**
     * Last published media button preferences list used to avoid redundant session broadcasts.
     */
    private var lastMediaButtonPreferences: List<CommandButton> = emptyList()

    /**
     * Locale tag snapshot captured on creation and configuration changes to refresh notification labels.
     */
    private var lastLocaleTag: String = ""

    /**
     * Initializes [ExoPlayer] with HTTP-only LRU caching, anonymized Subsonic cache keys,
     * strict offline mode guarding, network wake locks, themed notification provider,
     * custom cover art [androidx.media3.common.util.BitmapLoader], and the [MediaSession].
     */
    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val appContainer = (application as ResonanceApplication).container
        val settingsRepo = appContainer.settingsRepository
        val favoritesRepo = appContainer.favoritesRepository
        settingsRepository = settingsRepo
        favoritesRepository = favoritesRepo

        val initialThemeColors = resolveCurrentThemeColors(settingsRepo)
        currentThemeColors = initialThemeColors
        lastLocaleTag = currentLocaleTag(resources.configuration)

        val fallback = NotificationArtworkFallback()
        artworkFallback = fallback
        prewarmFallbackArtwork(initialThemeColors, fallback)

        val provider = ResonanceMediaNotificationProvider(
            context = this,
            artworkFallback = fallback,
            themeColorsProvider = { resolveThemeColorsSnapshot(settingsRepo) }
        )
        notificationProvider = provider
        setMediaNotificationProvider(provider)

        val bitmapLoader = SubsonicMediaBitmapLoader(
            imageLoader = appContainer.imageLoader,
            artworkFallback = fallback,
            themeColorsProvider = { resolveThemeColorsSnapshot(settingsRepo) },
            scope = serviceScope
        )
        mediaBitmapLoader = bitmapLoader

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(Constants.APP_CLIENT_NAME)
        val offlineGuardedHttpFactory = DataSource.Factory {
            OfflineModeGuardingDataSource(httpDataSourceFactory.createDataSource()) {
                settingsRepo.isOfflineModeEnabledSync()
            }
        }
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(appContainer.audioCache)
            .setUpstreamDataSourceFactory(offlineGuardedHttpFactory)
            .setCacheKeyFactory(SubsonicCacheKeyFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val dataSourceFactory = DefaultDataSource.Factory(this, cacheDataSourceFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(dataSourceFactory)

        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()

        player = exoPlayer

        val initialButtons = buildMediaButtonPreferences()
        lastMediaButtonPreferences = initialButtons

        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(createSessionActivityPendingIntent())
            .setBitmapLoader(bitmapLoader)
            .setCallback(MediaSessionCallback())
            .setMediaButtonPreferences(initialButtons)
            .build()

        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateMediaButtonPreferences()
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                updateMediaButtonPreferences()
            }
        }
        playerListener = listener
        exoPlayer.addListener(listener)

        observeNotificationState(settingsRepo, favoritesRepo)
    }

    /**
     * Returns the active [MediaSession] for connecting controllers, or null if not initialized.
     *
     * @param controllerInfo Metadata describing the connecting controller.
     * @return The active [MediaSession], or null.
     */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /**
     * Refreshes notification theme colors, fallback artwork, channel labels, and action descriptions
     * when system dark mode or locale changes.
     */
    @OptIn(UnstableApi::class)
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nextLocaleTag = currentLocaleTag(newConfig)
        val didLocaleChange = nextLocaleTag != lastLocaleTag
        lastLocaleTag = nextLocaleTag
        refreshThemeAndNotification(forceNotificationUpdate = didLocaleChange)
        updateMediaButtonPreferences()
    }

    /**
     * Stops playback and terminates the service when the user swipes the app from Recents
     * while playback is paused, empty, or ended.
     *
     * @param rootIntent The original root intent of the removed task.
     */
    @OptIn(UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) {
        val activePlayer = mediaSession?.player
        val isActivelyPlaying = (activePlayer != null) &&
            activePlayer.playWhenReady &&
            (activePlayer.mediaItemCount > 0) &&
            (activePlayer.playbackState != Player.STATE_ENDED)
        if (!isActivelyPlaying) {
            pauseAllPlayersAndStopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    /**
     * Releases observers, coroutines, notification callbacks, [MediaSession], and [ExoPlayer].
     */
    @OptIn(UnstableApi::class)
    override fun onDestroy() {
        playerListener?.let { listener ->
            player?.removeListener(listener)
        }
        playerListener = null

        notificationProvider?.release()
        notificationProvider = null

        fallbackPrewarmJob?.cancel()
        fallbackPrewarmJob = null

        serviceScope.cancel()

        mediaBitmapLoader?.clear()
        mediaBitmapLoader = null

        artworkFallback?.clear()
        artworkFallback = null

        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        settingsRepository = null
        favoritesRepository = null
        super.onDestroy()
    }

    /**
     * Subscribes to persisted settings preload, favorite song changes, Offline Mode changes,
     * and theme preference changes so the notification stays synchronized in real time.
     */
    @OptIn(UnstableApi::class)
    private fun observeNotificationState(settingsRepo: SettingsRepository, favoritesRepo: FavoritesRepository) {
        serviceScope.launch {
            settingsRepo.ensureLoaded()
            refreshThemeAndNotification()
            updateMediaButtonPreferences()
        }

        serviceScope.launch {
            combine(
                favoritesRepo.starredSongIds,
                settingsRepo.isOfflineModeEnabledState
            ) { starredIds, isOffline ->
                starredIds to isOffline
            }
                .distinctUntilChanged()
                .collect {
                    updateMediaButtonPreferences()
                }
        }

        serviceScope.launch {
            combine(
                settingsRepo.themeModeState,
                settingsRepo.isDynamicColorEnabledState,
                settingsRepo.accentColorState
            ) { themeMode, isDynamicColor, accentColor ->
                Triple(themeMode, isDynamicColor, accentColor)
            }
                .distinctUntilChanged()
                .collect {
                    refreshThemeAndNotification()
                }
        }
    }

    /**
     * Recomputes the current [NotificationThemeColors] and requests a notification refresh
     * whenever the active theme palette changes or [forceNotificationUpdate] is requested
     * while media is loaded.
     */
    @OptIn(UnstableApi::class)
    private fun refreshThemeAndNotification(forceNotificationUpdate: Boolean = false) {
        val settingsRepo = settingsRepository ?: return
        val resolvedColors = resolveCurrentThemeColors(settingsRepo)
        val didThemeChange = resolvedColors != currentThemeColors
        if (!didThemeChange && !forceNotificationUpdate) return

        currentThemeColors = resolvedColors
        if (didThemeChange) {
            artworkFallback?.let { fallback ->
                prewarmFallbackArtwork(resolvedColors, fallback)
            }
        }
        val activePlayer = player
        if ((mediaSession != null) && (activePlayer != null) && (activePlayer.mediaItemCount > 0)) {
            triggerNotificationUpdate()
        }
    }

    /**
     * Pre-renders the themed fallback artwork bitmap on [Dispatchers.Default] so notification
     * construction on the main thread can read it lock-free without allocating or drawing bitmaps.
     */
    private fun prewarmFallbackArtwork(
        themeColors: NotificationThemeColors,
        fallback: NotificationArtworkFallback
    ) {
        fallbackPrewarmJob?.cancel()
        fallbackPrewarmJob = serviceScope.launch {
            withContext(Dispatchers.Default) {
                fallback.getOrCreate(themeColors)
            }
        }
    }

    /**
     * Returns a deterministic string identifying the active locale list from [configuration].
     */
    private fun currentLocaleTag(configuration: Configuration): String =
        ConfigurationCompat.getLocales(configuration).toLanguageTags()

    /**
     * Updates the session's [CommandButton] preferences whenever the active track, favorite state,
     * or Offline Mode changes.
     */
    @OptIn(UnstableApi::class)
    private fun updateMediaButtonPreferences() {
        val session = mediaSession ?: return
        val newButtons = buildMediaButtonPreferences()
        if (newButtons == lastMediaButtonPreferences) return

        lastMediaButtonPreferences = newButtons
        session.setMediaButtonPreferences(newButtons)
    }

    /**
     * Builds the ordered list of custom [CommandButton] preferences for the media notification.
     * Returns an empty list in strict Offline Mode or when no track is loaded.
     */
    @OptIn(UnstableApi::class)
    private fun buildMediaButtonPreferences(): List<CommandButton> {
        val settingsRepo = settingsRepository ?: return emptyList()
        val favoritesRepo = favoritesRepository ?: return emptyList()
        if (settingsRepo.isOfflineModeEnabledState.value) {
            return emptyList()
        }

        val currentSongId = player?.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        val isFavorite = currentSongId in favoritesRepo.starredSongIds.value

        val iconConstant = if (isFavorite) {
            CommandButton.ICON_HEART_FILLED
        } else {
            CommandButton.ICON_HEART_UNFILLED
        }
        val iconResId = if (isFavorite) {
            R.drawable.ic_favorite_filled
        } else {
            R.drawable.ic_favorite_outline
        }
        val displayName = getString(
            if (isFavorite) {
                R.string.cd_remove_from_favorites
            } else {
                R.string.cd_add_to_favorites
            }
        )

        val favoriteButton = CommandButton.Builder(iconConstant)
            .setCustomIconResId(iconResId)
            .setDisplayName(displayName)
            .setSessionCommand(COMMAND_TOGGLE_FAVORITE)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()

        return listOf(favoriteButton)
    }

    /**
     * Returns the cached [NotificationThemeColors] snapshot, computing it lazily if needed.
     */
    private fun resolveThemeColorsSnapshot(settingsRepo: SettingsRepository): NotificationThemeColors =
        currentThemeColors ?: resolveCurrentThemeColors(settingsRepo).also { currentThemeColors = it }

    /**
     * Computes [NotificationThemeColors] from the current [SettingsRepository] state flows.
     */
    private fun resolveCurrentThemeColors(settingsRepo: SettingsRepository): NotificationThemeColors =
        resolveNotificationThemeColors(
            context = this,
            themeMode = settingsRepo.themeModeState.value,
            isDynamicColorEnabled = settingsRepo.isDynamicColorEnabledState.value,
            accentColor = settingsRepo.accentColorState.value
        )

    /**
     * Creates an immutable [PendingIntent] that launches or brings [MainActivity] to the foreground
     * on Home and expands the full-screen player when the user taps the media playback notification.
     */
    private fun createSessionActivityPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_NOTIFICATION_TARGET, MainActivity.NOTIFICATION_TARGET_NOW_PLAYING)
        }
        return PendingIntent.getActivity(
            this,
            SESSION_ACTIVITY_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * Custom [MediaSession.Callback] restricting session connections exclusively to trusted controllers
     * and handling custom notification commands such as Favorite toggle.
     */
    @OptIn(UnstableApi::class)
    private inner class MediaSessionCallback : MediaSession.Callback {

        /**
         * Rejects untrusted third-party controllers while granting trusted system and app
         * controllers access to default playback commands plus [COMMAND_TOGGLE_FAVORITE].
         */
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.ConnectionResult> {
            if (!controller.isTrusted) {
                return Futures.immediateFuture(MediaSession.ConnectionResult.reject())
            }

            val availableSessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(COMMAND_TOGGLE_FAVORITE)
                .build()

            val acceptedResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(availableSessionCommands)
                .setMediaButtonPreferences(buildMediaButtonPreferences())
                .build()

            return Futures.immediateFuture(acceptedResult)
        }

        /**
         * Handles custom session commands dispatched from notification buttons and system controllers.
         */
        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction != ACTION_TOGGLE_FAVORITE) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }

            val settingsRepo = settingsRepository
            val favoritesRepo = favoritesRepository
            if ((settingsRepo == null) || (favoritesRepo == null) || settingsRepo.isOfflineModeEnabledState.value) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }

            val currentSongId = session.player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() }
                ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))

            val resultFuture = SettableFuture.create<SessionResult>()
            val toggleJob = serviceScope.launch {
                try {
                    favoritesRepo.toggleSongFavorite(currentSongId).fold(
                        onSuccess = {
                            resultFuture.set(SessionResult(SessionResult.RESULT_SUCCESS))
                        },
                        onFailure = { error ->
                            Log.w(TAG, "Failed to toggle favorite from notification (${error::class.java.simpleName})")
                            resultFuture.set(SessionResult(SessionError.ERROR_IO))
                        }
                    )
                } catch (e: CancellationException) {
                    resultFuture.cancel(false)
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Unexpected error toggling favorite from notification (${e::class.java.simpleName})")
                    resultFuture.set(SessionResult(SessionError.ERROR_UNKNOWN))
                }
            }
            toggleJob.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    resultFuture.cancel(false)
                }
            }
            resultFuture.addListener(
                {
                    if (resultFuture.isCancelled) {
                        toggleJob.cancel()
                    }
                },
                MoreExecutors.directExecutor()
            )

            return resultFuture
        }
    }

    /**
     * [CacheKeyFactory] generating deterministic, anonymized MD5 cache keys for Subsonic streams
     * by stripping volatile authentication parameters before hashing.
     */
    @OptIn(UnstableApi::class)
    private object SubsonicCacheKeyFactory : CacheKeyFactory {

        /**
         * Returns the explicit [DataSpec.key] when provided, or an MD5 hash of the canonicalized
         * URI without credential query parameters.
         */
        override fun buildCacheKey(dataSpec: DataSpec): String {
            dataSpec.key?.let { return it }

            val uri = dataSpec.uri
            if (!uri.isHierarchical) {
                return md5Hex(uri.toString())
            }

            val canonicalUri = buildString {
                uri.scheme?.let { append(it).append("://") }
                uri.encodedAuthority?.let { append(it) }
                uri.encodedPath?.let { append(it) }
                val queryNameIterator = uri.queryParameterNames
                    .asSequence()
                    .filterNot { it in EXCLUDED_CACHE_KEY_QUERY_PARAMS }
                    .sorted()
                    .iterator()
                if (queryNameIterator.hasNext()) {
                    append('?')
                    var isFirst = true
                    while (queryNameIterator.hasNext()) {
                        val name = queryNameIterator.next()
                        val values = uri.getQueryParameters(name)
                        for (value in values) {
                            if (!isFirst) append('&')
                            append(Uri.encode(name)).append('=').append(Uri.encode(value))
                            isFirst = false
                        }
                    }
                }
            }
            return md5Hex(canonicalUri)
        }
    }

    /**
     * [DataSource] decorator blocking outbound HTTP requests whenever strict Offline Mode is active.
     *
     * @param delegate Underlying HTTP [DataSource] used in online mode.
     * @param isOfflineModeEnabled Provider returning true when strict Offline Mode is enabled.
     */
    @OptIn(UnstableApi::class)
    private class OfflineModeGuardingDataSource(
        private val delegate: DataSource,
        private val isOfflineModeEnabled: () -> Boolean
    ) : DataSource {

        override fun addTransferListener(transferListener: TransferListener) {
            delegate.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            if (isOfflineModeEnabled()) {
                throw IOException("Network streaming blocked while Offline Mode is enabled")
            }
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)

        override fun getUri(): Uri? = delegate.uri

        override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

        override fun close() {
            delegate.close()
        }
    }
}
