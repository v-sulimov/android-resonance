package com.vsulimov.resonance.domain.repository

import com.vsulimov.libsubsonic.data.response.playlists.DeletePlaylistResponse
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.libsubsonic.data.response.playlists.PlaylistResponse
import com.vsulimov.libsubsonic.data.response.playlists.UpdatePlaylistResponse
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import kotlinx.coroutines.flow.Flow

/**
 * Repository interface for managing playlist creation, updates, deletion, and reactive observation.
 */
interface PlaylistsRepository {

    /**
     * Observes user playlists reactively.
     *
     * @param isOfflineMode If true, strictly emits playlists containing downloaded tracks.
     * @return [Flow] emitting list of [Playlist] models.
     */
    fun observePlaylists(isOfflineMode: Boolean): Flow<List<Playlist>>

    /**
     * Observes detailed playlist metadata and its track entries reactively.
     *
     * @param playlistId Target playlist ID.
     * @param isOfflineMode If true, strictly emits downloaded tracks within the playlist.
     * @return [Flow] emitting [Playlist] model or null.
     */
    fun observePlaylistDetails(playlistId: String, isOfflineMode: Boolean): Flow<Playlist?>

    /**
     * Observes set of playlist IDs containing a specific song ID.
     *
     * @param songId Target song unique ID.
     * @return [Flow] emitting set of containing playlist IDs.
     */
    fun observePlaylistIdsContainingSong(songId: String): Flow<Set<String>>

    /**
     * Fetches user playlists from Subsonic server and updates local Room database cache.
     *
     * @return [SubsonicResult] containing list of [Playlist] models.
     */
    suspend fun refreshPlaylists(): SubsonicResult<List<Playlist>>

    /**
     * Fetches detailed metadata and track entries for a single playlist from the Subsonic server
     * and atomically syncs the result into the local Room database cache.
     *
     * @param playlistId Target playlist ID.
     * @return [SubsonicResult] containing the fetched [Playlist] if successful.
     */
    suspend fun refreshPlaylistDetails(playlistId: String): SubsonicResult<Playlist>

    /**
     * Creates a new playlist on the Subsonic server and syncs the result to local database.
     *
     * @param name Name for the new playlist.
     * @param songIds Optional list of initial song IDs to include in the playlist.
     * @return [SubsonicResult] containing [PlaylistResponse] if successful.
     */
    suspend fun createPlaylist(name: String, songIds: List<String> = emptyList()): SubsonicResult<PlaylistResponse>

    /**
     * Adds a song to an existing playlist on the Subsonic server and syncs local metadata.
     *
     * @param playlistId Target playlist ID.
     * @param songId Song ID to append to the playlist.
     * @return [SubsonicResult] containing [UpdatePlaylistResponse] if successful.
     */
    suspend fun addSongToPlaylist(playlistId: String, songId: String): SubsonicResult<UpdatePlaylistResponse>

    /**
     * Removes a song occurrence (or all occurrences if [songIndex] is null) from a playlist on
     * the Subsonic server and updates the local cache.
     *
     * @param playlistId Target playlist ID.
     * @param songId Target song ID to remove.
     * @param songIndex Optional 0-based position of the specific track occurrence to remove;
     *   when null, all occurrences matching [songId] are removed.
     * @return [SubsonicResult] containing [UpdatePlaylistResponse] if successful.
     */
    suspend fun removeSongFromPlaylist(
        playlistId: String,
        songId: String,
        songIndex: Int? = null
    ): SubsonicResult<UpdatePlaylistResponse>

    /**
     * Deletes a playlist from the Subsonic server and removes its entity and cross-references from local database.
     *
     * @param playlistId Target playlist ID to delete.
     * @return [SubsonicResult] containing [DeletePlaylistResponse] if successful.
     */
    suspend fun deletePlaylist(playlistId: String): SubsonicResult<DeletePlaylistResponse>
}
