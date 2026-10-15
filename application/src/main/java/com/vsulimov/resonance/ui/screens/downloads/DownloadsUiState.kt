package com.vsulimov.resonance.ui.screens.downloads

import androidx.compose.runtime.Immutable
import com.vsulimov.resonance.data.db.entity.DownloadTaskEntity
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import com.vsulimov.resonance.data.db.entity.OfflinePlaylistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity

/**
 * Filter tabs available on the Downloads & Storage Management Screen.
 */
enum class DownloadedTab {
    SONGS,
    ALBUMS,
    ARTISTS,
    PLAYLISTS
}

/** Sorting criteria options available for downloaded content management. */
enum class DownloadSortCriteria {
    SIZE_DESC,
    NAME_ASC,
    SONG_COUNT
}

/** Data item pairing a downloaded album entity with precalculated track count and byte size. */
@Immutable
data class DownloadedAlbumItem(val album: OfflineAlbumEntity, val songCount: Int, val totalBytes: Long)

/** Data item pairing a downloaded artist entity with precalculated album count, track count, and byte size. */
@Immutable
data class DownloadedArtistItem(
    val artist: OfflineArtistEntity,
    val albumCount: Int,
    val songCount: Int,
    val totalBytes: Long
)

/** Data item pairing a downloaded playlist entity with precalculated track count and byte size. */
@Immutable
data class DownloadedPlaylistItem(val playlist: OfflinePlaylistEntity, val songCount: Int, val totalBytes: Long)

/**
 * Target item selected for offline storage deletion.
 */
@Immutable
sealed interface DeleteTarget {
    /** Target song item for deletion. */
    @Immutable
    data class Song(val song: OfflineSongEntity) : DeleteTarget

    /** Target album collection for deletion. */
    @Immutable
    data class Album(val item: DownloadedAlbumItem) : DeleteTarget

    /** Target artist discography for deletion. */
    @Immutable
    data class Artist(val item: DownloadedArtistItem) : DeleteTarget

    /** Target playlist collection for deletion. */
    @Immutable
    data class Playlist(val item: DownloadedPlaylistItem) : DeleteTarget
}

/**
 * Data holder pairing a download task entity with its associated offline song metadata entity if present.
 *
 * @property task The download task entity.
 * @property song Associated song entity or null if unavailable.
 */
@Immutable
data class DownloadTaskWithSong(val task: DownloadTaskEntity, val song: OfflineSongEntity?)

/**
 * Consolidated status and progress model for active downloading operations.
 *
 * @property isBuildingQueue Whether the queue is currently being resolved and enqueued.
 * @property buildingQueueCount Enqueued item count so far during queue resolution.
 * @property totalActiveCount Total number of tasks currently in the download batch (QUEUED + DOWNLOADING + FAILED + DOWNLOADED), or estimated batch size while building the queue.
 * @property queuedTaskCount Count of remaining queued tasks (status QUEUED).
 * @property activeTaskIndex 1-based position of current downloading item out of total queue.
 * @property overallProgress Overall progress ratio (0f to 1f) across the entire download batch.
 * @property currentTask The task currently being downloaded (status DOWNLOADING), or the next QUEUED task when paused/idle, with its song metadata.
 * @property upcomingTasks Top upcoming queued tasks (limited to max 5 preview items).
 * @property failedTasks List of failed tasks (if any, max 5 preview items).
 * @property failedTaskCount Total number of failed tasks currently in the queue.
 */
@Immutable
data class ActiveDownloadProgress(
    val isBuildingQueue: Boolean = false,
    val buildingQueueCount: Int = 0,
    val totalActiveCount: Int = 0,
    val queuedTaskCount: Int = 0,
    val activeTaskIndex: Int = 0,
    val overallProgress: Float = 0f,
    val currentTask: DownloadTaskWithSong? = null,
    val upcomingTasks: List<DownloadTaskWithSong> = emptyList(),
    val failedTasks: List<DownloadTaskWithSong> = emptyList(),
    val failedTaskCount: Int = 0
)

/**
 * Immutable UI State model for the Downloads & Storage Management Screen.
 *
 * @property isOfflineMode Whether strict offline mode toggle is active.
 * @property isQueuePaused Whether the active download queue worker is currently paused.
 * @property audioStorageBytes Bytes used by offline audio tracks.
 * @property coversStorageBytes Bytes used by permanent offline cover art.
 * @property totalOfflineStorageBytes Combined offline storage usage in bytes.
 * @property freeDiskBytes Usable free internal disk space in bytes.
 * @property totalDiskBytes Total internal storage capacity in bytes.
 * @property hasActiveDownloads Whether the queue is building or has queued, active, or failed download tasks.
 * @property downloadedSongs List of downloaded [OfflineSongEntity] models.
 * @property downloadedAlbums List of downloaded [DownloadedAlbumItem] models.
 * @property downloadedArtists List of downloaded [DownloadedArtistItem] models.
 * @property downloadedPlaylists List of downloaded [DownloadedPlaylistItem] models.
 * @property filteredSongs Filtered and sorted [OfflineSongEntity] list for the Songs tab.
 * @property filteredAlbums Filtered and sorted [DownloadedAlbumItem] list for the Albums tab.
 * @property filteredArtists Filtered and sorted [DownloadedArtistItem] list for the Artists tab.
 * @property filteredPlaylists Filtered and sorted [DownloadedPlaylistItem] list for the Playlists tab.
 * @property songsByAlbumKey Precomputed map of album grouping key to sorted downloaded songs in that album.
 * @property albumsByArtistId Precomputed map of artist ID to sorted downloaded albums by that artist.
 * @property looseSongsByArtistId Precomputed map of artist ID to sorted downloaded tracks not covered by [albumsByArtistId].
 * @property selectedTab Currently active filter tab.
 * @property selectedSortCriteria Currently active sort criteria option.
 * @property searchQuery Active search filter query string.
 * @property expandedArtistIds Set of expanded artist IDs for drill-down hierarchy.
 * @property expandedAlbumIds Set of expanded album IDs for drill-down hierarchy.
 * @property isLibraryFullyDownloaded Whether the entire server library is already downloaded.
 * @property isDownloadLibraryDialogOpen Whether confirmation dialog for downloading entire library is open.
 * @property isRemoveAllDialogOpen Whether confirmation dialog for removing all downloads is open.
 * @property pendingDeleteTarget Target item selected for deletion confirmation or null.
 */
@Immutable
data class DownloadsUiState(
    val isOfflineMode: Boolean = false,
    val isQueuePaused: Boolean = false,
    val audioStorageBytes: Long = 0L,
    val coversStorageBytes: Long = 0L,
    val totalOfflineStorageBytes: Long = 0L,
    val freeDiskBytes: Long = 0L,
    val totalDiskBytes: Long = 0L,
    val hasActiveDownloads: Boolean = false,
    val downloadedSongs: List<OfflineSongEntity> = emptyList(),
    val downloadedAlbums: List<DownloadedAlbumItem> = emptyList(),
    val downloadedArtists: List<DownloadedArtistItem> = emptyList(),
    val downloadedPlaylists: List<DownloadedPlaylistItem> = emptyList(),
    val filteredSongs: List<OfflineSongEntity> = emptyList(),
    val filteredAlbums: List<DownloadedAlbumItem> = emptyList(),
    val filteredArtists: List<DownloadedArtistItem> = emptyList(),
    val filteredPlaylists: List<DownloadedPlaylistItem> = emptyList(),
    val songsByAlbumKey: Map<String, List<OfflineSongEntity>> = emptyMap(),
    val albumsByArtistId: Map<String, List<DownloadedAlbumItem>> = emptyMap(),
    val looseSongsByArtistId: Map<String, List<OfflineSongEntity>> = emptyMap(),
    val selectedTab: DownloadedTab = DownloadedTab.ARTISTS,
    val selectedSortCriteria: DownloadSortCriteria = DownloadSortCriteria.SIZE_DESC,
    val searchQuery: String = "",
    val expandedArtistIds: Set<String> = emptySet(),
    val expandedAlbumIds: Set<String> = emptySet(),
    val isLibraryFullyDownloaded: Boolean = false,
    val isDownloadLibraryDialogOpen: Boolean = false,
    val isRemoveAllDialogOpen: Boolean = false,
    val pendingDeleteTarget: DeleteTarget? = null
)
