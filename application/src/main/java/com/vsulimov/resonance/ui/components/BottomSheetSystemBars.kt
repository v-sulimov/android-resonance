package com.vsulimov.resonance.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vsulimov.resonance.core.ui.getAppContainer
import com.vsulimov.resonance.data.settings.AppThemeMode

/**
 * Configures system status and navigation bar icon contrast and disables navigation bar
 * contrast enforcement for modal bottom sheet dialog windows to match the active application theme.
 */
@Composable
fun ConfigureBottomSheetSystemBars() {
    if (LocalInspectionMode.current) return

    val appContainer = getAppContainer()
    val themeMode by appContainer.settingsRepository.themeModeState.collectAsStateWithLifecycle()
    val isDarkTheme = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    val view = LocalView.current
    SideEffect {
        val window = findWindow(view) ?: return@SideEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightNavigationBars = !isDarkTheme
            isAppearanceLightStatusBars = !isDarkTheme
        }
    }
}

private fun findWindow(view: View): Window? {
    if (view is DialogWindowProvider) {
        return view.window
    }

    var parent = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) {
            return parent.window
        }
        parent = parent.parent
    }

    return view.context.findActivityWindow() ?: view.rootView.context.findActivityWindow()
}

private fun Context.findActivityWindow(): Window? {
    var currentContext = this
    while (currentContext is ContextWrapper) {
        if (currentContext is Activity) {
            return currentContext.window
        }
        currentContext = currentContext.baseContext
    }
    return null
}
