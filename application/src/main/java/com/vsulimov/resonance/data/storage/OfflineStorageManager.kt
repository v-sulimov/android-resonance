package com.vsulimov.resonance.data.storage

import android.content.Context
import android.os.Build
import android.os.storage.StorageManager
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.utils.md5Hex
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Buffer size (128 KB) used when streaming audio downloads to disk. */
private const val AUDIO_BUFFER_SIZE_BYTES = 128 * Constants.KILOBYTE

/** Buffer size (16 KB) used when streaming cover art downloads to disk. */
private const val COVER_BUFFER_SIZE_BYTES = 16 * Constants.KILOBYTE

/** Suffix appended to incomplete temporary files prior to atomic commit. */
private const val TEMP_EXTENSION = ".tmp"

/** Subdirectory inside `filesDir` storing permanent downloaded audio tracks. */
private const val OFFLINE_AUDIO_DIR_NAME = "offline_audio"

/** Subdirectory inside `filesDir` storing permanent offline cover art images. */
private const val OFFLINE_COVERS_DIR_NAME = "offline_covers"

/** Subdirectory inside `cacheDir` storing ephemeral ExoPlayer LRU audio cache. */
private const val AUDIO_CACHE_DIR_NAME = "exoplayer_audio_cache"

/** Fallback audio extension used when the server provides a blank or invalid suffix. */
private const val DEFAULT_AUDIO_EXTENSION = "mp3"

/** Maximum permitted length for sanitized audio file extensions. */
private const val MAX_EXTENSION_LENGTH = 10

/** Maximum UTF-8 byte length for a song ID filename stem before hashing to fit `NAME_MAX`. */
private const val MAX_SONG_ID_FILENAME_BYTES = 180

/** Minimum printable ASCII character code (space) retained in sanitized filenames. */
private const val MIN_PRINTABLE_ASCII_CODE = 0x20

/** ASCII DEL character code stripped from sanitized filenames. */
private const val ASCII_DEL_CODE = 0x7F

/**
 * Manages permanent local storage for offline audio files and cover art.
 *
 * Responsibilities:
 * - Isolation: Audio files stored in `filesDir/offline_audio/`, cover art in `filesDir/offline_covers/`.
 * - Atomic Writes: Downloads write into unique `.tmp` files and are atomically renamed on success.
 * - Disk Space Management: Queries available and used disk space.
 */
class OfflineStorageManager(context: Context) {

    private val appContext = context.applicationContext

    /** Directory storing permanent downloaded audio tracks, resolved lazily without constructor I/O. */
    private val offlineAudioDir: File by lazy { File(appContext.filesDir, OFFLINE_AUDIO_DIR_NAME) }

    /** Directory storing permanent offline cover art images, resolved lazily without constructor I/O. */
    private val offlineCoversDir: File by lazy { File(appContext.filesDir, OFFLINE_COVERS_DIR_NAME) }

    /** Directory storing ephemeral ExoPlayer LRU audio cache, resolved lazily without constructor I/O. */
    val audioCacheDir: File by lazy { File(appContext.cacheDir, AUDIO_CACHE_DIR_NAME) }

    /** Monotonic counter guaranteeing unique temporary filenames across concurrent writes. */
    private val tempFileCounter = AtomicLong(0L)

    /** Set of temporary filenames currently being written so cleanup never deletes active files. */
    private val activeTempFiles: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Ensures one-time orphaned `.tmp` cleanup runs lazily on first background I/O access. */
    private val tempFilesCleanedUp = AtomicBoolean(false)

    /** Synchronization lock protecting initialization and updates of [audioFileIndex]. */
    private val audioIndexLock = Any()

    /** Lazily populated in-memory index mapping sanitized song IDs to on-disk audio filenames. */
    @Volatile
    private var audioFileIndex: ConcurrentHashMap<String, String>? = null

    /**
     * Resolves the target file for a downloaded audio song.
     *
     * @param songId Unique song ID.
     * @param suffix Optional file extension (e.g. "mp3", "flac").
     * @return [File] pointing to the existing non-empty track file or the target path.
     */
    fun getAudioFile(songId: String, suffix: String? = null): File {
        val safeSongId = sanitizeFileName(songId)
        if (!suffix.isNullOrBlank()) {
            val exactFile = File(offlineAudioDir, buildFileNameFromSafeId(safeSongId, suffix))
            if (exactFile.isNonEmptyFile()) {
                return exactFile
            }
        }
        val index = getOrInitAudioIndex()
        val indexedName = index[safeSongId]
        if (indexedName != null) {
            val indexedFile = File(offlineAudioDir, indexedName)
            if (indexedFile.isNonEmptyFile()) {
                return indexedFile
            }
            index.remove(safeSongId, indexedName)
        }
        return File(offlineAudioDir, buildFileNameFromSafeId(safeSongId, suffix))
    }

    /**
     * Checks whether an offline audio file exists on disk.
     *
     * @param songId Unique song ID.
     * @param suffix Optional file extension.
     * @return True if target file exists and is non-empty.
     */
    fun hasAudioFile(songId: String, suffix: String? = null): Boolean = getAudioFile(songId, suffix).isNonEmptyFile()

    /**
     * Atomically saves an audio [InputStream] to disk.
     * Writes to a unique temporary `.tmp` file and commits to the final target upon completion.
     * Note: The caller is responsible for closing [inputStream].
     *
     * @param songId Unique song ID.
     * @param suffix Optional file extension.
     * @param inputStream Input stream containing raw audio data.
     * @param onProgress Optional callback reporting total bytes written.
     * @return The finalized [File] on success.
     * @throws IOException If the stream is empty or writing/committing to disk fails.
     */
    suspend fun saveAudioStream(
        songId: String,
        suffix: String?,
        inputStream: InputStream,
        onProgress: (suspend (bytesWritten: Long) -> Unit)? = null
    ): File = withContext(Dispatchers.IO) {
        val safeSongId = sanitizeFileName(songId)
        val finalFile = File(offlineAudioDir, buildFileNameFromSafeId(safeSongId, suffix))
        val index = getOrInitAudioIndex()

        writeStreamAtomically(
            targetDir = offlineAudioDir,
            finalFile = finalFile,
            inputStream = inputStream,
            bufferSize = AUDIO_BUFFER_SIZE_BYTES,
            onProgress = onProgress
        )

        synchronized(audioIndexLock) {
            val previousName = index.put(safeSongId, finalFile.name)
            if (previousName != null && previousName != finalFile.name) {
                File(offlineAudioDir, previousName).delete()
            }
        }
        finalFile
    }

    /**
     * Deletes a downloaded audio file from local storage, including any zero-byte leftovers.
     *
     * @param songId Unique song ID.
     * @param suffix Optional file extension.
     * @return True if all matching files were successfully deleted or didn't exist.
     */
    fun deleteAudioFile(songId: String, suffix: String? = null): Boolean {
        val safeSongId = sanitizeFileName(songId)
        var allDeleted = true

        if (!suffix.isNullOrBlank()) {
            val exactFile = File(offlineAudioDir, buildFileNameFromSafeId(safeSongId, suffix))
            if (exactFile.exists() && !exactFile.delete()) {
                allDeleted = false
            }
        }

        val index = getOrInitAudioIndex()
        val indexedName = index.remove(safeSongId)
        if (indexedName != null) {
            val indexedFile = File(offlineAudioDir, indexedName)
            if (indexedFile.exists() && !indexedFile.delete()) {
                allDeleted = false
            }
        }

        if (suffix.isNullOrBlank() && offlineAudioDir.exists()) {
            val matchingFiles = offlineAudioDir.listFiles { file ->
                file.isFile && isMatchingAudioFileName(file.name, safeSongId)
            }
            matchingFiles?.forEach { file ->
                if (file.exists() && !file.delete()) {
                    allDeleted = false
                }
            }
        }

        return allDeleted
    }

    /**
     * Resolves the file for an offline cover art item using a hashed cache key.
     *
     * @param coverArtId Cover art unique ID.
     * @return [File] pointing to cover file location in `offline_covers` folder.
     */
    fun getOfflineCoverFile(coverArtId: String): File {
        val cacheKey = md5Hex(coverArtId)
        return File(offlineCoversDir, cacheKey)
    }

    /**
     * Checks if permanent offline cover art exists for the given cover art ID.
     *
     * @param coverArtId Cover art unique ID.
     * @return True if [coverArtId] is non-blank and the file exists and is non-empty.
     */
    fun hasOfflineCover(coverArtId: String): Boolean =
        coverArtId.isNotBlank() && getOfflineCoverFile(coverArtId).isNonEmptyFile()

    /**
     * Atomically saves a cover art [InputStream] to the permanent offline covers directory.
     * Note: The caller is responsible for closing [inputStream].
     *
     * @param coverArtId Cover art unique ID (must not be blank).
     * @param inputStream Stream containing image data.
     * @return Finalized cover [File].
     * @throws IllegalArgumentException If [coverArtId] is blank.
     * @throws IOException If the stream is empty or writing/committing to disk fails.
     */
    suspend fun saveOfflineCoverStream(coverArtId: String, inputStream: InputStream): File =
        withContext(Dispatchers.IO) {
            require(coverArtId.isNotBlank()) { "coverArtId must not be blank" }
            val finalFile = getOfflineCoverFile(coverArtId)
            writeStreamAtomically(
                targetDir = offlineCoversDir,
                finalFile = finalFile,
                inputStream = inputStream,
                bufferSize = COVER_BUFFER_SIZE_BYTES
            )
        }

    /**
     * Calculates total bytes consumed by committed downloaded audio tracks.
     *
     * @return Total size in bytes.
     */
    fun getAudioStorageSizeBytes(): Long {
        cleanupOrphanedTempFilesOnce()
        return calculateCommittedFilesSize(offlineAudioDir)
    }

    /**
     * Calculates total bytes consumed by committed permanent offline cover art files.
     *
     * @return Total size in bytes.
     */
    fun getCoversStorageSizeBytes(): Long {
        cleanupOrphanedTempFilesOnce()
        return calculateCommittedFilesSize(offlineCoversDir)
    }

    /**
     * Calculates total bytes consumed by all offline content (audio + covers).
     *
     * @return Combined size in bytes.
     */
    fun getTotalOfflineStorageSizeBytes(): Long = getAudioStorageSizeBytes() + getCoversStorageSizeBytes()

    /**
     * Returns usable free disk space on internal storage in bytes.
     *
     * Queries [StorageManager.getAllocatableBytes] on API 26+ to account for clearable cached
     * data, falling back to [File.usableSpace].
     *
     * @return Free space in bytes, clamped to at least 0.
     */
    fun getFreeDiskSizeBytes(): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val storageManager = appContext.getSystemService(StorageManager::class.java)
                if (storageManager != null) {
                    val uuid = storageManager.getUuidForPath(appContext.filesDir)
                    return storageManager.getAllocatableBytes(uuid).coerceAtLeast(0L)
                }
            } catch (_: IOException) {
            } catch (_: SecurityException) {
            }
        }
        return appContext.filesDir.usableSpace.coerceAtLeast(0L)
    }

    /**
     * Returns total internal storage capacity in bytes.
     *
     * @return Total capacity in bytes, clamped to at least 0.
     */
    fun getTotalDiskSizeBytes(): Long = appContext.filesDir.totalSpace.coerceAtLeast(0L)

    /**
     * Deletes all downloaded audio files and permanent offline covers.
     */
    fun clearAllOfflineStorage() {
        synchronized(audioIndexLock) {
            audioFileIndex?.clear()
        }
        clearDirectoryContents(offlineAudioDir)
        clearDirectoryContents(offlineCoversDir)
    }

    /**
     * Deletes committed offline cover art files whose names do not match any ID in [validCoverIds],
     * while preserving active temporary `.tmp` files.
     *
     * @param validCoverIds Set of cover art, album, artist, or playlist IDs to retain.
     */
    fun pruneOfflineCovers(validCoverIds: Set<String>) {
        if (!offlineCoversDir.exists()) return
        val validFilenames = validCoverIds
            .asSequence()
            .filter { it.isNotBlank() }
            .mapTo(HashSet(validCoverIds.size)) { getOfflineCoverFile(it).name }

        offlineCoversDir.listFiles()?.forEach { file ->
            if (file.isFile &&
                !file.name.endsWith(TEMP_EXTENSION) &&
                !activeTempFiles.contains(file.name) &&
                file.name !in validFilenames
            ) {
                file.delete()
            }
        }
    }

    /**
     * Deletes all ephemeral cached ExoPlayer audio files without removing the root cache directory.
     */
    fun clearAudioCache() {
        clearDirectoryContents(audioCacheDir)
    }

    /**
     * Streams [inputStream] into a unique temporary file inside [targetDir] and commits it atomically
     * to [finalFile] upon receiving a non-empty stream.
     */
    private suspend fun writeStreamAtomically(
        targetDir: File,
        finalFile: File,
        inputStream: InputStream,
        bufferSize: Int,
        onProgress: (suspend (bytesWritten: Long) -> Unit)? = null
    ): File = withContext(Dispatchers.IO) {
        cleanupOrphanedTempFilesOnce()
        if (!ensureDirExists(targetDir)) {
            throw IOException("Failed to create directory: ${targetDir.name}")
        }

        val tempName = "${finalFile.name}.${tempFileCounter.incrementAndGet()}$TEMP_EXTENSION"
        val tempFile = File(targetDir, tempName)
        activeTempFiles.add(tempName)

        try {
            var totalWritten = 0L
            FileOutputStream(tempFile).use { outputStream ->
                val buffer = ByteArray(bufferSize)
                while (true) {
                    ensureActive()
                    val bytesRead = inputStream.read(buffer)
                    if (bytesRead == -1) break
                    outputStream.write(buffer, 0, bytesRead)
                    totalWritten += bytesRead
                    onProgress?.invoke(totalWritten)
                }
                outputStream.flush()
            }

            if (totalWritten <= 0L) {
                throw IOException("Downloaded stream was empty")
            }

            ensureActive()
            commitTempFile(tempFile, finalFile)
            finalFile
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
            activeTempFiles.remove(tempName)
        }
    }

    /**
     * Atomically renames [tempFile] to [finalFile], falling back to copying with rollback on error.
     */
    private fun commitTempFile(tempFile: File, finalFile: File) {
        if (tempFile.renameTo(finalFile)) {
            return
        }
        try {
            tempFile.copyTo(finalFile, overwrite = true)
        } catch (t: Throwable) {
            finalFile.delete()
            throw t
        }
        tempFile.delete()
    }

    /**
     * Returns the lazily initialized in-memory index of committed audio files in [offlineAudioDir].
     */
    private fun getOrInitAudioIndex(): ConcurrentHashMap<String, String> {
        audioFileIndex?.let { return it }
        return synchronized(audioIndexLock) {
            audioFileIndex?.let { return it }
            cleanupOrphanedTempFilesOnce()
            val index = ConcurrentHashMap<String, String>()
            if (offlineAudioDir.exists()) {
                val names = offlineAudioDir.list()
                if (names != null) {
                    for (name in names) {
                        if (name.endsWith(TEMP_EXTENSION)) continue
                        val dotIndex = name.lastIndexOf('.')
                        if (dotIndex > 0 && dotIndex < name.length - 1) {
                            val file = File(offlineAudioDir, name)
                            if (file.isNonEmptyFile()) {
                                val stem = name.substring(0, dotIndex)
                                index[stem] = name
                            }
                        }
                    }
                }
            }
            audioFileIndex = index
            index
        }
    }

    /**
     * Ensures [dir] exists before writing files to it.
     */
    private fun ensureDirExists(dir: File): Boolean = dir.exists() || dir.mkdirs() || dir.exists()

    /**
     * Sums byte sizes of committed regular files in [dir], excluding temporary `.tmp` files.
     */
    private fun calculateCommittedFilesSize(dir: File): Long {
        if (!dir.exists()) return 0L
        val files = dir.listFiles() ?: return 0L
        var totalBytes = 0L
        for (file in files) {
            if (file.isFile && !file.name.endsWith(TEMP_EXTENSION)) {
                totalBytes += file.length()
            }
        }
        return totalBytes
    }

    /**
     * Deletes all entries inside [dir] without removing [dir] itself.
     */
    private fun clearDirectoryContents(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { it.deleteRecursively() }
    }

    /**
     * Runs orphaned `.tmp` cleanup at most once lazily on the first background storage access.
     */
    private fun cleanupOrphanedTempFilesOnce() {
        if (tempFilesCleanedUp.compareAndSet(false, true)) {
            deleteTempFilesInDir(offlineAudioDir)
            deleteTempFilesInDir(offlineCoversDir)
        }
    }

    /**
     * Deletes inactive `.tmp` files in [dir].
     */
    private fun deleteTempFilesInDir(dir: File) {
        if (!dir.exists()) return
        dir.listFiles { file ->
            file.isFile && file.name.endsWith(TEMP_EXTENSION) && !activeTempFiles.contains(file.name)
        }?.forEach { it.delete() }
    }

    /**
     * Constructs a filename from a pre-sanitized [safeSongId] and sanitized [suffix].
     */
    private fun buildFileNameFromSafeId(safeSongId: String, suffix: String?): String {
        val ext = sanitizeExtension(suffix)
        return "$safeSongId.$ext"
    }

    /**
     * Sanitizes an audio file extension against path traversal, whitespace, and non-alphanumeric characters.
     */
    private fun sanitizeExtension(suffix: String?): String {
        val normalized = suffix?.trim()?.trimStart('.')?.lowercase(Locale.ROOT)
        if (normalized.isNullOrEmpty() || normalized.length > MAX_EXTENSION_LENGTH) {
            return DEFAULT_AUDIO_EXTENSION
        }
        for (index in normalized.indices) {
            val ch = normalized[index]
            if (ch !in 'a'..'z' && ch !in '0'..'9') {
                return DEFAULT_AUDIO_EXTENSION
            }
        }
        return normalized
    }

    /**
     * Sanitizes a song ID against path traversal, control characters, empty stems, and oversized names.
     */
    private fun sanitizeFileName(name: String): String {
        val cleaned = buildString(name.length) {
            for (ch in name) {
                if (ch.code >= MIN_PRINTABLE_ASCII_CODE && ch.code != ASCII_DEL_CODE) {
                    append(ch)
                }
            }
        }.replace("/", "_")
            .replace("\\", "_")
            .replace("..", "_")
            .trim()

        if (cleaned.isEmpty() || cleaned == ".") {
            return md5Hex(name)
        }
        if (cleaned.toByteArray(Charsets.UTF_8).size > MAX_SONG_ID_FILENAME_BYTES) {
            return md5Hex(name)
        }
        return cleaned
    }

    /**
     * Checks whether [fileName] has the exact stem [safeSongId] and a non-empty non-temporary extension.
     */
    private fun isMatchingAudioFileName(fileName: String, safeSongId: String): Boolean {
        if (fileName.endsWith(TEMP_EXTENSION)) return false
        val dotIndex = fileName.lastIndexOf('.')
        return dotIndex == safeSongId.length &&
            fileName.startsWith(safeSongId) &&
            fileName.length > safeSongId.length + 1
    }

    /**
     * Checks whether this [File] is a regular file with non-zero byte length.
     */
    private fun File.isNonEmptyFile(): Boolean = isFile && length() > 0L
}
