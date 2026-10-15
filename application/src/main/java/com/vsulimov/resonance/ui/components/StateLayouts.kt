package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.theme.Dimens

private val EMPTY_ICON_SIZE = 96.dp
private val ERROR_ICON_SIZE = 72.dp
private const val ERROR_CARD_CONTAINER_ALPHA = 0.4f

/**
 * Reusable full-screen loading state displaying a centered progress indicator.
 *
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator()
    }
}

/**
 * Reusable Material 3 expressive error state view displaying a rich card layout with error icon, message,
 * primary retry button, and optional secondary "Switch to Offline Mode" action.
 * Supports vertical scrolling in landscape mode and observes horizontal safe drawing insets.
 *
 * @param message Human-readable error description string.
 * @param onRetryClick Callback triggered when the retry button is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param onSwitchToOfflineClick Optional callback triggered when "Switch to Offline Mode" button is tapped.
 * @param contentPadding Additional padding applied inside the scrollable container (e.g., for bottom navigation and mini-player clearance).
 */
@Composable
fun ErrorState(
    message: String,
    onRetryClick: () -> Unit,
    modifier: Modifier = Modifier,
    onSwitchToOfflineClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues()
) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val extraLeftPadding = contentPadding.calculateLeftPadding(LayoutDirection.Ltr)
    val extraRightPadding = contentPadding.calculateRightPadding(LayoutDirection.Ltr)
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(
                start = Dimens.paddingLarge + leftInset + extraLeftPadding,
                end = Dimens.paddingLarge + rightInset + extraRightPadding,
                top = Dimens.paddingLarge + contentPadding.calculateTopPadding(),
                bottom = Dimens.paddingLarge + contentPadding.calculateBottomPadding()
            ),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = ERROR_CARD_CONTAINER_ALPHA),
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ),
            modifier = Modifier
                .fillMaxWidth()
                .sizeIn(maxWidth = Dimens.cardMaxWidth)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.paddingLarge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(ERROR_ICON_SIZE)
                )

                Spacer(modifier = Modifier.height(Dimens.paddingMedium))

                Text(
                    text = stringResource(R.string.error_connection_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                if (message.isNotBlank()) {
                    Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))

                Button(
                    onClick = onRetryClick,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.iconSmall)
                    )
                    Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                    Text(
                        text = stringResource(R.string.btn_retry),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (onSwitchToOfflineClick != null) {
                    Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                    FilledTonalButton(
                        onClick = onSwitchToOfflineClick,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            modifier = Modifier.size(Dimens.iconSmall)
                        )
                        Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                        Text(
                            text = stringResource(R.string.btn_switch_to_offline),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Reusable empty state view displaying an icon, title, and optional descriptive message.
 * Supports vertical scrolling in landscape mode and observes horizontal safe drawing insets.
 *
 * @param icon The vector icon to display in the empty state hero position.
 * @param title Short summary title string.
 * @param modifier The modifier to be applied to the layout.
 * @param description Optional extended descriptive explanation string.
 * @param contentPadding Additional padding applied inside the scrollable container (e.g., for bottom navigation and mini-player clearance).
 */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    contentPadding: PaddingValues = PaddingValues()
) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val extraLeftPadding = contentPadding.calculateLeftPadding(LayoutDirection.Ltr)
    val extraRightPadding = contentPadding.calculateRightPadding(LayoutDirection.Ltr)
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(
                start = Dimens.paddingLarge + leftInset + extraLeftPadding,
                end = Dimens.paddingLarge + rightInset + extraRightPadding,
                top = Dimens.paddingLarge + contentPadding.calculateTopPadding(),
                bottom = Dimens.paddingLarge + contentPadding.calculateBottomPadding()
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sizeIn(maxWidth = Dimens.cardMaxWidth),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(EMPTY_ICON_SIZE)
            )

            Spacer(modifier = Modifier.height(Dimens.paddingLarge))

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            if (!description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
