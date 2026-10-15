package com.vsulimov.resonance.ui.screens.library

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.vsulimov.resonance.ui.navigation.Screen

/**
 * Identifies the different category navigation targets within the Library screen.
 */
enum class LibraryCategoryId {
    /** Target for Artists category. */
    ARTISTS,

    /** Target for Albums category. */
    ALBUMS,

    /** Target for Playlists category. */
    PLAYLISTS,

    /** Target for Favorites category. */
    FAVORITES,

    /** Target for Downloads category. */
    DOWNLOADS
}

/**
 * Data model representing a single library category navigation card.
 *
 * @property id The unique identifier for the category.
 * @property titleResId The string resource ID for the category title.
 * @property descriptionResId The string resource ID for the category description.
 * @property icon The Material Vector icon associated with the category.
 * @property destination The typed navigation destination associated with this category.
 * @property isAccent Whether this card should be visually highlighted with an accent container color.
 */
@Immutable
data class LibraryCategory(
    val id: LibraryCategoryId,
    @StringRes val titleResId: Int,
    @StringRes val descriptionResId: Int,
    val icon: ImageVector,
    val destination: Screen,
    val isAccent: Boolean = false
)

/**
 * Immutable UI state model for the Library Screen.
 *
 * @property isOfflineMode Whether strict offline mode is active.
 * @property categories The list of library categories to display as navigation cards.
 */
@Immutable
data class LibraryUiState(val isOfflineMode: Boolean = false, val categories: List<LibraryCategory> = emptyList())
