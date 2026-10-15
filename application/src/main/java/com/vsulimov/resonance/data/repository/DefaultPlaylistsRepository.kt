package com.vsulimov.resonance.data.repository

import androidx.room.withTransaction
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.playlists.DeletePlaylistResponse
import com.vsulimov.libsubsonic.data.response.playlists.Playlist
import com.vsulimov.libsubsonic.data.response.playlists.PlaylistResponse
import com.vsulimov.libsubsonic.data.response.playlists.UpdatePlaylistResponse
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.libsubsonic.data.result.error.SubsonicError
import com.vsulimov.libsubsonic.data.result.error.SubsonicErrorCode
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.db.entity.OfflineSongEntity
import com.vsulimov.resonance.data.db.mapper.toChild
import com.vsulimov.resonance.data.db.mapper.toOfflineEntity
import com.vsulimov.resonance.data.db.mapper.toPlaylist
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.OfflineRepository
import com.vsulimov.resonance.domain.repository.PlaylistsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Default implementation of [PlaylistsRepository] delegating server mutations to [SubsonicClient]
 * and maintaining local Room database entities and cross-references in sync.
 *
 * @property database Main Room database for managing offline playlist entities and song cross-references.
 * @property offlineRepository Repository for observing playlists filtered strictly to downloaded tracks.
 * @property settingsRepository Repository used to enforce strict offline mode isolation.
 * @property getSubsonicClient Provider function for an authenticated [SubsonicClient].
 */
class DefaultPlaylistsRepository(
    private val database: ResonanceDatabase,
    private val offlineRepository: OfflineRepository,
    private val settingsRepository: SettingsRepository,
    private val getSubsonicClient: () -> SubsonicClient?
) : PlaylistsRepository {

    /** Constants for lock striping and safe duration fallbacks in [DefaultPlaylistsRepository]. */
    companion object {
        private const val MUTEX_STRIPES_COUNT = 64
        private const val UNKNOWN_PLAYLIST_DURATION = 0
    }

    /** Fixed array of mutexes for lock striping to serialize concurrent mutations per playlist ID. */
    private val playlistMutexes = Array(MUTEX_STRIPES_COUNT) { Mutex() }

    override fun observePlaylists(isOfflineMode: Boolean): Flow<List<Playlist>> = if (isOfflineMode) {
        offlineRepository.observeAllPlaylists()
    } else {
        database.playlistDao().observeAllPlaylists()
            .map { entities -> entities.map { it.toPlaylist() } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    override fun observePlaylistDetails(playlistId: String, isOfflineMode: Boolean): Flow<Playlist?> {
        if (playlistId.isBlank()) return flowOf(null)
        val playlistFlow = database.playlistDao().observePlaylistById(playlistId)
        val songsFlow = if (isOfflineMode) {
            database.playlistDao().observeDownloadedSongsForPlaylist(playlistId)
        } else {
            database.playlistDao().observeSongsForPlaylist(playlistId)
        }
        return combine(playlistFlow, songsFlow) { playlistEntity, songEntities ->
            if (playlistEntity == null) return@combine null
            if (isOfflineMode && songEntities.isEmpty()) return@combine null
            val entries = songEntities.map { it.toChild() }
            val resolvedDuration = if (isOfflineMode || (entries.isNotEmpty() || playlistEntity.songCount == 0)) {
                entries.sumOf { (it.duration ?: 0).coerceAtLeast(0).toLong() }
                    .coerceAtMost(Int.MAX_VALUE.toLong())
                    .toInt()
            } else {
                playlistEntity.duration.coerceAtLeast(UNKNOWN_PLAYLIST_DURATION)
            }
            playlistEntity.toPlaylist(entries = entries).copy(
                songCount = entries.size,
                duration = resolvedDuration
            )
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    override fun observePlaylistIdsContainingSong(songId: String): Flow<Set<String>> {
        if (songId.isBlank()) return flowOf(emptySet())
        return database.playlistDao().observePlaylistIdsContainingSong(songId)
            .map { it.toSet() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    override suspend fun refreshPlaylists(): SubsonicResult<List<Playlist>> = withContext(Dispatchers.IO) {
        if (settingsRepository.isOfflineModeEnabledSync()) {
            return@withContext offlineFailure()
        }
        val client = getSubsonicClient() ?: return@withContext unauthorizedFailure()

        try {
            when (val result = client.getPlaylists()) {
                is SubsonicResult.Success -> {
                    val playlists = result.data.playlists.filter { it.id.isNotBlank() }
                    val serverIds = playlists.mapTo(HashSet(playlists.size)) { it.id }
                    withContext(NonCancellable) {
                        database.withTransaction {
                            if (getSubsonicClient() !== client) return@withTransaction
                            database.playlistDao().insertPlaylists(playlists.map { it.toOfflineEntity() })
                            database.playlistDao().getAllPlaylists()
                                .asSequence()
                                .map { it.id }
                                .filterNot { it in serverIds }
                                .forEach { staleId ->
                                    database.playlistDao().deletePlaylistById(staleId)
                                }
                        }
                    }
                    SubsonicResult.Success(playlists)
                }

                is SubsonicResult.Failure -> result
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            genericFailure()
        }
    }

    override suspend fun refreshPlaylistDetails(playlistId: String): SubsonicResult<Playlist> =
        withContext(Dispatchers.IO) {
            if (playlistId.isBlank()) {
                return@withContext missingParameterFailure()
            }
            if (settingsRepository.isOfflineModeEnabledSync()) {
                return@withContext offlineFailure()
            }
            val initialClient = getSubsonicClient() ?: return@withContext unauthorizedFailure()

            mutexForPlaylist(playlistId).withLock {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    return@withLock offlineFailure()
                }
                val client = getSubsonicClient()
                if (client == null || client !== initialClient) {
                    return@withLock unauthorizedFailure()
                }

                try {
                    when (val result = client.getPlaylist(playlistId)) {
                        is SubsonicResult.Success -> {
                            val playlist = result.data.playlist
                            if (playlist.id.isNotBlank()) {
                                withContext(NonCancellable) {
                                    persistPlaylistInTransaction(playlist, client)
                                }
                            }
                            SubsonicResult.Success(playlist)
                        }

                        is SubsonicResult.Failure -> result
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    genericFailure()
                }
            }
        }

    override suspend fun createPlaylist(name: String, songIds: List<String>): SubsonicResult<PlaylistResponse> =
        withContext(Dispatchers.IO) {
            val trimmedName = name.trim()
            if (trimmedName.isEmpty()) {
                return@withContext missingParameterFailure()
            }
            if (settingsRepository.isOfflineModeEnabledSync()) {
                return@withContext offlineFailure()
            }
            val client = getSubsonicClient() ?: return@withContext unauthorizedFailure()
            val sanitizedSongIds = songIds.filter { it.isNotBlank() }

            try {
                val result = client.createPlaylist(name = trimmedName, songIds = sanitizedSongIds)
                if (result is SubsonicResult.Success) {
                    val createdPlaylist = result.data.playlist
                    if (createdPlaylist.id.isNotBlank()) {
                        withContext(NonCancellable) {
                            try {
                                if (createdPlaylist.entries.isEmpty() && sanitizedSongIds.isNotEmpty()) {
                                    val detailResult = client.getPlaylist(createdPlaylist.id)
                                    if (detailResult is SubsonicResult.Success) {
                                        persistPlaylistInTransaction(detailResult.data.playlist, client)
                                    } else {
                                        database.withTransaction {
                                            if (getSubsonicClient() !== client) return@withTransaction
                                            database.playlistDao().updatePlaylistWithSongIds(
                                                playlist = createdPlaylist.toOfflineEntity(),
                                                songIds = sanitizedSongIds
                                            )
                                        }
                                    }
                                } else {
                                    persistPlaylistInTransaction(createdPlaylist, client)
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                            }
                        }
                    }
                }
                result
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                genericFailure()
            }
        }

    override suspend fun addSongToPlaylist(playlistId: String, songId: String): SubsonicResult<UpdatePlaylistResponse> =
        withContext(Dispatchers.IO) {
            if (playlistId.isBlank() || songId.isBlank()) {
                return@withContext missingParameterFailure()
            }
            if (settingsRepository.isOfflineModeEnabledSync()) {
                return@withContext offlineFailure()
            }
            val initialClient = getSubsonicClient() ?: return@withContext unauthorizedFailure()

            mutexForPlaylist(playlistId).withLock {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    return@withLock offlineFailure()
                }
                val client = getSubsonicClient()
                if (client == null || client !== initialClient) {
                    return@withLock unauthorizedFailure()
                }

                try {
                    val result = client.updatePlaylist(playlistId = playlistId, songIdsToAdd = listOf(songId))
                    if (result is SubsonicResult.Success) {
                        withContext(NonCancellable) {
                            try {
                                val getPlaylistResult = client.getPlaylist(playlistId)
                                if (getPlaylistResult is SubsonicResult.Success) {
                                    persistPlaylistInTransaction(getPlaylistResult.data.playlist, client)
                                } else {
                                    appendSongFallbackInTransaction(
                                        playlistId = playlistId,
                                        songId = songId,
                                        expectedClient = client
                                    )
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                            }
                        }
                    }
                    result
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    genericFailure()
                }
            }
        }

    override suspend fun removeSongFromPlaylist(
        playlistId: String,
        songId: String,
        songIndex: Int?
    ): SubsonicResult<UpdatePlaylistResponse> = withContext(Dispatchers.IO) {
        if (playlistId.isBlank() || songId.isBlank()) {
            return@withContext missingParameterFailure()
        }
        if (settingsRepository.isOfflineModeEnabledSync()) {
            return@withContext offlineFailure()
        }
        val initialClient = getSubsonicClient() ?: return@withContext unauthorizedFailure()

        mutexForPlaylist(playlistId).withLock {
            if (settingsRepository.isOfflineModeEnabledSync()) {
                return@withLock offlineFailure()
            }
            val client = getSubsonicClient()
            if (client == null || client !== initialClient) {
                return@withLock unauthorizedFailure()
            }

            try {
                val getPlaylistResult = client.getPlaylist(playlistId)
                if (getPlaylistResult is SubsonicResult.Failure) {
                    return@withLock getPlaylistResult
                }
                val playlistResponse = (getPlaylistResult as SubsonicResult.Success).data
                val fullPlaylist = playlistResponse.playlist

                val indexesToRemove = if (songIndex != null) {
                    val exactMatch = fullPlaylist.entries.getOrNull(songIndex)?.id == songId
                    if (exactMatch) {
                        listOf(songIndex)
                    } else {
                        val fallbackIndex = fullPlaylist.entries.indexOfFirst { it.id == songId }
                        if (fallbackIndex >= 0) listOf(fallbackIndex) else emptyList()
                    }
                } else {
                    fullPlaylist.entries.mapIndexedNotNull { index, entry ->
                        if (entry.id == songId) index else null
                    }
                }

                if (indexesToRemove.isEmpty()) {
                    withContext(NonCancellable) {
                        try {
                            persistPlaylistInTransaction(fullPlaylist, client)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                        }
                    }
                    return@withLock SubsonicResult.Success(
                        UpdatePlaylistResponse(
                            status = playlistResponse.status,
                            apiVersion = playlistResponse.apiVersion,
                            serverType = playlistResponse.serverType,
                            serverVersion = playlistResponse.serverVersion,
                            isOpenSubsonic = playlistResponse.isOpenSubsonic
                        )
                    )
                }

                val result = client.updatePlaylist(
                    playlistId = playlistId,
                    songIndexesToRemove = indexesToRemove
                )
                if (result is SubsonicResult.Success) {
                    withContext(NonCancellable) {
                        try {
                            val updatedPlaylistResult = client.getPlaylist(playlistId)
                            if (updatedPlaylistResult is SubsonicResult.Success) {
                                persistPlaylistInTransaction(updatedPlaylistResult.data.playlist, client)
                            } else {
                                val indexSet = indexesToRemove.toHashSet()
                                val remainingEntries = fullPlaylist.entries.filterIndexed { index, _ ->
                                    index !in indexSet
                                }
                                val fallbackDuration = remainingEntries
                                    .sumOf { (it.duration ?: 0).coerceAtLeast(0).toLong() }
                                    .coerceAtMost(Int.MAX_VALUE.toLong())
                                    .toInt()
                                val fallbackPlaylist = fullPlaylist.copy(
                                    entries = remainingEntries,
                                    songCount = remainingEntries.size,
                                    duration = fallbackDuration
                                )
                                persistPlaylistInTransaction(fallbackPlaylist, client)
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                        }
                    }
                }
                result
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                genericFailure()
            }
        }
    }

    override suspend fun deletePlaylist(playlistId: String): SubsonicResult<DeletePlaylistResponse> =
        withContext(Dispatchers.IO) {
            if (playlistId.isBlank()) {
                return@withContext missingParameterFailure()
            }
            if (settingsRepository.isOfflineModeEnabledSync()) {
                return@withContext offlineFailure()
            }
            val initialClient = getSubsonicClient() ?: return@withContext unauthorizedFailure()

            mutexForPlaylist(playlistId).withLock {
                if (settingsRepository.isOfflineModeEnabledSync()) {
                    return@withLock offlineFailure()
                }
                val client = getSubsonicClient()
                if (client == null || client !== initialClient) {
                    return@withLock unauthorizedFailure()
                }

                try {
                    val result = client.deletePlaylist(id = playlistId)
                    if (result is SubsonicResult.Success) {
                        withContext(NonCancellable) {
                            try {
                                database.withTransaction {
                                    if (getSubsonicClient() !== client) return@withTransaction
                                    database.playlistDao().deletePlaylistById(playlistId)
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                            }
                        }
                    }
                    result
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    genericFailure()
                }
            }
        }

    /**
     * Atomically upserts all playlist track entities into `offline_songs` (preserving local download,
     * disc number, and starred metadata) along with the playlist entity and ordered cross-references.
     *
     * @param playlist Server-authoritative playlist model containing metadata and track entries.
     * @param expectedClient Authenticated client reference verified inside the transaction to guard against logout races.
     */
    private suspend fun persistPlaylistInTransaction(playlist: Playlist, expectedClient: SubsonicClient) {
        if (playlist.id.isBlank()) return
        val validEntries = playlist.entries.filter { it.id.isNotBlank() }
        val songIds = validEntries.map { it.id }
        database.withTransaction {
            if (getSubsonicClient() !== expectedClient) return@withTransaction
            val existingSongs = database.songDao().getSongsByIds(songIds).associateBy { it.id }
            val songEntitiesById = LinkedHashMap<String, OfflineSongEntity>(validEntries.size)
            for (child in validEntries) {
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
            if (songEntitiesById.isNotEmpty()) {
                database.songDao().insertSongs(songEntitiesById.values.toList())
            }
            database.playlistDao().updatePlaylistWithSongIds(
                playlist = playlist.toOfflineEntity(),
                songIds = songIds
            )
        }
    }

    /**
     * Best-effort local Room fallback appending [songId] to [playlistId] when the follow-up
     * `getPlaylist` fetch fails after a successful `updatePlaylist` addition.
     *
     * @param playlistId Target playlist ID.
     * @param songId Added song ID.
     * @param expectedClient Authenticated client reference verified inside the transaction.
     */
    private suspend fun appendSongFallbackInTransaction(
        playlistId: String,
        songId: String,
        expectedClient: SubsonicClient
    ) {
        database.withTransaction {
            if (getSubsonicClient() !== expectedClient) return@withTransaction
            val existingPlaylist = database.playlistDao().getPlaylistById(playlistId) ?: return@withTransaction
            val currentSongIds = database.playlistDao().getSongIdsForPlaylist(playlistId)
            val addedSong = database.songDao().getSongById(songId)
            val updatedDuration = (existingPlaylist.duration.toLong() + (addedSong?.duration ?: 0).coerceAtLeast(0))
                .coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()
            val updatedSongIds = currentSongIds + songId
            database.playlistDao().updatePlaylistWithSongIds(
                playlist = existingPlaylist.copy(
                    songCount = updatedSongIds.size,
                    duration = updatedDuration
                ),
                songIds = updatedSongIds
            )
        }
    }

    /**
     * Resolves the striped [Mutex] corresponding to [playlistId] to serialize concurrent mutations.
     *
     * @param playlistId Target playlist identifier.
     * @return Striped [Mutex] for [playlistId].
     */
    private fun mutexForPlaylist(playlistId: String): Mutex {
        val index = (playlistId.hashCode() and Int.MAX_VALUE) % MUTEX_STRIPES_COUNT
        return playlistMutexes[index]
    }

    private fun unauthorizedFailure(): SubsonicResult.Failure = SubsonicResult.Failure(
        SubsonicError(code = SubsonicErrorCode.NOT_AUTHORIZED, message = "")
    )

    private fun offlineFailure(): SubsonicResult.Failure = SubsonicResult.Failure(
        SubsonicError(code = SubsonicErrorCode.GENERIC_ERROR, message = "")
    )

    private fun missingParameterFailure(): SubsonicResult.Failure = SubsonicResult.Failure(
        SubsonicError(code = SubsonicErrorCode.MISSING_PARAMETER, message = "")
    )

    private fun genericFailure(): SubsonicResult.Failure = SubsonicResult.Failure(
        SubsonicError(code = SubsonicErrorCode.GENERIC_ERROR, message = "")
    )
}
