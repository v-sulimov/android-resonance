package com.vsulimov.resonance.domain.repository

import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import kotlinx.coroutines.flow.Flow

/**
 * Repository interface providing reactive offline queries over strictly downloaded playable content in Room.
 */
interface OfflineRepository {

    /**
     * Observes all offline albums containing at least one downloaded song, sorted by name,
     * with track counts and durations computed strictly from downloaded tracks.
     *
     * @return [Flow] emitting list of playable [Album] models.
     */
    fun observeAllAlbums(): Flow<List<Album>>

    /**
     * Searches offline playable albums matching [query] case-insensitively by album title or artist name.
     *
     * @param query Search query string. Blank queries emit an empty list.
     * @return [Flow] emitting list of matching playable [Album] models.
     */
    fun searchAlbums(query: String): Flow<List<Album>>

    /**
     * Observes an offline album and its downloaded tracks by album ID.
     * Emits `null` when [albumId] is blank or no downloaded songs exist for the album.
     *
     * @param albumId Target album ID (including synthetic `name_`-prefixed IDs).
     * @return [Flow] emitting [Album] model with downloaded songs, or `null`.
     */
    fun observeAlbumDetails(albumId: String): Flow<Album?>

    /**
     * Observes all offline artists associated with at least one downloaded song or album,
     * sorted by name with album counts reflecting downloaded albums.
     *
     * @return [Flow] emitting list of playable [Artist] models.
     */
    fun observeAllArtists(): Flow<List<Artist>>

    /**
     * Searches offline playable artists matching [query] case-insensitively by artist name.
     *
     * @param query Search query string. Blank queries emit an empty list.
     * @return [Flow] emitting list of matching playable [Artist] models.
     */
    fun searchArtists(query: String): Flow<List<Artist>>

    /**
     * Observes an offline artist and their downloaded albums by artist ID.
     * Emits `null` when [artistId] is blank or no downloaded albums or tracks exist for the artist.
     *
     * @param artistId Target artist ID (including synthetic `name_`-prefixed IDs).
     * @return [Flow] emitting [Artist] model with downloaded albums, or `null`.
     */
    fun observeArtistDetails(artistId: String): Flow<Artist?>

    /**
     * Observes all offline playlists containing at least one downloaded song, sorted by name,
     * with track counts and durations computed strictly from downloaded tracks.
     *
     * @return [Flow] emitting list of playable [Playlist] models.
     */
    fun observeAllPlaylists(): Flow<List<Playlist>>

    /**
     * Performs incremental background synchronization of playlist metadata and cross-references
     * when offline mode is disabled.
     *
     * @param getClient Provider function returning an authenticated [SubsonicClient].
     */
    suspend fun syncPlaylistsGraph(getClient: () -> SubsonicClient?)

    /**
     * Observes all starred/favorited songs that are downloaded on disk.
     *
     * @return [Flow] emitting list of starred downloaded [Child] models.
     */
    fun observeStarredSongs(): Flow<List<Child>>

    /**
     * Observes all starred/favorited albums containing at least one downloaded song,
     * with track counts and durations computed strictly from downloaded tracks.
     *
     * @return [Flow] emitting list of starred playable [Album] models.
     */
    fun observeStarredAlbums(): Flow<List<Album>>

    /**
     * Observes all starred/favorited artists associated with at least one downloaded song or album,
     * with album counts reflecting downloaded albums.
     *
     * @return [Flow] emitting list of starred playable [Artist] models.
     */
    fun observeStarredArtists(): Flow<List<Artist>>

    /**
     * Searches downloaded songs matching [query] case-insensitively by title, artist, or album.
     *
     * @param query Search query string. Blank queries emit an empty list.
     * @return [Flow] emitting list of matching downloaded [Child] models.
     */
    fun searchSongs(query: String): Flow<List<Child>>

    /**
     * Observes all downloaded songs on disk sorted alphabetically by title.
     *
     * @return [Flow] emitting list of downloaded [Child] models.
     */
    fun observeAllDownloadedSongs(): Flow<List<Child>>

    /**
     * Observes set of all downloaded song IDs in real time.
     *
     * @return [Flow] emitting set of downloaded song IDs.
     */
    fun observeAllDownloadedSongIds(): Flow<Set<String>>

    /**
     * Observes set of downloaded song IDs matching a target list of song IDs in real time.
     *
     * @param songIds Target song ID list filter.
     * @return [Flow] emitting set of downloaded song IDs from target list.
     */
    fun observeDownloadedSongIdsForSongs(songIds: List<String>): Flow<Set<String>>
}
