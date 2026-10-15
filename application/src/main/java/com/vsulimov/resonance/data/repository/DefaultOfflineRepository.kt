package com.vsulimov.resonance.data.repository

import androidx.room.withTransaction
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.browsing.Album
import com.vsulimov.libsubsonic.data.response.browsing.Artist
import com.vsulimov.libsubsonic.data.response.browsing.Child
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.dao.PlaylistDownloadedStats
import com.vsulimov.resonance.data.db.entity.OfflineAlbumEntity
import com.vsulimov.resonance.data.db.entity.OfflineArtistEntity
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.db.mapper.toAlbum
import com.vsulimov.resonance.data.db.mapper.toArtist
import com.vsulimov.resonance.data.db.mapper.toChild
import com.vsulimov.resonance.data.db.mapper.toOfflineEntity
import com.vsulimov.resonance.data.db.mapper.toPlaylist
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Default implementation of [OfflineRepository] querying Room database entities and mapping them to domain models.
 *
 * @property database Main Room database for managing offline entities.
 * @property settingsRepository Settings store used to enforce strict offline mode isolation.
 */
class DefaultOfflineRepository(
    private val database: ResonanceDatabase,
    private val settingsRepository: SettingsRepository
) : OfflineRepository {

    /** Internal constants and deterministic comparators for offline mapping and synchronization. */
    private companion object {
        const val SYNTHETIC_NAME_PREFIX = "name_"
        const val UNKNOWN_ALBUM_KEY = "unknown"
        const val DEFAULT_ALBUM_COUNT = 1
        const val DEFAULT_DISC_NUMBER = 1

        val albumSongComparator = compareBy<OfflineSongEntity>(
            { song -> song.discNumber ?: DEFAULT_DISC_NUMBER },
            { song -> if ((song.track == null) || (song.track <= 0)) 1 else 0 },
            { song -> song.track ?: 0 },
            { song -> song.title.trim().lowercase(Locale.ROOT) },
            { song -> song.id }
        )

        val artistComparator = compareBy<Artist>(
            { artist -> artist.name.trim().lowercase(Locale.ROOT) },
            { artist -> artist.id }
        )

        val artistAlbumComparator = compareByDescending<Album> { album ->
            album.year?.takeIf { year -> year > 0 } ?: Int.MIN_VALUE
        }.thenBy { album ->
            album.name.trim().lowercase(Locale.ROOT)
        }.thenBy { album ->
            album.id
        }
    }

    /** Lightweight accumulator for downloaded track counts and total durations per album. */
    private class AlbumDownloadStats(var songCount: Int = 0, var durationSeconds: Long = 0L)

    /** Single-flight mutex preventing overlapping background playlist graph synchronizations. */
    private val syncPlaylistsMutex = Mutex()

    override fun observeAllAlbums(): Flow<List<Album>> = combine(
        database.albumDao().observeAlbumsWithDownloadedSongs(),
        database.songDao().observeAllDownloadedSongs()
    ) { albumEntities, downloadedSongs ->
        mapAlbumsWithDownloadedStats(albumEntities, downloadedSongs)
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun searchAlbums(query: String): Flow<List<Album>> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return flowOf(emptyList())
        return observeAllAlbums()
            .map { albums ->
                albums.filter { album ->
                    album.name.contains(trimmedQuery, ignoreCase = true) ||
                        album.artist?.contains(trimmedQuery, ignoreCase = true) == true
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    override fun observeAlbumDetails(albumId: String): Flow<Album?> {
        if (albumId.isBlank()) return flowOf(null)
        if (albumId.startsWith(SYNTHETIC_NAME_PREFIX)) {
            val targetKey = albumId.removePrefix(SYNTHETIC_NAME_PREFIX)
            return database.songDao().observeAllDownloadedSongs()
                .map { downloadedSongs ->
                    val matchingSongs = downloadedSongs.filter { song ->
                        song.albumId.isNullOrBlank() &&
                            (
                                song.album?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
                                    ?: UNKNOWN_ALBUM_KEY
                                ) == targetKey
                    }
                    if (matchingSongs.isEmpty()) {
                        null
                    } else {
                        synthesizeAlbumFromSongs(
                            albumId = albumId,
                            albumName = matchingSongs.first().album?.trim()?.takeIf { it.isNotEmpty() } ?: "",
                            songEntities = matchingSongs.sortedWith(albumSongComparator)
                        )
                    }
                }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
        }

        val albumFlow = database.albumDao().observeAlbumById(albumId)
        val songsFlow = database.songDao().observeDownloadedSongsByAlbumId(albumId)
        return combine(albumFlow, songsFlow) { albumEntity, songEntities ->
            if (songEntities.isEmpty()) return@combine null
            val songs = songEntities.map { it.toChild() }
            val totalDuration = computeTotalDurationSeconds(songEntities)
            albumEntity?.toAlbum(songs = songs)?.copy(
                songCount = songs.size,
                duration = totalDuration
            ) ?: synthesizeAlbumFromSongs(
                albumId = albumId,
                albumName = songEntities.first().album?.trim()?.takeIf { it.isNotEmpty() } ?: "",
                songEntities = songEntities
            )
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    override fun observeAllArtists(): Flow<List<Artist>> = combine(
        database.artistDao().observeArtistsWithDownloadedSongs(),
        database.albumDao().observeAlbumsWithDownloadedSongs(),
        database.songDao().observeAllDownloadedSongs()
    ) { artistEntities, downloadedAlbums, downloadedSongs ->
        buildArtistsWithAlbumCounts(
            artistEntities = artistEntities,
            downloadedAlbums = downloadedAlbums,
            downloadedSongs = downloadedSongs,
            synthesizeMissingArtists = true
        )
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun searchArtists(query: String): Flow<List<Artist>> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return flowOf(emptyList())
        return observeAllArtists()
            .map { artists ->
                artists.filter { artist ->
                    artist.name.contains(trimmedQuery, ignoreCase = true)
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    override fun observeArtistDetails(artistId: String): Flow<Artist?> {
        if (artistId.isBlank()) return flowOf(null)
        val artistFlow = database.artistDao().observeArtistById(artistId)
        val albumsByArtistFlow = database.albumDao().observeAlbumsByArtistIdWithDownloadedSongs(artistId)
        val allDownloadedAlbumsFlow = database.albumDao().observeAlbumsWithDownloadedSongs()
        val allDownloadedSongsFlow = database.songDao().observeAllDownloadedSongs()

        return combine(
            artistFlow,
            albumsByArtistFlow,
            allDownloadedAlbumsFlow,
            allDownloadedSongsFlow
        ) { artistEntity, albumsByArtist, allDownloadedAlbums, allDownloadedSongs ->
            val allDownloadedAlbumsById = HashMap<String, OfflineAlbumEntity>(allDownloadedAlbums.size)
            for (album in allDownloadedAlbums) {
                allDownloadedAlbumsById[album.id] = album
            }

            val songsByAlbumId = HashMap<String, MutableList<OfflineSongEntity>>()
            var firstDirectSong: OfflineSongEntity? = null
            for (song in allDownloadedSongs) {
                val songAlbumId = song.albumId
                if (!songAlbumId.isNullOrBlank()) {
                    songsByAlbumId.getOrPut(songAlbumId) { ArrayList() }.add(song)
                }
                if (firstDirectSong == null && song.artistId == artistId) {
                    firstDirectSong = song
                }
            }

            val resolvedTargetName = artistEntity?.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: albumsByArtist.firstOrNull()?.artist?.trim()?.takeIf { it.isNotEmpty() }
                ?: firstDirectSong?.artist?.trim()?.takeIf { it.isNotEmpty() }
            val syntheticArtistName = artistId
                .removePrefix(SYNTHETIC_NAME_PREFIX)
                .takeIf { artistId.startsWith(SYNTHETIC_NAME_PREFIX) && it.isNotBlank() }

            val matchingSongs = allDownloadedSongs.filter { song ->
                song.artistId == artistId ||
                    (
                        resolvedTargetName != null &&
                            song.artist?.trim()?.equals(resolvedTargetName, ignoreCase = true) == true
                        ) ||
                    (
                        syntheticArtistName != null &&
                            song.artist?.trim()?.equals(syntheticArtistName, ignoreCase = true) == true
                        )
            }

            if (albumsByArtist.isEmpty() && matchingSongs.isEmpty()) {
                return@combine null
            }

            val albumMap = LinkedHashMap<String, Album>()
            val existingNonBlankAlbumNames = HashSet<String>()

            fun putExistingAlbumIfPlayable(albumEntity: OfflineAlbumEntity) {
                if (albumMap.containsKey(albumEntity.id)) return
                val albumSongEntities = songsByAlbumId[albumEntity.id]?.sortedWith(albumSongComparator) ?: return
                if (albumSongEntities.isEmpty()) return
                val childSongs = albumSongEntities.map { it.toChild() }
                val totalDuration = computeTotalDurationSeconds(albumSongEntities)
                albumMap[albumEntity.id] = albumEntity.toAlbum(songs = childSongs).copy(
                    songCount = childSongs.size,
                    duration = totalDuration
                )
                albumEntity.name.trim().takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)?.let {
                    existingNonBlankAlbumNames.add(it)
                }
            }

            for (albumEntity in albumsByArtist) {
                putExistingAlbumIfPlayable(albumEntity)
            }

            for (albumEntity in allDownloadedAlbums) {
                val matchesByName = (
                    resolvedTargetName != null &&
                        albumEntity.artist?.trim()?.equals(resolvedTargetName, ignoreCase = true) == true
                    ) || (
                    syntheticArtistName != null &&
                        albumEntity.artist?.trim()?.equals(syntheticArtistName, ignoreCase = true) == true
                    )
                if (matchesByName) {
                    putExistingAlbumIfPlayable(albumEntity)
                }
            }

            val songsGroupedByAlbum = matchingSongs.groupBy { song ->
                val cleanAlbumId = song.albumId?.takeIf { it.isNotBlank() }
                if (cleanAlbumId != null) {
                    cleanAlbumId
                } else {
                    val normalizedAlbumName = song.album?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
                        ?: UNKNOWN_ALBUM_KEY
                    "$SYNTHETIC_NAME_PREFIX$normalizedAlbumName"
                }
            }

            for ((albumKey, groupedSongs) in songsGroupedByAlbum) {
                if (albumMap.containsKey(albumKey) || groupedSongs.isEmpty()) continue
                val cleanAlbumId = groupedSongs.first().albumId?.takeIf { it.isNotBlank() }
                if (cleanAlbumId != null) {
                    val existingAlbumEntity = allDownloadedAlbumsById[cleanAlbumId]
                    if (existingAlbumEntity != null) {
                        putExistingAlbumIfPlayable(existingAlbumEntity)
                        continue
                    }
                    val sortedSongs = groupedSongs.sortedWith(albumSongComparator)
                    val albumName = sortedSongs.first().album?.trim()?.takeIf { it.isNotEmpty() } ?: ""
                    albumMap[cleanAlbumId] = synthesizeAlbumFromSongs(
                        albumId = cleanAlbumId,
                        albumName = albumName,
                        songEntities = sortedSongs
                    )
                    albumName.lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }?.let {
                        existingNonBlankAlbumNames.add(it)
                    }
                } else {
                    val sortedSongs = groupedSongs.sortedWith(albumSongComparator)
                    val albumName = sortedSongs.first().album?.trim()?.takeIf { it.isNotEmpty() } ?: ""
                    val normalizedAlbumName = albumName.lowercase(Locale.ROOT)
                    if (normalizedAlbumName.isNotEmpty() && normalizedAlbumName in existingNonBlankAlbumNames) {
                        continue
                    }
                    albumMap[albumKey] = synthesizeAlbumFromSongs(
                        albumId = albumKey,
                        albumName = albumName,
                        songEntities = sortedSongs
                    )
                }
            }

            if (albumMap.isEmpty()) {
                return@combine null
            }

            val allAlbums = albumMap.values.sortedWith(artistAlbumComparator)
            val resolvedAlbumCount = allAlbums.size

            if (artistEntity != null) {
                artistEntity.toArtist(albums = allAlbums).copy(albumCount = resolvedAlbumCount)
            } else {
                val fallbackName = resolvedTargetName ?: syntheticArtistName ?: ""
                val fallbackCoverArt = allAlbums.firstOrNull { !it.coverArt.isNullOrBlank() }?.coverArt
                    ?: matchingSongs.firstOrNull { !it.coverArt.isNullOrBlank() }?.coverArt
                Artist(
                    id = artistId,
                    name = fallbackName,
                    coverArt = fallbackCoverArt,
                    albumCount = resolvedAlbumCount,
                    starred = null,
                    albums = allAlbums
                )
            }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    override fun observeAllPlaylists(): Flow<List<Playlist>> = combine(
        database.playlistDao().observePlaylistsWithDownloadedSongs(),
        database.playlistDao().observeDownloadedPlaylistStats()
    ) { playlistEntities, statsList ->
        val statsByPlaylistId = HashMap<String, PlaylistDownloadedStats>(statsList.size)
        for (stat in statsList) {
            statsByPlaylistId[stat.playlistId] = stat
        }
        playlistEntities.mapNotNull { entity ->
            val stats = statsByPlaylistId[entity.id] ?: return@mapNotNull null
            if (stats.songCount <= 0) return@mapNotNull null
            entity.toPlaylist().copy(
                songCount = stats.songCount,
                duration = stats.duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override suspend fun syncPlaylistsGraph(getClient: () -> SubsonicClient?) {
        withContext(Dispatchers.IO) {
            if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
            if (!syncPlaylistsMutex.tryLock()) return@withContext
            try {
                if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
                val client = getClient() ?: return@withContext
                val result = client.getPlaylists()
                if (result !is SubsonicResult.Success) return@withContext

                val playlists = result.data.playlists.filter { it.id.isNotBlank() }
                val serverPlaylistIds = playlists.mapTo(HashSet(playlists.size)) { it.id }

                for (serverPlaylist in playlists) {
                    coroutineContext.ensureActive()
                    if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
                    if (getClient() !== client) return@withContext

                    val localEntity = database.playlistDao().getPlaylistById(serverPlaylist.id)
                    val localCrossRefCount = database.playlistDao().getPlaylistSongCount(serverPlaylist.id)

                    val needsEntriesSync = (localEntity == null) ||
                        (localEntity.songCount != serverPlaylist.songCount) ||
                        (localEntity.duration != serverPlaylist.duration) ||
                        (localCrossRefCount != serverPlaylist.songCount)

                    if (needsEntriesSync) {
                        val detailResult = client.getPlaylist(serverPlaylist.id)
                        if (detailResult is SubsonicResult.Success) {
                            val fullPlaylist = detailResult.data.playlist
                            if (fullPlaylist.id.isBlank()) continue
                            val validEntries = fullPlaylist.entries.filter { it.id.isNotBlank() }
                            val songIds = validEntries.map { it.id }

                            val artistIdsToCheck = HashSet<String>()
                            for (child in validEntries) {
                                val cleanName = child.artist?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                                val targetId = child.artistId?.takeIf { it.isNotBlank() }
                                    ?: "$SYNTHETIC_NAME_PREFIX${cleanName.lowercase(Locale.ROOT)}"
                                artistIdsToCheck.add(targetId)
                            }

                            withContext(NonCancellable) {
                                database.withTransaction {
                                    if (getClient() !== client) return@withTransaction

                                    val existingSongs = database.songDao().getSongsByIds(songIds)
                                        .associateBy { it.id }
                                    val existingArtistIds = database.artistDao()
                                        .getArtistsByIds(artistIdsToCheck.toList())
                                        .mapTo(HashSet()) { it.id }

                                    val newArtistsMap = LinkedHashMap<String, OfflineArtistEntity>()
                                    val songEntitiesById = LinkedHashMap<String, OfflineSongEntity>(validEntries.size)

                                    for (child in validEntries) {
                                        val cleanName = child.artist?.trim()?.takeIf { it.isNotEmpty() }
                                        if (cleanName != null) {
                                            val targetId = child.artistId?.takeIf { it.isNotBlank() }
                                                ?: "$SYNTHETIC_NAME_PREFIX${cleanName.lowercase(Locale.ROOT)}"
                                            if (targetId !in existingArtistIds &&
                                                !newArtistsMap.containsKey(targetId)
                                            ) {
                                                newArtistsMap[targetId] = OfflineArtistEntity(
                                                    id = targetId,
                                                    name = cleanName,
                                                    coverArt = child.coverArt?.takeIf { it.isNotBlank() },
                                                    albumCount = DEFAULT_ALBUM_COUNT,
                                                    isStarred = false
                                                )
                                            }
                                        }

                                        if (!songEntitiesById.containsKey(child.id)) {
                                            val existing = existingSongs[child.id]
                                            val mapped = child.toOfflineEntity(
                                                localFilePath = existing?.localFilePath,
                                                downloadedAt = existing?.downloadedAt ?: 0L
                                            )
                                            songEntitiesById[child.id] = if (existing != null) {
                                                mapped.copy(
                                                    discNumber = existing.discNumber,
                                                    isStarred = mapped.isStarred || existing.isStarred
                                                )
                                            } else {
                                                mapped
                                            }
                                        }
                                    }

                                    if (newArtistsMap.isNotEmpty()) {
                                        database.artistDao().insertArtists(newArtistsMap.values.toList())
                                    }
                                    if (songEntitiesById.isNotEmpty()) {
                                        database.songDao().insertSongs(songEntitiesById.values.toList())
                                    }
                                    database.playlistDao().updatePlaylistWithSongIds(
                                        playlist = fullPlaylist.toOfflineEntity(),
                                        songIds = songIds
                                    )
                                }
                            }
                        } else {
                            val serverEntity = serverPlaylist.toOfflineEntity()
                            if (localEntity != serverEntity) {
                                withContext(NonCancellable) {
                                    database.withTransaction {
                                        if (getClient() !== client) return@withTransaction
                                        database.playlistDao().insertPlaylist(serverEntity)
                                    }
                                }
                            }
                        }
                    } else {
                        val serverEntity = serverPlaylist.toOfflineEntity()
                        if (localEntity != serverEntity) {
                            withContext(NonCancellable) {
                                database.withTransaction {
                                    if (getClient() !== client) return@withTransaction
                                    database.playlistDao().insertPlaylist(serverEntity)
                                }
                            }
                        }
                    }
                }

                if (!settingsRepository.isOfflineModeEnabledSync() && getClient() === client) {
                    withContext(NonCancellable) {
                        database.withTransaction {
                            if (getClient() !== client) return@withTransaction
                            database.playlistDao().getAllPlaylists()
                                .asSequence()
                                .map { it.id }
                                .filterNot { it in serverPlaylistIds }
                                .forEach { staleId ->
                                    database.playlistDao().deletePlaylistById(staleId)
                                }
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            } finally {
                syncPlaylistsMutex.unlock()
            }
        }
    }

    override fun observeStarredSongs(): Flow<List<Child>> = database.songDao().observeStarredDownloadedSongs()
        .map { entities -> entities.map { it.toChild() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    override fun observeStarredAlbums(): Flow<List<Album>> = combine(
        database.albumDao().observeStarredAlbumsWithDownloadedSongs(),
        database.songDao().observeAllDownloadedSongs()
    ) { albumEntities, downloadedSongs ->
        mapAlbumsWithDownloadedStats(albumEntities, downloadedSongs)
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun observeStarredArtists(): Flow<List<Artist>> = combine(
        database.artistDao().observeStarredArtistsWithDownloadedSongs(),
        database.albumDao().observeAlbumsWithDownloadedSongs(),
        database.songDao().observeAllDownloadedSongs()
    ) { artistEntities, downloadedAlbums, downloadedSongs ->
        if (artistEntities.isEmpty()) {
            emptyList()
        } else {
            buildArtistsWithAlbumCounts(
                artistEntities = artistEntities,
                downloadedAlbums = downloadedAlbums,
                downloadedSongs = downloadedSongs,
                synthesizeMissingArtists = false
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun searchSongs(query: String): Flow<List<Child>> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return flowOf(emptyList())
        return observeAllDownloadedSongs()
            .map { songs ->
                songs.filter { song ->
                    song.title.contains(trimmedQuery, ignoreCase = true) ||
                        song.artist?.contains(trimmedQuery, ignoreCase = true) == true ||
                        song.album?.contains(trimmedQuery, ignoreCase = true) == true
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    override fun observeAllDownloadedSongs(): Flow<List<Child>> = database.songDao().observeAllDownloadedSongs()
        .map { entities -> entities.map { it.toChild() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    override fun observeAllDownloadedSongIds(): Flow<Set<String>> = database.songDao().observeAllDownloadedSongIds()
        .map { it.toSet() }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    override fun observeDownloadedSongIdsForSongs(songIds: List<String>): Flow<Set<String>> {
        val validIds = songIds.filter { it.isNotBlank() }
        if (validIds.isEmpty()) return flowOf(emptySet())
        return database.songDao().observeDownloadedSongIdsForSongs(validIds)
            .map { it.toSet() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    /**
     * Maps album entities to domain models with `songCount` and `duration` computed strictly
     * from [downloadedSongs].
     */
    private fun mapAlbumsWithDownloadedStats(
        albumEntities: List<OfflineAlbumEntity>,
        downloadedSongs: List<OfflineSongEntity>
    ): List<Album> {
        if (albumEntities.isEmpty()) return emptyList()
        val statsByAlbumId = HashMap<String, AlbumDownloadStats>(albumEntities.size)
        for (song in downloadedSongs) {
            val albumId = song.albumId?.takeIf { it.isNotBlank() } ?: continue
            val stats = statsByAlbumId.getOrPut(albumId) { AlbumDownloadStats() }
            stats.songCount += 1
            stats.durationSeconds += song.duration.coerceAtLeast(0).toLong()
        }
        return albumEntities.mapNotNull { entity ->
            val stats = statsByAlbumId[entity.id] ?: return@mapNotNull null
            entity.toAlbum().copy(
                songCount = stats.songCount,
                duration = stats.durationSeconds.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
            )
        }
    }

    /**
     * Builds sorted [Artist] models with `albumCount` computed strictly from downloaded albums and songs.
     */
    private fun buildArtistsWithAlbumCounts(
        artistEntities: List<OfflineArtistEntity>,
        downloadedAlbums: List<OfflineAlbumEntity>,
        downloadedSongs: List<OfflineSongEntity>,
        synthesizeMissingArtists: Boolean
    ): List<Artist> {
        val artistMap = LinkedHashMap<String, Artist>(artistEntities.size)
        val existingArtistNames = HashSet<String>(artistEntities.size)

        for (entity in artistEntities) {
            val artist = entity.toArtist()
            artistMap[artist.id] = artist
            val normalizedName = artist.name.trim().lowercase(Locale.ROOT)
            if (normalizedName.isNotEmpty()) {
                existingArtistNames.add(normalizedName)
            }
        }

        if (synthesizeMissingArtists) {
            for (album in downloadedAlbums) {
                val cleanName = album.artist?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val lowercaseName = cleanName.lowercase(Locale.ROOT)
                val key = album.artistId?.takeIf { it.isNotBlank() } ?: "$SYNTHETIC_NAME_PREFIX$lowercaseName"
                if (!artistMap.containsKey(key) && !existingArtistNames.contains(lowercaseName)) {
                    artistMap[key] = Artist(
                        id = key,
                        name = cleanName,
                        coverArt = album.coverArt,
                        albumCount = DEFAULT_ALBUM_COUNT,
                        starred = null
                    )
                    existingArtistNames.add(lowercaseName)
                }
            }

            for (song in downloadedSongs) {
                val cleanName = song.artist?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val lowercaseName = cleanName.lowercase(Locale.ROOT)
                val key = song.artistId?.takeIf { it.isNotBlank() } ?: "$SYNTHETIC_NAME_PREFIX$lowercaseName"
                if (!artistMap.containsKey(key) && !existingArtistNames.contains(lowercaseName)) {
                    artistMap[key] = Artist(
                        id = key,
                        name = cleanName,
                        coverArt = song.coverArt,
                        albumCount = DEFAULT_ALBUM_COUNT,
                        starred = null
                    )
                    existingArtistNames.add(lowercaseName)
                }
            }
        }

        if (artistMap.isEmpty()) return emptyList()

        val albumKeysByArtistId = HashMap<String, MutableSet<String>>()
        val albumKeysByArtistName = HashMap<String, MutableSet<String>>()

        for (song in downloadedSongs) {
            val albumKey = song.albumId?.takeIf { it.isNotBlank() }
                ?: run {
                    val normalizedAlbum = song.album?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
                        ?: UNKNOWN_ALBUM_KEY
                    "$SYNTHETIC_NAME_PREFIX$normalizedAlbum"
                }
            val songArtistId = song.artistId?.takeIf { it.isNotBlank() }
            if (songArtistId != null) {
                albumKeysByArtistId.getOrPut(songArtistId) { HashSet() }.add(albumKey)
            }
            val normalizedArtistName = song.artist?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
            if (normalizedArtistName != null) {
                albumKeysByArtistName.getOrPut(normalizedArtistName) { HashSet() }.add(albumKey)
            }
        }

        for (album in downloadedAlbums) {
            val albumKey = album.id
            val albumArtistId = album.artistId?.takeIf { it.isNotBlank() }
            if (albumArtistId != null) {
                albumKeysByArtistId.getOrPut(albumArtistId) { HashSet() }.add(albumKey)
            }
            val normalizedArtistName = album.artist?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
            if (normalizedArtistName != null) {
                albumKeysByArtistName.getOrPut(normalizedArtistName) { HashSet() }.add(albumKey)
            }
        }

        val enriched = ArrayList<Artist>(artistMap.size)
        for (artist in artistMap.values) {
            val byId = albumKeysByArtistId[artist.id]
            val normalizedName = artist.name.trim().lowercase(Locale.ROOT)
            val byName = if (normalizedName.isNotEmpty()) albumKeysByArtistName[normalizedName] else null

            val distinctAlbumsCount = if (byId == null) {
                byName?.size ?: 0
            } else if (byName == null) {
                byId.size
            } else {
                val union = HashSet<String>(byId.size + byName.size)
                union.addAll(byId)
                union.addAll(byName)
                union.size
            }

            enriched.add(artist.copy(albumCount = distinctAlbumsCount.coerceAtLeast(DEFAULT_ALBUM_COUNT)))
        }
        enriched.sortWith(artistComparator)
        return enriched
    }

    /**
     * Synthesizes an [Album] model directly from downloaded [songEntities] when no album row exists in Room.
     */
    private fun synthesizeAlbumFromSongs(
        albumId: String,
        albumName: String,
        songEntities: List<OfflineSongEntity>
    ): Album {
        val sampleSong = songEntities.first()
        val songs = songEntities.map { it.toChild() }
        return Album(
            id = albumId,
            name = albumName,
            artist = sampleSong.artist,
            artistId = sampleSong.artistId,
            coverArt = songEntities.firstOrNull { !it.coverArt.isNullOrBlank() }?.coverArt,
            songCount = songs.size,
            duration = computeTotalDurationSeconds(songEntities),
            created = null,
            year = sampleSong.year?.takeIf { it > 0 },
            genre = sampleSong.genre,
            starred = null,
            songs = songs
        )
    }

    /**
     * Computes aggregate duration in seconds across [songEntities], safely clamped to [Int.MAX_VALUE].
     */
    private fun computeTotalDurationSeconds(songEntities: List<OfflineSongEntity>): Int = songEntities
        .sumOf { it.duration.coerceAtLeast(0).toLong() }
        .coerceAtMost(Int.MAX_VALUE.toLong())
        .toInt()
}
