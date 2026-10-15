package com.vsulimov.resonance.ui.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * CompositionLocal providing access to the root [SnackbarHostState] defined in
 * [com.vsulimov.resonance.ui.navigation.MainShell].
 */
val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState> {
    error("No SnackbarHostState provided. Make sure layout is wrapped in MainShell.")
}
