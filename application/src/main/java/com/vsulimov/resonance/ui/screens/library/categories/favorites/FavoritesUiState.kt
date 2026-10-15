package com.vsulimov.resonance.ui.screens.library.categories.favorites

import androidx.compose.runtime.Immutable
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.ui.components.SortOption

/**
 * Filter selection modes for the Favorites Category Screen.
 */
enum class FavoritesFilter {
    /** Show all favorited items (songs, albums, artists). */
    ALL,

    /** Show only favorited songs. */
    SONGS,

    /** Show only favorited albums. */
    ALBUMS,

    /** Show only favorited artists. */
    ARTISTS
}

/**
 * Sorting criteria for the Favorites screen.
 */
enum class FavoritesSortCriteria {
    /** Sort items alphabetically by their name/title. */
    NAME,

    /** Sort items alphabetically by their associated artist name. */
    ARTIST
}

/**
 * Available sorting options for the Favorites category.
 */
val FAVORITES_SORT_OPTIONS = listOf(
    SortOption(FavoritesSortCriteria.NAME, R.string.sort_name),
    SortOption(FavoritesSortCriteria.ARTIST, R.string.sort_artist)
)

/**
 * Immutable UI state for the Favorites Category Screen.
 *
 * @property isLoading Indicates whether starred data is currently being fetched.
 * @property isOfflineMode Indicates whether strict offline mode is currently active.
 * @property isDownloadQueuePaused Indicates whether the offline download queue is paused.
 * @property selectedFilter Active filter option.
 * @property starredSongs List of starred song tracks.
 * @property starredAlbums List of starred albums.
 * @property starredArtists List of starred artists.
 * @property filteredSongs Filtered & sorted starred songs.
 * @property filteredAlbums Filtered & sorted starred albums.
 * @property filteredArtists Filtered & sorted starred artists.
 * @property searchQuery Active search query string.
 * @property isSearchActive Whether search input mode is active.
 * @property selectedSort Active sort option.
 * @property isSortAscending Sort direction flag (true for ascending, false for descending).
 * @property isSortSheetOpen Whether the sort bottom sheet is currently open.
 * @property isGeneratingInstantMix Whether an instant mix queue is currently being fetched.
 * @property isSyncingPlaylists Whether playlist metadata is currently being synced.
 * @property isCreatePlaylistDialogOpen Whether the create playlist dialog is currently open.
 * @property isCreatingPlaylist Whether a new playlist creation request is currently in progress.
 * @property error Localized [UiText] error representation if data fetching failed, or null if successful.
 */
@Immutable
data class FavoritesUiState(
    val isLoading: Boolean = true,
    val isOfflineMode: Boolean = false,
    val isDownloadQueuePaused: Boolean = false,
    val selectedFilter: FavoritesFilter = FavoritesFilter.ALL,
    val starredSongs: List<Child> = emptyList(),
    val starredAlbums: List<Album> = emptyList(),
    val starredArtists: List<Artist> = emptyList(),
    val filteredSongs: List<Child> = emptyList(),
    val filteredAlbums: List<Album> = emptyList(),
    val filteredArtists: List<Artist> = emptyList(),
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val selectedSort: SortOption<FavoritesSortCriteria> = FAVORITES_SORT_OPTIONS.first(),
    val isSortAscending: Boolean = true,
    val isSortSheetOpen: Boolean = false,
    val isGeneratingInstantMix: Boolean = false,
    val isSyncingPlaylists: Boolean = false,
    val isCreatePlaylistDialogOpen: Boolean = false,
    val isCreatingPlaylist: Boolean = false,
    val error: UiText? = null
)
