package com.vsulimov.resonance.player.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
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
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.vsulimov.resonance.MainActivity
import com.vsulimov.resonance.ResonanceApplication
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.utils.md5Hex
import java.io.IOException

/** Request code for the [PendingIntent] attached to the active media session notification. */
private const val SESSION_ACTIVITY_REQUEST_CODE = 0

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
 * stream caching, and system notification integration.
 */
class ResonanceMediaService : MediaSessionService() {

    /**
     * Active ExoPlayer instance backing the media session.
     */
    private var player: ExoPlayer? = null

    /**
     * Media3 MediaSession exposing playback controls to the system.
     */
    private var mediaSession: MediaSession? = null

    /**
     * Initializes [ExoPlayer] with HTTP-only LRU caching, anonymized Subsonic cache keys,
     * strict offline mode guarding, network wake locks, and the [MediaSession].
     */
    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val appContainer = (application as ResonanceApplication).container

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(Constants.APP_CLIENT_NAME)
        val offlineGuardedHttpFactory = DataSource.Factory {
            OfflineModeGuardingDataSource(httpDataSourceFactory.createDataSource()) {
                appContainer.settingsRepository.isOfflineModeEnabledSync()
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

        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(createSessionActivityPendingIntent())
            .setCallback(MediaSessionCallback())
            .build()
    }

    /**
     * Returns the active [MediaSession] for connecting controllers, or null if not initialized.
     *
     * @param controllerInfo Metadata describing the connecting controller.
     * @return The active [MediaSession], or null.
     */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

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
     * Releases the [MediaSession] and [ExoPlayer] instances on service destruction.
     */
    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }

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
     * Custom [MediaSession.Callback] restricting session connections exclusively to trusted controllers.
     */
    @OptIn(UnstableApi::class)
    private class MediaSessionCallback : MediaSession.Callback {

        /**
         * Rejects untrusted third-party controllers while delegating trusted system and app
         * controllers to the default Media3 connection behavior.
         */
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.ConnectionResult> {
            if (!controller.isTrusted) {
                return Futures.immediateFuture(MediaSession.ConnectionResult.reject())
            }
            return super.onConnectAsync(session, controller)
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
