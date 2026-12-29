package com.groo.app.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.R
import com.groo.app.ui.components.GrooIcons

@Composable
fun ChecklistItemRow(
    block: NoteContentBlock.Checklist,
    pendingFocusRequest: EditorFocusRequest?,
    onFocusRequestConsumed: (Long) -> Unit,
    onFocused: () -> Unit,
    onCursorPositionChanged: (Int) -> Unit,
    onToggleChecked: () -> Unit,
    onTextChanged: (String) -> Unit,
    onSplitOrEnter: (beforeText: String, afterLines: List<String>) -> Unit,
    onEnterOnEmpty: () -> Unit,
    onBackspaceOnEmpty: () -> Unit,
    onBackspaceAtStart: (currentText: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember(block.id) { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    val initialSentinel = remember(block.id) { sentinelText(block.text) }
    var textFieldValue by remember(block.id) {
        mutableStateOf(
            TextFieldValue(
                text = initialSentinel,
                selection = TextRange(initialSentinel.length),
            ),
        )
    }

    // Keep local TextFieldValue synchronized if block.text changes externally (e.g., split/load).
    val currentClean = NoteContentCodec.stripSentinel(textFieldValue.text)
    if (currentClean != block.text) {
        val synced = sentinelText(block.text)
        val clampedStart = textFieldValue.selection.start.coerceIn(1, synced.length)
        val clampedEnd = textFieldValue.selection.end.coerceIn(1, synced.length)
        textFieldValue = textFieldValue.copy(
            text = synced,
            selection = TextRange(clampedStart, clampedEnd),
        )
    }

    LaunchedEffect(pendingFocusRequest?.token) {
        val req = pendingFocusRequest ?: return@LaunchedEffect
        if (req.blockId != block.id) return@LaunchedEffect
        val synced = sentinelText(block.text)
        val targetOffset = (req.cursorPosition + 1).coerceIn(1, synced.length)
        textFieldValue = textFieldValue.copy(
            text = synced,
            selection = TextRange(targetOffset),
        )
        onCursorPositionChanged(req.cursorPosition.coerceIn(0, block.text.length))
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
        onFocusRequestConsumed(req.token)
    }

    val checkboxDescription = stringResource(
        if (block.isChecked) R.string.cd_uncheck_item else R.string.cd_check_item,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            // Align visible 20dp circle's left edge with the 24dp text margin: 10dp + (48 - 20)/2 = 24dp
            .padding(start = 10.dp, end = 24.dp)
            .testTag("checklist_row_${block.id}"),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(CircleShape)
                .semantics {
                    contentDescription = checkboxDescription
                    toggleableState = if (block.isChecked) ToggleableState.On else ToggleableState.Off
                }
                .clickable(
                    role = Role.Checkbox,
                    onClick = onToggleChecked,
                )
                .testTag("checklist_checkbox_${block.id}"),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        if (block.isChecked) MaterialTheme.colorScheme.primary else Color.Transparent,
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (block.isChecked) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (block.isChecked) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(2.dp))

        BasicTextField(
            value = textFieldValue,
            onValueChange = { incoming ->
                val oldText = textFieldValue.text
                val oldSelection = textFieldValue.selection
                val incomingText = incoming.text

                // 1. Enter / newline inserted (soft keyboard or paste).
                if ('\n' in incomingText) {
                    val clean = NoteContentCodec.stripSentinel(incomingText)
                    if (block.text.isEmpty() && clean == "\n") {
                        onEnterOnEmpty()
                    } else {
                        val splitIndex = clean.indexOf('\n')
                        val before = clean.substring(0, splitIndex)
                        val afterLines = clean.substring(splitIndex + 1).split('\n')
                        onSplitOrEnter(before, afterLines)
                    }
                    return@BasicTextField
                }

                // 2. Leading sentinel removed (backspace on empty/start, select-all replace/delete).
                if (!incomingText.startsWith(NoteContentCodec.CURSOR_SENTINEL)) {
                    when {
                        oldText.length == 1 && incomingText.isEmpty() -> {
                            onBackspaceOnEmpty()
                        }

                        oldSelection.collapsed &&
                            oldSelection.start <= 1 &&
                            incomingText == oldText.drop(1) -> {
                            onBackspaceAtStart(NoteContentCodec.stripSentinel(incomingText))
                        }

                        else -> {
                            val clean = NoteContentCodec.stripSentinel(incomingText)
                            val sentinel = sentinelText(clean)
                            val newStart = (incoming.selection.start + 1).coerceIn(1, sentinel.length)
                            val newEnd = (incoming.selection.end + 1).coerceIn(1, sentinel.length)
                            textFieldValue = incoming.copy(
                                text = sentinel,
                                selection = TextRange(newStart, newEnd),
                            )
                            onCursorPositionChanged((newStart - 1).coerceIn(0, clean.length))
                            if (clean != block.text) {
                                onTextChanged(clean)
                            }
                        }
                    }
                    return@BasicTextField
                }

                // 3. Standard edit with sentinel intact.
                val clean = NoteContentCodec.stripSentinel(incomingText)
                val sentinel = sentinelText(clean)
                val delta = sentinel.length - incomingText.length
                val clampedStart = (incoming.selection.start + delta).coerceIn(1, sentinel.length)
                val clampedEnd = (incoming.selection.end + delta).coerceIn(1, sentinel.length)
                textFieldValue = incoming.copy(
                    text = sentinel,
                    selection = TextRange(clampedStart, clampedEnd),
                )
                onCursorPositionChanged((clampedStart - 1).coerceIn(0, clean.length))
                if (clean != block.text) {
                    onTextChanged(clean)
                }
            },
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = if (block.isChecked) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                textDecoration = if (block.isChecked) {
                    TextDecoration.LineThrough
                } else {
                    TextDecoration.None
                },
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
            ),
            modifier = Modifier
                .weight(1f)
                .padding(top = 12.dp, bottom = 12.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        onFocused()
                        onCursorPositionChanged((textFieldValue.selection.start - 1).coerceIn(0, block.text.length))
                    }
                }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (keyEvent.key) {
                        Key.Backspace -> {
                            when {
                                block.text.isEmpty() -> {
                                    onBackspaceOnEmpty()
                                    true
                                }
                                textFieldValue.selection.collapsed &&
                                    textFieldValue.selection.start <= 1 -> {
                                    onBackspaceAtStart(block.text)
                                    true
                                }
                                else -> false
                            }
                        }

                        Key.Enter -> {
                            if (block.text.isEmpty()) {
                                onEnterOnEmpty()
                            } else {
                                val start = (textFieldValue.selection.min - 1).coerceIn(0, block.text.length)
                                val end = (textFieldValue.selection.max - 1).coerceIn(0, block.text.length)
                                val before = block.text.substring(0, start)
                                val after = block.text.substring(end)
                                onSplitOrEnter(before, listOf(after))
                            }
                            true
                        }

                        else -> false
                    }
                }
                .testTag("checklist_input_${block.id}"),
        )
    }
}

@Composable
fun NoteEditorFormattingToolbar(
    isChecklistActive: Boolean,
    onInsertChecklistClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("editor_formatting_toolbar"),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            Row(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onInsertChecklistClick,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .background(
                            if (isChecklistActive) {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            } else {
                                Color.Transparent
                            },
                        )
                        .testTag("editor_checklist_button"),
                ) {
                    Icon(
                        imageVector = GrooIcons.ChecklistCircleOutlined,
                        contentDescription = stringResource(R.string.cd_insert_checklist),
                        tint = if (isChecklistActive) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private fun sentinelText(cleanText: String): String =
    NoteContentCodec.CURSOR_SENTINEL + cleanText
