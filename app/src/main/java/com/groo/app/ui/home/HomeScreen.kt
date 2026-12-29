package com.groo.app.ui.home

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.groo.app.security.AuthOutcome
import com.groo.app.security.BiometricAuthManager
import com.groo.app.security.CryptoResult
import com.groo.app.ui.components.ConfirmDeleteDialog
import com.groo.app.ui.components.GrooFloatingButton
import com.groo.app.ui.folders.FolderChipItem
import com.groo.app.ui.folders.FolderManagerSheet
import com.groo.app.ui.folders.FolderNameDialog
import com.groo.app.ui.folders.FolderStrip
import com.groo.app.ui.notes.NotesScreen
import com.groo.app.ui.notes.RenameNoteDialog
import com.groo.app.ui.tasks.TaskEditorDialog
import com.groo.app.ui.tasks.TasksScreen

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onCreateNote: (folderId: String?) -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val activity = context as? FragmentActivity

    val noEnrolledMsg = stringResource(R.string.note_auth_no_enrolled)
    val hwUnavailableMsg = stringResource(R.string.note_auth_hardware_unavailable)
    val cancelledMsg = stringResource(R.string.note_auth_cancelled)
    val failedMsg = stringResource(R.string.note_auth_failed)
    val keyChangedMsg = stringResource(R.string.note_auth_key_changed)
    val genericErrorMsg = stringResource(R.string.note_auth_error_generic)
    val lockedNoticeMsg = stringResource(R.string.note_lock_enabled_notice)
    val unlockedNoticeMsg = stringResource(R.string.note_lock_removed_notice)
    val lockPromptTitle = stringResource(R.string.note_lock_auth_prompt_title)
    val lockPromptSubtitle = stringResource(R.string.note_lock_auth_prompt_subtitle)
    val removeLockTitle = stringResource(R.string.note_remove_lock_prompt_title)
    val removeLockSubtitle = stringResource(R.string.note_remove_lock_prompt_subtitle)
    val lastFolderErrorMsg = stringResource(R.string.folder_cannot_delete_last)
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

    BackHandler(enabled = uiState.isSearchExpanded) {
        viewModel.closeSearch()
    }

    val resolvedStatusMessage = uiState.statusMessage
        ?: uiState.statusMessageRes?.let { stringResource(it) }

    LaunchedEffect(resolvedStatusMessage) {
        resolvedStatusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeStatusMessage()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            GrooFloatingButton(
                contentDescription = if (uiState.selectedSection == HomeSection.NOTES) {
                    stringResource(R.string.cd_create_note)
                } else {
                    stringResource(R.string.cd_create_task)
                },
                onClick = {
                    if (uiState.selectedSection == HomeSection.NOTES) {
                        onCreateNote(uiState.selectedNoteFolderId)
                    } else {
                        viewModel.showCreateTaskDialog()
                    }
                },
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(end = 4.dp, bottom = 4.dp),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.statusBars),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.wordmark_groo),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("groo_wordmark"),
                    )

                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("settings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.cd_settings),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // True screen-centered Notes/Tasks selector with independent circular search button.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    AnimatedContent(
                        targetState = uiState.isSearchExpanded,
                        transitionSpec = {
                            (fadeIn(tween(160)) + scaleIn(tween(180), initialScale = 0.96f)) togetherWith
                                (fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.96f))
                        },
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize(),
                        label = "home_nav_search_toggle",
                    ) { searchExpanded ->
                        if (searchExpanded) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                ExpandedSearchBar(
                                    query = uiState.activeSearchQuery,
                                    placeholder = stringResource(
                                        if (uiState.selectedSection == HomeSection.NOTES) {
                                            R.string.search_notes_hint
                                        } else {
                                            R.string.search_tasks_hint
                                        },
                                    ),
                                    onQueryChange = viewModel::updateSearchQuery,
                                    onClear = viewModel::clearSearchQuery,
                                    onClose = viewModel::closeSearch,
                                )
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize()) {
                                SectionSelector(
                                    selectedSection = uiState.selectedSection,
                                    onSectionSelected = viewModel::selectSection,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                                CircularSearchButton(
                                    onClick = viewModel::openSearch,
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 12.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                FolderStrip(
                    folders = uiState.activeFolderChips,
                    selectedFolderId = uiState.activeFolderId,
                    onSelectFolder = viewModel::selectFolder,
                    onCreateFolder = { viewModel.showCreateFolderDialog() },
                    onOpenFolderManager = { viewModel.showFolderManager() },
                    onFolderLongPress = { folder -> viewModel.showRenameFolderDialog(folder) },
                )

                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    AnimatedContent(
                        targetState = uiState.selectedSection,
                        transitionSpec = {
                            val direction = if (targetState == HomeSection.TASKS) 1 else -1
                            (fadeIn(tween(160)) + slideInHorizontally(tween(180)) { it / 10 * direction }) togetherWith
                                (fadeOut(tween(120)) + slideOutHorizontally(tween(150)) { -it / 10 * direction })
                        },
                        label = "home_section_content",
                    ) { section ->
                        when (section) {
                            HomeSection.NOTES -> {
                                NotesScreen(
                                    notes = uiState.notes,
                                    isSearching = uiState.notesSearchQuery.isNotBlank(),
                                    onOpenNote = { note -> onOpenNote(note.id) },
                                    onRenameNote = viewModel::showRenameNoteDialog,
                                    onToggleLockNote = { note ->
                                        if (activity == null) {
                                            viewModel.showStatusMessage(hwUnavailableMsg)
                                        } else if (note.isLocked) {
                                            BiometricAuthManager.authenticate(
                                                activity = activity,
                                                title = removeLockTitle,
                                                subtitle = removeLockSubtitle,
                                            ) { outcome ->
                                                if (outcome == AuthOutcome.Success) {
                                                    viewModel.unlockNoteAfterAuth(note.id) { res ->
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
                                                    viewModel.lockNoteAfterAuth(note.id) { res ->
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
                                    onShareNote = { note ->
                                        if (!note.isLocked) {
                                            val shareBody = buildString {
                                                if (note.title.isNotBlank()) append(note.title.trim())
                                                if (note.content.isNotBlank()) {
                                                    if (isNotEmpty()) append("\n\n")
                                                    append(note.content.trim())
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
                                        }
                                    },
                                    onDeleteNote = viewModel::showDeleteNoteDialog,
                                )
                            }

                            HomeSection.TASKS -> {
                                TasksScreen(
                                    activeTasks = uiState.activeTasks,
                                    completedTasks = uiState.completedTasks,
                                    isSearching = uiState.tasksSearchQuery.isNotBlank(),
                                    isCompletedExpanded = uiState.isCompletedSectionExpanded,
                                    onToggleCompletedExpanded = viewModel::toggleCompletedSection,
                                    onToggleTaskCompletion = { task ->
                                        viewModel.toggleTaskCompletion(task.id)
                                    },
                                    onEditTask = viewModel::showEditTaskDialog,
                                    onDeleteTask = viewModel::showDeleteTaskDialog,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    when (val dialog = uiState.dialogState) {
        HomeDialogState.None -> Unit

        is HomeDialogState.RenameNote -> {
            RenameNoteDialog(
                currentTitle = dialog.note.title,
                onConfirm = { newTitle -> viewModel.renameNote(dialog.note.id, newTitle) },
                onDismiss = viewModel::dismissDialog,
            )
        }

        is HomeDialogState.DeleteNote -> {
            ConfirmDeleteDialog(
                title = stringResource(R.string.note_delete_title),
                message = stringResource(R.string.note_delete_message),
                onConfirm = { viewModel.deleteNote(dialog.note.id) },
                onDismiss = viewModel::dismissDialog,
            )
        }

        HomeDialogState.CreateTask -> {
            TaskEditorDialog(
                isEditing = false,
                onConfirm = { title -> viewModel.createTask(title) },
                onDismiss = viewModel::dismissDialog,
            )
        }

        is HomeDialogState.EditTask -> {
            TaskEditorDialog(
                isEditing = true,
                initialTitle = dialog.task.title,
                onConfirm = { title -> viewModel.updateTaskTitle(dialog.task.id, title) },
                onDismiss = viewModel::dismissDialog,
            )
        }

        is HomeDialogState.DeleteTask -> {
            ConfirmDeleteDialog(
                title = stringResource(R.string.task_delete_title),
                message = stringResource(R.string.task_delete_message),
                onConfirm = { viewModel.deleteTask(dialog.task.id) },
                onDismiss = viewModel::dismissDialog,
            )
        }

        is HomeDialogState.CreateFolder -> {
            FolderNameDialog(
                isRenaming = false,
                onConfirm = { name -> viewModel.createFolder(dialog.category, name) },
                onDismiss = viewModel::dismissDialog,
            )
        }

        is HomeDialogState.RenameFolder -> {
            FolderNameDialog(
                isRenaming = true,
                initialName = dialog.folder.name,
                onConfirm = { newName ->
                    viewModel.renameFolder(dialog.category, dialog.folder.id, newName)
                },
                onDismiss = viewModel::dismissDialog,
            )
        }

        is HomeDialogState.DeleteFolder -> {
            val isNotes = dialog.category == FolderCategory.NOTES
            ConfirmDeleteDialog(
                title = stringResource(
                    if (isNotes) R.string.folder_delete_notes_title else R.string.folder_delete_tasks_title,
                ),
                message = stringResource(
                    if (isNotes) R.string.folder_delete_notes_message else R.string.folder_delete_tasks_message,
                    dialog.folder.name,
                ),
                onConfirm = {
                    viewModel.deleteFolder(dialog.category, dialog.folder.id, lastFolderErrorMsg)
                },
                onDismiss = viewModel::dismissDialog,
            )
        }

        is HomeDialogState.FolderManager -> {
            val isNotes = dialog.category == FolderCategory.NOTES
            val folders = if (isNotes) {
                uiState.noteFolders.map { FolderChipItem(it.id, it.name, it.noteCount) }
            } else {
                uiState.taskFolders.map { FolderChipItem(it.id, it.name, it.taskCount) }
            }
            val selectedId = if (isNotes) uiState.selectedNoteFolderId else uiState.selectedTaskFolderId
            FolderManagerSheet(
                title = stringResource(
                    if (isNotes) R.string.folders_notes_title else R.string.folders_tasks_title,
                ),
                folders = folders,
                selectedFolderId = selectedId,
                onSelectFolder = { id -> viewModel.selectFolder(id) },
                onCreateFolder = { viewModel.showCreateFolderDialog(dialog.category) },
                onRenameFolder = { folder -> viewModel.showRenameFolderDialog(folder, dialog.category) },
                onDeleteFolder = { folder -> viewModel.showDeleteFolderDialog(folder, dialog.category) },
                onDismiss = viewModel::dismissDialog,
            )
        }
    }
}
