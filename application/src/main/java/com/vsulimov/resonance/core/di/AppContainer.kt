package com.vsulimov.resonance.core.di

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.room.Room
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.crypto.KeystoreCryptoManager
import com.vsulimov.resonance.core.imageloader.SubsonicImageLoader
import com.vsulimov.resonance.data.credentials.CredentialsRepository
import com.vsulimov.resonance.data.credentials.SubsonicCredentials
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.download.DownloadForegroundService
import com.vsulimov.resonance.data.repository.DefaultDownloadRepository
import com.vsulimov.resonance.data.repository.DefaultFavoritesRepository
import com.vsulimov.resonance.data.repository.DefaultOfflineRepository
import com.vsulimov.resonance.data.repository.DefaultPlaylistsRepository
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.data.storage.OfflineStorageManager
import com.vsulimov.resonance.domain.repository.DownloadRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.domain.repository.PlaylistsRepository
import com.vsulimov.resonance.player.DefaultPlayerController
import com.vsulimov.resonance.player.PlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Manual Dependency Injection Container.
 * This interface exposes dependencies that are required across the application.
 */
interface AppContainer {
    /** Repository to securely store and access Subsonic server credentials. */
    val credentialsRepository: CredentialsRepository

    /** Repository to store and manage user preference settings. */
    val settingsRepository: SettingsRepository

    /** Main Room database for offline metadata, relationships, and download queue. */
    val database: ResonanceDatabase

    /** Manager for offline audio files, offline cover art, and local disk space. */
    val offlineStorageManager: OfflineStorageManager

    /** Repository for querying offline data from local Room database. */
    val offlineRepository: OfflineRepository

    /** Repository for managing offline downloads, download queue, and batch resolvers. */
    val downloadRepository: DownloadRepository

    /** Repository for managing playlist creation, updates, and deletion. */
    val playlistsRepository: PlaylistsRepository

    /**
     * Creates a new instance of [SubsonicClient].
     *
     * @param baseUrl The server URL to connect to.
     * @return A configured [SubsonicClient].
     */
    fun createSubsonicClient(baseUrl: String): SubsonicClient

    /**
     * Creates or returns a configured [SubsonicClient] using the saved credentials.
     *
     * @return A configured [SubsonicClient] if credentials exist, otherwise null.
     */
    fun getAuthenticatedSubsonicClient(): SubsonicClient?

    /** The global image loader for cover arts. */
    val imageLoader: SubsonicImageLoader

    /** Controller for managing audio playback and queue. */
    val playerController: PlayerController

    /** Repository for managing favorite (starred) songs, albums, and artists. */
    val favoritesRepository: FavoritesRepository

    /** Singleton instance of ExoPlayer LRU audio cache. */
    @get:OptIn(UnstableApi::class)
    val audioCache: Cache

    /**
     * Preloads persisted settings, encrypted credentials, and (when authenticated) the
     * ExoPlayer audio cache asynchronously on a background I/O dispatcher.
     */
    fun preloadAsync()

    /**
     * Clears all active user session state, stops audio playback, clears caches, and resets saved credentials.
     */
    suspend fun clearSession()
}

/**
 * Default implementation of the [AppContainer].
 * Instantiates and holds singleton instances of the core dependencies.
 *
 * @param context The context used to derive the application context for singletons.
 */
@OptIn(UnstableApi::class)
class DefaultAppContainer(context: Context) : AppContainer {

    /** Internal constants for logging and Room database naming. */
    private companion object {
        const val TAG = "DefaultAppContainer"
        const val DATABASE_NAME = "resonance.db"
    }

    private val appContext: Context = context.applicationContext

    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val preloadLock = Any()

    @Volatile
    private var preloadJob: Job? = null

    private val clientLock = Any()

    /** Thread-safe cached reference to the currently authenticated [SubsonicClient]. */
    private var cachedClient: SubsonicClient? = null

    /** Cached credentials snapshot used to validate the current [cachedClient] session. */
    private var cachedCredentials: SubsonicCredentials? = null

    private val audioCacheLock = Any()

    @Volatile
    private var audioCacheInstance: Cache? = null

    private val clearSessionMutex = Mutex()

    /** Provides the cryptographic logic for encrypting user passwords. */
    private val cryptoManager by lazy {
        KeystoreCryptoManager()
    }

    override val credentialsRepository: CredentialsRepository by lazy {
        CredentialsRepository(appContext, cryptoManager)
    }

    override val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(appContext)
    }

    override val database: ResonanceDatabase by lazy {
        Room.databaseBuilder(
            appContext,
            ResonanceDatabase::class.java,
            DATABASE_NAME
        ).build()
    }

    override val offlineStorageManager: OfflineStorageManager by lazy {
        OfflineStorageManager(appContext)
    }

    override val downloadRepository: DownloadRepository by lazy {
        DefaultDownloadRepository(
            context = appContext,
            database = database,
            offlineStorageManager = offlineStorageManager,
            settingsRepository = settingsRepository,
            getClient = { getAuthenticatedSubsonicClient() }
        )
    }

    override fun createSubsonicClient(baseUrl: String): SubsonicClient =
        SubsonicClient(baseUrl = baseUrl, clientName = Constants.APP_CLIENT_NAME)

    override fun getAuthenticatedSubsonicClient(): SubsonicClient? = synchronized(clientLock) {
        val creds = credentialsRepository.getCredentials()
        if (creds == null) {
            cachedClient = null
            cachedCredentials = null
            return@synchronized null
        }

        if ((cachedClient != null) && (cachedCredentials == creds)) {
            return@synchronized cachedClient
        }

        val client = createSubsonicClient(creds.serverUrl)
        client.setCredentials(creds.username, creds.passwordPlain)

        cachedClient = client
        cachedCredentials = creds

        client
    }

    override val imageLoader: SubsonicImageLoader by lazy {
        SubsonicImageLoader(
            context = appContext,
            offlineStorageManager = offlineStorageManager,
            isOfflineModeEnabled = { settingsRepository.isOfflineModeEnabledSync() }
        ) {
            getAuthenticatedSubsonicClient()
        }
    }

    override val playerController: PlayerController by lazy {
        DefaultPlayerController(
            context = appContext,
            offlineStorageManager = offlineStorageManager,
            settingsRepository = settingsRepository,
            offlineRepository = offlineRepository,
            getSubsonicClient = { getAuthenticatedSubsonicClient() }
        )
    }

    override val offlineRepository: OfflineRepository by lazy {
        DefaultOfflineRepository(
            database = database,
            settingsRepository = settingsRepository
        )
    }

    override val favoritesRepository: FavoritesRepository by lazy {
        DefaultFavoritesRepository(
            settingsRepository = settingsRepository,
            database = database,
            getSubsonicClient = { getAuthenticatedSubsonicClient() }
        )
    }

    override val playlistsRepository: PlaylistsRepository by lazy {
        DefaultPlaylistsRepository(
            database = database,
            offlineRepository = offlineRepository,
            settingsRepository = settingsRepository,
            getSubsonicClient = { getAuthenticatedSubsonicClient() }
        )
    }

    /**
     * Instantiates the singleton ExoPlayer LRU [SimpleCache] using the configured cache size limit.
     */
    private fun createAudioCache(): Cache {
        val cacheSize = settingsRepository.getAudioCacheSizeSync().bytes
        return SimpleCache(
            offlineStorageManager.audioCacheDir,
            LeastRecentlyUsedCacheEvictor(cacheSize),
            StandaloneDatabaseProvider(appContext)
        )
    }

    override val audioCache: Cache
        get() = audioCacheInstance ?: synchronized(audioCacheLock) {
            audioCacheInstance ?: createAudioCache().also { audioCacheInstance = it }
        }

    override fun preloadAsync() {
        synchronized(preloadLock) {
            if (preloadJob?.isActive == true) return
            preloadJob = containerScope.launch {
                settingsRepository.ensureLoaded()
                val hasCredentials = credentialsRepository.ensureLoaded()
                if (hasCredentials) {
                    audioCache
                }
            }
        }
    }

    override suspend fun clearSession() {
        withContext(NonCancellable + Dispatchers.IO) {
            clearSessionMutex.withLock {
                synchronized(clientLock) {
                    cachedClient = null
                    cachedCredentials = null
                }

                val pendingPreload = synchronized(preloadLock) {
                    preloadJob.also { preloadJob = null }
                }
                runTeardownStep("preload") { pendingPreload?.cancelAndJoin() }
                runTeardownStep("credentials") { credentialsRepository.clearCredentials() }
                runTeardownStep("favorites_initial") { favoritesRepository.clearFavorites() }

                var downloadsCancelled = false
                runTeardownStep("downloads") {
                    downloadRepository.cancelAllDownloads()
                    downloadsCancelled = true
                }
                if (!downloadsCancelled) {
                    runTeardownStep("download_service_fallback") {
                        DownloadForegroundService.stopAndAwait(appContext)
                    }
                }

                runTeardownStep("player") {
                    withContext(Dispatchers.Main) {
                        playerController.release()
                    }
                }

                runTeardownStep("audio_cache") {
                    synchronized(audioCacheLock) {
                        val cache = audioCacheInstance
                        if (cache != null) {
                            cache.keys.toSet().forEach { cache.removeResource(it) }
                        } else {
                            offlineStorageManager.clearAudioCache()
                        }
                    }
                }

                runTeardownStep("image_cache") { imageLoader.clearCache() }
                runTeardownStep("offline_storage") { offlineStorageManager.clearAllOfflineStorage() }
                runTeardownStep("database") { database.clearAllTables() }
                runTeardownStep("favorites_final") { favoritesRepository.clearFavorites() }
                runTeardownStep("settings") { settingsRepository.clearSettings() }

                synchronized(clientLock) {
                    cachedClient = null
                    cachedCredentials = null
                }
            }
        }
    }

    /**
     * Executes an isolated session-teardown step, rethrowing [CancellationException] while logging
     * non-cancellation failures so subsequent cleanup steps still run.
     */
    private suspend inline fun runTeardownStep(stepName: String, crossinline block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed teardown step '$stepName' (${e::class.java.simpleName})")
        }
    }
}
