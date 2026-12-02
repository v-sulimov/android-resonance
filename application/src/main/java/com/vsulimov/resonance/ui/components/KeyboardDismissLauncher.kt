package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.unit.Density
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Maximum time in milliseconds to wait for the soft keyboard hide animation before running the action. */
private const val IME_HIDE_TIMEOUT_MS = 450L

/**
 * Coordinates dismissing the soft keyboard before executing a UI transition such as opening a
 * modal bottom sheet, preventing simultaneous IME resize and sheet enter animation jank.
 *
 * When the soft keyboard is already hidden, [runAfterKeyboardHidden] executes synchronously with
 * zero delay. When the soft keyboard is visible, focus is cleared and the action runs once the
 * IME bottom inset settles to zero (bounded by [IME_HIDE_TIMEOUT_MS]).
 */
@Stable
class KeyboardDismissLauncher(
    private val scope: CoroutineScope,
    private val density: Density,
    private val imeInsets: WindowInsets,
    private val focusManager: FocusManager,
    private val keyboardController: SoftwareKeyboardController?
) {

    private var pendingJob: Job? = null

    /**
     * Clears focus, hides the soft keyboard if visible, and invokes [action] once the IME
     * animation completes. Rapid consecutive calls supersede any previous pending action.
     *
     * @param action Callback to run after the keyboard is hidden.
     */
    fun runAfterKeyboardHidden(action: () -> Unit) {
        cancelPending()
        focusManager.clearFocus()
        keyboardController?.hide()

        if (!isImeCurrentlyVisible()) {
            action()
            return
        }

        var launchedJob: Job? = null
        launchedJob = scope.launch {
            try {
                withTimeoutOrNull(IME_HIDE_TIMEOUT_MS.milliseconds) {
                    snapshotFlow { imeInsets.getBottom(density) }
                        .first { bottomPx -> bottomPx <= 0 }
                }
                withFrameNanos { }
                action()
            } finally {
                if (pendingJob === launchedJob) {
                    pendingJob = null
                }
            }
        }
        pendingJob = launchedJob
    }

    /**
     * Cancels any action currently waiting for the soft keyboard to finish hiding.
     */
    fun cancelPending() {
        pendingJob?.cancel()
        pendingJob = null
    }

    /**
     * Returns whether the soft keyboard currently occupies a non-zero bottom inset.
     */
    private fun isImeCurrentlyVisible(): Boolean = imeInsets.getBottom(density) > 0
}

/**
 * Remembers a lifecycle-scoped [KeyboardDismissLauncher] tied to the current composition's
 * coroutine scope, focus manager, keyboard controller, and IME window insets.
 */
@Composable
fun rememberKeyboardDismissLauncher(): KeyboardDismissLauncher {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val launcher = remember(scope, density, imeInsets, focusManager, keyboardController) {
        KeyboardDismissLauncher(
            scope = scope,
            density = density,
            imeInsets = imeInsets,
            focusManager = focusManager,
            keyboardController = keyboardController
        )
    }

    DisposableEffect(launcher) {
        onDispose {
            launcher.cancelPending()
        }
    }

    return launcher
}
