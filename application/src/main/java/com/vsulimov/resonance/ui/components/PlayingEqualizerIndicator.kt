package com.vsulimov.resonance.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val DEFAULT_EQUALIZER_SIZE = 16.dp
private const val BASE_EQUALIZER_DP = 16f
private const val BAR_WIDTH_RATIO = 2.5f / BASE_EQUALIZER_DP
private const val BAR_GAP_RATIO = 2f / BASE_EQUALIZER_DP
private const val BAR_COUNT = 3
private const val GAP_COUNT = 2
private const val MIN_BAR_FRACTION = 0.1f
private const val MAX_BAR_FRACTION = 1f

private const val EQUALIZER_TRANSITION_LABEL = "EqualizerTransition"
private const val BAR_1_LABEL = "Bar1"
private const val BAR_2_LABEL = "Bar2"
private const val BAR_3_LABEL = "Bar3"

private const val BAR_1_MIN_FRACTION = 0.2f
private const val BAR_1_MAX_FRACTION = 0.85f
private const val BAR_1_DURATION_MS = 400
private const val BAR_1_REST_FRACTION = 0.3f

private const val BAR_2_MIN_FRACTION = 0.75f
private const val BAR_2_MAX_FRACTION = 0.25f
private const val BAR_2_DURATION_MS = 520
private const val BAR_2_REST_FRACTION = 0.5f

private const val BAR_3_MIN_FRACTION = 0.3f
private const val BAR_3_MAX_FRACTION = 0.9f
private const val BAR_3_DURATION_MS = 360
private const val BAR_3_REST_FRACTION = 0.2f

/**
 * Animated audio equalizer indicator displaying active track playback status.
 *
 * Displays vertical animated bars when [isPlaying] is true, or static rest bars when paused.
 * Uses Canvas for zero recompositions during animation.
 *
 * @param isPlaying True if audio is actively playing, false to pause bar animations.
 * @param modifier The modifier to be applied to the layout.
 * @param color The color of equalizer bars.
 * @param size The bounding size of the indicator.
 */
@Composable
fun PlayingEqualizerIndicator(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    size: Dp = DEFAULT_EQUALIZER_SIZE
) {
    val bar1State: State<Float>?
    val bar2State: State<Float>?
    val bar3State: State<Float>?

    if (isPlaying) {
        val infiniteTransition = rememberInfiniteTransition(label = EQUALIZER_TRANSITION_LABEL)
        bar1State = infiniteTransition.animateFloat(
            initialValue = BAR_1_MIN_FRACTION,
            targetValue = BAR_1_MAX_FRACTION,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = BAR_1_DURATION_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = BAR_1_LABEL
        )
        bar2State = infiniteTransition.animateFloat(
            initialValue = BAR_2_MIN_FRACTION,
            targetValue = BAR_2_MAX_FRACTION,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = BAR_2_DURATION_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = BAR_2_LABEL
        )
        bar3State = infiniteTransition.animateFloat(
            initialValue = BAR_3_MIN_FRACTION,
            targetValue = BAR_3_MAX_FRACTION,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = BAR_3_DURATION_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = BAR_3_LABEL
        )
    } else {
        bar1State = null
        bar2State = null
        bar3State = null
    }

    Canvas(modifier = modifier.size(size)) {
        val canvasSize = this.size
        val barWidthPx = canvasSize.width * BAR_WIDTH_RATIO
        val gapPx = canvasSize.width * BAR_GAP_RATIO
        val totalWidth = (barWidthPx * BAR_COUNT) + (gapPx * GAP_COUNT)
        val startX = (canvasSize.width - totalWidth) / 2f
        val cornerRadius = CornerRadius(barWidthPx / 2f, barWidthPx / 2f)

        val fraction1 = (bar1State?.value ?: BAR_1_REST_FRACTION).coerceIn(MIN_BAR_FRACTION, MAX_BAR_FRACTION)
        val height1 = canvasSize.height * fraction1
        drawRoundRect(
            color = color,
            topLeft = Offset(startX, canvasSize.height - height1),
            size = Size(barWidthPx, height1),
            cornerRadius = cornerRadius
        )

        val fraction2 = (bar2State?.value ?: BAR_2_REST_FRACTION).coerceIn(MIN_BAR_FRACTION, MAX_BAR_FRACTION)
        val height2 = canvasSize.height * fraction2
        drawRoundRect(
            color = color,
            topLeft = Offset(startX + barWidthPx + gapPx, canvasSize.height - height2),
            size = Size(barWidthPx, height2),
            cornerRadius = cornerRadius
        )

        val fraction3 = (bar3State?.value ?: BAR_3_REST_FRACTION).coerceIn(MIN_BAR_FRACTION, MAX_BAR_FRACTION)
        val height3 = canvasSize.height * fraction3
        drawRoundRect(
            color = color,
            topLeft = Offset(startX + (barWidthPx + gapPx) * GAP_COUNT, canvasSize.height - height3),
            size = Size(barWidthPx, height3),
            cornerRadius = cornerRadius
        )
    }
}
