package com.groo.app.ui.home

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.groo.app.data.notes.DeleteFolderResult
import com.groo.app.data.notes.Note
import com.groo.app.data.notes.NoteFolder
import com.groo.app.data.notes.NotesRepository
import com.groo.app.data.tasks.Task
import com.groo.app.data.tasks.TaskFolder
import com.groo.app.data.tasks.TasksRepository
import com.groo.app.security.CryptoResult
import com.groo.app.security.UnlockedNoteSessionManager
import com.groo.app.ui.folders.FolderChipItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HomeSection {
    NOTES,
    TASKS,
}

enum class FolderCategory {
    NOTES,
    TASKS,
}

sealed interface HomeDialogState {
    data object None : HomeDialogState
    data class RenameNote(val note: Note) : HomeDialogState
    data class DeleteNote(val note: Note) : HomeDialogState
    data object CreateTask : HomeDialogState
    data class EditTask(val task: Task) : HomeDialogState
    data class DeleteTask(val task: Task) : HomeDialogState
    data class CreateFolder(val category: FolderCategory) : HomeDialogState
    data class RenameFolder(val category: FolderCategory, val folder: FolderChipItem) : HomeDialogState
    data class DeleteFolder(val category: FolderCategory, val folder: FolderChipItem) : HomeDialogState
    data class FolderManager(val category: FolderCategory) : HomeDialogState
}

@Immutable
data class HomeUiState(
    val selectedSection: HomeSection = HomeSection.NOTES,
    val noteFolders: List<NoteFolder> = emptyList(),
    val taskFolders: List<TaskFolder> = emptyList(),
    val selectedNoteFolderId: String? = null,
    val selectedTaskFolderId: String? = null,
    val notesSearchQuery: String = "",
    val tasksSearchQuery: String = "",
    val isSearchExpanded: Boolean = false,
    val notes: List<Note> = emptyList(),
    val activeTasks: List<Task> = emptyList(),
    val completedTasks: List<Task> = emptyList(),
    val isCompletedSectionExpanded: Boolean = true,
    val dialogState: HomeDialogState = HomeDialogState.None,
    val statusMessage: String? = null,
    @StringRes val statusMessageRes: Int? = null,
) {
    val activeSearchQuery: String
        get() = if (selectedSection == HomeSection.NOTES) notesSearchQuery else tasksSearchQuery

    val activeFolderId: String?
        get() = if (selectedSection == HomeSection.NOTES) selectedNoteFolderId else selectedTaskFolderId

    val activeFolderChips: List<FolderChipItem>
        get() = if (selectedSection == HomeSection.NOTES) {
            noteFolders.map { FolderChipItem(it.id, it.name, it.noteCount) }
        } else {
            taskFolders.map { FolderChipItem(it.id, it.name, it.taskCount) }
        }
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val notesRepository: NotesRepository,
    private val tasksRepository: TasksRepository,
    private val sessionManager: UnlockedNoteSessionManager,
    searchDebounceMs: Long = SEARCH_DEBOUNCE_MS,
) : ViewModel() {

    private val selectedSection = MutableStateFlow(HomeSection.NOTES)
    private val requestedNoteFolderId = MutableStateFlow<String?>(null)
    private val requestedTaskFolderId = MutableStateFlow<String?>(null)
    private val notesSearchQuery = MutableStateFlow("")
    private val tasksSearchQuery = MutableStateFlow("")
    private val isSearchExpanded = MutableStateFlow(false)
    private val isCompletedExpanded = MutableStateFlow(true)
    private val dialogState = MutableStateFlow<HomeDialogState>(HomeDialogState.None)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val statusMessageRes = MutableStateFlow<Int?>(null)

    private val resolvedNoteFolderId = combine(
        notesRepository.folders,
        requestedNoteFolderId,
    ) { folders, requested ->
        when {
            folders.isEmpty() -> null
            requested != null && folders.any { it.id == requested } -> requested
            else -> folders.firstOrNull { it.isDefault }?.id ?: folders.first().id
        }
    }.distinctUntilChanged()

    private val resolvedTaskFolderId = combine(
        tasksRepository.folders,
        requestedTaskFolderId,
    ) { folders, requested ->
        when {
            folders.isEmpty() -> null
            requested != null && folders.any { it.id == requested } -> requested
            else -> folders.firstOrNull { it.isDefault }?.id ?: folders.first().id
        }
    }.distinctUntilChanged()

    private val debouncedNotesQuery = notesSearchQuery
        .debounce { query -> if (query.isEmpty()) 0L else searchDebounceMs }
        .distinctUntilChanged()

    private val debouncedTasksQuery = tasksSearchQuery
        .debounce { query -> if (query.isEmpty()) 0L else searchDebounceMs }
        .distinctUntilChanged()

    private val filteredNotes = combine(
        resolvedNoteFolderId,
        debouncedNotesQuery,
    ) { folderId, query -> folderId to query }
        .flatMapLatest { (folderId, query) ->
            if (folderId == null) flowOf<Pair<String?, List<Note>>>(null to emptyList())
            else notesRepository.observeNotes(folderId, query).map { folderId to it }
        }
        .distinctUntilChanged()

    private val filteredTasks = combine(
        resolvedTaskFolderId,
        debouncedTasksQuery,
    ) { folderId, query -> folderId to query }
        .flatMapLatest { (folderId, query) ->
            if (folderId == null) flowOf<Pair<String?, List<Task>>>(null to emptyList())
            else tasksRepository.observeTasks(folderId, query).map { folderId to it }
        }
        .distinctUntilChanged()

    private val folderSelectionState = combine(
        notesRepository.folders,
        tasksRepository.folders,
        resolvedNoteFolderId,
        resolvedTaskFolderId,
    ) { noteFolders, taskFolders, selectedNoteFolder, selectedTaskFolder ->
        FolderSelectionSnapshot(
            noteFolders = noteFolders,
            taskFolders = taskFolders,
            selectedNoteFolderId = selectedNoteFolder,
            selectedTaskFolderId = selectedTaskFolder,
        )
    }

    private val searchAndMetaState = combine(
        selectedSection,
        notesSearchQuery,
        tasksSearchQuery,
        isSearchExpanded,
        isCompletedExpanded,
    ) { section, nQuery, tQuery, searchOpen, completedExpanded ->
        MetaSnapshot(
            selectedSection = section,
            notesSearchQuery = nQuery,
            tasksSearchQuery = tQuery,
            isSearchExpanded = searchOpen,
            isCompletedExpanded = completedExpanded,
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(
        folderSelectionState,
        searchAndMetaState,
        filteredNotes,
        filteredTasks,
        combine(dialogState, statusMessage, statusMessageRes) { dialog, message, messageRes ->
            Triple(dialog, message, messageRes)
        },
    ) { folders, meta, notesPair, tasksPair, (dialog, message, messageRes) ->
        val safeNotes = if (notesPair.first == folders.selectedNoteFolderId) {
            notesPair.second
        } else {
            emptyList()
        }
        val safeTasks = if (tasksPair.first == folders.selectedTaskFolderId) {
            tasksPair.second
        } else {
            emptyList()
        }
        val active = safeTasks.filter { !it.isCompleted }
        val completed = safeTasks.filter { it.isCompleted }
            .sortedByDescending { it.completedAt ?: it.updatedAt }
        HomeUiState(
            selectedSection = meta.selectedSection,
            noteFolders = folders.noteFolders,
            taskFolders = folders.taskFolders,
            selectedNoteFolderId = folders.selectedNoteFolderId,
            selectedTaskFolderId = folders.selectedTaskFolderId,
            notesSearchQuery = meta.notesSearchQuery,
            tasksSearchQuery = meta.tasksSearchQuery,
            isSearchExpanded = meta.isSearchExpanded,
            notes = safeNotes,
            activeTasks = active,
            completedTasks = completed,
            isCompletedSectionExpanded = meta.isCompletedExpanded,
            dialogState = dialog,
            statusMessage = message,
            statusMessageRes = messageRes,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState(),
    )

    fun selectSection(section: HomeSection) {
        selectedSection.value = section
    }

    fun openSearch() {
        isSearchExpanded.value = true
    }

    fun closeSearch() {
        clearSearchQuery()
        isSearchExpanded.value = false
    }

    fun updateSearchQuery(query: String) {
        if (selectedSection.value == HomeSection.NOTES) {
            notesSearchQuery.value = query
        } else {
            tasksSearchQuery.value = query
        }
    }

    fun clearSearchQuery() {
        updateSearchQuery("")
    }

    fun selectFolder(folderId: String) {
        if (selectedSection.value == HomeSection.NOTES) {
            requestedNoteFolderId.value = folderId
        } else {
            requestedTaskFolderId.value = folderId
        }
    }

    fun toggleCompletedSection() {
        isCompletedExpanded.update { !it }
    }

    fun showCreateFolderDialog(category: FolderCategory = currentCategory()) {
        dialogState.value = HomeDialogState.CreateFolder(category)
    }

    fun showRenameFolderDialog(folder: FolderChipItem, category: FolderCategory = currentCategory()) {
        dialogState.value = HomeDialogState.RenameFolder(category, folder)
    }

    fun showDeleteFolderDialog(folder: FolderChipItem, category: FolderCategory = currentCategory()) {
        dialogState.value = HomeDialogState.DeleteFolder(category, folder)
    }

    fun showFolderManager(category: FolderCategory = currentCategory()) {
        dialogState.value = HomeDialogState.FolderManager(category)
    }

    fun showRenameNoteDialog(note: Note) {
        dialogState.value = HomeDialogState.RenameNote(note)
    }

    fun showDeleteNoteDialog(note: Note) {
        dialogState.value = HomeDialogState.DeleteNote(note)
    }

    fun showCreateTaskDialog() {
        dialogState.value = HomeDialogState.CreateTask
    }

    fun showEditTaskDialog(task: Task) {
        dialogState.value = HomeDialogState.EditTask(task)
    }

    fun showDeleteTaskDialog(task: Task) {
        dialogState.value = HomeDialogState.DeleteTask(task)
    }

    fun dismissDialog() {
        dialogState.value = HomeDialogState.None
    }

    fun showStatusMessage(message: String) {
        statusMessageRes.value = null
        statusMessage.value = message
    }

    fun consumeStatusMessage() {
        statusMessage.value = null
        statusMessageRes.value = null
    }

    private fun launchSafely(
        actionName: String,
        dismissOnFinish: Boolean = false,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to $actionName", e)
                statusMessage.value = null
                statusMessageRes.value = R.string.error_action_failed
            } finally {
                if (dismissOnFinish) {
                    dismissDialog()
                }
            }
        }
    }

    fun createFolder(category: FolderCategory, name: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        launchSafely("create folder", dismissOnFinish = true) {
            if (category == FolderCategory.NOTES) {
                val created = notesRepository.createFolder(cleanName)
                requestedNoteFolderId.value = created.id
            } else {
                val created = tasksRepository.createFolder(cleanName)
                requestedTaskFolderId.value = created.id
            }
        }
    }

    fun renameFolder(category: FolderCategory, folderId: String, newName: String) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        launchSafely("rename folder", dismissOnFinish = true) {
            if (category == FolderCategory.NOTES) {
                notesRepository.renameFolder(folderId, cleanName)
            } else {
                tasksRepository.renameFolder(folderId, cleanName)
            }
        }
    }

    fun deleteFolder(category: FolderCategory, folderId: String, lastFolderErrorMessage: String) {
        launchSafely("delete folder", dismissOnFinish = true) {
            val result = if (category == FolderCategory.NOTES) {
                notesRepository.deleteFolder(folderId)
            } else {
                tasksRepository.deleteFolder(folderId)
            }
            when (result) {
                DeleteFolderResult.Deleted -> {
                    if (category == FolderCategory.NOTES) {
                        sessionManager.lockAll()
                        if (requestedNoteFolderId.value == folderId) {
                            requestedNoteFolderId.value = null
                        }
                    } else {
                        if (requestedTaskFolderId.value == folderId) {
                            requestedTaskFolderId.value = null
                        }
                    }
                }
                DeleteFolderResult.CannotDeleteLastFolder -> {
                    statusMessageRes.value = null
                    statusMessage.value = lastFolderErrorMessage
                }
                DeleteFolderResult.NotFound -> Unit
            }
        }
    }

    fun renameNote(noteId: String, newTitle: String) {
        launchSafely("rename note", dismissOnFinish = true) {
            notesRepository.renameNote(noteId, newTitle)
        }
    }

    fun deleteNote(noteId: String) {
        launchSafely("delete note", dismissOnFinish = true) {
            sessionManager.lockNote(noteId)
            notesRepository.deleteNote(noteId)
        }
    }

    fun lockNoteAfterAuth(noteId: String, onResult: (CryptoResult<Unit>) -> Unit) {
        viewModelScope.launch {
            try {
                val res = notesRepository.lockNote(noteId)
                if (res is CryptoResult.Success) {
                    sessionManager.lockNote(noteId)
                }
                onResult(res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to lock note", e)
                onResult(CryptoResult.Error(e))
            }
        }
    }

    fun unlockNoteAfterAuth(noteId: String, onResult: (CryptoResult<Unit>) -> Unit) {
        viewModelScope.launch {
            try {
                val res = notesRepository.unlockAndRemoveProtection(noteId)
                if (res is CryptoResult.Success) {
                    sessionManager.lockNote(noteId)
                }
                onResult(res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove note lock", e)
                onResult(CryptoResult.Error(e))
            }
        }
    }

    fun createTask(title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        launchSafely("create task", dismissOnFinish = true) {
            val folderId = uiState.value.selectedTaskFolderId ?: tasksRepository.getDefaultFolderId()
            tasksRepository.createTask(folderId, clean)
        }
    }

    fun updateTaskTitle(taskId: String, title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        launchSafely("update task title", dismissOnFinish = true) {
            tasksRepository.updateTaskTitle(taskId, clean)
        }
    }

    fun toggleTaskCompletion(taskId: String) {
        launchSafely("toggle task completion") {
            tasksRepository.toggleTaskCompletion(taskId)
        }
    }

    fun deleteTask(taskId: String) {
        launchSafely("delete task", dismissOnFinish = true) {
            tasksRepository.deleteTask(taskId)
        }
    }

    private fun currentCategory(): FolderCategory {
        return if (selectedSection.value == HomeSection.NOTES) {
            FolderCategory.NOTES
        } else {
            FolderCategory.TASKS
        }
    }

    private data class FolderSelectionSnapshot(
        val noteFolders: List<NoteFolder>,
        val taskFolders: List<TaskFolder>,
        val selectedNoteFolderId: String?,
        val selectedTaskFolderId: String?,
    )

    private data class MetaSnapshot(
        val selectedSection: HomeSection,
        val notesSearchQuery: String,
        val tasksSearchQuery: String,
        val isSearchExpanded: Boolean,
        val isCompletedExpanded: Boolean,
    )

    companion object {
        private const val TAG = "HomeViewModel"
        const val SEARCH_DEBOUNCE_MS = 120L

        fun provideFactory(
            notesRepository: NotesRepository,
            tasksRepository: TasksRepository,
            sessionManager: UnlockedNoteSessionManager,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HomeViewModel(notesRepository, tasksRepository, sessionManager) as T
            }
        }
    }
}
