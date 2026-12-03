package com.vsulimov.resonance.core.imageloader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.utils.md5Hex
import com.vsulimov.resonance.data.storage.OfflineStorageManager
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Subdirectory inside `cacheDir` where ephemeral cover art files are stored. */
private const val DISK_CACHE_DIR_NAME = "covers"

/** Maximum allowed size for the ephemeral disk cache directory (100 MB). */
private const val MAX_DISK_CACHE_SIZE_BYTES = 100L * Constants.KILOBYTE * Constants.KILOBYTE

/** Target disk cache size (80 MB) after LRU trimming to avoid scanning on every write. */
private const val DISK_CACHE_TRIM_TARGET_BYTES = 80L * Constants.KILOBYTE * Constants.KILOBYTE

/** Suffix appended to incomplete temporary files during download to prevent partial reads. */
private const val TEMP_EXTENSION = ".tmp"

/** Maximum age of an orphaned `.tmp` file before it is swept as stale (10 minutes). */
private const val STALE_TEMP_FILE_MAX_AGE_MS = 10L * 60L * 1000L

/** Default max requested size for images when no size hint is provided, to prevent OOM. */
private const val DEFAULT_MAX_SIZE = 1024

/** Hard upper bound on decoded bitmap width/height to stay safely within GPU texture limits. */
private const val MAX_DECODED_DIMENSION = 2048

/** Number of striped [Mutex] instances used to serialize concurrent loads per cache key. */
private const val LOADING_MUTEXES_COUNT = 64

/** Null-byte delimiter separating cover art ID from normalized size in cache keys. */
private const val CACHE_KEY_SEPARATOR = '\u0000'

/**
 * A custom, lightweight image loader specifically designed for Subsonic cover art.
 *
 * Features:
 * - Multi-level caching: In-memory [LruCache], permanent offline storage (`filesDir/offline_covers/`), and ephemeral disk cache (`cacheDir/covers/`).
 * - Background execution on [Dispatchers.IO].
 * - Uses [SubsonicClient.getCoverArt] to fetch image streams.
 * - Thread-safe striped locking across a fixed pool of [Mutex] instances.
 * - Automatic LRU disk cache trimming with hysteresis to bound ephemeral disk usage.
 * - Safe image downsampling with [BitmapFactory.Options.inSampleSize] to prevent OutOfMemoryError.
 */
class SubsonicImageLoader(
    context: Context,
    private val offlineStorageManager: OfflineStorageManager? = null,
    private val isOfflineModeEnabled: () -> Boolean = { false },
    private val getClient: () -> SubsonicClient?
) {

    /** Application context retained safely without leaking an Activity reference. */
    private val appContext = context.applicationContext

    /**
     * In-memory cache sized to 1/8th of available heap memory.
     */
    private val memoryCache: LruCache<String, Bitmap>

    /** Directory where disk-cached images are stored, resolved lazily without constructor I/O. */
    private val diskCacheDir: File by lazy { File(appContext.cacheDir, DISK_CACHE_DIR_NAME) }

    /** Fixed array of mutexes for lock striping to prevent memory leaks from unbounded maps. */
    private val loadingMutexes = Array(LOADING_MUTEXES_COUNT) { Mutex() }

    /** Synchronization lock object for coordinating disk cache writes, trimming, and invalidation. */
    private val diskCacheLock = Any()

    /** Monotonically increasing generation counter used to discard stale writes after [clearCache]. */
    private val cacheGeneration = AtomicLong(0L)

    /** Tracked ephemeral disk cache size in bytes; `-1L` until the first directory scan completes. */
    private var estimatedDiskCacheSizeBytes: Long = -1L

    /** Snapshot entry used to sort disk cache files safely with a single stat call per file. */
    private data class DiskCacheEntry(val file: File, val lastModified: Long, val length: Long)

    /** Outcome of attempting to decode a cached image file into a [Bitmap]. */
    private sealed interface DecodeResult {
        /** Decoding succeeded with a valid [bitmap]. */
        data class Success(val bitmap: Bitmap) : DecodeResult

        /** File headers were unreadable or invalid, indicating corrupted data. */
        data object Corrupt : DecodeResult

        /** Decoding failed transiently (e.g., out-of-memory) while the file may remain valid. */
        data object Failed : DecodeResult
    }

    init {
        val maxMemoryKb = (Runtime.getRuntime().maxMemory() / Constants.KILOBYTE / Constants.MEMORY_CACHE_DIVISOR)
            .coerceIn(1L, Int.MAX_VALUE.toLong())
            .toInt()

        memoryCache = object : LruCache<String, Bitmap>(maxMemoryKb) {
            override fun sizeOf(key: String, bitmap: Bitmap): Int =
                (bitmap.allocationByteCount / Constants.KILOBYTE).coerceAtLeast(1)
        }
    }

    /**
     * Loads a cover art bitmap for the given [coverArtId].
     *
     * The loading process follows this priority:
     * 1. Check in-memory [LruCache].
     * 2. Check permanent offline covers (`filesDir/offline_covers/`).
     * 3. Check ephemeral disk cache (`cacheDir/covers/`).
     * 4. Download from network via [SubsonicClient].
     *
     * @param coverArtId The ID of the cover art from the Subsonic API.
     * @param size An optional size hint for the server (e.g., to request a thumbnail).
     * @return The loaded [Bitmap], or null if loading fails or the client is not configured.
     */
    suspend fun loadCoverArt(coverArtId: String, size: Int? = null): Bitmap? = withContext(Dispatchers.IO) {
        if (coverArtId.isBlank()) return@withContext null

        val reqSize = normalizeSize(size)
        val memoryKey = buildMemoryCacheKey(coverArtId, reqSize)
        memoryCache[memoryKey]?.let { return@withContext it }

        val generation = cacheGeneration.get()
        val mutex = loadingMutexes[(memoryKey.hashCode() and Int.MAX_VALUE) % LOADING_MUTEXES_COUNT]

        mutex.withLock {
            if (cacheGeneration.get() != generation) return@withContext null
            memoryCache[memoryKey]?.let { return@withContext it }

            offlineStorageManager?.let { storage ->
                val offlineCoverFile = storage.getOfflineCoverFile(coverArtId)
                if (offlineCoverFile.isNonEmptyFile()) {
                    val decodeResult = decodeSampledBitmapFromFile(offlineCoverFile, reqSize)
                    if (decodeResult is DecodeResult.Success) {
                        synchronized(diskCacheLock) {
                            if (cacheGeneration.get() == generation) {
                                memoryCache.put(memoryKey, decodeResult.bitmap)
                                return@withContext decodeResult.bitmap
                            }
                        }
                        return@withContext null
                    }
                }
            }

            val diskFileName = hashString(memoryKey)
            val diskFile = File(diskCacheDir, diskFileName)
            if (diskFile.exists()) {
                val fileLength = diskFile.length()
                if (fileLength > 0L) {
                    when (val decodeResult = decodeSampledBitmapFromFile(diskFile, reqSize)) {
                        is DecodeResult.Success -> {
                            synchronized(diskCacheLock) {
                                if (cacheGeneration.get() == generation) {
                                    diskFile.setLastModified(System.currentTimeMillis())
                                    memoryCache.put(memoryKey, decodeResult.bitmap)
                                    return@withContext decodeResult.bitmap
                                }
                            }
                            return@withContext null
                        }

                        DecodeResult.Failed -> return@withContext null

                        DecodeResult.Corrupt -> deleteCorruptDiskFile(diskFile, fileLength)
                    }
                } else {
                    deleteCorruptDiskFile(diskFile, fileLength)
                }
            }

            if (isOfflineModeEnabled()) return@withContext null
            if (cacheGeneration.get() != generation) return@withContext null

            val client = getClient() ?: return@withContext null
            if (!ensureDiskCacheDirExists()) return@withContext null

            val tempFile = File(diskCacheDir, "${diskFile.name}$TEMP_EXTENSION")
            var committed = false
            try {
                var streamSuccess = false
                try {
                    client.getCoverArt(id = coverArtId, size = reqSize) { inputStream ->
                        inputStream.use { stream ->
                            if (cacheGeneration.get() == generation) {
                                FileOutputStream(tempFile).use { out ->
                                    stream.copyTo(out)
                                    out.flush()
                                }
                                streamSuccess = tempFile.length() > 0L
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }

                if (!streamSuccess || cacheGeneration.get() != generation) {
                    return@withContext null
                }

                val decodeResult = decodeSampledBitmapFromFile(tempFile, reqSize)
                if (decodeResult !is DecodeResult.Success) {
                    return@withContext null
                }
                val decodedBitmap = decodeResult.bitmap

                synchronized(diskCacheLock) {
                    if (cacheGeneration.get() != generation) {
                        return@withContext null
                    }
                    memoryCache.put(memoryKey, decodedBitmap)
                    try {
                        if (!tempFile.renameTo(diskFile)) {
                            tempFile.copyTo(diskFile, overwrite = true)
                            tempFile.delete()
                        }
                        committed = true
                        diskFile.setLastModified(System.currentTimeMillis())
                        trimDiskCacheIfNeededLocked(
                            addedBytes = diskFile.length(),
                            excludeFileName = diskFile.name
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        diskFile.delete()
                    }
                }
                decodedBitmap
            } finally {
                if (!committed) {
                    tempFile.delete()
                }
            }
        }
    }

    /**
     * Attempts to fetch an image synchronously from the in-memory cache.
     * This prevents 1-frame UI flashes for images already in memory.
     *
     * @param coverArtId The ID of the cover art from the Subsonic API.
     * @param size An optional size hint matching the request key.
     * @return The cached [Bitmap], or `null` if not present in memory.
     */
    fun getFromMemoryCache(coverArtId: String, size: Int? = null): Bitmap? {
        if (coverArtId.isBlank()) return null
        return memoryCache[buildMemoryCacheKey(coverArtId, size)]
    }

    /**
     * Returns the current monotonic cache generation counter incremented whenever [clearCache] runs.
     *
     * Downstream bitmap caches (such as notification artwork caches) can compare this value to
     * automatically invalidate derived entries after a user-initiated cache clear.
     *
     * @return Current cache generation number.
     */
    fun getCacheGeneration(): Long = cacheGeneration.get()

    /**
     * Calculates the total size of disk-cached cover art files in bytes.
     *
     * @return Total size in bytes.
     */
    suspend fun getCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        if (!diskCacheDir.exists()) return@withContext 0L
        val files = diskCacheDir.listFiles() ?: return@withContext 0L
        var totalBytes = 0L
        for (file in files) {
            if (file.isFile && !file.name.endsWith(TEMP_EXTENSION)) {
                totalBytes += file.length()
            }
        }
        totalBytes
    }

    /**
     * Clears both the in-memory cache and the disk cache folder, invalidating any in-flight loads.
     */
    suspend fun clearCache() {
        withContext(Dispatchers.IO) {
            synchronized(diskCacheLock) {
                cacheGeneration.incrementAndGet()
                memoryCache.evictAll()
                if (diskCacheDir.exists()) {
                    diskCacheDir.listFiles()?.forEach { it.delete() }
                }
                estimatedDiskCacheSizeBytes = 0L
            }
        }
    }

    /**
     * Ensures [diskCacheDir] exists before writing a cache file on [Dispatchers.IO].
     */
    private fun ensureDiskCacheDirExists(): Boolean =
        diskCacheDir.exists() || diskCacheDir.mkdirs() || diskCacheDir.exists()

    /**
     * Safely decodes a bitmap from a file, downsampling it if necessary to avoid OutOfMemoryError.
     */
    private fun decodeSampledBitmapFromFile(file: File, reqSize: Int): DecodeResult = try {
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(file.absolutePath, boundsOptions)
        if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) {
            DecodeResult.Corrupt
        } else {
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(boundsOptions, reqSize, reqSize)
            }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
            if (bitmap != null) {
                DecodeResult.Success(bitmap)
            } else {
                DecodeResult.Failed
            }
        }
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        DecodeResult.Failed
    }

    /**
     * Deletes a corrupt or zero-byte cached [diskFile] under [diskCacheLock] and updates [estimatedDiskCacheSizeBytes].
     */
    private fun deleteCorruptDiskFile(diskFile: File, expectedLength: Long) {
        synchronized(diskCacheLock) {
            if (diskFile.delete() && estimatedDiskCacheSizeBytes >= 0L) {
                estimatedDiskCacheSizeBytes = (estimatedDiskCacheSizeBytes - expectedLength).coerceAtLeast(0L)
            }
        }
    }

    /**
     * Calculates the optimal inSampleSize factor for downsampling images while capping max dimensions.
     */
    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        if (height <= 0 || width <= 0 || reqWidth <= 0 || reqHeight <= 0) {
            return 1
        }
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        while (width / inSampleSize > MAX_DECODED_DIMENSION || height / inSampleSize > MAX_DECODED_DIMENSION) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    /**
     * Trims oldest disk cache files when total size exceeds [MAX_DISK_CACHE_SIZE_BYTES],
     * also sweeping stale temporary files left by crashed writes. Caller must hold [diskCacheLock].
     */
    private fun trimDiskCacheIfNeededLocked(addedBytes: Long, excludeFileName: String) {
        if (estimatedDiskCacheSizeBytes >= 0L) {
            estimatedDiskCacheSizeBytes += addedBytes
            if (estimatedDiskCacheSizeBytes <= MAX_DISK_CACHE_SIZE_BYTES) {
                return
            }
        }

        val allFiles = diskCacheDir.listFiles() ?: return
        val now = System.currentTimeMillis()
        val entries = ArrayList<DiskCacheEntry>(allFiles.size)
        var currentSize = 0L

        for (file in allFiles) {
            if (!file.isFile) continue
            if (file.name.endsWith(TEMP_EXTENSION)) {
                if (now - file.lastModified() > STALE_TEMP_FILE_MAX_AGE_MS) {
                    file.delete()
                }
            } else {
                val length = file.length()
                currentSize += length
                if (file.name != excludeFileName) {
                    entries.add(DiskCacheEntry(file = file, lastModified = file.lastModified(), length = length))
                }
            }
        }

        if (currentSize > MAX_DISK_CACHE_SIZE_BYTES) {
            entries.sortWith(compareBy<DiskCacheEntry> { it.lastModified }.thenBy { it.file.name })
            for (entry in entries) {
                if (currentSize <= DISK_CACHE_TRIM_TARGET_BYTES) break
                if (entry.file.delete()) {
                    currentSize -= entry.length
                }
            }
        }

        estimatedDiskCacheSizeBytes = currentSize
    }

    /**
     * Normalizes an optional requested dimension into the supported `[1, MAX_DECODED_DIMENSION]` range.
     */
    private fun normalizeSize(size: Int?): Int = (size ?: DEFAULT_MAX_SIZE).coerceIn(1, MAX_DECODED_DIMENSION)

    /**
     * Builds the in-memory cache key without cryptographic hashing so synchronous lookups remain allocation-light.
     */
    private fun buildMemoryCacheKey(id: String, size: Int?): String = "$id$CACHE_KEY_SEPARATOR${normalizeSize(size)}"

    /**
     * Creates an MD5 hash of a string to ensure it is safe to use as a filename.
     */
    private fun hashString(input: String): String = md5Hex(input)

    /**
     * Checks if the file exists and has non-zero length.
     */
    private fun File.isNonEmptyFile(): Boolean = exists() && length() > 0L
}
