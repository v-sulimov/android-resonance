package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.theme.Dimens

/**
 * Reusable action buttons row for details screens displaying Play and Shuffle buttons.
 *
 * @param onPlayAllClick Callback triggered on Play button tap.
 * @param onShuffleClick Callback triggered on Shuffle button tap.
 * @param modifier The modifier to be applied to the layout.
 * @param enabled Controls the enabled state of the buttons.
 * @param isLoading True if playback content or tracks are currently loading.
 */
@Composable
fun DetailsActionButtons(
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false
) {
    val isInteractive = enabled && !isLoading

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = onPlayAllClick,
            enabled = isInteractive,
            contentPadding = PaddingValues(
                horizontal = Dimens.paddingMedium,
                vertical = Dimens.paddingSmall
            ),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconSmall)
            )
            Spacer(modifier = Modifier.width(Dimens.paddingSmall))
            Text(
                text = stringResource(R.string.btn_play),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        OutlinedButton(
            onClick = onShuffleClick,
            enabled = isInteractive,
            contentPadding = PaddingValues(
                horizontal = Dimens.paddingMedium,
                vertical = Dimens.paddingSmall
            ),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = Icons.Default.Shuffle,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconSmall)
            )
            Spacer(modifier = Modifier.width(Dimens.paddingSmall))
            Text(
                text = stringResource(R.string.btn_shuffle),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
