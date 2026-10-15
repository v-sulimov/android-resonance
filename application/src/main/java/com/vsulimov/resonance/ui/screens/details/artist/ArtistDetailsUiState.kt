package com.vsulimov.resonance.ui.screens.details.artist

import androidx.compose.runtime.Immutable
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.resonance.core.ui.UiText

/**
 * Immutable UI state for the Artist Details Screen.
 *
 * @property isLoading Indicates whether artist details are currently being loaded.
 * @property isActionLoading Indicates whether a background action (e.g. fetching artist tracks or radio mix) is in progress.
 * @property actionLoadingMessage Localized [UiText] message for the active background loading action, or null.
 * @property artist Detailed artist profile and discography of albums when loaded successfully.
 * @property error Localized [UiText] error representation if data fetching failed, or null.
 * @property isOfflineMode Indicates whether strict offline mode is currently active.
 * @property isDownloadQueuePaused Indicates whether background download queue processing is paused.
 */
@Immutable
data class ArtistDetailsUiState(
    val isLoading: Boolean = true,
    val isActionLoading: Boolean = false,
    val actionLoadingMessage: UiText? = null,
    val artist: Artist? = null,
    val error: UiText? = null,
    val isOfflineMode: Boolean = false,
    val isDownloadQueuePaused: Boolean = false
)
