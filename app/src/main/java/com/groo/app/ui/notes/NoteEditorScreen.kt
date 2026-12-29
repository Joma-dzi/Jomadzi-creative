package com.groo.app.ui.notes

import android.app.Activity
import android.content.Intent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.MoreVert
import com.groo.app.ui.components.GrooIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.groo.app.security.AuthOutcome
import com.groo.app.security.BiometricAuthManager
import com.groo.app.security.CryptoResult
import com.groo.app.ui.components.ConfirmDeleteDialog
import kotlinx.coroutines.launch

@Composable
fun NoteEditorScreen(
    viewModel: NoteEditorViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var menuExpanded by remember { mutableStateOf(false) }

    val noEnrolledMsg = stringResource(R.string.note_auth_no_enrolled)
    val hwUnavailableMsg = stringResource(R.string.note_auth_hardware_unavailable)
    val cancelledMsg = stringResource(R.string.note_auth_cancelled)
    val failedMsg = stringResource(R.string.note_auth_failed)
    val keyChangedMsg = stringResource(R.string.note_auth_key_changed)
    val genericErrorMsg = stringResource(R.string.note_auth_error_generic)
    val lockedNoticeMsg = stringResource(R.string.note_lock_enabled_notice)
    val unlockedNoticeMsg = stringResource(R.string.note_lock_removed_notice)
    val shareLockedMsg = stringResource(R.string.note_share_locked_notice)
    val unlockPromptTitle = stringResource(R.string.note_unlock_auth_prompt_title)
    val unlockPromptSubtitle = stringResource(R.string.note_unlock_auth_prompt_subtitle)
    val lockPromptTitle = stringResource(R.string.note_lock_auth_prompt_title)
    val lockPromptSubtitle = stringResource(R.string.note_lock_auth_prompt_subtitle)
    val removeLockTitle = stringResource(R.string.note_remove_lock_prompt_title)
    val removeLockSubtitle = stringResource(R.string.note_remove_lock_prompt_subtitle)
    val shareUnavailableMsg = stringResource(R.string.error_share_unavailable)

    fun authErrorMessage(outcome: AuthOutcome): String = when (outcome) {
        AuthOutcome.NoEnrolledCredentials -> noEnrolledMsg
        AuthOutcome.HardwareUnavailable -> hwUnavailableMsg
        AuthOutcome.Cancelled -> cancelledMsg
        AuthOutcome.Failed -> failedMsg
        is AuthOutcome.Error -> outcome.message.ifBlank { genericErrorMsg }
        AuthOutcome.Success -> ""
    }

    fun cryptoErrorMessage(result: CryptoResult<*>): String = when (result) {
        CryptoResult.AuthenticationRequired -> failedMsg
        CryptoResult.KeyInvalidated -> keyChangedMsg
        is CryptoResult.Error -> result.cause.message ?: genericErrorMsg
        is CryptoResult.Success -> ""
    }

    // Protect recent-app snapshots & screenshots whenever viewing a locked note.
    DisposableEffect(uiState.isLocked, activity) {
        val window = (activity as? Activity)?.window
        if (uiState.isLocked && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (uiState.isLocked && window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    // Flush unsaved edits (and re-lock protected note sessions) whenever the app leaves the foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                val isConfigChange = activity?.isChangingConfigurations == true
                viewModel.flushPendingChanges(
                    reLockIfProtected = !isConfigChange,
                    updateSessionCache = isConfigChange,
                )
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val resolvedStatusMessage = uiState.statusMessage
        ?: uiState.statusMessageRes?.let { stringResource(it) }

    LaunchedEffect(resolvedStatusMessage) {
        resolvedStatusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeStatusMessage()
        }
    }

    val promptUnlock: () -> Unit = {
        if (activity == null) {
            viewModel.showStatusMessage(hwUnavailableMsg)
        } else {
            BiometricAuthManager.authenticate(
                activity = activity,
                title = unlockPromptTitle,
                subtitle = unlockPromptSubtitle,
            ) { outcome ->
                if (outcome == AuthOutcome.Success) {
                    viewModel.onLockedNoteAuthenticated()
                } else {
                    viewModel.showStatusMessage(authErrorMessage(outcome))
                }
            }
        }
    }

    val handleBack: () -> Unit = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        viewModel.flushPendingChangesAndClose(onNavigateBack)
    }

    BackHandler(onBack = handleBack)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.statusBars)
                .navigationBarsPadding()
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = handleBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("editor_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (!uiState.showLockedGate) {
                        SaveStateIndicator(
                            saveState = uiState.saveState,
                            modifier = Modifier.testTag("editor_save_state"),
                        )

                        if (uiState.saveState == SaveState.AUTH_REQUIRED) {
                            TextButton(
                                onClick = {
                                    if (activity != null) {
                                        BiometricAuthManager.authenticate(
                                            activity = activity,
                                            title = unlockPromptTitle,
                                            subtitle = unlockPromptSubtitle,
                                        ) { outcome ->
                                            if (outcome == AuthOutcome.Success) {
                                                viewModel.saveManually()
                                            } else {
                                                viewModel.showStatusMessage(authErrorMessage(outcome))
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("editor_reauth_button"),
                            ) {
                                Text(stringResource(R.string.note_locked_gate_button))
                            }
                        }

                        if (uiState.isLocked && uiState.isSessionUnlocked) {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    viewModel.reLockSessionNow()
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("editor_relock_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = stringResource(R.string.note_re_lock_button),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("editor_more_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.cd_more_options),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = MaterialTheme.colorScheme.surface,
                        ) {
                            if (!uiState.showLockedGate) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.note_action_rename)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = GrooIcons.DriveFileRenameOutlineOutlined,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        viewModel.openRenameDialog()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (uiState.isLocked) {
                                            stringResource(R.string.note_action_unlock)
                                        } else {
                                            stringResource(R.string.note_action_lock)
                                        },
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (uiState.isLocked) {
                                            GrooIcons.LockOpenOutlined
                                        } else {
                                            Icons.Outlined.Lock
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    if (activity == null) {
                                        viewModel.showStatusMessage(hwUnavailableMsg)
                                    } else if (uiState.isLocked) {
                                        BiometricAuthManager.authenticate(
                                            activity = activity,
                                            title = removeLockTitle,
                                            subtitle = removeLockSubtitle,
                                        ) { outcome ->
                                            if (outcome == AuthOutcome.Success) {
                                                viewModel.removeLockAfterAuth { res ->
                                                    if (res is CryptoResult.Success) {
                                                        viewModel.showStatusMessage(unlockedNoticeMsg)
                                                    } else {
                                                        viewModel.showStatusMessage(cryptoErrorMessage(res))
                                                    }
                                                }
                                            } else {
                                                viewModel.showStatusMessage(authErrorMessage(outcome))
                                            }
                                        }
                                    } else {
                                        BiometricAuthManager.authenticate(
                                            activity = activity,
                                            title = lockPromptTitle,
                                            subtitle = lockPromptSubtitle,
                                        ) { outcome ->
                                            if (outcome == AuthOutcome.Success) {
                                                viewModel.lockCurrentNoteAfterAuth { res ->
                                                    if (res is CryptoResult.Success) {
                                                        viewModel.showStatusMessage(lockedNoticeMsg)
                                                    } else {
                                                        viewModel.showStatusMessage(cryptoErrorMessage(res))
                                                    }
                                                }
                                            } else {
                                                viewModel.showStatusMessage(authErrorMessage(outcome))
                                            }
                                        }
                                    }
                                },
                            )
                            if (!uiState.isLocked) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.note_action_share)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Share,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        val shareBody = buildString {
                                            if (uiState.title.isNotBlank()) {
                                                append(uiState.title.trim())
                                            }
                                            if (uiState.content.isNotBlank()) {
                                                if (isNotEmpty()) append("\n\n")
                                                append(uiState.content.trim())
                                            }
                                        }
                                        if (shareBody.isNotEmpty()) {
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareBody)
                                            }
                                            runCatching {
                                                context.startActivity(Intent.createChooser(sendIntent, null))
                                            }.onFailure {
                                                viewModel.showStatusMessage(shareUnavailableMsg)
                                            }
                                        }
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.note_action_share)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Share,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(shareLockedMsg)
                                        }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.note_action_delete),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.openDeleteDialog()
                                },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            if (uiState.showLockedGate) {
                LockedNoteGate(
                    isKeyInvalidated = uiState.isKeyInvalidated,
                    onUnlockClick = promptUnlock,
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .weight(1f),
                )
            } else {
                val lazyListState = rememberLazyListState()
                val cursorOffsets = remember { mutableMapOf<String, Int>() }
                val firstParagraphId = remember(uiState.blocks) {
                    uiState.blocks.firstOrNull { it is NoteContentBlock.Paragraph }?.id
                }
                val isSingleEmptyParagraph = uiState.blocks.size == 1 &&
                    uiState.blocks[0] is NoteContentBlock.Paragraph &&
                    uiState.blocks[0].text.isEmpty()

                LaunchedEffect(uiState.pendingFocusRequest?.token) {
                    val req = uiState.pendingFocusRequest ?: return@LaunchedEffect
                    val blockIndex = uiState.blocks.indexOfFirst { it.id == req.blockId }
                    if (blockIndex >= 0) {
                        val lazyIndex = blockIndex + 1 // Offset by title item at index 0
                        val visible = lazyListState.layoutInfo.visibleItemsInfo.any { it.index == lazyIndex }
                        if (!visible) {
                            lazyListState.scrollToItem(lazyIndex)
                        }
                    }
                }

                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("editor_blocks_list"),
                    contentPadding = PaddingValues(top = 20.dp, bottom = 32.dp),
                ) {
                    item(key = "editor_title_item", contentType = "title") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                        ) {
                            BasicTextField(
                                value = uiState.title,
                                onValueChange = viewModel::onTitleChanged,
                                textStyle = MaterialTheme.typography.headlineSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { state ->
                                        if (state.isFocused) {
                                            viewModel.onFocusedBlockChanged(null)
                                        }
                                    }
                                    .testTag("note_title_input"),
                                decorationBox = { innerTextField ->
                                    Box {
                                        if (uiState.title.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.note_title_placeholder),
                                                style = MaterialTheme.typography.headlineSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            )
                                        }
                                        innerTextField()
                                    }
                                },
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }

                    itemsIndexed(
                        items = uiState.blocks,
                        key = { _, block -> block.id },
                        contentType = { _, block ->
                            when (block) {
                                is NoteContentBlock.Paragraph -> "paragraph"
                                is NoteContentBlock.Checklist -> "checklist"
                            }
                        },
                    ) { _, block ->
                        when (block) {
                            is NoteContentBlock.Paragraph -> {
                                val isPrimaryParagraph = block.id == firstParagraphId
                                ParagraphBlockField(
                                    block = block,
                                    showPlaceholder = isSingleEmptyParagraph,
                                    pendingFocusRequest = uiState.pendingFocusRequest,
                                    onFocusRequestConsumed = viewModel::consumeFocusRequest,
                                    onFocused = { viewModel.onFocusedBlockChanged(block.id) },
                                    onCursorPositionChanged = { cursorOffsets[block.id] = it },
                                    onTextChanged = { viewModel.onParagraphChanged(block.id, it) },
                                    onBackspaceAtStart = { viewModel.onParagraphBackspaceAtStart(block.id) },
                                    testTag = if (isPrimaryParagraph) {
                                        "note_content_input"
                                    } else {
                                        "paragraph_input_${block.id}"
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 2.dp),
                                )
                            }

                            is NoteContentBlock.Checklist -> {
                                ChecklistItemRow(
                                    block = block,
                                    pendingFocusRequest = uiState.pendingFocusRequest,
                                    onFocusRequestConsumed = viewModel::consumeFocusRequest,
                                    onFocused = { viewModel.onFocusedBlockChanged(block.id) },
                                    onCursorPositionChanged = { cursorOffsets[block.id] = it },
                                    onToggleChecked = { viewModel.onToggleChecklistItem(block.id) },
                                    onTextChanged = { viewModel.onChecklistTextChanged(block.id, it) },
                                    onSplitOrEnter = { before, afterLines ->
                                        viewModel.onChecklistSplitOrEnter(block.id, before, afterLines)
                                    },
                                    onEnterOnEmpty = { viewModel.onChecklistEnterOnEmpty(block.id) },
                                    onBackspaceOnEmpty = { viewModel.onChecklistBackspaceOnEmpty(block.id) },
                                    onBackspaceAtStart = { currentText ->
                                        viewModel.onChecklistBackspaceAtStart(block.id, currentText)
                                    },
                                )
                            }
                        }
                    }

                    item(key = "editor_tail_tap_area", contentType = "spacer") {
                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 280.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { viewModel.focusEndOfLastBlock() },
                                ),
                        )
                    }
                }

                NoteEditorFormattingToolbar(
                    isChecklistActive = uiState.isChecklistFocused,
                    onInsertChecklistClick = {
                        val cursor = uiState.focusedBlockId?.let { cursorOffsets[it] }
                        viewModel.onInsertChecklistAtCursor(cursor)
                    },
                )
            }
        }
    }

    if (uiState.showRenameDialog) {
        RenameNoteDialog(
            currentTitle = uiState.title,
            onConfirm = viewModel::renameFromDialog,
            onDismiss = viewModel::dismissRenameDialog,
        )
    }

    if (uiState.showDeleteDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.note_delete_title),
            message = stringResource(R.string.note_delete_message),
            onConfirm = { viewModel.deleteNote(onNavigateBack) },
            onDismiss = viewModel::dismissDeleteDialog,
        )
    }
}

@Composable
private fun LockedNoteGate(
    isKeyInvalidated: Boolean,
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .padding(horizontal = 32.dp)
            .testTag("locked_note_gate"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(64.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = GrooIcons.FingerprintOutlined,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.note_locked_gate_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (isKeyInvalidated) {
                stringResource(R.string.note_auth_key_changed)
            } else {
                stringResource(R.string.note_locked_gate_subtitle)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!isKeyInvalidated) {
            Spacer(modifier = Modifier.height(22.dp))
            Button(
                onClick = onUnlockClick,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier.testTag("unlock_note_gate_button"),
            ) {
                Icon(
                    imageVector = GrooIcons.LockOpenOutlined,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.note_locked_gate_button))
            }
        }
    }
}

@Composable
private fun SaveStateIndicator(
    saveState: SaveState,
    modifier: Modifier = Modifier,
) {
    val label = when (saveState) {
        SaveState.IDLE -> ""
        SaveState.UNSAVED -> stringResource(R.string.save_state_unsaved)
        SaveState.SAVING -> stringResource(R.string.save_state_saving)
        SaveState.SAVED -> stringResource(R.string.save_state_saved)
        SaveState.SAVED_ENCRYPTED -> stringResource(R.string.save_state_saved_encrypted)
        SaveState.AUTH_REQUIRED -> stringResource(R.string.note_locked_title)
        SaveState.ERROR -> stringResource(R.string.error_save_failed)
    }

    AnimatedContent(
        targetState = label,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        modifier = modifier,
        label = "save_state_label",
    ) { text ->
        if (text.isNotEmpty()) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun ParagraphBlockField(
    block: NoteContentBlock.Paragraph,
    showPlaceholder: Boolean,
    pendingFocusRequest: EditorFocusRequest?,
    onFocusRequestConsumed: (Long) -> Unit,
    onFocused: () -> Unit,
    onCursorPositionChanged: (Int) -> Unit,
    onTextChanged: (String) -> Unit,
    onBackspaceAtStart: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember(block.id) { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    var textFieldValue by remember(block.id) {
        mutableStateOf(
            TextFieldValue(
                text = block.text,
                selection = TextRange(block.text.length),
            ),
        )
    }

    if (textFieldValue.text != block.text) {
        val clampedStart = textFieldValue.selection.start.coerceIn(0, block.text.length)
        val clampedEnd = textFieldValue.selection.end.coerceIn(0, block.text.length)
        textFieldValue = textFieldValue.copy(
            text = block.text,
            selection = TextRange(clampedStart, clampedEnd),
        )
    }

    LaunchedEffect(pendingFocusRequest?.token) {
        val req = pendingFocusRequest ?: return@LaunchedEffect
        if (req.blockId != block.id) return@LaunchedEffect
        val targetOffset = req.cursorPosition.coerceIn(0, block.text.length)
        textFieldValue = textFieldValue.copy(
            text = block.text,
            selection = TextRange(targetOffset),
        )
        onCursorPositionChanged(targetOffset)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
        onFocusRequestConsumed(req.token)
    }

    BasicTextField(
        value = textFieldValue,
        onValueChange = { incoming ->
            textFieldValue = incoming
            onCursorPositionChanged(incoming.selection.start.coerceIn(0, incoming.text.length))
            if (incoming.text != block.text) {
                onTextChanged(incoming.text)
            }
        },
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
        ),
        modifier = modifier
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                if (state.isFocused) {
                    onFocused()
                    onCursorPositionChanged(textFieldValue.selection.start.coerceIn(0, block.text.length))
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown &&
                    keyEvent.key == Key.Backspace &&
                    textFieldValue.selection.collapsed &&
                    textFieldValue.selection.start == 0
                ) {
                    onBackspaceAtStart()
                    true
                } else {
                    false
                }
            }
            .testTag(testTag),
        decorationBox = { innerTextField ->
            Box {
                if (showPlaceholder && block.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.note_content_placeholder),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                }
                innerTextField()
            }
        },
    )
}
