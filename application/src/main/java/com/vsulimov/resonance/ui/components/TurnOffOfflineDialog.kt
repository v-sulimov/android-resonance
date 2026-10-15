package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vsulimov.resonance.R

/**
 * Reusable Material 3 confirmation dialog asking the user if they want to disable strict Offline Mode.
 *
 * @param onConfirm Callback triggered when user taps "Go Online".
 * @param onDismiss Callback triggered when user cancels or dismisses the dialog.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun TurnOffOfflineDialog(onConfirm: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    var hasConfirmed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!hasConfirmed) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(text = stringResource(R.string.dialog_turn_off_offline_title))
        },
        text = {
            Text(
                text = stringResource(R.string.dialog_turn_off_offline_message),
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!hasConfirmed) {
                        hasConfirmed = true
                        onConfirm()
                        onDismiss()
                    }
                },
                enabled = !hasConfirmed
            ) {
                Text(text = stringResource(R.string.btn_go_online))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !hasConfirmed
            ) {
                Text(text = stringResource(R.string.dialog_remove_download_cancel))
            }
        },
        modifier = modifier
    )
}
