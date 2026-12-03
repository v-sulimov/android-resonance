package com.vsulimov.resonance.player.notification

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.ColorInt
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb
import com.vsulimov.resonance.data.settings.AppAccentColor
import com.vsulimov.resonance.data.settings.AppThemeMode
import com.vsulimov.resonance.ui.theme.darkColorScheme
import com.vsulimov.resonance.ui.theme.lightColorScheme

/**
 * Resolved Material 3 ARGB color tokens used to style the media playback notification
 * and its themed fallback artwork outside of a Compose hierarchy.
 *
 * @property notificationColor Accent/surface color applied to `NotificationCompat.Builder.setColor`.
 * @property backgroundStartColor Top-left tonal gradient color for the fallback artwork canvas.
 * @property backgroundEndColor Bottom-right tonal gradient color for the fallback artwork canvas.
 * @property emblemColor Foreground color used to render the Resonance emblem on the fallback artwork.
 */
data class NotificationThemeColors(
    @param:ColorInt val notificationColor: Int,
    @param:ColorInt val backgroundStartColor: Int,
    @param:ColorInt val backgroundEndColor: Int,
    @param:ColorInt val emblemColor: Int
)

/**
 * Resolves the active [NotificationThemeColors] matching [com.vsulimov.resonance.ui.theme.ResonanceTheme]
 * for the given theme mode, dynamic color preference, and accent preset.
 *
 * @param context Context providing system configuration and dynamic color resources on Android 12+.
 * @param themeMode Active [AppThemeMode] selection.
 * @param isDynamicColorEnabled Whether Material You dynamic color is enabled.
 * @param accentColor Selected [AppAccentColor] preset when dynamic color is disabled or unsupported.
 * @return Resolved [NotificationThemeColors] snapshot.
 */
fun resolveNotificationThemeColors(
    context: Context,
    themeMode: AppThemeMode,
    isDynamicColorEnabled: Boolean,
    accentColor: AppAccentColor
): NotificationThemeColors {
    val useDarkTheme = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkMode(context)
    }

    val colorScheme = when {
        isDynamicColorEnabled && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) -> {
            if (useDarkTheme) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
        }

        useDarkTheme -> accentColor.darkColorScheme

        else -> accentColor.lightColorScheme
    }

    val notificationColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        colorScheme.primaryContainer.toArgb()
    } else {
        colorScheme.primary.toArgb()
    }

    return NotificationThemeColors(
        notificationColor = notificationColor,
        backgroundStartColor = colorScheme.primaryContainer.toArgb(),
        backgroundEndColor = colorScheme.surfaceContainerHigh.toArgb(),
        emblemColor = colorScheme.onPrimaryContainer.toArgb()
    )
}

/**
 * Returns `true` when the system configuration currently has night mode active.
 */
private fun isSystemInDarkMode(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
