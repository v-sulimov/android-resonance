package com.vsulimov.resonance.core

/**
 * Global application constants to prevent magic strings and numbers.
 */
object Constants {
    /** The client name sent to the Subsonic API to identify this app. */
    const val APP_CLIENT_NAME = "Resonance"

    /** HTTPS protocol prefix. */
    const val PROTOCOL_HTTPS = "https://"

    /** HTTP protocol prefix. */
    const val PROTOCOL_HTTP = "http://"

    /** Divisor used to calculate the max memory limit for the LruCache (e.g., 1/8th). */
    const val MEMORY_CACHE_DIVISOR = 8

    /** Kilobyte multiplier (1024 bytes). */
    const val KILOBYTE = 1024

    /** MD5 Hash Algorithm name. */
    const val ALGORITHM_MD5 = "MD5"

    /** Recommended thumbnail size when requesting cover art. */
    const val COVER_ART_THUMBNAIL_SIZE = 300

    /** The number of items to fetch for home screen carousels. */
    const val HOME_CAROUSEL_ITEM_COUNT = 15

    /** The number of tracks to fetch when generating an instant mix. */
    const val INSTANT_MIX_TRACK_COUNT = 50

    /** Maximum number of variables per chunk in SQLite IN/batch clauses (below the 999 limit). */
    const val SQLITE_CHUNK_SIZE = 500

    /** ID prefix used for synthetic album and artist identifiers derived from entity names. */
    const val SYNTHETIC_NAME_PREFIX = "name_"

    /** Android API level introducing the runtime `ACCESS_LOCAL_NETWORK` permission. */
    const val API_LEVEL_LOCAL_NETWORK_PERMISSION = 37
}
