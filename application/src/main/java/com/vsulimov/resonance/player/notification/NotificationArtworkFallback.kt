package com.vsulimov.resonance.player.notification

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.annotation.ColorInt
import androidx.core.graphics.createBitmap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException

/** Width and height in pixels of the generated fallback notification artwork bitmap. */
private const val FALLBACK_ARTWORK_SIZE_PX = 512

/** Fraction of canvas size used as the radius of the ambient glow behind the emblem. */
private const val GLOW_RADIUS_FRACTION = 0.42f

/** Alpha level (0..255) for the soft radial ambient glow behind the Resonance emblem. */
private const val GLOW_CENTER_ALPHA = 36

/** Outer ring radius as a fraction of the artwork size, matching the app brand mark proportions. */
private const val OUTER_RING_RADIUS_FRACTION = 0.28f

/** Mid ring radius as a fraction of the artwork size. */
private const val MID_RING_RADIUS_FRACTION = 0.21f

/** Inner ring radius as a fraction of the artwork size. */
private const val INNER_RING_RADIUS_FRACTION = 0.138f

/** Central focal core radius as a fraction of the artwork size. */
private const val CORE_RADIUS_FRACTION = 0.06f

/** Outer ring stroke width as a fraction of the artwork size. */
private const val OUTER_RING_STROKE_FRACTION = 0.020f

/** Mid ring stroke width as a fraction of the artwork size. */
private const val MID_RING_STROKE_FRACTION = 0.026f

/** Inner ring stroke width as a fraction of the artwork size. */
private const val INNER_RING_STROKE_FRACTION = 0.032f

/** Alpha level (0..255) for the outermost resonance ring. */
private const val OUTER_RING_ALPHA = 135

/** Alpha level (0..255) for the middle resonance ring. */
private const val MID_RING_ALPHA = 195

/** Alpha level (0..255) for the innermost resonance ring and core. */
private const val FULL_EMBLEM_ALPHA = 255

/**
 * Generates and caches a themed Resonance emblem [Bitmap] used in media notifications
 * and lock-screen controls whenever a track has no album cover art or cover art fails to load.
 *
 * Exposes a lock-free [getCached] fast path safe for the main thread, while [getOrCreate]
 * renders on background threads only when [NotificationThemeColors] changes.
 */
class NotificationArtworkFallback {

    private val renderLock = Any()
    private val clearGeneration = AtomicLong(0L)

    @Volatile
    private var cachedEntry: CachedFallback? = null

    /**
     * Returns the already-rendered fallback [Bitmap] matching [themeColors] without blocking
     * or allocating on the caller's thread, or `null` if it has not been generated yet.
     *
     * @param themeColors Resolved theme colors for the current app appearance.
     * @return Cached fallback [Bitmap], or `null` on cache miss.
     */
    fun getCached(themeColors: NotificationThemeColors): Bitmap? {
        val entry = cachedEntry ?: return null
        return entry.bitmap.takeIf { !it.isRecycled && (entry.themeColors == themeColors) }
    }

    /**
     * Returns a themed fallback [Bitmap] for [themeColors], reusing the cached instance when
     * colors match or rendering it on a background thread when absent.
     *
     * @param themeColors Resolved theme colors for the current app appearance.
     * @return Rendered fallback [Bitmap], or `null` on allocation failure.
     */
    fun getOrCreate(themeColors: NotificationThemeColors): Bitmap? {
        getCached(themeColors)?.let { return it }

        val startGeneration = clearGeneration.get()
        return synchronized(renderLock) {
            getCached(themeColors)?.let { return@synchronized it }

            val generated = renderFallbackBitmap(themeColors)
            if ((generated != null) && (clearGeneration.get() == startGeneration)) {
                cachedEntry = CachedFallback(themeColors = themeColors, bitmap = generated)
            }
            generated
        }
    }

    /**
     * Releases the cached bitmap reference when the owning service shuts down and invalidates
     * any in-flight background renders so they do not repopulate the cache.
     */
    fun clear() {
        clearGeneration.incrementAndGet()
        cachedEntry = null
    }

    /** Immutable snapshot pairing a rendered fallback [bitmap] with its [themeColors]. */
    private data class CachedFallback(
        val themeColors: NotificationThemeColors,
        val bitmap: Bitmap
    )

    /**
     * Renders the tonal background gradient, soft radial highlight, and concentric Resonance rings
     * onto a bounded square [Bitmap].
     */
    private fun renderFallbackBitmap(themeColors: NotificationThemeColors): Bitmap? = try {
        val size = FALLBACK_ARTWORK_SIZE_PX
        val sizeF = size.toFloat()
        val center = sizeF / 2f
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)

        val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                sizeF,
                sizeF,
                themeColors.backgroundStartColor,
                themeColors.backgroundEndColor,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, sizeF, sizeF, backgroundPaint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center,
                center,
                sizeF * GLOW_RADIUS_FRACTION,
                withAlpha(themeColors.emblemColor, GLOW_CENTER_ALPHA),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(center, center, sizeF * GLOW_RADIUS_FRACTION, glowPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }

        ringPaint.color = withAlpha(themeColors.emblemColor, OUTER_RING_ALPHA)
        ringPaint.strokeWidth = sizeF * OUTER_RING_STROKE_FRACTION
        canvas.drawCircle(center, center, sizeF * OUTER_RING_RADIUS_FRACTION, ringPaint)

        ringPaint.color = withAlpha(themeColors.emblemColor, MID_RING_ALPHA)
        ringPaint.strokeWidth = sizeF * MID_RING_STROKE_FRACTION
        canvas.drawCircle(center, center, sizeF * MID_RING_RADIUS_FRACTION, ringPaint)

        ringPaint.color = withAlpha(themeColors.emblemColor, FULL_EMBLEM_ALPHA)
        ringPaint.strokeWidth = sizeF * INNER_RING_STROKE_FRACTION
        canvas.drawCircle(center, center, sizeF * INNER_RING_RADIUS_FRACTION, ringPaint)

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(themeColors.emblemColor, FULL_EMBLEM_ALPHA)
        }
        canvas.drawCircle(center, center, sizeF * CORE_RADIUS_FRACTION, corePaint)

        bitmap
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        null
    }

    /**
     * Combines the RGB channels of [color] with the provided 8-bit [alpha] channel.
     */
    @ColorInt
    private fun withAlpha(@ColorInt color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}
