package com.vsulimov.resonance.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Repository responsible for storing and managing user preference settings.
 * Uses [SharedPreferences] for persistent storage.
 *
 * @param context The context used to obtain the application context for [SharedPreferences].
 */
class SettingsRepository(context: Context) {

    /** SharedPreferences keys and default preference values. */
    companion object {
        private const val PREFS_NAME = "resonance_settings"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color_enabled"
        private const val KEY_ACCENT_COLOR = "accent_color"
        private const val KEY_OFFLINE_MODE = "offline_mode_enabled"
        private const val KEY_DOWNLOAD_QUEUE_PAUSED = "download_queue_paused"
        private const val KEY_LIBRARY_ENQUEUE_IN_PROGRESS = "library_enqueue_in_progress"
        private const val KEY_AUDIO_CACHE_SIZE = "audio_cache_size"
        private const val KEY_SCROBBLING_ENABLED = "scrobbling_enabled"

        private val DEFAULT_THEME_MODE = AppThemeMode.SYSTEM
        private const val DEFAULT_DYNAMIC_COLOR = true
        private val DEFAULT_ACCENT_COLOR = AppAccentColor.VIOLET
        private const val DEFAULT_OFFLINE_MODE = false
        private const val DEFAULT_DOWNLOAD_QUEUE_PAUSED = false
        private const val DEFAULT_LIBRARY_ENQUEUE_IN_PROGRESS = false
        private val DEFAULT_AUDIO_CACHE_SIZE = AudioCacheSize.MEDIUM
        private const val DEFAULT_SCROBBLING_ENABLED = true
    }

    private val appContext: Context = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val lock = Any()

    @Volatile
    private var isLoaded: Boolean = false

    private val _themeModeState = MutableStateFlow(DEFAULT_THEME_MODE)

    /** State flow reflecting the current app theme selection mode. */
    val themeModeState: StateFlow<AppThemeMode> = _themeModeState.asStateFlow()

    private val _isDynamicColorEnabledState = MutableStateFlow(DEFAULT_DYNAMIC_COLOR)

    /** State flow reflecting whether Material You dynamic color is enabled. */
    val isDynamicColorEnabledState: StateFlow<Boolean> = _isDynamicColorEnabledState.asStateFlow()

    private val _accentColorState = MutableStateFlow(DEFAULT_ACCENT_COLOR)

    /** State flow reflecting the current app accent color selection when dynamic color is disabled. */
    val accentColorState: StateFlow<AppAccentColor> = _accentColorState.asStateFlow()

    private val _isOfflineModeEnabledState = MutableStateFlow(DEFAULT_OFFLINE_MODE)

    /** State flow reflecting whether strict offline mode is active. */
    val isOfflineModeEnabledState: StateFlow<Boolean> = _isOfflineModeEnabledState.asStateFlow()

    private val _isDownloadQueuePausedState = MutableStateFlow(DEFAULT_DOWNLOAD_QUEUE_PAUSED)

    /** State flow reflecting whether active download queue processing is paused. */
    val isDownloadQueuePausedState: StateFlow<Boolean> = _isDownloadQueuePausedState.asStateFlow()

    private val _audioCacheSizeState = MutableStateFlow(DEFAULT_AUDIO_CACHE_SIZE)

    /** State flow reflecting the current ExoPlayer LRU audio cache size limit. */
    val audioCacheSizeState: StateFlow<AudioCacheSize> = _audioCacheSizeState.asStateFlow()

    private val _isScrobblingEnabledState = MutableStateFlow(DEFAULT_SCROBBLING_ENABLED)

    /** State flow reflecting whether Subsonic scrobbling is enabled. */
    val isScrobblingEnabledState: StateFlow<Boolean> = _isScrobblingEnabledState.asStateFlow()

    /**
     * Returns whether user preferences have already been loaded from persistent storage into memory.
     */
    fun isLoaded(): Boolean = isLoaded

    /**
     * Preloads all preference values from [SharedPreferences] on [Dispatchers.IO] if not yet loaded.
     */
    suspend fun ensureLoaded() {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            ensureLoadedSync()
        }
    }

    /**
     * Updates the selected application theme mode.
     *
     * @param mode Selected [AppThemeMode].
     */
    fun setThemeMode(mode: AppThemeMode) {
        synchronized(lock) {
            prefs.edit { putString(KEY_THEME_MODE, mode.name) }
            _themeModeState.value = mode
        }
    }

    /**
     * Updates whether Material You dynamic color scheme is enabled.
     *
     * @param enabled True to enable dynamic color, false otherwise.
     */
    fun setDynamicColorEnabled(enabled: Boolean) {
        synchronized(lock) {
            prefs.edit { putBoolean(KEY_DYNAMIC_COLOR, enabled) }
            _isDynamicColorEnabledState.value = enabled
        }
    }

    /**
     * Updates the selected application accent color scheme.
     *
     * @param accentColor Selected [AppAccentColor].
     */
    fun setAccentColor(accentColor: AppAccentColor) {
        synchronized(lock) {
            prefs.edit { putString(KEY_ACCENT_COLOR, accentColor.name) }
            _accentColorState.value = accentColor
        }
    }

    /**
     * Updates whether strict offline mode is enabled.
     *
     * @param enabled True to enable offline mode, false otherwise.
     */
    fun setOfflineModeEnabled(enabled: Boolean) {
        synchronized(lock) {
            prefs.edit { putBoolean(KEY_OFFLINE_MODE, enabled) }
            _isOfflineModeEnabledState.value = enabled
        }
    }

    /**
     * Updates whether the download queue worker is paused.
     *
     * @param paused True if queue is paused, false otherwise.
     */
    fun setDownloadQueuePaused(paused: Boolean) {
        synchronized(lock) {
            prefs.edit { putBoolean(KEY_DOWNLOAD_QUEUE_PAUSED, paused) }
            _isDownloadQueuePausedState.value = paused
        }
    }

    /**
     * Updates the audio cache size.
     *
     * @param size Selected [AudioCacheSize].
     */
    fun setAudioCacheSize(size: AudioCacheSize) {
        synchronized(lock) {
            prefs.edit { putString(KEY_AUDIO_CACHE_SIZE, size.name) }
            _audioCacheSizeState.value = size
        }
    }

    /**
     * Updates whether Subsonic scrobbling is enabled.
     *
     * @param enabled True to enable scrobbling, false to suppress scrobble requests.
     */
    fun setScrobblingEnabled(enabled: Boolean) {
        synchronized(lock) {
            prefs.edit { putBoolean(KEY_SCROBBLING_ENABLED, enabled) }
            _isScrobblingEnabledState.value = enabled
        }
    }

    /**
     * Synchronously returns whether offline mode is enabled from the in-memory state flow,
     * loading preferences first if not yet initialized.
     *
     * @return True if offline mode is active.
     */
    fun isOfflineModeEnabledSync(): Boolean {
        ensureLoadedSync()
        return _isOfflineModeEnabledState.value
    }

    /**
     * Synchronously returns whether Subsonic scrobbling is enabled from the in-memory state flow,
     * loading preferences first if not yet initialized.
     *
     * @return True if scrobbling is enabled.
     */
    fun isScrobblingEnabledSync(): Boolean {
        ensureLoadedSync()
        return _isScrobblingEnabledState.value
    }

    /**
     * Synchronously returns the configured audio cache size, loading preferences from storage
     * first if not yet initialized.
     *
     * @return The configured [AudioCacheSize].
     */
    fun getAudioCacheSizeSync(): AudioCacheSize {
        ensureLoadedSync()
        return _audioCacheSizeState.value
    }

    /**
     * Updates persistent flag indicating whether entire library enqueuing is in progress.
     *
     * @param inProgress True if library enqueuing is actively in progress.
     */
    fun setLibraryEnqueueInProgress(inProgress: Boolean) {
        synchronized(lock) {
            prefs.edit {
                putBoolean(KEY_LIBRARY_ENQUEUE_IN_PROGRESS, inProgress)
            }
        }
    }

    /**
     * Checks whether entire library queue formation was interrupted mid-way.
     *
     * @return True if library enqueuing was active when app closed.
     */
    fun isLibraryEnqueueInProgress(): Boolean = synchronized(lock) {
        prefs.getBoolean(KEY_LIBRARY_ENQUEUE_IN_PROGRESS, DEFAULT_LIBRARY_ENQUEUE_IN_PROGRESS)
    }

    /**
     * Resets all user preference settings back to default values.
     */
    fun clearSettings() {
        synchronized(lock) {
            prefs.edit { clear() }
            _themeModeState.value = DEFAULT_THEME_MODE
            _isDynamicColorEnabledState.value = DEFAULT_DYNAMIC_COLOR
            _accentColorState.value = DEFAULT_ACCENT_COLOR
            _isOfflineModeEnabledState.value = DEFAULT_OFFLINE_MODE
            _isDownloadQueuePausedState.value = DEFAULT_DOWNLOAD_QUEUE_PAUSED
            _audioCacheSizeState.value = DEFAULT_AUDIO_CACHE_SIZE
            _isScrobblingEnabledState.value = DEFAULT_SCROBBLING_ENABLED
            isLoaded = true
        }
    }

    /**
     * Loads all preferences from [SharedPreferences] into state flows under [lock] if not yet loaded.
     */
    private fun ensureLoadedSync() {
        if (isLoaded) return
        synchronized(lock) {
            if (isLoaded) return
            _themeModeState.value = loadEnum(KEY_THEME_MODE, AppThemeMode.entries, DEFAULT_THEME_MODE)
            _isDynamicColorEnabledState.value = prefs.getBoolean(KEY_DYNAMIC_COLOR, DEFAULT_DYNAMIC_COLOR)
            _accentColorState.value = loadEnum(KEY_ACCENT_COLOR, AppAccentColor.entries, DEFAULT_ACCENT_COLOR)
            _isOfflineModeEnabledState.value = prefs.getBoolean(KEY_OFFLINE_MODE, DEFAULT_OFFLINE_MODE)
            _isDownloadQueuePausedState.value =
                prefs.getBoolean(KEY_DOWNLOAD_QUEUE_PAUSED, DEFAULT_DOWNLOAD_QUEUE_PAUSED)
            _audioCacheSizeState.value =
                loadEnum(KEY_AUDIO_CACHE_SIZE, AudioCacheSize.entries, DEFAULT_AUDIO_CACHE_SIZE)
            _isScrobblingEnabledState.value =
                prefs.getBoolean(KEY_SCROBBLING_ENABLED, DEFAULT_SCROBBLING_ENABLED)
            isLoaded = true
        }
    }

    /**
     * Resolves an enum preference entry by name without throwing on unknown or legacy values.
     */
    private fun <T : Enum<T>> loadEnum(key: String, entries: List<T>, default: T): T {
        val savedName = prefs.getString(key, null) ?: return default
        return entries.firstOrNull { it.name == savedName } ?: default
    }
}
