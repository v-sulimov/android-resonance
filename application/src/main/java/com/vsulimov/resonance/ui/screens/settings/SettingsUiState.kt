package com.vsulimov.resonance.ui.screens.settings

import androidx.compose.runtime.Immutable
import com.vsulimov.resonance.data.settings.AppAccentColor
import com.vsulimov.resonance.data.settings.AppThemeMode
import com.vsulimov.resonance.data.settings.AudioCacheSize

/**
 * Immutable UI State for the Settings Screen.
 *
 * @property username The currently logged-in username.
 * @property serverUrl The Subsonic server URL being used.
 * @property appVersion The application version string.
 * @property themeMode The chosen display theme mode.
 * @property isThemeBottomSheetOpen Whether the theme selection sheet is visible.
 * @property isDynamicColorSupported Whether Material You is supported by the device OS.
 * @property isDynamicColorEnabled Whether Material You dynamic colors are currently enabled.
 * @property accentColor The chosen accent color scheme (used if dynamic color is disabled).
 * @property isAccentColorBottomSheetOpen Whether the accent color selection sheet is visible.
 * @property isScrobblingEnabled Whether Subsonic scrobbling is currently enabled.
 * @property audioCacheSize The chosen LRU audio cache size limit.
 * @property isAudioCacheBottomSheetOpen Whether the audio cache size selection sheet is visible.
 * @property isOfflineMode Whether the app is currently in strict offline mode.
 * @property isAdmin Whether the currently authenticated user has Subsonic administrator privileges.
 * @property hasDownloadedSongs Whether there is at least one fully downloaded offline song.
 * @property isBuildingQueue Whether a download queue is actively being constructed.
 * @property hasActiveDownloads Whether there are active download tasks or queue building in progress.
 * @property isDownloadQueuePaused Whether active download queue processing is currently paused.
 * @property isDownloadLibraryDialogOpen Whether the download entire library confirmation dialog is visible.
 * @property cacheSizeBytes The current size in bytes of the cover art cache.
 * @property audioCacheSizeBytes The current size in bytes of the audio cache.
 * @property isSignOutDialogVisible Whether the sign-out confirmation dialog is visible.
 * @property isSigningOut Whether session sign-out teardown is currently in progress.
 */
@Immutable
data class SettingsUiState(
    val username: String = "",
    val serverUrl: String = "",
    val appVersion: String = "",

    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val isThemeBottomSheetOpen: Boolean = false,

    val isDynamicColorSupported: Boolean = false,
    val isDynamicColorEnabled: Boolean = true,

    val accentColor: AppAccentColor = AppAccentColor.VIOLET,
    val isAccentColorBottomSheetOpen: Boolean = false,

    val isScrobblingEnabled: Boolean = true,

    val audioCacheSize: AudioCacheSize = AudioCacheSize.MEDIUM,
    val isAudioCacheBottomSheetOpen: Boolean = false,

    val isOfflineMode: Boolean = false,
    val isAdmin: Boolean = false,
    val hasDownloadedSongs: Boolean = false,
    val isBuildingQueue: Boolean = false,
    val hasActiveDownloads: Boolean = false,
    val isDownloadQueuePaused: Boolean = false,
    val isDownloadLibraryDialogOpen: Boolean = false,

    val cacheSizeBytes: Long = 0L,
    val audioCacheSizeBytes: Long = 0L,

    val isSignOutDialogVisible: Boolean = false,
    val isSigningOut: Boolean = false
)
