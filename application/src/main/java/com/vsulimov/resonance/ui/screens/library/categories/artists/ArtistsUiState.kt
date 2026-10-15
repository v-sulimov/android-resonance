package com.vsulimov.resonance.ui.screens.library.categories.artists

import androidx.compose.runtime.Immutable
import com.vsulimov.libsubsonic.data.response.browsing.ArtistIndex
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.ui.components.SortOption

/**
 * Sorting criteria for the Artists screen.
 */
enum class ArtistSortCriteria {
    /** Sort by artist name alphabetically. */
    NAME,

    /** Sort by the number of albums the artist has. */
    ALBUM_COUNT
}

/**
 * Available sorting options for the Artists category.
 */
val ARTIST_SORT_OPTIONS = listOf(
    SortOption(ArtistSortCriteria.NAME, R.string.sort_name),
    SortOption(ArtistSortCriteria.ALBUM_COUNT, R.string.sort_album_count)
)

/**
 * Immutable UI state for the Artists Category Screen.
 *
 * @property isLoading Indicates whether artist data is currently being fetched.
 * @property isOfflineMode Indicates whether strict offline mode is currently active.
 * @property isDownloadQueuePaused Indicates whether the offline download queue is paused.
 * @property filteredArtistIndexes Computed artist index groupings after filtering and sorting.
 * @property searchQuery Active search query string.
 * @property isSearchActive Whether search input mode is active.
 * @property selectedSort Active sort option.
 * @property isSortAscending Sort direction flag (true for ascending, false for descending).
 * @property isSortSheetOpen Whether the sort bottom sheet is currently open.
 * @property error Localized [UiText] error representation if data fetching failed, or null if successful.
 */
@Immutable
data class ArtistsUiState(
    val isLoading: Boolean = true,
    val isOfflineMode: Boolean = false,
    val isDownloadQueuePaused: Boolean = false,
    val filteredArtistIndexes: List<ArtistIndex> = emptyList(),
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val selectedSort: SortOption<ArtistSortCriteria> = ARTIST_SORT_OPTIONS.first(),
    val isSortAscending: Boolean = true,
    val isSortSheetOpen: Boolean = false,
    val error: UiText? = null
)
