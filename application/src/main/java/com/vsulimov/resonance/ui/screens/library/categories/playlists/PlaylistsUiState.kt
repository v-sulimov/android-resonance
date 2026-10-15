package com.vsulimov.resonance.ui.screens.library.categories.playlists

import androidx.compose.runtime.Immutable
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.ui.components.SortOption

/**
 * Sorting criteria for the Playlists screen.
 */
enum class PlaylistSortCriteria {
    /** Sort by playlist name alphabetically. */
    NAME,

    /** Sort by the number of tracks in the playlist. */
    SONG_COUNT,

    /** Sort by the total playlist duration in seconds. */
    DURATION
}

/**
 * Available sorting options for the Playlists category.
 */
val PLAYLIST_SORT_OPTIONS = listOf(
    SortOption(PlaylistSortCriteria.NAME, R.string.sort_name),
    SortOption(PlaylistSortCriteria.SONG_COUNT, R.string.sort_song_count),
    SortOption(PlaylistSortCriteria.DURATION, R.string.sort_duration)
)

/**
 * Immutable UI state for the Playlists Category Screen.
 *
 * @property isLoading Indicates whether playlist data is currently being fetched.
 * @property isOfflineMode Indicates whether strict offline mode is currently active.
 * @property isDownloadQueuePaused Indicates whether the offline download queue is paused.
 * @property filteredPlaylists Computed list of playlists after filtering and sorting.
 * @property searchQuery Active search query string.
 * @property isSearchActive Whether search input mode is active.
 * @property selectedSort Active sort option.
 * @property isSortAscending Sort direction flag (true for ascending, false for descending).
 * @property isSortSheetOpen Whether the sort bottom sheet is currently open.
 * @property isCreatePlaylistDialogOpen Whether the create playlist dialog is currently open.
 * @property isCreatingPlaylist Whether a playlist creation request is currently in progress.
 * @property isGridMode Active layout view mode (true for grid, false for list).
 * @property error Localized [UiText] error representation if data fetching failed, or null if successful.
 */
@Immutable
data class PlaylistsUiState(
    val isLoading: Boolean = true,
    val isOfflineMode: Boolean = false,
    val isDownloadQueuePaused: Boolean = false,
    val filteredPlaylists: List<Playlist> = emptyList(),
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val selectedSort: SortOption<PlaylistSortCriteria> = PLAYLIST_SORT_OPTIONS.first(),
    val isSortAscending: Boolean = true,
    val isSortSheetOpen: Boolean = false,
    val isCreatePlaylistDialogOpen: Boolean = false,
    val isCreatingPlaylist: Boolean = false,
    val isGridMode: Boolean = false,
    val error: UiText? = null
)
