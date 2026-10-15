package com.vsulimov.resonance.ui.screens.details.playlist

import androidx.compose.runtime.Immutable
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.resonance.core.ui.UiText

/**
 * Immutable UI state for the Playlist Details Screen.
 *
 * @property isLoading Indicates whether playlist details are currently being loaded.
 * @property playlist Detailed playlist information and track entries when loaded successfully.
 * @property error Localized [UiText] error representation if data fetching failed, or null.
 * @property isOfflineMode Indicates whether strict offline mode is currently active.
 * @property isDownloadQueuePaused Indicates whether background download queue processing is paused.
 * @property isGeneratingInstantMix True while an Instant Mix queue is being fetched from the server.
 * @property isSyncingPlaylists True while playlist metadata is synchronizing for the Add-to-Playlist sheet.
 * @property isCreatePlaylistDialogOpen True when the create-playlist dialog is currently visible.
 * @property isCreatingPlaylist True while a new playlist creation request is in progress.
 * @property isDeletingPlaylist True while a server playlist deletion request is in progress.
 */
@Immutable
data class PlaylistDetailsUiState(
    val isLoading: Boolean = true,
    val playlist: Playlist? = null,
    val error: UiText? = null,
    val isOfflineMode: Boolean = false,
    val isDownloadQueuePaused: Boolean = false,
    val isGeneratingInstantMix: Boolean = false,
    val isSyncingPlaylists: Boolean = false,
    val isCreatePlaylistDialogOpen: Boolean = false,
    val isCreatingPlaylist: Boolean = false,
    val isDeletingPlaylist: Boolean = false
)

/**
 * One-shot UI events emitted by [PlaylistDetailsViewModel] to [PlaylistDetailsScreen].
 */
sealed interface PlaylistDetailsEvent {
    /**
     * Requests displaying a localized snackbar [message].
     *
     * @property message Localized [UiText] to display.
     */
    data class ShowSnackbar(val message: UiText) : PlaylistDetailsEvent

    /**
     * Signals that the current playlist was deleted and the screen should navigate back.
     */
    data object NavigateBack : PlaylistDetailsEvent
}
