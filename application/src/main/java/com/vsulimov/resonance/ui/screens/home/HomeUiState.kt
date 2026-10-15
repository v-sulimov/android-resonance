package com.vsulimov.resonance.ui.screens.home

import androidx.compose.runtime.Immutable
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.data.db.DownloadStatus

/**
 * Immutable UI state representing the Home screen carousels, connectivity mode, and status flags.
 *
 * @property username Current authenticated Subsonic username shown in the personalized greeting.
 * @property isLoading True while initial home data is being loaded.
 * @property isRefreshing True while a user-initiated pull-to-refresh is in progress.
 * @property isOfflineMode True when strict offline mode is active.
 * @property recentlyAdded Albums shown in the "Recently Added" carousel.
 * @property recentlyPlayed Albums shown in the "Recently Played" carousel.
 * @property mostPlayed Albums shown in the "Most Played" carousel.
 * @property randomAlbums Albums shown in the "Discover" / random carousel.
 * @property starredAlbums Albums shown in the "Favorites" carousel.
 * @property hasActiveDownloads True when downloads are queued, active, or being resolved.
 * @property isDownloadQueuePaused True when the download queue worker is paused.
 * @property error Localized full-screen error state when initial loading fails.
 */
@Immutable
data class HomeUiState(
    val username: String = "",
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isOfflineMode: Boolean = false,
    val recentlyAdded: List<Album> = emptyList(),
    val recentlyPlayed: List<Album> = emptyList(),
    val mostPlayed: List<Album> = emptyList(),
    val randomAlbums: List<Album> = emptyList(),
    val starredAlbums: List<Album> = emptyList(),
    val hasActiveDownloads: Boolean = false,
    val isDownloadQueuePaused: Boolean = false,
    val error: UiText? = null
)

/**
 * Time-of-day buckets used to select the localized Home screen greeting.
 */
enum class TimeOfDay {
    /** Morning hours. */
    MORNING,

    /** Afternoon hours. */
    AFTERNOON,

    /** Evening hours. */
    EVENING,

    /** Night hours. */
    NIGHT
}

/**
 * Immutable download status bundle for an album displayed on the Home screen.
 *
 * @property status Composite [DownloadStatus] across the album's known tracks.
 * @property hasDownloadedOrActiveSongs True when at least one track is downloaded, queued, or actively downloading.
 */
@Immutable
data class AlbumDownloadState(
    val status: DownloadStatus = DownloadStatus.NOT_DOWNLOADED,
    val hasDownloadedOrActiveSongs: Boolean = false
)
