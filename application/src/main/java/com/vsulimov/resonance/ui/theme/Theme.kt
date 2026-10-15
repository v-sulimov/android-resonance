package com.vsulimov.resonance.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.vsulimov.resonance.data.settings.AppAccentColor

/**
 * Main theme for the Resonance application.
 *
 * @param darkTheme Whether the theme should use the dark color scheme.
 * @param dynamicColor Whether to use Material You dynamic colors (available on Android 12+).
 * @param accentColor Selected application accent color theme when dynamic color is disabled or unsupported.
 * @param content The composable content to apply the theme to.
 */
@Composable
fun ResonanceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    accentColor: AppAccentColor = AppAccentColor.VIOLET,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            val configuration = LocalConfiguration.current
            remember(context, darkTheme, configuration) {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
        }

        darkTheme -> accentColor.darkColorScheme

        else -> accentColor.lightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
