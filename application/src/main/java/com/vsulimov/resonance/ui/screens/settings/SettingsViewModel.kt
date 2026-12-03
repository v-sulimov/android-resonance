package com.vsulimov.resonance.ui.screens.settings

import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.libsubsonic.data.result.error.SubsonicErrorCode
import com.vsulimov.resonance.BuildConfig
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.di.AppContainer
import com.vsulimov.resonance.core.imageloader.SubsonicImageLoader
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.data.credentials.CredentialsRepository
import com.vsulimov.resonance.data.settings.AppAccentColor
import com.vsulimov.resonance.data.settings.AppThemeMode
import com.vsulimov.resonance.data.settings.AudioCacheSize
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.DownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel responsible for managing application preferences, appearance, caches, download status, and sign-out.
 *
 * @property appContainer Manual DI container instance for managing global session state.
 * @property credentialsRepository Repository for managing saved credentials.
 * @property settingsRepository Repository for managing theme, accent, scrobbling, audio cache, and offline preferences.
 * @property imageLoader Image loader instance for computing and clearing image disk cache.
 * @property downloadRepository Repository for managing active offline download tasks and queue state.
 */
class SettingsViewModel(
    private val appContainer: AppContainer,
    private val credentialsRepository: CredentialsRepository,
    private val settingsRepository: SettingsRepository,
    private val imageLoader: SubsonicImageLoader,
    private val downloadRepository: DownloadRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())

    /** Exposes immutable UI state for the Settings screen. */
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _uiEvents = Channel<UiText>(Channel.BUFFERED)

    /** One-shot UI feedback events meant to be displayed via Snackbar. */
    val uiEvents: Flow<UiText> = _uiEvents.receiveAsFlow()

    private var clearImageCacheJob: Job? = null
    private var clearAudioCacheJob: Job? = null
    private var downloadLibraryJob: Job? = null
    private var checkAdminRoleJob: Job? = null
    private var signOutJob: Job? = null
    private var hasCheckedAdminRole: Boolean = false

    init {
        loadSettings()
        observeSettingsPreferences()
        observeDownloadedContent()
        observeDownloadTasks()
    }

    /** Opens the theme selection bottom sheet. */
    fun openThemeBottomSheet() {
        if (_uiState.value.isSigningOut) return
        _uiState.update { it.copy(isThemeBottomSheetOpen = true) }
    }

    /** Dismisses the theme selection bottom sheet. */
    fun dismissThemeBottomSheet() {
        _uiState.update { it.copy(isThemeBottomSheetOpen = false) }
    }

    /** Updates selected theme display mode and closes the theme bottom sheet. */
    fun onThemeModeChanged(mode: AppThemeMode) {
        if (_uiState.value.isSigningOut) return
        settingsRepository.setThemeMode(mode)
        _uiState.update { it.copy(isThemeBottomSheetOpen = false) }
    }

    /** Opens the accent color selection bottom sheet. */
    fun openAccentColorBottomSheet() {
        if (_uiState.value.isSigningOut) return
        _uiState.update { it.copy(isAccentColorBottomSheetOpen = true) }
    }

    /** Dismisses the accent color selection bottom sheet. */
    fun dismissAccentColorBottomSheet() {
        _uiState.update { it.copy(isAccentColorBottomSheetOpen = false) }
    }

    /** Updates selected accent color scheme and closes the accent color bottom sheet. */
    fun onAccentColorChanged(accentColor: AppAccentColor) {
        if (_uiState.value.isSigningOut) return
        settingsRepository.setAccentColor(accentColor)
        _uiState.update { it.copy(isAccentColorBottomSheetOpen = false) }
    }

    /** Toggles Material You dynamic color scheme when supported by the OS. */
    fun onDynamicColorToggled(enabled: Boolean) {
        val state = _uiState.value
        if (state.isSigningOut || !state.isDynamicColorSupported) return
        settingsRepository.setDynamicColorEnabled(enabled)
        if (enabled && state.isAccentColorBottomSheetOpen) {
            _uiState.update { it.copy(isAccentColorBottomSheetOpen = false) }
        }
    }

    /** Toggles Subsonic scrobbling preference. */
    fun onScrobblingToggled(enabled: Boolean) {
        if (_uiState.value.isSigningOut) return
        settingsRepository.setScrobblingEnabled(enabled)
    }

    /** Opens the audio cache size selection bottom sheet. */
    fun openAudioCacheBottomSheet() {
        if (_uiState.value.isSigningOut) return
        _uiState.update { it.copy(isAudioCacheBottomSheetOpen = true) }
    }

    /** Dismisses the audio cache size selection bottom sheet. */
    fun dismissAudioCacheBottomSheet() {
        _uiState.update { it.copy(isAudioCacheBottomSheetOpen = false) }
    }

    /** Updates selected audio cache size when changed and closes the bottom sheet. */
    fun onAudioCacheSizeChanged(size: AudioCacheSize) {
        if (_uiState.value.isSigningOut) return
        val previousSize = settingsRepository.audioCacheSizeState.value
        _uiState.update { it.copy(isAudioCacheBottomSheetOpen = false) }
        if (size != previousSize) {
            settingsRepository.setAudioCacheSize(size)
            _uiEvents.trySend(UiText.StringResource(R.string.settings_audio_cache_change_message))
        }
    }

    /** Clears cover art memory and disk cache and updates current cache size. */
    fun onClearCacheClick() {
        if (_uiState.value.isSigningOut || clearImageCacheJob?.isActive == true) return
        clearImageCacheJob = viewModelScope.launch(Dispatchers.IO) {
            var cleared = false
            val newSizeBytes = try {
                imageLoader.clearCache()
                cleared = true
                imageLoader.getCacheSizeBytes().coerceAtLeast(0L)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to clear image cache (${e::class.java.simpleName})")
                _uiState.value.cacheSizeBytes
            }
            _uiState.update { it.copy(cacheSizeBytes = newSizeBytes) }
            if (cleared) {
                _uiEvents.trySend(UiText.StringResource(R.string.settings_cache_cleared_message))
            }
        }
    }

    /** Clears LRU audio cache and updates current cache size. */
    @OptIn(androidx.media3.common.util.UnstableApi::class)
    fun onClearAudioCacheClick() {
        if (_uiState.value.isSigningOut || clearAudioCacheJob?.isActive == true) return
        clearAudioCacheJob = viewModelScope.launch(Dispatchers.IO) {
            var clearedWithoutFatalError = false
            val newSizeBytes = try {
                val cache = appContainer.audioCache
                val keys = cache.keys.toSet()
                for (key in keys) {
                    try {
                        cache.removeResource(key)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w(TAG, "Failed to remove audio cache entry (${e::class.java.simpleName})")
                    }
                }
                clearedWithoutFatalError = true
                cache.cacheSpace.coerceAtLeast(0L)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to clear audio cache (${e::class.java.simpleName})")
                _uiState.value.audioCacheSizeBytes
            }
            _uiState.update { it.copy(audioCacheSizeBytes = newSizeBytes) }
            if (clearedWithoutFatalError) {
                _uiEvents.trySend(UiText.StringResource(R.string.settings_audio_cache_cleared_message))
            }
        }
    }

    /** Opens the confirmation dialog to download the entire server library. */
    fun openDownloadLibraryDialog() {
        val state = _uiState.value
        if (state.isSigningOut || state.isOfflineMode || state.hasActiveDownloads || state.isBuildingQueue) return
        _uiState.update { it.copy(isDownloadLibraryDialogOpen = true) }
    }

    /** Dismisses the confirmation dialog to download the entire server library. */
    fun dismissDownloadLibraryDialog() {
        _uiState.update { it.copy(isDownloadLibraryDialogOpen = false) }
    }

    /** Starts downloading the entire server library when online and no download batch is active. */
    fun confirmDownloadEntireLibrary() {
        val state = _uiState.value
        if (state.isSigningOut ||
            state.isOfflineMode ||
            state.hasActiveDownloads ||
            state.isBuildingQueue ||
            downloadLibraryJob?.isActive == true
        ) {
            _uiState.update { it.copy(isDownloadLibraryDialogOpen = false) }
            return
        }
        _uiState.update { it.copy(isDownloadLibraryDialogOpen = false) }
        downloadLibraryJob = viewModelScope.launch {
            try {
                downloadRepository.enqueueEntireLibrary()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to enqueue entire library (${e::class.java.simpleName})")
            }
        }
    }

    /** Disables strict offline mode when user confirms returning online. */
    fun turnOffOfflineMode() {
        if (_uiState.value.isSigningOut) return
        settingsRepository.setOfflineModeEnabled(false)
    }

    /** Shows sign-out confirmation dialog. */
    fun onSignOutClick() {
        if (_uiState.value.isSigningOut) return
        _uiState.update { it.copy(isSignOutDialogVisible = true) }
    }

    /** Dismisses sign-out confirmation dialog. */
    fun onDismissSignOutDialog() {
        if (_uiState.value.isSigningOut) return
        _uiState.update { it.copy(isSignOutDialogVisible = false) }
    }

    /** Resets all user settings and credentials, and executes callback to return to onboarding. */
    fun onConfirmSignOut(onLoggedOut: () -> Unit) {
        if (_uiState.value.isSigningOut || signOutJob?.isActive == true) return
        checkAdminRoleJob?.cancel()
        checkAdminRoleJob = null
        hasCheckedAdminRole = false
        _uiState.update {
            it.copy(
                isAdmin = false,
                isThemeBottomSheetOpen = false,
                isAccentColorBottomSheetOpen = false,
                isAudioCacheBottomSheetOpen = false,
                isDownloadLibraryDialogOpen = false,
                isSignOutDialogVisible = false,
                isSigningOut = true
            )
        }
        signOutJob = viewModelScope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                appContainer.clearSession()
                withContext(Dispatchers.Main.immediate) {
                    onLoggedOut()
                }
            }
        }
    }

    /** Loads saved credentials, cache stats, and SDK feature flags off the main thread. */
    @OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun loadSettings() {
        val isDynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        _uiState.update {
            it.copy(
                appVersion = BuildConfig.VERSION_NAME,
                isDynamicColorSupported = isDynamicSupported
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                credentialsRepository.ensureLoaded()
                settingsRepository.ensureLoaded()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to preload settings/credentials (${e::class.java.simpleName})")
            }
            val creds = try {
                credentialsRepository.getCredentials()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to load credentials (${e::class.java.simpleName})")
                null
            }
            val cacheSizeBytes = try {
                imageLoader.getCacheSizeBytes().coerceAtLeast(0L)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to compute image cache size (${e::class.java.simpleName})")
                0L
            }
            val audioCacheSizeBytes = try {
                appContainer.audioCache.cacheSpace.coerceAtLeast(0L)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to compute audio cache size (${e::class.java.simpleName})")
                0L
            }
            val loadedUsername = creds?.username ?: ""
            _uiState.update {
                it.copy(
                    username = loadedUsername,
                    serverUrl = creds?.serverUrl ?: "",
                    cacheSizeBytes = cacheSizeBytes,
                    audioCacheSizeBytes = audioCacheSizeBytes
                )
            }
            withContext(Dispatchers.Main.immediate) {
                checkAdminRoleIfNeeded(loadedUsername)
            }
        }
    }

    /**
     * Checks whether the currently authenticated user has administrator privileges on the server
     * when online, keeping [SettingsUiState.isAdmin] false when offline or if verification fails.
     * Must be invoked on the main thread so job and state-flag access stays single-thread confined.
     */
    private fun checkAdminRoleIfNeeded(username: String) {
        if (username.isBlank() ||
            hasCheckedAdminRole ||
            _uiState.value.isSigningOut ||
            settingsRepository.isOfflineModeEnabledSync() ||
            checkAdminRoleJob?.isActive == true
        ) {
            return
        }

        checkAdminRoleJob = viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync() || _uiState.value.isSigningOut) {
                return@launch
            }
            val client = appContainer.getAuthenticatedSubsonicClient() ?: return@launch
            val checkResult = try {
                withContext(Dispatchers.IO) {
                    when (val result = client.getUser(username)) {
                        is SubsonicResult.Success -> AdminRoleCheckResult(
                            isDefinitive = true,
                            isAdmin = result.data.user.adminRole
                        )

                        is SubsonicResult.Failure -> {
                            Log.w(TAG, "Failed to verify admin role (code=${result.error.code})")
                            val isAuthRejection = (result.error.code == SubsonicErrorCode.NOT_AUTHORIZED) ||
                                (result.error.code == SubsonicErrorCode.WRONG_CREDENTIALS) ||
                                (result.error.code == SubsonicErrorCode.WRONG_CREDENTIALS_LEGACY)
                            AdminRoleCheckResult(
                                isDefinitive = isAuthRejection,
                                isAdmin = false
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to verify admin role (${e::class.java.simpleName})")
                AdminRoleCheckResult(isDefinitive = false, isAdmin = false)
            }

            if (settingsRepository.isOfflineModeEnabledSync() || _uiState.value.isSigningOut) {
                return@launch
            }
            if (checkResult.isDefinitive) {
                hasCheckedAdminRole = true
            }
            _uiState.update { it.copy(isAdmin = checkResult.isAdmin) }
        }
    }

    /** Subscribes to reactive appearance, scrobbling, audio cache, download pause, and offline preference flows. */
    private fun observeSettingsPreferences() {
        viewModelScope.launch {
            val appearanceFlow = combine(
                settingsRepository.themeModeState,
                settingsRepository.isDynamicColorEnabledState,
                settingsRepository.accentColorState,
                settingsRepository.audioCacheSizeState
            ) { themeMode, isDynamicEnabled, accentColor, audioCacheSize ->
                AppearancePreferencesSnapshot(
                    themeMode = themeMode,
                    isDynamicColorEnabled = isDynamicEnabled,
                    accentColor = accentColor,
                    audioCacheSize = audioCacheSize
                )
            }
            val runtimeFlow = combine(
                settingsRepository.isScrobblingEnabledState,
                settingsRepository.isOfflineModeEnabledState,
                settingsRepository.isDownloadQueuePausedState
            ) { isScrobblingEnabled, isOffline, isQueuePaused ->
                RuntimePreferencesSnapshot(
                    isScrobblingEnabled = isScrobblingEnabled,
                    isOfflineMode = isOffline,
                    isDownloadQueuePaused = isQueuePaused
                )
            }
            var previousOfflineMode: Boolean? = null
            combine(appearanceFlow, runtimeFlow) { appearance, runtime ->
                SettingsPreferencesSnapshot(
                    themeMode = appearance.themeMode,
                    isDynamicColorEnabled = appearance.isDynamicColorEnabled,
                    accentColor = appearance.accentColor,
                    isScrobblingEnabled = runtime.isScrobblingEnabled,
                    audioCacheSize = appearance.audioCacheSize,
                    isOfflineMode = runtime.isOfflineMode,
                    isDownloadQueuePaused = runtime.isDownloadQueuePaused
                )
            }
                .distinctUntilChanged()
                .collect { prefs ->
                    val transitionedOnline = (previousOfflineMode == true) && !prefs.isOfflineMode
                    previousOfflineMode = prefs.isOfflineMode

                    if (prefs.isOfflineMode) {
                        checkAdminRoleJob?.cancel()
                        checkAdminRoleJob = null
                        hasCheckedAdminRole = false
                    }
                    _uiState.update {
                        it.copy(
                            themeMode = prefs.themeMode,
                            isDynamicColorEnabled = prefs.isDynamicColorEnabled,
                            accentColor = prefs.accentColor,
                            isScrobblingEnabled = prefs.isScrobblingEnabled,
                            audioCacheSize = prefs.audioCacheSize,
                            isOfflineMode = prefs.isOfflineMode,
                            isAdmin = !prefs.isOfflineMode && it.isAdmin,
                            isDownloadQueuePaused = prefs.isDownloadQueuePaused,
                            isDownloadLibraryDialogOpen = !prefs.isOfflineMode && it.isDownloadLibraryDialogOpen
                        )
                    }
                    if (transitionedOnline) {
                        checkAdminRoleIfNeeded(_uiState.value.username)
                    }
                }
        }
    }

    /** Observes downloaded songs from database to conditionally display storage UI. */
    private fun observeDownloadedContent() {
        viewModelScope.launch {
            appContainer.database.songDao().observeAllDownloadedSongs()
                .map { songs ->
                    songs.any { song ->
                        appContainer.offlineStorageManager.hasAudioFile(song.id, song.suffix)
                    }
                }
                .distinctUntilChanged()
                .flowOn(Dispatchers.IO)
                .collect { hasDownloaded ->
                    _uiState.update { it.copy(hasDownloadedSongs = hasDownloaded) }
                }
        }
    }

    /** Observes download queue construction and active tasks to update UI state. */
    private fun observeDownloadTasks() {
        viewModelScope.launch {
            combine(
                downloadRepository.isBuildingQueueState,
                downloadRepository.observeActiveTaskCount()
            ) { isBuilding, activeTaskCount ->
                Pair(isBuilding, activeTaskCount > 0)
            }
                .distinctUntilChanged()
                .collect { (isBuilding, hasActiveTasks) ->
                    _uiState.update {
                        it.copy(
                            isBuildingQueue = isBuilding,
                            hasActiveDownloads = isBuilding || hasActiveTasks
                        )
                    }
                }
        }
    }

    /** Outcome of checking administrator privileges against the Subsonic server. */
    private data class AdminRoleCheckResult(val isDefinitive: Boolean, val isAdmin: Boolean)

    /** Immutable snapshot of appearance and cache preferences from [SettingsRepository]. */
    private data class AppearancePreferencesSnapshot(
        val themeMode: AppThemeMode,
        val isDynamicColorEnabled: Boolean,
        val accentColor: AppAccentColor,
        val audioCacheSize: AudioCacheSize
    )

    /** Immutable snapshot of runtime behavioral and connectivity preferences from [SettingsRepository]. */
    private data class RuntimePreferencesSnapshot(
        val isScrobblingEnabled: Boolean,
        val isOfflineMode: Boolean,
        val isDownloadQueuePaused: Boolean
    )

    /** Consolidated immutable snapshot of reactive user preferences from [SettingsRepository]. */
    private data class SettingsPreferencesSnapshot(
        val themeMode: AppThemeMode,
        val isDynamicColorEnabled: Boolean,
        val accentColor: AppAccentColor,
        val isScrobblingEnabled: Boolean,
        val audioCacheSize: AudioCacheSize,
        val isOfflineMode: Boolean,
        val isDownloadQueuePaused: Boolean
    )

    companion object {
        private const val TAG = "SettingsViewModel"

        /**
         * Returns a [ViewModelProvider.Factory] for [SettingsViewModel].
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                SettingsViewModel(
                    appContainer = appContainer,
                    credentialsRepository = appContainer.credentialsRepository,
                    settingsRepository = appContainer.settingsRepository,
                    imageLoader = appContainer.imageLoader,
                    downloadRepository = appContainer.downloadRepository
                )
            }
        }
    }
}
