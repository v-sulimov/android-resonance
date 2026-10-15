package com.vsulimov.resonance.ui.screens.welcome

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.theme.Dimens
import com.vsulimov.resonance.ui.theme.ResonanceTheme

/** Screen height threshold below which compact hero spacing is used. */
private val COMPACT_HEIGHT_THRESHOLD = 480.dp

/** Maximum number of lines for the primary action button label before ellipsis. */
private const val BUTTON_TEXT_MAX_LINES = 2

/**
 * Welcome screen introducing the user to the app and its core values.
 *
 * @param onGetStartedClick Callback triggered when the user taps the get started button.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun WelcomeScreen(onGetStartedClick: () -> Unit, modifier: Modifier = Modifier) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val topInset = safeInsets.calculateTopPadding()
    val bottomInset = safeInsets.calculateBottomPadding()

    val density = LocalDensity.current
    val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val isCompactHeight = windowHeightDp < COMPACT_HEIGHT_THRESHOLD
    val topHeroPadding = if (isCompactHeight) Dimens.paddingLarge else Dimens.topAnchorHeroPadding

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0)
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
                Spacer(modifier = Modifier.height(topInset + topHeroPadding))
                Text(
                    text = stringResource(R.string.welcome_title),
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Text(
                    text = stringResource(R.string.welcome_subtitle),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = Dimens.paddingMedium)
                )

                Spacer(modifier = Modifier.height(Dimens.paddingExtraLarge))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.paddingLarge)
                ) {
                    ValuePropositionRow(
                        iconResId = R.drawable.ic_music_note,
                        title = stringResource(R.string.welcome_value_free_title),
                        description = stringResource(R.string.welcome_value_free_desc)
                    )

                    ValuePropositionRow(
                        iconResId = R.drawable.ic_code,
                        title = stringResource(R.string.welcome_value_open_title),
                        description = stringResource(R.string.welcome_value_open_desc)
                    )

                    ValuePropositionRow(
                        iconResId = R.drawable.ic_shield,
                        title = stringResource(R.string.welcome_value_privacy_title),
                        description = stringResource(R.string.welcome_value_privacy_desc)
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            Button(
                onClick = onGetStartedClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Dimens.paddingLarge + bottomInset)
                    .heightIn(min = Dimens.buttonHeight)
            ) {
                Text(
                    text = stringResource(R.string.welcome_btn_get_started),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = BUTTON_TEXT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Displays a single value proposition row with an icon, title, and description.
 *
 * @param iconResId Drawable resource ID of the icon to display.
 * @param title The title of the value proposition.
 * @param description The detailed description of the value proposition.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun ValuePropositionRow(
    @DrawableRes iconResId: Int,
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
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(id = iconResId),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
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

/**
 * Preview for [WelcomeScreen] in light theme.
 */
@Preview(showBackground = true)
@Composable
private fun WelcomeScreenPreview() {
    ResonanceTheme {
        WelcomeScreen(onGetStartedClick = {})
    }
}

/**
 * Preview for [WelcomeScreen] in dark theme.
 */
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun WelcomeScreenDarkPreview() {
    ResonanceTheme(darkTheme = true) {
        WelcomeScreen(onGetStartedClick = {})
    }
}
