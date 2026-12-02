package com.vsulimov.resonance.ui.navigation

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.vsulimov.resonance.R

private const val ROUTE_ALBUM_PREFIX = "album"
private const val ROUTE_ARTIST_PREFIX = "artist"
private const val ROUTE_PLAYLIST_PREFIX = "playlist"
private const val ROUTE_LIBRARY_PREFIX = "library"
private const val ROUTE_DOWNLOADS_PREFIX = "downloads"
private const val ROUTE_SETTINGS_PREFIX = "settings"
private const val ARG_NAME_ALBUM_ID = "albumId"
private const val ARG_NAME_ARTIST_ID = "artistId"
private const val ARG_NAME_PLAYLIST_ID = "playlistId"

/**
 * Defines the navigation destinations available in the main application shell.
 *
 * @property route The unique route pattern or path for the Navigation Component.
 */
@Immutable
sealed class Screen(val route: String) {

    /**
     * Navigation destination represented as a top-level item in the persistent bottom navigation bar.
     *
     * @property titleResId The string resource ID for the navigation item label.
     * @property icon The Material vector icon displayed in the navigation bar.
     */
    @Immutable
    sealed class BottomNavScreen(route: String, @StringRes val titleResId: Int, val icon: ImageVector) : Screen(route)

    /** Top-level Home destination. */
    data object Home : BottomNavScreen("home", R.string.nav_home, Icons.Default.Home)

    /** Top-level Library hub destination. */
    data object Library : BottomNavScreen(ROUTE_LIBRARY_PREFIX, R.string.nav_library, Icons.Default.LibraryMusic)

    /** Top-level Search destination. */
    data object Search : BottomNavScreen("search", R.string.nav_search, Icons.Default.Search)

    /** Library category destination listing albums. */
    data object Albums : Screen("$ROUTE_LIBRARY_PREFIX/albums")

    /** Library category destination listing artists. */
    data object Artists : Screen("$ROUTE_LIBRARY_PREFIX/artists")

    /** Library category destination listing playlists. */
    data object Playlists : Screen("$ROUTE_LIBRARY_PREFIX/playlists")

    /** Library category destination listing starred favorites. */
    data object Favorites : Screen("$ROUTE_LIBRARY_PREFIX/favorites")

    /** Offline & Downloads status and storage overview destination. */
    data object Downloads : Screen(ROUTE_DOWNLOADS_PREFIX)

    /** Detailed offline downloads management destination. */
    data object ManageDownloads : Screen("$ROUTE_DOWNLOADS_PREFIX/manage")

    /** Application settings destination. */
    data object Settings : Screen(ROUTE_SETTINGS_PREFIX)

    /** Administrator server library scan destination. */
    data object ServerScan : Screen("$ROUTE_SETTINGS_PREFIX/server_scan")

    /** Album details destination requiring an encoded album ID argument. */
    data object AlbumDetails : Screen("$ROUTE_ALBUM_PREFIX/{$ARG_NAME_ALBUM_ID}") {
        /** Navigation argument key for the album identifier. */
        const val ARG_ALBUM_ID = ARG_NAME_ALBUM_ID

        /**
         * Builds a concrete navigation route for the given [albumId].
         *
         * @param albumId The Subsonic album identifier.
         * @return The URI-encoded route string.
         */
        fun createRoute(albumId: String): String = "$ROUTE_ALBUM_PREFIX/${Uri.encode(albumId)}"
    }

    /** Artist details destination requiring an encoded artist ID argument. */
    data object ArtistDetails : Screen("$ROUTE_ARTIST_PREFIX/{$ARG_NAME_ARTIST_ID}") {
        /** Navigation argument key for the artist identifier. */
        const val ARG_ARTIST_ID = ARG_NAME_ARTIST_ID

        /**
         * Builds a concrete navigation route for the given [artistId].
         *
         * @param artistId The Subsonic artist identifier.
         * @return The URI-encoded route string.
         */
        fun createRoute(artistId: String): String = "$ROUTE_ARTIST_PREFIX/${Uri.encode(artistId)}"
    }

    /** Playlist details destination requiring an encoded playlist ID argument. */
    data object PlaylistDetails : Screen("$ROUTE_PLAYLIST_PREFIX/{$ARG_NAME_PLAYLIST_ID}") {
        /** Navigation argument key for the playlist identifier. */
        const val ARG_PLAYLIST_ID = ARG_NAME_PLAYLIST_ID

        /**
         * Builds a concrete navigation route for the given [playlistId].
         *
         * @param playlistId The Subsonic playlist identifier.
         * @return The URI-encoded route string.
         */
        fun createRoute(playlistId: String): String = "$ROUTE_PLAYLIST_PREFIX/${Uri.encode(playlistId)}"
    }

    /** Shared navigation metadata collections. */
    companion object {
        /** Ordered list of destinations shown in the bottom navigation bar. */
        val bottomNavItems: List<BottomNavScreen> by lazy { listOf(Home, Library, Search) }
    }
}
