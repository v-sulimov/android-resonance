package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.CoverImage
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.theme.Dimens

/** Aspect ratio for square grid artwork cards. */
private const val SQUARE_ASPECT_RATIO = 1f

/**
 * Reusable grid item composable displaying a square artwork card with title and subtitle.
 *
 * @param title Primary title string.
 * @param subtitle Optional secondary subtitle string.
 * @param coverArtId Optional cover art identifier for remote image loading.
 * @param placeholderIcon Fallback vector icon when cover art is unavailable.
 * @param onClick Callback triggered when the grid item is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param onLongClick Optional callback triggered when the grid item is long-pressed.
 * @param isDownloaded True if the item is saved for offline playback.
 * @param downloadStatus Optional [DownloadStatus] state to render a download indicator badge.
 * @param isQueuePaused True if active download queue processing is currently paused.
 */
@Composable
fun MediaGridItem(
    title: String,
    subtitle: String?,
    coverArtId: String?,
    placeholderIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isDownloaded: Boolean = false,
    downloadStatus: DownloadStatus? = null,
    isQueuePaused: Boolean = false
) {
    val showDownloadedBadge = DownloadUtils.isDownloadCompleted(isDownloaded, downloadStatus)
    val isDownloadingOrQueued = DownloadUtils.isDownloadActive(downloadStatus)

    val cardShape = MaterialTheme.shapes.medium
    val itemClipShape = remember(cardShape) {
        cardShape.copy(
            bottomStart = ZeroCornerSize,
            bottomEnd = ZeroCornerSize
        )
    }

    Column(
        modifier = modifier
            .clip(itemClipShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(SQUARE_ASPECT_RATIO),
            shape = cardShape
        ) {
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                CoverImage(
                    coverArtId = coverArtId.orEmpty(),
                    size = Constants.COVER_ART_THUMBNAIL_SIZE,
                    modifier = Modifier.fillMaxSize(),
                    placeholderIcon = placeholderIcon
                )

                if (isDownloadingOrQueued && downloadStatus != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(Dimens.paddingSmall)
                            .background(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = CircleShape
                            )
                            .padding(Dimens.paddingExtraSmall)
                    ) {
                        DownloadStateIndicator(
                            status = downloadStatus,
                            isQueuePaused = isQueuePaused
                        )
                    }
                } else if (showDownloadedBadge) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(Dimens.paddingSmall)
                            .background(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = CircleShape
                            )
                            .padding(Dimens.paddingExtraSmall)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = stringResource(R.string.cd_downloaded),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(Dimens.iconExtraSmall)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

        val density = LocalDensity.current
        val titleLineHeight = MaterialTheme.typography.titleSmall.lineHeight
        val subtitleLineHeight = MaterialTheme.typography.bodySmall.lineHeight
        val minTextContainerHeight = remember(density, titleLineHeight, subtitleLineHeight) {
            with(density) {
                val titleDp = if (titleLineHeight.isSp) titleLineHeight.toDp() else Dimens.paddingLarge
                val subtitleDp = if (subtitleLineHeight.isSp) subtitleLineHeight.toDp() else Dimens.paddingMedium
                titleDp + subtitleDp
            }
        }

        Column(
            modifier = Modifier.heightIn(min = minTextContainerHeight),
            verticalArrangement = Arrangement.Top
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                minLines = 1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            subtitle?.takeIf { it.isNotBlank() }?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 1,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
