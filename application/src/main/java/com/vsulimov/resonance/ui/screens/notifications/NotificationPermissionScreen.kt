package com.vsulimov.resonance.ui.screens.notifications

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.ContextCompat
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.components.OnboardingPermissionContent
import com.vsulimov.resonance.ui.components.PermissionRationaleItem
import com.vsulimov.resonance.ui.theme.ResonanceTheme

/**
 * Onboarding screen explaining the rationale for notification permissions before requesting system access.
 *
 * @param onContinue Callback triggered when user taps continue and permission flow finishes.
 * @param onBackClick Callback triggered when user taps back button.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun NotificationPermissionScreen(onContinue: () -> Unit, onBackClick: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current

    val currentOnContinue by rememberUpdatedState(onContinue)
    val currentOnBackClick by rememberUpdatedState(onBackClick)
    var isRequestInFlight by remember { mutableStateOf(value = false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        isRequestInFlight = false
        currentOnContinue()
    }

    val handleContinueClick = remember(context, permissionLauncher) {
        {
            if (!isRequestInFlight) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val hasPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED

                    if (!hasPermission) {
                        isRequestInFlight = true
                        try {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } catch (_: ActivityNotFoundException) {
                            isRequestInFlight = false
                            currentOnContinue()
                        }
                    } else {
                        currentOnContinue()
                    }
                } else {
                    currentOnContinue()
                }
            }
        }
    }

    val rationaleItems = remember {
        listOf(
            PermissionRationaleItem(
                icon = Icons.Outlined.MusicNote,
                titleResId = R.string.notification_permission_player_title,
                descriptionResId = R.string.notification_permission_player_desc
            ),
            PermissionRationaleItem(
                icon = Icons.Outlined.Download,
                titleResId = R.string.notification_permission_downloads_title,
                descriptionResId = R.string.notification_permission_downloads_desc
            )
        )
    }

    OnboardingPermissionContent(
        heroIcon = Icons.Outlined.Notifications,
        titleResId = R.string.notification_permission_title,
        subtitleResId = R.string.notification_permission_subtitle,
        buttonTextResId = R.string.notification_permission_btn_continue,
        rationaleItems = rationaleItems,
        onContinueClick = handleContinueClick,
        onBackClick = currentOnBackClick,
        modifier = modifier,
        isContinueEnabled = !isRequestInFlight
    )
}

/**
 * Preview for [NotificationPermissionScreen] in light theme.
 */
@Preview(showBackground = true)
@Composable
private fun NotificationPermissionScreenPreview() {
    ResonanceTheme {
        NotificationPermissionScreen(
            onContinue = {},
            onBackClick = {}
        )
    }
}

/**
 * Preview for [NotificationPermissionScreen] in dark theme.
 */
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun NotificationPermissionScreenDarkPreview() {
    ResonanceTheme(darkTheme = true) {
        NotificationPermissionScreen(
            onContinue = {},
            onBackClick = {}
        )
    }
}
