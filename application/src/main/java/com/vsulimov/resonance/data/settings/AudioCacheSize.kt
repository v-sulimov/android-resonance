package com.vsulimov.resonance.data.settings

import androidx.annotation.StringRes
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants

private const val BYTES_PER_MIB = Constants.KILOBYTE.toLong() * Constants.KILOBYTE
private const val SMALL_CACHE_MIB = 256L
private const val MEDIUM_CACHE_MIB = 512L
private const val LARGE_CACHE_MIB = 1024L

/**
 * Defines available sizes for the ExoPlayer LRU audio cache.
 *
 * @property bytes The maximum cache size in bytes.
 * @property titleResId The string resource ID for the UI label.
 */
enum class AudioCacheSize(val bytes: Long, @StringRes val titleResId: Int) {
    SMALL(SMALL_CACHE_MIB * BYTES_PER_MIB, R.string.audio_cache_size_small),
    MEDIUM(MEDIUM_CACHE_MIB * BYTES_PER_MIB, R.string.audio_cache_size_medium),
    LARGE(LARGE_CACHE_MIB * BYTES_PER_MIB, R.string.audio_cache_size_large)
}
