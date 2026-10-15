package com.vsulimov.resonance.data.repository

import androidx.room.withTransaction
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.data.db.ResonanceDatabase
import com.vsulimov.resonance.data.settings.SettingsRepository
import com.vsulimov.resonance.domain.repository.FavoritesRepository
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Implementation of [FavoritesRepository] using [SubsonicClient] and syncing starred flags to local Room database.
 *
 * @property settingsRepository [SettingsRepository] used to verify offline mode status.
 * @property database [ResonanceDatabase] used to sync starred status to Room entities.
 * @property getSubsonicClient Provider function to get the current authenticated [SubsonicClient].
 */
class DefaultFavoritesRepository(
    private val settingsRepository: SettingsRepository,
    private val database: ResonanceDatabase,
    private val getSubsonicClient: () -> SubsonicClient?
) : FavoritesRepository {

    /** Constants and error messages for [DefaultFavoritesRepository]. */
    companion object {
        private const val TOGGLE_MUTEXES_COUNT = 64
        private const val PREFIX_SONG = "song"
        private const val PREFIX_ALBUM = "album"
        private const val PREFIX_ARTIST = "artist"
        private const val KEY_SEPARATOR = '\u0000'
        private const val ERROR_NOT_AUTHENTICATED = "Not authenticated"
        private const val ERROR_OFFLINE_MODE = "Favorite actions are disabled in offline mode"
        private const val ERROR_BLANK_ID = "Favorite item ID must not be blank"
    }

    private val _starredSongIds = MutableStateFlow<Set<String>>(emptySet())
    override val starredSongIds: StateFlow<Set<String>> = _starredSongIds.asStateFlow()

    private val _starredAlbumIds = MutableStateFlow<Set<String>>(emptySet())
    override val starredAlbumIds: StateFlow<Set<String>> = _starredAlbumIds.asStateFlow()

    private val _starredArtistIds = MutableStateFlow<Set<String>>(emptySet())
    override val starredArtistIds: StateFlow<Set<String>> = _starredArtistIds.asStateFlow()

    /** Fixed array of mutexes for lock striping to serialize concurrent toggles per item. */
    private val toggleMutexes = Array(TOGGLE_MUTEXES_COUNT) { Mutex() }

    /** Monotonically increasing session generation counter incremented on [clearFavorites]. */
    private val sessionGeneration = AtomicLong(0L)

    override suspend fun loadFavorites(): Result<Unit> = withContext(Dispatchers.IO) {
        if (settingsRepository.isOfflineModeEnabledSync()) {
            return@withContext Result.success(Unit)
        }
        val client = getSubsonicClient()
            ?: return@withContext Result.failure(IllegalStateException(ERROR_NOT_AUTHENTICATED))
        val startGeneration = sessionGeneration.get()

        try {
            when (val result = client.getStarred()) {
                is SubsonicResult.Success -> {
                    val songs = buildSet(result.data.songs.size) {
                        result.data.songs.forEach { song ->
                            if (song.id.isNotBlank()) add(song.id)
                        }
                    }
                    val albums = buildSet(result.data.albums.size) {
                        result.data.albums.forEach { album ->
                            if (album.id.isNotBlank()) add(album.id)
                        }
                    }
                    val artists = buildSet(result.data.artists.size) {
                        result.data.artists.forEach { artist ->
                            if (artist.id.isNotBlank()) add(artist.id)
                        }
                    }

                    applySyncedStarredIds(
                        startGeneration = startGeneration,
                        songs = songs,
                        albums = albums,
                        artists = artists
                    ) ?: return@withContext Result.failure(IllegalStateException(ERROR_NOT_AUTHENTICATED))

                    Result.success(Unit)
                }

                is SubsonicResult.Failure -> Result.failure(result.error)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    override suspend fun syncStarredIds(
        songIds: Collection<String>,
        albumIds: Collection<String>,
        artistIds: Collection<String>
    ) {
        withContext(Dispatchers.IO) {
            if (settingsRepository.isOfflineModeEnabledSync()) return@withContext
            val startGeneration = sessionGeneration.get()
            val songs = buildSet(songIds.size) {
                songIds.forEach { id ->
                    if (id.isNotBlank()) add(id)
                }
            }
            val albums = buildSet(albumIds.size) {
                albumIds.forEach { id ->
                    if (id.isNotBlank()) add(id)
                }
            }
            val artists = buildSet(artistIds.size) {
                artistIds.forEach { id ->
                    if (id.isNotBlank()) add(id)
                }
            }
            applySyncedStarredIds(
                startGeneration = startGeneration,
                songs = songs,
                albums = albums,
                artists = artists
            )
        }
    }

    /**
     * Atomically publishes synced starred IDs to in-memory state flows and Room if the active
     * session generation has not changed.
     *
     * @param startGeneration Session generation captured prior to the fetch or sync start.
     * @param songs Deduplicated non-blank starred song IDs.
     * @param albums Deduplicated non-blank starred album IDs.
     * @param artists Deduplicated non-blank starred artist IDs.
     * @return [Unit] if applied for the matching session generation, or `null` if superseded by logout.
     */
    private suspend fun applySyncedStarredIds(
        startGeneration: Long,
        songs: Set<String>,
        albums: Set<String>,
        artists: Set<String>
    ): Unit? {
        if (sessionGeneration.get() != startGeneration) {
            return null
        }

        _starredSongIds.value = songs
        _starredAlbumIds.value = albums
        _starredArtistIds.value = artists

        withContext(NonCancellable) {
            database.withTransaction {
                if (sessionGeneration.get() != startGeneration) return@withTransaction
                database.songDao().updateSongsStarredStatus(songs.toList())
                database.albumDao().updateAlbumsStarredStatus(albums.toList())
                database.artistDao().updateArtistsStarredStatus(artists.toList())
            }
        }
        return Unit
    }

    override suspend fun toggleSongFavorite(songId: String): Result<Boolean> = toggleFavorite(
        entityPrefix = PREFIX_SONG,
        itemId = songId,
        stateFlow = _starredSongIds,
        executeRequest = { client, shouldStar ->
            if (shouldStar) {
                client.star(ids = listOf(songId))
            } else {
                client.unstar(ids = listOf(songId))
            }
        },
        updateDatabase = { id, isStarred ->
            database.songDao().updateSongStarred(id, isStarred)
        }
    )

    override suspend fun toggleAlbumFavorite(albumId: String): Result<Boolean> = toggleFavorite(
        entityPrefix = PREFIX_ALBUM,
        itemId = albumId,
        stateFlow = _starredAlbumIds,
        executeRequest = { client, shouldStar ->
            if (shouldStar) {
                client.star(albumIds = listOf(albumId))
            } else {
                client.unstar(albumIds = listOf(albumId))
            }
        },
        updateDatabase = { id, isStarred ->
            database.albumDao().updateAlbumStarred(id, isStarred)
        }
    )

    override suspend fun toggleArtistFavorite(artistId: String): Result<Boolean> = toggleFavorite(
        entityPrefix = PREFIX_ARTIST,
        itemId = artistId,
        stateFlow = _starredArtistIds,
        executeRequest = { client, shouldStar ->
            if (shouldStar) {
                client.star(artistIds = listOf(artistId))
            } else {
                client.unstar(artistIds = listOf(artistId))
            }
        },
        updateDatabase = { id, isStarred ->
            database.artistDao().updateArtistStarred(id, isStarred)
        }
    )

    override fun registerStarredSong(songId: String) {
        if (songId.isBlank()) return
        _starredSongIds.update { it + songId }
    }

    override fun registerStarredSongs(songIds: Collection<String>) {
        registerStarredIds(_starredSongIds, songIds)
    }

    override fun registerStarredAlbum(albumId: String) {
        if (albumId.isBlank()) return
        _starredAlbumIds.update { it + albumId }
    }

    override fun registerStarredAlbums(albumIds: Collection<String>) {
        registerStarredIds(_starredAlbumIds, albumIds)
    }

    /**
     * Atomically merges non-blank identifiers from [ids] into [stateFlow] only if any new IDs exist.
     */
    private fun registerStarredIds(stateFlow: MutableStateFlow<Set<String>>, ids: Collection<String>) {
        if (ids.isEmpty()) return
        stateFlow.update { current ->
            var updated: MutableSet<String>? = null
            for (id in ids) {
                if ((id.isNotBlank()) && (id !in current)) {
                    if (updated == null) {
                        updated = HashSet(current.size + ids.size)
                        updated.addAll(current)
                    }
                    updated.add(id)
                }
            }
            updated ?: current
        }
    }

    override fun registerStarredArtist(artistId: String) {
        if (artistId.isBlank()) return
        _starredArtistIds.update { it + artistId }
    }

    override fun clearFavorites() {
        sessionGeneration.incrementAndGet()
        _starredSongIds.value = emptySet()
        _starredAlbumIds.value = emptySet()
        _starredArtistIds.value = emptySet()
    }

    /**
     * Performs a serialized optimistic favorite toggle for a single entity, syncing the server
     * mutation and Room database while protecting against double-tap, cancellation, and logout races.
     *
     * @param entityPrefix Entity namespace prefix used for mutex striping.
     * @param itemId Unique ID of the target item.
     * @param stateFlow Backing [MutableStateFlow] holding starred IDs for this entity type.
     * @param executeRequest Network call executing `star` or `unstar` on [SubsonicClient].
     * @param updateDatabase Suspend database update syncing the new starred flag in Room.
     * @return [Result] with the resulting starred state on success or the underlying error on failure.
     */
    private suspend fun <T> toggleFavorite(
        entityPrefix: String,
        itemId: String,
        stateFlow: MutableStateFlow<Set<String>>,
        executeRequest: suspend (SubsonicClient, Boolean) -> SubsonicResult<T>,
        updateDatabase: suspend (String, Boolean) -> Unit
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (itemId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException(ERROR_BLANK_ID))
        }
        if (settingsRepository.isOfflineModeEnabledSync()) {
            return@withContext Result.failure(IllegalStateException(ERROR_OFFLINE_MODE))
        }
        val client = getSubsonicClient()
            ?: return@withContext Result.failure(IllegalStateException(ERROR_NOT_AUTHENTICATED))

        val stripeMutex = mutexForItem(entityPrefix, itemId)
        stripeMutex.withLock {
            if (settingsRepository.isOfflineModeEnabledSync()) {
                return@withLock Result.failure(IllegalStateException(ERROR_OFFLINE_MODE))
            }
            val startGeneration = sessionGeneration.get()
            val currentlyStarred = stateFlow.value.contains(itemId)
            val newStarred = !currentlyStarred

            stateFlow.update { if (newStarred) it + itemId else it - itemId }
            var serverConfirmed = false

            try {
                when (val result = executeRequest(client, newStarred)) {
                    is SubsonicResult.Success -> {
                        if (sessionGeneration.get() != startGeneration) {
                            return@withLock Result.failure(IllegalStateException(ERROR_NOT_AUTHENTICATED))
                        }
                        serverConfirmed = true
                        stateFlow.update { if (newStarred) it + itemId else it - itemId }
                        withContext(NonCancellable) {
                            if (sessionGeneration.get() == startGeneration) {
                                updateDatabase(itemId, newStarred)
                            }
                        }
                        Result.success(newStarred)
                    }

                    is SubsonicResult.Failure -> {
                        if (sessionGeneration.get() == startGeneration) {
                            stateFlow.update { if (currentlyStarred) it + itemId else it - itemId }
                        }
                        Result.failure(result.error)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) {
                    if (!serverConfirmed && (sessionGeneration.get() == startGeneration)) {
                        stateFlow.update { if (currentlyStarred) it + itemId else it - itemId }
                    }
                    throw e
                }
                if (sessionGeneration.get() == startGeneration) {
                    stateFlow.update { if (currentlyStarred) it + itemId else it - itemId }
                }
                Result.failure(e)
            }
        }
    }

    /**
     * Resolves the striped [Mutex] corresponding to [entityPrefix] and [itemId].
     *
     * @param entityPrefix Entity namespace prefix.
     * @param itemId Target entity identifier.
     * @return Striped [Mutex] for serializing toggles on the same item.
     */
    private fun mutexForItem(entityPrefix: String, itemId: String): Mutex {
        val key = "$entityPrefix$KEY_SEPARATOR$itemId"
        val index = (key.hashCode() and Int.MAX_VALUE) % TOGGLE_MUTEXES_COUNT
        return toggleMutexes[index]
    }
}
