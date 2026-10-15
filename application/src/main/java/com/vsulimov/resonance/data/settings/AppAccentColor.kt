package com.vsulimov.resonance.data.settings

import androidx.annotation.StringRes
import com.vsulimov.resonance.R

/**
 * Enumerates the supported application accent color themes when Dynamic Color is disabled or unsupported.
 *
 * @property titleResId String resource ID for the localized color theme name.
 */
enum class AppAccentColor(@StringRes val titleResId: Int) {
    VIOLET(R.string.settings_accent_violet),
    BLUE(R.string.settings_accent_blue),
    TEAL(R.string.settings_accent_teal),
    GREEN(R.string.settings_accent_green),
    YELLOW(R.string.settings_accent_yellow),
    ORANGE(R.string.settings_accent_orange),
    RED(R.string.settings_accent_red),
    PINK(R.string.settings_accent_pink),
    BROWN(R.string.settings_accent_brown),
    NEUTRAL(R.string.settings_accent_neutral)
}
