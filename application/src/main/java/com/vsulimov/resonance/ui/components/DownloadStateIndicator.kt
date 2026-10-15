package com.vsulimov.resonance.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.DownloadUtils
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.theme.Dimens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val DEFAULT_STROKE_WIDTH = 2.dp
private val WAVE_AMPLITUDE = 1.0.dp
private const val WAVE_PHASE_DURATION_MS = 1500
private const val ROTATION_DURATION_MS = 2000
private const val INDETERMINATE_SWEEP_ANGLE = 300f
private const val FULL_CIRCLE_DEGREES = 360f
private const val TOP_START_ANGLE = -90f
private const val FULL_PROGRESS = 1f
private const val WAVE_COUNT = 5
private const val WAVE_PATH_STEPS = 80
private const val TRANSITION_LABEL = "WavyCircularTransition"
private const val WAVE_PHASE_LABEL = "WavePhase"
private const val ROTATION_LABEL = "WaveRotation"

/**
 * Reusable M3 component displaying current download status indicator.
 *
 * @param status Current [DownloadStatus] state.
 * @param modifier The modifier to be applied to the layout.
 * @param onDownloadClick Callback triggered when user taps to download or retry.
 * @param onRemoveClick Callback triggered when user taps downloaded icon to remove download.
 * @param isQueuePaused True if the download queue is currently paused.
 */
@Composable
fun DownloadStateIndicator(
    status: DownloadStatus,
    modifier: Modifier = Modifier,
    onDownloadClick: (() -> Unit)? = null,
    onRemoveClick: (() -> Unit)? = null,
    isQueuePaused: Boolean = false
) {
    val isActive = DownloadUtils.isDownloadActive(status)

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        when {
            isQueuePaused && isActive -> {
                Icon(
                    imageVector = Icons.Outlined.PauseCircle,
                    contentDescription = stringResource(R.string.cd_downloads_paused),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Dimens.iconMedium)
                )
            }

            status == DownloadStatus.NOT_DOWNLOADED -> {
                if (onDownloadClick != null) {
                    IconButton(onClick = onDownloadClick) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = stringResource(R.string.cd_download),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            isActive -> {
                val activeDownloadDescription = stringResource(R.string.cd_active_downloads_progress)
                CircularWavyProgressIndicator(
                    modifier = Modifier
                        .size(Dimens.iconMedium)
                        .semantics { contentDescription = activeDownloadDescription }
                )
            }

            status == DownloadStatus.DOWNLOADED -> {
                if (onRemoveClick != null) {
                    IconButton(onClick = onRemoveClick) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = stringResource(R.string.download_option_remove),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.cd_downloaded),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(Dimens.iconMedium)
                    )
                }
            }

            status == DownloadStatus.FAILED -> {
                if (onDownloadClick != null) {
                    IconButton(onClick = onDownloadClick) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = stringResource(R.string.cd_download_failed),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = stringResource(R.string.cd_download_failed),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(Dimens.iconMedium)
                    )
                }
            }
        }
    }
}

/**
 * Smooth animated circular wavy progress indicator for active loading or downloading states.
 *
 * @param modifier The modifier to be applied to the layout.
 * @param progressProvider Optional progress ratio provider between 0f and 1f, or null for indeterminate spinning wavy animation.
 * @param color The stroke color of the active wavy progress line.
 * @param trackColor The background color of the inactive progress track.
 * @param strokeWidth The stroke width of the wavy path.
 */
@Composable
fun CircularWavyProgressIndicator(
    modifier: Modifier = Modifier,
    progressProvider: (() -> Float)? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.primaryContainer,
    strokeWidth: Dp = DEFAULT_STROKE_WIDTH
) {
    val isIndeterminate = progressProvider == null

    val infiniteTransition = rememberInfiniteTransition(label = TRANSITION_LABEL)
    val phaseShiftState = infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = WAVE_PHASE_DURATION_MS, easing = LinearEasing)
        ),
        label = WAVE_PHASE_LABEL
    )

    val rotationAngleState = if (isIndeterminate) {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = FULL_CIRCLE_DEGREES,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = ROTATION_DURATION_MS, easing = LinearEasing)
            ),
            label = ROTATION_LABEL
        )
    } else {
        null
    }

    val path = remember { Path() }

    Spacer(
        modifier = modifier
            .size(Dimens.iconMedium)
            .drawWithCache {
                val strokePx = strokeWidth.toPx()
                val trackStroke = Stroke(width = strokePx)
                val activeStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                val waveAmplitude = WAVE_AMPLITUDE.toPx()
                val radius = ((size.minDimension - strokePx) / 2f - waveAmplitude).coerceAtLeast(0f)
                val center = Offset(size.width / 2f, size.height / 2f)

                onDrawBehind {
                    val rawProgress = progressProvider?.invoke() ?: FULL_PROGRESS
                    val currentProgress = rawProgress.takeIf { it.isFinite() }?.coerceIn(0f, FULL_PROGRESS) ?: 0f

                    if (!isIndeterminate) {
                        drawCircle(
                            color = trackColor,
                            radius = radius,
                            center = center,
                            style = trackStroke
                        )
                    }

                    val sweepAngle = if (isIndeterminate) {
                        INDETERMINATE_SWEEP_ANGLE
                    } else {
                        currentProgress * FULL_CIRCLE_DEGREES
                    }
                    if (sweepAngle <= 0f) return@onDrawBehind

                    val startAngle = TOP_START_ANGLE + (rotationAngleState?.value ?: 0f)
                    val phaseShift = phaseShiftState.value

                    path.reset()
                    var isFirst = true

                    for (i in 0..WAVE_PATH_STEPS) {
                        val fraction = i.toFloat() / WAVE_PATH_STEPS
                        val angleDeg = startAngle + fraction * sweepAngle
                        val angleRad = Math.toRadians(angleDeg.toDouble())
                        val waveOffset = (sin(fraction * WAVE_COUNT * 2 * PI + phaseShift) * waveAmplitude).toFloat()
                        val r = radius + waveOffset

                        val x = (center.x + r * cos(angleRad)).toFloat()
                        val y = (center.y + r * sin(angleRad)).toFloat()

                        if (isFirst) {
                            path.moveTo(x, y)
                            isFirst = false
                        } else {
                            path.lineTo(x, y)
                        }
                    }

                    drawPath(
                        path = path,
                        color = color,
                        style = activeStroke
                    )
                }
            }
    )
}
