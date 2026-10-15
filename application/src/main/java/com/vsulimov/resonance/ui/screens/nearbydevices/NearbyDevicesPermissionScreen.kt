package com.vsulimov.resonance.ui.screens.nearbydevices

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DevicesOther
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Wifi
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
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.ui.components.OnboardingPermissionContent
import com.vsulimov.resonance.ui.components.PermissionRationaleItem
import com.vsulimov.resonance.ui.theme.ResonanceTheme

/**
 * Onboarding screen explaining the rationale for local network access permissions before requesting system access.
 *
 * @param onContinue Callback triggered when user taps continue and permission flow finishes.
 * @param onBackClick Callback triggered when user taps back button.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun NearbyDevicesPermissionScreen(onContinue: () -> Unit, onBackClick: () -> Unit, modifier: Modifier = Modifier) {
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
                if ((Build.VERSION.SDK_INT >= Constants.API_LEVEL_LOCAL_NETWORK_PERMISSION) &&
                    (
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_LOCAL_NETWORK
                        ) != PackageManager.PERMISSION_GRANTED
                        )
                ) {
                    isRequestInFlight = true
                    try {
                        permissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                    } catch (_: ActivityNotFoundException) {
                        isRequestInFlight = false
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
                icon = Icons.Outlined.Router,
                titleResId = R.string.nearby_devices_permission_discovery_title,
                descriptionResId = R.string.nearby_devices_permission_discovery_desc
            ),
            PermissionRationaleItem(
                icon = Icons.Outlined.Wifi,
                titleResId = R.string.nearby_devices_permission_streaming_title,
                descriptionResId = R.string.nearby_devices_permission_streaming_desc
            )
        )
    }

    OnboardingPermissionContent(
        heroIcon = Icons.Outlined.DevicesOther,
        titleResId = R.string.nearby_devices_permission_title,
        subtitleResId = R.string.nearby_devices_permission_subtitle,
        buttonTextResId = R.string.nearby_devices_permission_btn_continue,
        rationaleItems = rationaleItems,
        onContinueClick = handleContinueClick,
        onBackClick = currentOnBackClick,
        modifier = modifier,
        isContinueEnabled = !isRequestInFlight
    )
}

/**
 * Preview for [NearbyDevicesPermissionScreen] in light theme.
 */
@Preview(showBackground = true)
@Composable
private fun NearbyDevicesPermissionScreenPreview() {
    ResonanceTheme {
        NearbyDevicesPermissionScreen(
            onContinue = {},
            onBackClick = {}
        )
    }
}

/**
 * Preview for [NearbyDevicesPermissionScreen] in dark theme.
 */
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun NearbyDevicesPermissionScreenDarkPreview() {
    ResonanceTheme(darkTheme = true) {
        NearbyDevicesPermissionScreen(
            onContinue = {},
            onBackClick = {}
        )
    }
}
