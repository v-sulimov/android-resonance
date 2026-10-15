package com.vsulimov.resonance.core.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Alpha applied to the fallback icon inside the cover art placeholder. */
private const val PLACEHOLDER_ICON_ALPHA = 0.5f

/** Fraction of the container bounds occupied by the placeholder icon. */
private const val PLACEHOLDER_ICON_SIZE_FRACTION = 0.5f

/**
 * A Composable that asynchronously loads and displays cover art from Subsonic API.
 * Uses [com.vsulimov.resonance.core.imageloader.SubsonicImageLoader] from the
 * [com.vsulimov.resonance.core.di.AppContainer].
 *
 * @param coverArtId The ID of the cover art from the Subsonic API.
 * @param modifier The modifier to be applied to the layout.
 * @param size An optional size hint for the server (e.g., to request a thumbnail).
 * @param contentDescription Text used by accessibility services.
 * @param placeholderIcon Vector icon to render as placeholder while loading or on image loading failure.
 */
@Composable
fun CoverImage(
    coverArtId: String,
    modifier: Modifier = Modifier,
    size: Int? = null,
    contentDescription: String? = null,
    placeholderIcon: ImageVector = Icons.Default.Album
) {
    if (LocalInspectionMode.current) {
        CoverPlaceholder(
            contentDescription = contentDescription,
            placeholderIcon = placeholderIcon,
            modifier = modifier
        )
        return
    }

    val appContainer = getAppContainer()
    val imageLoader = appContainer.imageLoader

    var bitmap by remember(coverArtId, size, imageLoader) {
        mutableStateOf(
            if (coverArtId.isNotBlank()) {
                imageLoader.getFromMemoryCache(coverArtId, size)
            } else {
                null
            }
        )
    }

    if (bitmap == null && coverArtId.isNotBlank()) {
        val isOfflineMode by appContainer.settingsRepository.isOfflineModeEnabledState.collectAsStateWithLifecycle()
        LaunchedEffect(coverArtId, size, imageLoader, isOfflineMode) {
            bitmap = imageLoader.loadCoverArt(coverArtId, size)
        }
    }

    val currentBitmap = bitmap
    if (currentBitmap != null) {
        val imageBitmap = remember(currentBitmap) {
            currentBitmap.asImageBitmap()
        }

        Image(
            bitmap = imageBitmap,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = ContentScale.Crop
        )
    } else {
        CoverPlaceholder(
            contentDescription = contentDescription,
            placeholderIcon = placeholderIcon,
            modifier = modifier
        )
    }
}

/**
 * Fallback placeholder surface shown in inspection mode, while loading, or when cover art is unavailable.
 */
@Composable
private fun CoverPlaceholder(contentDescription: String?, placeholderIcon: ImageVector, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = placeholderIcon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = PLACEHOLDER_ICON_ALPHA),
            modifier = Modifier.fillMaxSize(PLACEHOLDER_ICON_SIZE_FRACTION)
        )
    }
}
