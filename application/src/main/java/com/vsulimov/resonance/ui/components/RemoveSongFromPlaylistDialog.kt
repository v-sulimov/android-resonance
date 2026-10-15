package com.vsulimov.resonance.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlaylistRemove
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
 * Reusable Material 3 confirmation dialog for removing a song track from a playlist.
 *
 * @param songTitle Title of the song track being removed.
 * @param playlistName Name of the playlist from which the song will be removed.
 * @param onConfirm Callback triggered when the user confirms removal.
 * @param onDismiss Callback triggered when the dialog is canceled or dismissed.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun RemoveSongFromPlaylistDialog(
    songTitle: String,
    playlistName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var hasConfirmed by remember { mutableStateOf(false) }
    val unknownTitle = stringResource(R.string.unknown_title)
    val displaySongTitle = remember(songTitle, unknownTitle) {
        songTitle.sanitizeForUi(unknownTitle)
    }
    val displayPlaylistName = remember(playlistName, unknownTitle) {
        playlistName.sanitizeForUi(unknownTitle)
    }

    AlertDialog(
        onDismissRequest = { if (!hasConfirmed) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Outlined.PlaylistRemove,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text(stringResource(R.string.dialog_remove_song_from_playlist_title)) },
        text = {
            Text(
                text = stringResource(
                    R.string.dialog_remove_song_from_playlist_message,
                    displaySongTitle,
                    displayPlaylistName
                ),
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
                    text = stringResource(R.string.action_remove),
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !hasConfirmed
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        },
        modifier = modifier
    )
}
