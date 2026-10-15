package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.takeSurrogateSafe
import com.vsulimov.resonance.ui.theme.Dimens
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

private const val MAX_PLAYLIST_NAME_LENGTH = 100
private val SUBMIT_LOCK_TIMEOUT = 500.milliseconds
private val LOADING_INDICATOR_STROKE_WIDTH = 2.dp

/**
 * Reusable Material 3 dialog for creating a new playlist with a name input field.
 *
 * @param onConfirm Callback with the validated non-blank playlist name.
 * @param onDismiss Callback triggered when the dialog is dismissed or canceled.
 * @param modifier The modifier to be applied to the layout.
 * @param isLoading True if playlist creation API call is in progress.
 */
@Composable
fun CreatePlaylistDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false
) {
    var playlistName by rememberSaveable { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isLoading) {
        if (!isLoading) {
            isSubmitting = false
        }
    }

    LaunchedEffect(isSubmitting) {
        if (isSubmitting) {
            delay(SUBMIT_LOCK_TIMEOUT)
            if (!isLoading) {
                isSubmitting = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!isLoading) {
            try {
                focusRequester.requestFocus()
            } catch (_: IllegalStateException) {
            }
        }
    }

    val isBusy = isLoading || isSubmitting
    val isConfirmEnabled = playlistName.trim().isNotBlank() && !isBusy

    val submit = {
        if (isConfirmEnabled) {
            isSubmitting = true
            keyboardController?.hide()
            onConfirm(playlistName.trim())
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !isBusy,
            dismissOnClickOutside = !isBusy
        ),
        icon = {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(stringResource(R.string.playlist_create_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = playlistName,
                    onValueChange = { input ->
                        playlistName = input
                            .replace('\n', ' ')
                            .replace('\r', ' ')
                            .takeSurrogateSafe(MAX_PLAYLIST_NAME_LENGTH)
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.playlist_name_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { submit() }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = submit,
                enabled = isConfirmEnabled
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(Dimens.iconSmall),
                        strokeWidth = LOADING_INDICATOR_STROKE_WIDTH
                    )
                } else {
                    Text(stringResource(R.string.playlist_create_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        },
        modifier = modifier
    )
}
