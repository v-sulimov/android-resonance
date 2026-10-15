package com.vsulimov.resonance.core.utils

import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText

/** Number of bytes in a kilobyte. */
private const val BYTES_PER_KB = 1024.0

/** Number of bytes in a megabyte. */
private const val BYTES_PER_MB = BYTES_PER_KB * BYTES_PER_KB

/** Number of bytes in a gigabyte. */
private const val BYTES_PER_GB = BYTES_PER_MB * BYTES_PER_KB

/**
 * Threshold in the current unit above which one-decimal rounding (`%.1f`) would produce
 * `1024.0`, triggering promotion to the next unit (e.g., `1.0 MB` instead of `1024.0 KB`).
 */
private const val ROUNDING_PROMOTION_THRESHOLD = 1023.95

/**
 * Utility functions for formatting file and directory size calculations into human-readable strings.
 */
object FileUtils {

    /**
     * Formats a byte count into a human-readable size string (e.g. "0 B", "512.0 KB", "12.4 MB", "1.5 GB").
     *
     * @param bytes Size in bytes.
     * @return Formatted size string as [UiText].
     */
    fun formatFileSize(bytes: Long): UiText {
        if (bytes <= 0L) return UiText.StringResource(R.string.file_size_b, listOf(0L))

        val doubleBytes = bytes.toDouble()
        return when {
            doubleBytes >= BYTES_PER_GB || doubleBytes / BYTES_PER_MB >= ROUNDING_PROMOTION_THRESHOLD ->
                UiText.StringResource(
                    R.string.file_size_gb,
                    listOf(doubleBytes / BYTES_PER_GB)
                )

            doubleBytes >= BYTES_PER_MB || doubleBytes / BYTES_PER_KB >= ROUNDING_PROMOTION_THRESHOLD ->
                UiText.StringResource(
                    R.string.file_size_mb,
                    listOf(doubleBytes / BYTES_PER_MB)
                )

            doubleBytes >= BYTES_PER_KB -> UiText.StringResource(
                R.string.file_size_kb,
                listOf(doubleBytes / BYTES_PER_KB)
            )

            else -> UiText.StringResource(R.string.file_size_b, listOf(bytes))
        }
    }
}
