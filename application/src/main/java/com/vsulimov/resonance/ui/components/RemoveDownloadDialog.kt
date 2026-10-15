package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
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
import com.vsulimov.resonance.core.utils.sanitizeForUi

/**
 * Reusable Material 3 confirmation AlertDialog for deleting downloaded offline content.
 *
 * @param itemName Name of the track, album, or playlist to remove.
 * @param onConfirm Callback triggered when user confirms deletion.
 * @param onDismiss Callback triggered when user cancels or dismisses dialog.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun RemoveDownloadDialog(
    itemName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var hasConfirmed by remember { mutableStateOf(false) }
    val unknownTitle = stringResource(R.string.unknown_title)
    val displayItemName = remember(itemName, unknownTitle) {
        itemName.sanitizeForUi(unknownTitle)
    }

    AlertDialog(
        onDismissRequest = { if (!hasConfirmed) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text(text = stringResource(R.string.dialog_remove_download_title)) },
        text = {
            Text(
                text = stringResource(R.string.dialog_remove_download_message, displayItemName),
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!hasConfirmed) {
                        hasConfirmed = true
                        onConfirm()
                    }
                },
                enabled = !hasConfirmed
            ) {
                Text(
                    text = stringResource(R.string.dialog_remove_download_confirm),
                    color = MaterialTheme.colorScheme.error
                )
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
