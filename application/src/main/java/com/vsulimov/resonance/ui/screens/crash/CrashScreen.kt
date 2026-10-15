package com.vsulimov.resonance.ui.screens.crash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.theme.Dimens
import com.vsulimov.resonance.ui.theme.ResonanceTheme

/** Maximum height of the scrollable stack trace box. */
private val STACK_TRACE_BOX_MAX_HEIGHT = 280.dp

/** Size of the rounded error icon container on the crash screen. */
private val CRASH_ICON_CONTAINER_SIZE = 64.dp

/** Size of the warning icon inside the crash header badge. */
private val CRASH_ICON_SIZE = 36.dp

/** Minimum touch-target height for crash screen action buttons. */
private val CRASH_BUTTON_MIN_HEIGHT = 48.dp

/** Screen height threshold below which buttons scroll together with content. */
private val COMPACT_HEIGHT_THRESHOLD = 480.dp

/** Font scale threshold above which buttons scroll together with content. */
private const val LARGE_FONT_SCALE_THRESHOLD = 1.5f

/** Maximum number of lines for action button labels before ellipsis. */
private const val BUTTON_TEXT_MAX_LINES = 2

/**
 * Screen composable for displaying application crash details, formatted stack trace,
 * and options to copy log, restart application, or close.
 *
 * @param crashLog Formatted stack trace and error log string.
 * @param onRestartClick Callback to restart the application.
 * @param onCloseClick Callback to close the activity.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun CrashScreen(crashLog: String, onRestartClick: () -> Unit, onCloseClick: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val topInset = safeInsets.calculateTopPadding()
    val bottomInset = safeInsets.calculateBottomPadding()

    val density = LocalDensity.current
    val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val isCompactLayout = windowHeightDp < COMPACT_HEIGHT_THRESHOLD ||
        density.fontScale >= LARGE_FONT_SCALE_THRESHOLD

    val clipboardLabel = stringResource(R.string.crash_clipboard_label)
    val copiedToastMessage = stringResource(R.string.crash_toast_copied)

    val onCopyClick: () -> Unit = {
        val copied = copyLogToClipboard(
            context = context,
            label = clipboardLabel,
            crashLog = crashLog
        )
        if (copied && Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            Toast.makeText(context, copiedToastMessage, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0)
    ) { innerPadding ->
        if (isCompactLayout) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(
                        start = Dimens.paddingLarge + leftInset,
                        end = Dimens.paddingLarge + rightInset
                    )
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(topInset + Dimens.paddingMedium))
                CrashHeaderSection()
                Spacer(modifier = Modifier.height(Dimens.paddingLarge))
                CrashLogSection(crashLog = crashLog)
                Spacer(modifier = Modifier.height(Dimens.paddingLarge))
                CrashActionsSection(
                    isCopyEnabled = crashLog.isNotBlank(),
                    onCopyClick = onCopyClick,
                    onRestartClick = onRestartClick,
                    onCloseClick = onCloseClick
                )
                Spacer(modifier = Modifier.height(bottomInset + Dimens.paddingLarge))
            }
        } else {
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
                    Spacer(modifier = Modifier.height(topInset + Dimens.paddingLarge))
                    CrashHeaderSection()
                    Spacer(modifier = Modifier.height(Dimens.paddingLarge))
                    CrashLogSection(crashLog = crashLog)
                    Spacer(modifier = Modifier.height(Dimens.paddingLarge))
                }

                Spacer(modifier = Modifier.height(Dimens.paddingMedium))

                CrashActionsSection(
                    isCopyEnabled = crashLog.isNotBlank(),
                    onCopyClick = onCopyClick,
                    onRestartClick = onRestartClick,
                    onCloseClick = onCloseClick,
                    modifier = Modifier.padding(bottom = bottomInset + Dimens.paddingLarge)
                )
            }
        }
    }
}

/**
 * Displays the crash warning icon, title, subtitle, and feedback guidance card.
 *
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun CrashHeaderSection(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(CRASH_ICON_CONTAINER_SIZE)
                .background(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(CRASH_ICON_SIZE)
            )
        }

        Spacer(modifier = Modifier.height(Dimens.paddingMedium))

        Text(
            text = stringResource(R.string.crash_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

        Text(
            text = stringResource(R.string.crash_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(Dimens.paddingMedium))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            ),
            shape = MaterialTheme.shapes.medium
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.paddingMedium),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(Dimens.iconMedium)
                )
                Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                Text(
                    text = stringResource(R.string.crash_feedback_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Displays the section title and scrollable monospace card containing the crash stack trace.
 *
 * @param crashLog Formatted crash stack trace text.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun CrashLogSection(crashLog: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        Text(
            text = stringResource(R.string.crash_log_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = STACK_TRACE_BOX_MAX_HEIGHT),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            shape = MaterialTheme.shapes.medium
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(Dimens.paddingMedium)
            ) {
                Text(
                    text = crashLog.ifBlank { stringResource(R.string.crash_log_empty) },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Displays the action buttons for copying the crash log, restarting, or closing the app.
 *
 * @param isCopyEnabled Whether the copy log button should be enabled.
 * @param onCopyClick Callback invoked when the copy button is clicked.
 * @param onRestartClick Callback invoked when the restart button is clicked.
 * @param onCloseClick Callback invoked when the close button is clicked.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun CrashActionsSection(
    isCopyEnabled: Boolean,
    onCopyClick: () -> Unit,
    onRestartClick: () -> Unit,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        FilledTonalButton(
            onClick = onCopyClick,
            enabled = isCopyEnabled,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CRASH_BUTTON_MIN_HEIGHT)
        ) {
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium)
            )
            Spacer(modifier = Modifier.width(Dimens.paddingSmall))
            Text(
                text = stringResource(R.string.crash_btn_copy_log),
                maxLines = BUTTON_TEXT_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

        Button(
            onClick = onRestartClick,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CRASH_BUTTON_MIN_HEIGHT)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium)
            )
            Spacer(modifier = Modifier.width(Dimens.paddingSmall))
            Text(
                text = stringResource(R.string.crash_btn_restart_app),
                maxLines = BUTTON_TEXT_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

        OutlinedButton(
            onClick = onCloseClick,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CRASH_BUTTON_MIN_HEIGHT)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium)
            )
            Spacer(modifier = Modifier.width(Dimens.paddingSmall))
            Text(
                text = stringResource(R.string.crash_btn_close_app),
                maxLines = BUTTON_TEXT_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Copies the error log to the system clipboard safely.
 *
 * @param context Current Android context.
 * @param label Localized clipboard entry label.
 * @param crashLog The log text to copy.
 * @return True if the clipboard entry was set successfully, false otherwise.
 */
private fun copyLogToClipboard(context: Context, label: String, crashLog: String): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    return try {
        val clip = ClipData.newPlainText(label, crashLog)
        clipboard.setPrimaryClip(clip)
        true
    } catch (_: Exception) {
        false
    }
}

/**
 * Preview for [CrashScreen].
 */
@Preview(showBackground = true)
@Composable
private fun CrashScreenPreview() {
    ResonanceTheme {
        CrashScreen(
            crashLog = "=== Resonance Crash Report ===\n" +
                "Exception: java.lang.NullPointerException\n" +
                "At com.vsulimov.resonance.MainActivity.onCreate(MainActivity.kt:42)",
            onRestartClick = {},
            onCloseClick = {}
        )
    }
}
