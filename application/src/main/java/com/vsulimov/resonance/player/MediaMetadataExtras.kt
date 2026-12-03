package com.vsulimov.resonance.player

import android.net.Uri

/**
 * Shared constants and URI helpers for attaching lightweight cover art references
 * to Media3 [androidx.media3.common.MediaMetadata] without passing raw bitmap bytes over Binder IPC.
 */
object MediaMetadataExtras {

    /** Bundle extra key storing the Subsonic cover art identifier for a media item. */
    const val EXTRA_COVER_ART_ID = "extra_cover_art_id"

    /** Internal URI scheme identifying Resonance cover art references handled by the session bitmap loader. */
    private const val COVER_ART_URI_SCHEME = "resonance"

    /** Internal URI host for cover art lookups. */
    private const val COVER_ART_URI_HOST = "cover-art"

    /** Path segment indicating that the track has no server cover art and should use the themed fallback. */
    private const val COVER_ART_FALLBACK_SEGMENT = "fallback"

    /** Path segment prefix separating real cover art identifiers from the reserved fallback segment. */
    private const val COVER_ART_ID_SEGMENT = "id"

    /** Expected path segment count for a cover art identifier URI (`id/<coverArtId>`). */
    private const val COVER_ART_ID_SEGMENT_COUNT = 2

    /**
     * Builds an internal [Uri] representing either a Subsonic [coverArtId] or the themed fallback artwork.
     *
     * @param coverArtId Optional Subsonic cover art identifier.
     * @return An internal [Uri] consumable by [com.vsulimov.resonance.player.notification.SubsonicMediaBitmapLoader].
     */
    fun buildCoverArtUri(coverArtId: String?): Uri {
        val trimmedId = coverArtId?.trim().orEmpty()
        return if (trimmedId.isNotEmpty()) {
            Uri.Builder()
                .scheme(COVER_ART_URI_SCHEME)
                .authority(COVER_ART_URI_HOST)
                .appendPath(COVER_ART_ID_SEGMENT)
                .appendPath(trimmedId)
                .build()
        } else {
            Uri.Builder()
                .scheme(COVER_ART_URI_SCHEME)
                .authority(COVER_ART_URI_HOST)
                .appendPath(COVER_ART_FALLBACK_SEGMENT)
                .build()
        }
    }

    /**
     * Extracts the Subsonic cover art identifier from an internal [Uri] created by [buildCoverArtUri].
     *
     * @param uri The artwork [Uri] from [androidx.media3.common.MediaMetadata.artworkUri].
     * @return The non-blank cover art identifier, or `null` if [uri] points to the fallback or is unrecognized.
     */
    fun extractCoverArtId(uri: Uri): String? {
        if ((uri.scheme != COVER_ART_URI_SCHEME) || (uri.authority != COVER_ART_URI_HOST)) {
            return null
        }
        val segments = uri.pathSegments
        if ((segments.size != COVER_ART_ID_SEGMENT_COUNT) || (segments[0] != COVER_ART_ID_SEGMENT)) {
            return null
        }
        return segments[1].trim().takeIf { it.isNotEmpty() }
    }
}
