package com.vsulimov.resonance.data.utils

import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Utility for fetching and resolving artist details with discography fallback mechanisms
 * for servers where `getArtist` omits compilation/track-artist albums.
 */
object SubsonicArtistResolver {

    /** Number of artist records requested during the search fallback (0 skips unused artist results). */
    private const val SEARCH_FALLBACK_ARTIST_COUNT = 0

    /** Maximum number of albums requested during the search fallback. */
    private const val SEARCH_FALLBACK_ALBUM_COUNT = 50

    /** Maximum number of songs requested during the search fallback. */
    private const val SEARCH_FALLBACK_SONG_COUNT = 50

    /** Media type tag identifying album entries returned inside music directories. */
    private const val MEDIA_TYPE_ALBUM = "album"

    /** ID prefix used when grouping songs that lack a server-assigned album ID. */
    private const val SYNTHETIC_ALBUM_ID_PREFIX = "name_"

    /** Fallback key segment used when grouping songs that also lack an album title. */
    private const val UNKNOWN_ALBUM_KEY = "unknown"

    /**
     * Fetches artist details using `getArtist`, falling back to `getMusicDirectory` and `search`
     * if the returned album list is empty.
     *
     * @param client The authenticated [SubsonicClient].
     * @param artistId Unique ID of the target artist.
     * @return [SubsonicResult] containing the resolved [Artist].
     */
    suspend fun getArtistWithFallback(client: SubsonicClient, artistId: String): SubsonicResult<Artist> =
        withContext(Dispatchers.IO) {
            val artist = when (val result = client.getArtist(artistId)) {
                is SubsonicResult.Success -> result.data.artist
                is SubsonicResult.Failure -> return@withContext SubsonicResult.Failure(result.error)
            }

            if (artist.albums.isNotEmpty()) {
                return@withContext SubsonicResult.Success(artist)
            }

            if (artistId.isNotBlank()) {
                try {
                    val dirResult = client.getMusicDirectory(artistId)
                    if (dirResult is SubsonicResult.Success) {
                        val extractedAlbums = extractAlbumsFromChildren(
                            children = dirResult.data.directory.children,
                            artist = artist
                        )
                        if (extractedAlbums.isNotEmpty()) {
                            val resolvedArtist = artist.copy(
                                albums = extractedAlbums,
                                albumCount = maxOf(artist.albumCount, extractedAlbums.size)
                            )
                            return@withContext SubsonicResult.Success(resolvedArtist)
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
            }

            val normalizedArtistName = artist.name.trim()
            if (normalizedArtistName.isNotEmpty()) {
                try {
                    val searchResult = client.search(
                        query = normalizedArtistName,
                        artistCount = SEARCH_FALLBACK_ARTIST_COUNT,
                        albumCount = SEARCH_FALLBACK_ALBUM_COUNT,
                        songCount = SEARCH_FALLBACK_SONG_COUNT
                    )
                    if (searchResult is SubsonicResult.Success) {
                        val matchingSearchAlbums = searchResult.data.albums.filter { album ->
                            album.id.isNotBlank() && album.matchesArtist(artist.id, normalizedArtistName)
                        }
                        val matchingSongs = searchResult.data.songs.filter { song ->
                            !song.isDir && !song.isVideo && song.matchesArtist(artist.id, normalizedArtistName)
                        }
                        val matchingSongAlbums = buildAlbumsFromSongs(matchingSongs, artist)

                        val allSearchAlbums = mergeAlbums(matchingSearchAlbums, matchingSongAlbums)
                        if (allSearchAlbums.isNotEmpty()) {
                            val resolvedArtist = artist.copy(
                                albums = allSearchAlbums,
                                albumCount = maxOf(artist.albumCount, allSearchAlbums.size)
                            )
                            return@withContext SubsonicResult.Success(resolvedArtist)
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
            }

            SubsonicResult.Success(artist)
        }

    /**
     * Extracts a list of albums from a generic list of Subsonic children (directories and songs)
     * in a single pass.
     *
     * @param children List of [Child] elements representing the artist's directory contents.
     * @param artist The target [Artist] entity to inherit missing artist metadata.
     * @return List of extracted and resolved [Album] entities.
     */
    private fun extractAlbumsFromChildren(children: List<Child>, artist: Artist): List<Album> {
        if (children.isEmpty()) return emptyList()
        val dirAlbums = ArrayList<Album>()
        val songChildren = ArrayList<Child>()

        for (child in children) {
            if (child.isAlbumEntry()) {
                if (child.id.isNotBlank()) {
                    dirAlbums.add(
                        Album(
                            id = child.id,
                            name = child.title.takeIf { it.isNotBlank() }
                                ?: child.album?.takeIf { it.isNotBlank() }.orEmpty(),
                            artist = child.artist?.takeIf { it.isNotBlank() } ?: artist.name,
                            artistId = child.artistId?.takeIf { it.isNotBlank() } ?: artist.id,
                            coverArt = child.coverArt?.takeIf { it.isNotBlank() }
                                ?: artist.coverArt?.takeIf { it.isNotBlank() },
                            songCount = (child.songCount ?: 0).coerceAtLeast(0),
                            duration = (child.duration ?: 0).coerceAtLeast(0),
                            created = child.created,
                            year = child.year,
                            genre = child.genre,
                            starred = child.starred
                        )
                    )
                }
            } else if (!child.isVideo) {
                songChildren.add(child)
            }
        }

        val songAlbums = buildAlbumsFromSongs(songChildren, artist)
        return mergeAlbums(dirAlbums, songAlbums)
    }

    /**
     * Groups individual track [Child] records into [Album] instances by non-blank `albumId`
     * or normalized album title fallback.
     *
     * @param songs List of non-directory, non-video tracks.
     * @param artist Target [Artist] used for fallback artist metadata.
     * @return List of grouped [Album] models containing their constituent [Child] tracks.
     */
    private fun buildAlbumsFromSongs(songs: List<Child>, artist: Artist): List<Album> {
        if (songs.isEmpty()) return emptyList()
        return songs
            .groupBy { song ->
                song.albumId?.takeIf { it.isNotBlank() } ?: buildSyntheticAlbumId(song.album)
            }
            .map { (albumKey, groupSongs) ->
                val validAlbumId = groupSongs.firstNotNullOfOrNull { song ->
                    song.albumId?.takeIf { it.isNotBlank() }
                }
                val albumName = groupSongs.firstNotNullOfOrNull { song ->
                    song.album?.takeIf { it.isNotBlank() }
                }.orEmpty()
                val resolvedArtistName = groupSongs.firstNotNullOfOrNull { song ->
                    song.artist?.takeIf { it.isNotBlank() }
                } ?: artist.name
                val resolvedArtistId = groupSongs.firstNotNullOfOrNull { song ->
                    song.artistId?.takeIf { it.isNotBlank() }
                } ?: artist.id
                val resolvedCoverArt = groupSongs.firstNotNullOfOrNull { song ->
                    song.coverArt?.takeIf { it.isNotBlank() }
                } ?: artist.coverArt?.takeIf { it.isNotBlank() }
                val sample = groupSongs.first()
                val resolvedCreated = groupSongs.firstNotNullOfOrNull { song ->
                    song.created?.takeIf { it.isNotBlank() }
                }
                val resolvedYear = groupSongs.firstNotNullOfOrNull { it.year }
                val resolvedGenre = groupSongs.firstNotNullOfOrNull { song ->
                    song.genre?.takeIf { it.isNotBlank() }
                }
                val resolvedStarred = groupSongs.firstNotNullOfOrNull { song ->
                    song.starred?.takeIf { it.isNotBlank() }
                }
                Album(
                    id = validAlbumId ?: albumKey,
                    name = albumName,
                    artist = resolvedArtistName,
                    artistId = resolvedArtistId,
                    coverArt = resolvedCoverArt,
                    songCount = groupSongs.size,
                    duration = groupSongs.sumOf { (it.duration ?: 0).coerceAtLeast(0) },
                    created = resolvedCreated ?: sample.created,
                    year = resolvedYear,
                    genre = resolvedGenre,
                    starred = resolvedStarred,
                    songs = groupSongs
                )
            }
    }

    /**
     * Merges primary albums with song-derived albums, deduplicating by ID and suppressing synthetic
     * `name_`-prefixed duplicates when a primary album with the same normalized title already exists.
     *
     * @param primaryAlbums Albums retrieved directly as album entries or search album matches.
     * @param songAlbums Albums synthesized from individual tracks.
     * @return Deduplicated list of resolved [Album] entities.
     */
    private fun mergeAlbums(primaryAlbums: List<Album>, songAlbums: List<Album>): List<Album> {
        if (primaryAlbums.isEmpty()) return songAlbums.distinctBy { it.id }
        if (songAlbums.isEmpty()) return primaryAlbums.distinctBy { it.id }

        val primaryAlbumNames = primaryAlbums.mapNotNullTo(HashSet(primaryAlbums.size)) { album ->
            album.name.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
        }
        val filteredSongAlbums = songAlbums.filter { songAlbum ->
            if (!songAlbum.id.startsWith(SYNTHETIC_ALBUM_ID_PREFIX)) {
                true
            } else {
                val normalizedName = songAlbum.name.trim().lowercase(Locale.ROOT)
                normalizedName.isEmpty() || (normalizedName !in primaryAlbumNames)
            }
        }
        return (primaryAlbums + filteredSongAlbums).distinctBy { it.id }
    }

    /**
     * Builds a deterministic synthetic album ID from a nullable album title.
     *
     * @param albumName Raw album title from a track record.
     * @return Synthetic ID prefixed with [SYNTHETIC_ALBUM_ID_PREFIX].
     */
    private fun buildSyntheticAlbumId(albumName: String?): String {
        val normalized = albumName?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: UNKNOWN_ALBUM_KEY
        return "$SYNTHETIC_ALBUM_ID_PREFIX$normalized"
    }

    /**
     * Returns true if this [Child] represents an album directory entry rather than an audio track.
     */
    private fun Child.isAlbumEntry(): Boolean = isDir || mediaType.equals(MEDIA_TYPE_ALBUM, ignoreCase = true)

    /**
     * Returns true if this [Album] belongs to the target artist by non-blank ID or trimmed name.
     */
    private fun Album.matchesArtist(targetArtistId: String, normalizedArtistName: String): Boolean {
        val idMatches = targetArtistId.isNotBlank() && artistId == targetArtistId
        val nameMatches = normalizedArtistName.isNotEmpty() &&
            artist?.trim().equals(normalizedArtistName, ignoreCase = true)
        return idMatches || nameMatches
    }

    /**
     * Returns true if this [Child] track belongs to the target artist by non-blank ID or trimmed name.
     */
    private fun Child.matchesArtist(targetArtistId: String, normalizedArtistName: String): Boolean {
        val idMatches = targetArtistId.isNotBlank() && artistId == targetArtistId
        val nameMatches = normalizedArtistName.isNotEmpty() &&
            artist?.trim().equals(normalizedArtistName, ignoreCase = true)
        return idMatches || nameMatches
    }
}
