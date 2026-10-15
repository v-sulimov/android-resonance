package com.vsulimov.resonance.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.theme.Dimens

/** Size of the hero permission icon container. */
private val HERO_ICON_CONTAINER_SIZE = 80.dp

/** Size of the hero permission icon inside its container. */
private val HERO_ICON_SIZE = 40.dp

/** Maximum number of lines for the primary action button label before ellipsis. */
private const val BUTTON_TEXT_MAX_LINES = 2

/**
 * Immutable descriptor for a single permission rationale entry rendered inside [OnboardingPermissionContent].
 *
 * @property icon Vector icon representing the permission benefit.
 * @property titleResId String resource ID for the rationale title.
 * @property descriptionResId String resource ID for the rationale description.
 */
@Immutable
data class PermissionRationaleItem(
    val icon: ImageVector,
    @StringRes val titleResId: Int,
    @StringRes val descriptionResId: Int
)

/**
 * Shared stateless layout for onboarding permission rationale screens, handling edge-to-edge
 * `safeDrawing` insets, responsive vertical scrolling, accessible button sizing, and M3 color contrast.
 *
 * @param heroIcon Top hero icon displayed inside a circular container.
 * @param titleResId String resource ID for the headline title.
 * @param subtitleResId String resource ID for the explanatory subtitle.
 * @param buttonTextResId String resource ID for the primary continue button label.
 * @param rationaleItems Ordered list of permission rationale items displayed below the subtitle.
 * @param onContinueClick Callback triggered when the user taps the primary continue button.
 * @param onBackClick Callback triggered when the user taps the top bar back button.
 * @param modifier The modifier to be applied to the layout.
 * @param isContinueEnabled Whether the primary continue button is enabled.
 */
@Composable
fun OnboardingPermissionContent(
    heroIcon: ImageVector,
    @StringRes titleResId: Int,
    @StringRes subtitleResId: Int,
    @StringRes buttonTextResId: Int,
    rationaleItems: List<PermissionRationaleItem>,
    onContinueClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    isContinueEnabled: Boolean = true
) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val bottomInset = safeInsets.calculateBottomPadding()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                windowInsets = WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                ),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(
                    start = Dimens.paddingLarge + leftInset,
                    end = Dimens.paddingLarge + rightInset
                )
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Box(
                    modifier = Modifier
                        .size(HERO_ICON_CONTAINER_SIZE)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = heroIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(HERO_ICON_SIZE)
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))

                Text(
                    text = stringResource(titleResId),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Text(
                    text = stringResource(subtitleResId),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = Dimens.paddingSmall)
                )

                Spacer(modifier = Modifier.height(Dimens.paddingExtraLarge))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.paddingLarge)
                ) {
                    rationaleItems.forEach { (icon, titleResId, descriptionResId) ->
                        PermissionRationaleRow(
                            icon = icon,
                            title = stringResource(titleResId),
                            description = stringResource(descriptionResId)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            Button(
                onClick = onContinueClick,
                enabled = isContinueEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Dimens.paddingLarge + bottomInset)
                    .heightIn(min = Dimens.buttonHeight)
            ) {
                Text(
                    text = stringResource(buttonTextResId),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = BUTTON_TEXT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Displays a single permission rationale row with an icon, title, and description.
 *
 * @param icon The image vector icon to display.
 * @param title The title of the rationale.
 * @param description The detailed description of the rationale.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun PermissionRationaleRow(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(Dimens.iconExtraLarge)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(Dimens.iconMedium)
            )
        }

        Spacer(modifier = Modifier.width(Dimens.paddingMedium))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
