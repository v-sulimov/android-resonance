package com.vsulimov.resonance.core.utils

/**
 * Utility functions for formatting time durations into user-friendly strings.
 */
object DurationFormatter {

    /** Number of seconds in a standard minute. */
    private const val SECONDS_PER_MINUTE = 60

    /** Number of minutes in a standard hour. */
    private const val MINUTES_PER_HOUR = 60

    /** Total number of seconds in a standard hour. */
    private const val SECONDS_PER_HOUR = SECONDS_PER_MINUTE * MINUTES_PER_HOUR

    /** Threshold below which minutes or seconds require a leading zero pad. */
    private const val TWO_DIGIT_THRESHOLD = 10

    /** Initial character buffer capacity for formatted durations (e.g. "12:34:56"). */
    private const val DURATION_STRING_CAPACITY = 8

    /** Separator character placed between hours, minutes, and seconds. */
    private const val TIME_SEPARATOR = ':'

    /** Leading zero character used for two-digit padding. */
    private const val ZERO_PAD_CHAR = '0'

    /** Default placeholder string returned when the duration is invalid or negative. */
    private const val DEFAULT_DURATION_PLACEHOLDER = "--:--"

    /**
     * Formats duration given in seconds into standard time format string (e.g. "3:45" or "1:12:30").
     *
     * @param seconds Total seconds duration.
     * @return Formatted duration string or "--:--" if null or negative.
     */
    fun formatSeconds(seconds: Int?): String {
        if (seconds == null || seconds < 0) {
            return DEFAULT_DURATION_PLACEHOLDER
        }

        val hours = seconds / SECONDS_PER_HOUR
        val minutes = (seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val secs = seconds % SECONDS_PER_MINUTE

        return buildString(DURATION_STRING_CAPACITY) {
            if (hours > 0) {
                append(hours)
                append(TIME_SEPARATOR)
                appendTwoDigits(minutes)
            } else {
                append(minutes)
            }
            append(TIME_SEPARATOR)
            appendTwoDigits(secs)
        }
    }

    /**
     * Appends an integer formatted as at least two ASCII digits with a leading zero when needed.
     *
     * @param value Non-negative time component.
     */
    private fun StringBuilder.appendTwoDigits(value: Int) {
        if (value < TWO_DIGIT_THRESHOLD) {
            append(ZERO_PAD_CHAR)
        }
        append(value)
    }
}
