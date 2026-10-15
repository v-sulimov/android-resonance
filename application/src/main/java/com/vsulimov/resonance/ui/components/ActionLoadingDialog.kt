package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vsulimov.resonance.ui.theme.Dimens

private val LOADING_INDICATOR_STROKE_WIDTH = 3.dp

/**
 * Reusable non-dismissible Material 3 loading dialog displaying a wavy progress spinner and status message
 * during asynchronous background actions like generating radio mixes or loading tracklists.
 *
 * @param message Resolved localized message string describing the active loading action.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun ActionLoadingDialog(message: String, modifier: Modifier = Modifier) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = modifier
        ) {
            Row(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(Dimens.paddingLarge),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start
            ) {
                CircularWavyProgressIndicator(
                    modifier = Modifier.size(Dimens.iconLarge),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = LOADING_INDICATOR_STROKE_WIDTH
                )

                Spacer(modifier = Modifier.width(Dimens.paddingMedium))

                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = AlertDialogDefaults.textContentColor,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }
    }
}
