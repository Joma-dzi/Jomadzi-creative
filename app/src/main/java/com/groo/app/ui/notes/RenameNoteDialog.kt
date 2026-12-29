package com.groo.app.ui.notes

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R

@Composable
fun RenameNoteDialog(
    currentTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable(currentTitle) { mutableStateOf(currentTitle) }
    var submitted by remember { mutableStateOf(false) }
    val parentFocusManager = LocalFocusManager.current
    val parentKeyboardController = LocalSoftwareKeyboardController.current

    AlertDialog(
        onDismissRequest = {
            if (!submitted) {
                submitted = true
                parentFocusManager.clearFocus(force = true)
                parentKeyboardController?.hide()
                onDismiss()
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = stringResource(R.string.note_rename_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            val dialogFocusManager = LocalFocusManager.current
            val dialogKeyboardController = LocalSoftwareKeyboardController.current

            DisposableEffect(Unit) {
                onDispose {
                    dialogFocusManager.clearFocus(force = true)
                    dialogKeyboardController?.hide()
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.note_rename_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_note_input"),
            )
        },
        confirmButton = {
            val dialogFocusManager = LocalFocusManager.current
            val dialogKeyboardController = LocalSoftwareKeyboardController.current
            TextButton(
                onClick = {
                    if (!submitted) {
                        submitted = true
                        dialogFocusManager.clearFocus(force = true)
                        dialogKeyboardController?.hide()
                        onConfirm(title)
                    }
                },
                modifier = Modifier.testTag("confirm_rename_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            val dialogFocusManager = LocalFocusManager.current
            val dialogKeyboardController = LocalSoftwareKeyboardController.current
            TextButton(
                onClick = {
                    if (!submitted) {
                        submitted = true
                        dialogFocusManager.clearFocus(force = true)
                        dialogKeyboardController?.hide()
                        onDismiss()
                    }
                },
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
