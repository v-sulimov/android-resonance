package com.vsulimov.resonance.ui.screens.serverscan

import androidx.compose.runtime.Immutable
import com.vsulimov.resonance.core.ui.UiText

/**
 * Immutable UI state for the Server Library Scan screen.
 *
 * @property isLoading Whether the initial scan status fetch is in progress.
 * @property isRefreshing Whether a manual status refresh is currently running over visible content.
 * @property isScanning Whether the Subsonic server reports an active media library scan.
 * @property scannedCount Number of media files reported by the server, or null when unavailable.
 * @property isStartingScan Whether a `startScan` request is currently in flight.
 * @property hasCompletedScanInSession Whether a scan completed while viewing this screen.
 * @property isOfflineMode Whether strict offline mode is currently active.
 * @property error Localized error description displayed when status cannot be loaded.
 */
@Immutable
data class ServerScanUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isScanning: Boolean = false,
    val scannedCount: Long? = null,
    val isStartingScan: Boolean = false,
    val hasCompletedScanInSession: Boolean = false,
    val isOfflineMode: Boolean = false,
    val error: UiText? = null
)
