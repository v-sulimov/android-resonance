package com.vsulimov.resonance.player.notification

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.core.graphics.scale
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.vsulimov.resonance.core.imageloader.SubsonicImageLoader
import com.vsulimov.resonance.player.MediaMetadataExtras
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Bounded pixel dimension for cover art passed to notifications and system media controls. */
private const val NOTIFICATION_ARTWORK_SIZE_PX = 512

/** Maximum number of bounded notification cover bitmaps cached in memory across updates. */
private const val BOUNDED_ARTWORK_CACHE_MAX_ENTRIES = 8

/** Image MIME types supported by [BitmapFactory] across all supported API levels (API 24+). */
private val BASE_SUPPORTED_IMAGE_MIME_TYPES = setOf(
    "image/jpeg",
    "image/jpg",
    "image/png",
    "image/webp",
    "image/bmp",
    "image/gif"
)

/** HEIF/HEIC MIME types supported by [BitmapFactory] starting on Android 9 (API 28). */
private val HEIF_IMAGE_MIME_TYPES = setOf(
    "image/heic",
    "image/heif"
)

/** Error message used when both album artwork and fallback bitmap creation fail. */
private const val ERROR_ARTWORK_UNAVAILABLE = "Notification artwork is unavailable"

/**
 * Media3 [BitmapLoader] backed by [SubsonicImageLoader] with bounded artwork caching and
 * automatic themed fallback artwork.
 *
 * Loads cover art through the app's multi-level cache (memory, permanent offline covers, ephemeral
 * disk cache, and Subsonic network when online) at a bounded resolution safe for Binder IPC and
 * heap memory, caching the bounded bitmaps so repeated notification refreshes resolve synchronously
 * without flickering or re-allocating. Whenever a track lacks cover art or loading fails, returns
 * the themed Resonance emblem bitmap from [artworkFallback].
 *
 * @property imageLoader Application cover art loader enforcing caching and Offline Mode isolation.
 * @property artworkFallback Generator and cache for the themed Resonance fallback artwork.
 * @property themeColorsProvider Provider returning the current [NotificationThemeColors].
 * @property scope Coroutine scope bound to [com.vsulimov.resonance.player.service.ResonanceMediaService].
 */
@UnstableApi
class SubsonicMediaBitmapLoader(
    private val imageLoader: SubsonicImageLoader,
    private val artworkFallback: NotificationArtworkFallback,
    private val themeColorsProvider: () -> NotificationThemeColors,
    private val scope: CoroutineScope
) : BitmapLoader {

    private val boundedArtworkCache = LruCache<String, BoundedArtworkEntry>(BOUNDED_ARTWORK_CACHE_MAX_ENTRIES)

    override fun supportsMimeType(mimeType: String): Boolean {
        val normalized = mimeType.lowercase(Locale.ROOT)
        return (normalized in BASE_SUPPORTED_IMAGE_MIME_TYPES) ||
            ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) && (normalized in HEIF_IMAGE_MIME_TYPES))
    }

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch(Dispatchers.IO) {
            try {
                val decoded = decodeSampledBitmap(data)
                val resolved = decoded ?: resolveFallbackBitmap()
                if (resolved != null) {
                    future.set(resolved)
                } else {
                    future.setException(IllegalStateException(ERROR_ARTWORK_UNAVAILABLE))
                }
            } catch (e: CancellationException) {
                future.cancel(false)
                throw e
            } catch (t: Throwable) {
                val fallback = resolveFallbackBitmap()
                if (fallback != null) {
                    future.set(fallback)
                } else {
                    future.setException(t)
                }
            }
        }
        bindJobAndFuture(job, future)
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val coverArtId = MediaMetadataExtras.extractCoverArtId(uri)
        return loadCoverArtOrFallback(coverArtId)
    }

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> {
        metadata.artworkData?.let { return decodeBitmap(it) }

        val extraCoverArtId = metadata.extras
            ?.getString(MediaMetadataExtras.EXTRA_COVER_ART_ID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (extraCoverArtId != null) {
            return loadCoverArtOrFallback(extraCoverArtId)
        }

        val uriCoverArtId = metadata.artworkUri?.let(MediaMetadataExtras::extractCoverArtId)
        return loadCoverArtOrFallback(uriCoverArtId)
    }

    /**
     * Evicts all cached bounded notification bitmaps when the owning service shuts down.
     */
    fun clear() {
        boundedArtworkCache.evictAll()
    }

    /**
     * Loads the Subsonic cover art for [coverArtId] or falls back to the themed Resonance emblem.
     * Returns an already-completed future synchronously on bounded cache or memory cache hit.
     */
    private fun loadCoverArtOrFallback(coverArtId: String?): ListenableFuture<Bitmap> {
        if (coverArtId.isNullOrBlank()) {
            return loadFallbackFuture()
        }

        val currentGeneration = imageLoader.getCacheGeneration()
        boundedArtworkCache[coverArtId]?.let { entry ->
            if ((entry.cacheGeneration == currentGeneration) && !entry.bitmap.isRecycled) {
                return Futures.immediateFuture(entry.bitmap)
            }
            boundedArtworkCache.remove(coverArtId)
        }

        imageLoader.getFromMemoryCache(coverArtId, NOTIFICATION_ARTWORK_SIZE_PX)?.let { cached ->
            if (!cached.isRecycled && isWithinArtworkBounds(cached)) {
                boundedArtworkCache.put(
                    coverArtId,
                    BoundedArtworkEntry(cacheGeneration = currentGeneration, bitmap = cached)
                )
                return Futures.immediateFuture(cached)
            }
        }

        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch(Dispatchers.IO) {
            try {
                val startGeneration = imageLoader.getCacheGeneration()
                val loaded = imageLoader.loadCoverArt(coverArtId, NOTIFICATION_ARTWORK_SIZE_PX)
                val bounded = loaded?.takeUnless { it.isRecycled }?.let(::boundBitmapSize)
                if ((bounded != null) && (imageLoader.getCacheGeneration() == startGeneration)) {
                    boundedArtworkCache.put(
                        coverArtId,
                        BoundedArtworkEntry(cacheGeneration = startGeneration, bitmap = bounded)
                    )
                }
                val resolved = bounded ?: resolveFallbackBitmap()
                if (resolved != null) {
                    future.set(resolved)
                } else {
                    future.setException(IllegalStateException(ERROR_ARTWORK_UNAVAILABLE))
                }
            } catch (e: CancellationException) {
                future.cancel(false)
                throw e
            } catch (t: Throwable) {
                val fallback = resolveFallbackBitmap()
                if (fallback != null) {
                    future.set(fallback)
                } else {
                    future.setException(t)
                }
            }
        }
        bindJobAndFuture(job, future)
        return future
    }

    /**
     * Returns an immediate [ListenableFuture] when the themed fallback bitmap is already cached,
     * or renders it asynchronously on [Dispatchers.Default] without blocking the main thread.
     */
    private fun loadFallbackFuture(): ListenableFuture<Bitmap> {
        val themeColors = themeColorsProvider()
        artworkFallback.getCached(themeColors)?.let { cached ->
            return Futures.immediateFuture(cached)
        }

        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch(Dispatchers.Default) {
            try {
                val fallback = artworkFallback.getOrCreate(themeColors)
                if (fallback != null) {
                    future.set(fallback)
                } else {
                    future.setException(IllegalStateException(ERROR_ARTWORK_UNAVAILABLE))
                }
            } catch (e: CancellationException) {
                future.cancel(false)
                throw e
            } catch (t: Throwable) {
                future.setException(t)
            }
        }
        bindJobAndFuture(job, future)
        return future
    }

    /**
     * Links cancellation bidirectionally between a background [Job] and its [SettableFuture].
     */
    private fun bindJobAndFuture(job: Job, future: SettableFuture<Bitmap>) {
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                future.cancel(false)
            }
        }
        future.addListener(
            {
                if (future.isCancelled) {
                    job.cancel()
                }
            },
            MoreExecutors.directExecutor()
        )
    }

    /**
     * Resolves the cached or rendered fallback bitmap matching the current app theme on a background thread.
     */
    private fun resolveFallbackBitmap(): Bitmap? = artworkFallback.getOrCreate(themeColorsProvider())

    /** Cached bounded notification bitmap paired with its [SubsonicImageLoader] cache generation. */
    private data class BoundedArtworkEntry(
        val cacheGeneration: Long,
        val bitmap: Bitmap
    )

    /**
     * Decodes a byte array into a downsampled [Bitmap] bounded to [NOTIFICATION_ARTWORK_SIZE_PX] per side.
     */
    private fun decodeSampledBitmap(data: ByteArray): Bitmap? = try {
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(data, 0, data.size, boundsOptions)
        if ((boundsOptions.outWidth <= 0) || (boundsOptions.outHeight <= 0)) {
            null
        } else {
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(
                    rawWidth = boundsOptions.outWidth,
                    rawHeight = boundsOptions.outHeight
                )
            }
            BitmapFactory.decodeByteArray(data, 0, data.size, decodeOptions)
        }
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        null
    }

    /**
     * Returns `true` when both dimensions of [bitmap] stay within [NOTIFICATION_ARTWORK_SIZE_PX].
     */
    private fun isWithinArtworkBounds(bitmap: Bitmap): Boolean =
        (bitmap.width <= NOTIFICATION_ARTWORK_SIZE_PX) && (bitmap.height <= NOTIFICATION_ARTWORK_SIZE_PX)

    /**
     * Returns [bitmap] unchanged when already within [NOTIFICATION_ARTWORK_SIZE_PX], or creates a
     * proportionally scaled copy safe for notification and MediaSession Binder IPC without mutating
     * or recycling the shared cached source bitmap.
     */
    private fun boundBitmapSize(bitmap: Bitmap): Bitmap? {
        val width = bitmap.width
        val height = bitmap.height
        if ((width <= 0) || (height <= 0)) {
            return null
        }
        if (isWithinArtworkBounds(bitmap)) {
            return bitmap
        }
        val maxDimension = maxOf(width, height).toFloat()
        val scale = NOTIFICATION_ARTWORK_SIZE_PX.toFloat() / maxDimension
        val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
        return try {
            bitmap.scale(targetWidth, targetHeight)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            null
        }
    }

    /**
     * Computes a power-of-two `inSampleSize` so the decoded dimensions stay within [NOTIFICATION_ARTWORK_SIZE_PX].
     */
    private fun calculateInSampleSize(rawWidth: Int, rawHeight: Int): Int {
        var inSampleSize = 1
        while (
            ((rawWidth / inSampleSize) > NOTIFICATION_ARTWORK_SIZE_PX) ||
            ((rawHeight / inSampleSize) > NOTIFICATION_ARTWORK_SIZE_PX)
        ) {
            inSampleSize *= 2
        }
        return inSampleSize
    }
}
