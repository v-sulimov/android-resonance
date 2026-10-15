package com.vsulimov.resonance.data.db

import androidx.room.TypeConverter

/**
 * Type converters for Room database mapping custom enums to primitive types.
 */
class Converters {

    /**
     * Converts a [DownloadStatus] enum to its [String] name representation.
     *
     * @param status The [DownloadStatus] enum instance to convert.
     * @return String representation of the status, or null.
     */
    @TypeConverter
    fun fromDownloadStatus(status: DownloadStatus?): String? = status?.name

    /**
     * Converts a [String] name representation back to a [DownloadStatus] enum.
     *
     * @param value The string representation of the download status.
     * @return Corresponding [DownloadStatus] enum instance, [DownloadStatus.FAILED] if [value]
     * is unrecognized, or null if [value] is null.
     */
    @TypeConverter
    fun toDownloadStatus(value: String?): DownloadStatus? = value?.let { STATUS_BY_NAME[it] ?: DownloadStatus.FAILED }

    private companion object {
        /**
         * Pre-indexed lookup map from [DownloadStatus.name] to [DownloadStatus] for O(1) conversion.
         */
        val STATUS_BY_NAME: Map<String, DownloadStatus> =
            DownloadStatus.entries.associateBy { it.name }
    }
}
