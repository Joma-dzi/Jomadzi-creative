package com.groo.app.ui.tasks

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.example.R

@Composable
fun TaskEditorDialog(
    isEditing: Boolean,
    initialTitle: String = "",
    onConfirm: (title: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    val focusRequester = remember { FocusRequester() }
    val parentFocusManager = LocalFocusManager.current
    val parentKeyboardController = LocalSoftwareKeyboardController.current
    var didRequestInitialFocus by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    val canSubmit = title.isNotBlank() && !submitted

    fun finishWithDismiss() {
        if (submitted) return
        submitted = true
        parentFocusManager.clearFocus(force = true)
        parentKeyboardController?.hide()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = ::finishWithDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = if (isEditing) {
                    stringResource(R.string.task_edit_title)
                } else {
                    stringResource(R.string.task_create_title)
                },
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            val dialogFocusManager = LocalFocusManager.current
            val dialogKeyboardController = LocalSoftwareKeyboardController.current
            val dialogWindowInfo = LocalWindowInfo.current
            val dialogView = LocalView.current

            LaunchedEffect(dialogWindowInfo.isWindowFocused) {
                if (dialogWindowInfo.isWindowFocused && !didRequestInitialFocus && dialogView.isAttachedToWindow) {
                    didRequestInitialFocus = true
                    runCatching { focusRequester.requestFocus() }
                }
            }

            DisposableEffect(Unit) {
                onDispose {
                    dialogFocusManager.clearFocus(force = true)
                    dialogKeyboardController?.hide()
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.task_title_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (canSubmit) {
                            submitted = true
                            dialogFocusManager.clearFocus(force = true)
                            dialogKeyboardController?.hide()
                            onConfirm(title.trim())
                        }
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .testTag("task_title_input"),
            )
        },
        confirmButton = {
            val dialogFocusManager = LocalFocusManager.current
            val dialogKeyboardController = LocalSoftwareKeyboardController.current
            TextButton(
                onClick = {
                    val clean = title.trim()
                    if (clean.isNotEmpty() && !submitted) {
                        submitted = true
                        dialogFocusManager.clearFocus(force = true)
                        dialogKeyboardController?.hide()
                        onConfirm(clean)
                    }
                },
                enabled = canSubmit,
                modifier = Modifier.testTag("confirm_task_button"),
            ) {
                Text(
                    text = if (isEditing) {
                        stringResource(R.string.action_save)
                    } else {
                        stringResource(R.string.task_action_add)
                    },
                )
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
                modifier = Modifier.testTag("cancel_task_button"),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
