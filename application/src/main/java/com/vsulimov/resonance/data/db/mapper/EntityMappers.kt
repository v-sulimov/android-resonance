package com.vsulimov.resonance.data.db.mapper

import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import com.vsulimov.resonance.data.db.entity.OfflinePlaylistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity

private const val STARRED_MARKER = "starred"
private const val CHILD_TYPE_MUSIC = "music"

/**
 * Computes the aggregate duration in seconds for a list of [Child] tracks, clamped to [Int.MAX_VALUE].
 */
private fun List<Child>.totalDurationSeconds(): Int = sumOf { (it.duration ?: 0).coerceAtLeast(0).toLong() }
    .coerceAtMost(Int.MAX_VALUE.toLong())
    .toInt()

/**
 * Converts a libsubsonic [Child] song model into an [OfflineSongEntity].
 *
 * @param localFilePath Absolute local file path if downloaded.
 * @param downloadedAt Timestamp of download completion in epoch milliseconds, or 0L if not yet downloaded.
 * @return Mapped [OfflineSongEntity].
 */
fun Child.toOfflineEntity(
    localFilePath: String? = null,
    downloadedAt: Long = if (localFilePath.isNullOrBlank()) 0L else System.currentTimeMillis()
): OfflineSongEntity {
    val sanitizedAlbumId = albumId?.takeIf { it.isNotBlank() }
    val sanitizedArtistId = artistId?.takeIf { it.isNotBlank() }
    val sanitizedLocalPath = localFilePath?.takeIf { it.isNotBlank() }
    val sanitizedDownloadedAt = if (sanitizedLocalPath == null) 0L else downloadedAt.coerceAtLeast(0L)
    return OfflineSongEntity(
        id = id,
        title = title,
        album = album,
        albumId = sanitizedAlbumId,
        artist = artist,
        artistId = sanitizedArtistId,
        track = track?.takeIf { it >= 0 },
        discNumber = null,
        year = year?.takeIf { it > 0 },
        genre = genre,
        coverArt = coverArt?.takeIf { it.isNotBlank() }
            ?: sanitizedAlbumId
            ?: id.takeIf { it.isNotBlank() },
        size = size?.takeIf { it >= 0L },
        contentType = contentType,
        suffix = suffix,
        duration = (duration ?: 0).coerceAtLeast(0),
        bitRate = bitRate?.takeIf { it > 0 },
        path = path,
        localFilePath = sanitizedLocalPath,
        isStarred = !starred.isNullOrBlank(),
        downloadedAt = sanitizedDownloadedAt
    )
}

/**
 * Converts an [OfflineSongEntity] back into a libsubsonic [Child] model.
 *
 * @return Mapped [Child].
 */
fun OfflineSongEntity.toChild(): Child = Child(
    id = id,
    parent = null,
    isDir = false,
    title = title,
    album = album,
    albumId = albumId,
    artist = artist,
    artistId = artistId,
    track = track?.takeIf { it >= 0 },
    year = year?.takeIf { it > 0 },
    genre = genre,
    coverArt = coverArt,
    size = size?.takeIf { it >= 0L },
    contentType = contentType,
    suffix = suffix,
    duration = duration.coerceAtLeast(0),
    bitRate = bitRate?.takeIf { it > 0 },
    path = path,
    starred = if (isStarred) STARRED_MARKER else null,
    type = CHILD_TYPE_MUSIC
)

/**
 * Converts a libsubsonic [Album] model into an [OfflineAlbumEntity].
 *
 * @return Mapped [OfflineAlbumEntity].
 */
fun Album.toOfflineEntity(): OfflineAlbumEntity {
    val resolvedDuration = duration?.takeIf { it > 0 } ?: songs.totalDurationSeconds()
    val resolvedSongCount = songCount?.takeIf { it > 0 } ?: songs.size
    return OfflineAlbumEntity(
        id = id,
        name = name,
        artist = artist,
        artistId = artistId?.takeIf { it.isNotBlank() },
        coverArt = coverArt?.takeIf { it.isNotBlank() } ?: id.takeIf { it.isNotBlank() },
        songCount = resolvedSongCount,
        duration = resolvedDuration,
        year = year?.takeIf { it > 0 },
        genre = genre,
        created = created,
        isStarred = !starred.isNullOrBlank()
    )
}

/**
 * Converts an [OfflineAlbumEntity] back into a libsubsonic [Album] model.
 *
 * @param songs Optional list of child songs belonging to album.
 * @return Mapped [Album].
 */
fun OfflineAlbumEntity.toAlbum(songs: List<Child> = emptyList()): Album = Album(
    id = id,
    name = name,
    artist = artist,
    artistId = artistId,
    coverArt = coverArt,
    songCount = songCount.takeIf { it > 0 } ?: songs.size,
    duration = duration.takeIf { it > 0 } ?: songs.totalDurationSeconds(),
    created = created,
    starred = if (isStarred) STARRED_MARKER else null,
    year = year?.takeIf { it > 0 },
    genre = genre,
    songs = songs
)

/**
 * Converts a libsubsonic [Artist] model into an [OfflineArtistEntity].
 *
 * @return Mapped [OfflineArtistEntity].
 */
fun Artist.toOfflineEntity(): OfflineArtistEntity = OfflineArtistEntity(
    id = id,
    name = name,
    coverArt = coverArt?.takeIf { it.isNotBlank() } ?: id.takeIf { it.isNotBlank() },
    albumCount = albumCount.takeIf { it > 0 } ?: albums.size,
    isStarred = !starred.isNullOrBlank()
)

/**
 * Converts an [OfflineArtistEntity] back into a libsubsonic [Artist] model.
 *
 * @param albums Optional list of albums belonging to artist.
 * @return Mapped [Artist].
 */
fun OfflineArtistEntity.toArtist(albums: List<Album> = emptyList()): Artist = Artist(
    id = id,
    name = name,
    coverArt = coverArt,
    albumCount = albumCount.takeIf { it > 0 } ?: albums.size,
    starred = if (isStarred) STARRED_MARKER else null,
    albums = albums
)

/**
 * Converts a libsubsonic [Playlist] model into an [OfflinePlaylistEntity].
 *
 * @return Mapped [OfflinePlaylistEntity].
 */
fun Playlist.toOfflineEntity(): OfflinePlaylistEntity = OfflinePlaylistEntity(
    id = id,
    name = name,
    comment = comment,
    owner = owner,
    public = public,
    songCount = songCount.takeIf { it > 0 } ?: entries.size,
    duration = duration.takeIf { it > 0 } ?: entries.totalDurationSeconds(),
    created = created,
    changed = null,
    coverArt = coverArt?.takeIf { it.isNotBlank() } ?: id.takeIf { it.isNotBlank() }
)

/**
 * Converts an [OfflinePlaylistEntity] back into a libsubsonic [Playlist] model.
 *
 * @param entries Optional list of child songs contained in playlist.
 * @return Mapped [Playlist].
 */
fun OfflinePlaylistEntity.toPlaylist(entries: List<Child> = emptyList()): Playlist = Playlist(
    id = id,
    name = name,
    comment = comment,
    owner = owner,
    public = public ?: false,
    songCount = songCount.takeIf { it > 0 } ?: entries.size,
    duration = duration.takeIf { it > 0 } ?: entries.totalDurationSeconds(),
    created = created,
    coverArt = coverArt,
    allowedUsers = emptyList(),
    entries = entries
)
