package com.groo.app.ui.notes

import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.groo.app.data.notes.Note
import com.groo.app.data.notes.NotesRepository
import com.groo.app.security.CryptoResult
import com.groo.app.security.UnlockedNoteSessionManager
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class SaveState {
    IDLE,
    UNSAVED,
    SAVING,
    SAVED,
    SAVED_ENCRYPTED,
    AUTH_REQUIRED,
    ERROR,
}

data class NoteEditorUiState(
    val noteId: String? = null,
    val folderId: String = "",
    val title: String = "",
    val content: String = "",
    val isLocked: Boolean = false,
    val isSessionUnlocked: Boolean = false,
    val showLockedGate: Boolean = false,
    val saveState: SaveState = SaveState.IDLE,
    val isLoaded: Boolean = false,
    val showRenameDialog: Boolean = false,
    val showDeleteDialog: Boolean = false,
    val statusMessage: String? = null,
    @StringRes val statusMessageRes: Int? = null,
    val isKeyInvalidated: Boolean = false,
)

class NoteEditorViewModel(
    initialNoteId: String?,
    initialFolderId: String?,
    private val notesRepository: NotesRepository,
    private val sessionManager: UnlockedNoteSessionManager,
) : ViewModel() {

    private var activeNoteId: String? = initialNoteId
    private var activeFolderId: String = initialFolderId.orEmpty()
    private var lastSavedTitle: String = ""
    private var lastSavedContent: String = ""
    private var loadedLockedNote: Note? = null
    private var autoSaveJob: Job? = null
    private val persistMutex = Mutex()
    private var isClosing = false

    private val _uiState = MutableStateFlow(
        NoteEditorUiState(noteId = initialNoteId, folderId = activeFolderId),
    )
    val uiState: StateFlow<NoteEditorUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                if (activeFolderId.isBlank()) {
                    activeFolderId = notesRepository.getDefaultFolderId()
                }
                val existing = initialNoteId?.let { notesRepository.getNoteById(it) }
                if (existing != null) {
                    activeFolderId = existing.folderId
                    if (existing.isLocked) {
                        loadedLockedNote = existing
                        val cached = sessionManager.getUnlocked(existing.id)
                        if (cached != null) {
                            lastSavedTitle = cached.title
                            lastSavedContent = cached.content
                            _uiState.update {
                                it.copy(
                                    noteId = existing.id,
                                    folderId = existing.folderId,
                                    title = cached.title,
                                    content = cached.content,
                                    isLocked = true,
                                    isSessionUnlocked = true,
                                    showLockedGate = false,
                                    saveState = SaveState.SAVED_ENCRYPTED,
                                    isLoaded = true,
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    noteId = existing.id,
                                    folderId = existing.folderId,
                                    title = "",
                                    content = "",
                                    isLocked = true,
                                    isSessionUnlocked = false,
                                    showLockedGate = true,
                                    saveState = SaveState.SAVED_ENCRYPTED,
                                    isLoaded = true,
                                )
                            }
                        }
                    } else {
                        lastSavedTitle = existing.title
                        lastSavedContent = existing.content
                        _uiState.update {
                            it.copy(
                                noteId = existing.id,
                                folderId = existing.folderId,
                                title = existing.title,
                                content = existing.content,
                                isLocked = false,
                                isSessionUnlocked = false,
                                showLockedGate = false,
                                saveState = SaveState.SAVED,
                                isLoaded = true,
                            )
                        }
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            folderId = activeFolderId,
                            saveState = SaveState.IDLE,
                            isLoaded = true,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load note editor state", e)
                _uiState.update {
                    it.copy(
                        saveState = SaveState.ERROR,
                        statusMessageRes = R.string.error_action_failed,
                        isLoaded = true,
                    )
                }
            }
        }
    }

    fun onLockedNoteAuthenticated() {
        val locked = loadedLockedNote ?: return
        viewModelScope.launch {
            try {
                when (val result = notesRepository.decryptLockedNote(locked)) {
                    is CryptoResult.Success -> {
                        val (title, content) = result.value
                        lastSavedTitle = title
                        lastSavedContent = content
                        sessionManager.putUnlocked(locked.id, title, content)
                        _uiState.update {
                            it.copy(
                                title = title,
                                content = content,
                                isSessionUnlocked = true,
                                showLockedGate = false,
                                isKeyInvalidated = false,
                                saveState = SaveState.SAVED_ENCRYPTED,
                            )
                        }
                    }

                    CryptoResult.AuthenticationRequired -> {
                        _uiState.update {
                            it.copy(
                                saveState = SaveState.AUTH_REQUIRED,
                                showLockedGate = true,
                                isSessionUnlocked = false,
                            )
                        }
                    }

                    CryptoResult.KeyInvalidated -> {
                        _uiState.update {
                            it.copy(
                                isKeyInvalidated = true,
                                showLockedGate = true,
                                isSessionUnlocked = false,
                                saveState = SaveState.ERROR,
                            )
                        }
                    }

                    is CryptoResult.Error -> {
                        _uiState.update {
                            it.copy(
                                showLockedGate = true,
                                isSessionUnlocked = false,
                                saveState = SaveState.ERROR,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to decrypt locked note", e)
                _uiState.update {
                    it.copy(
                        showLockedGate = true,
                        isSessionUnlocked = false,
                        saveState = SaveState.ERROR,
                        statusMessageRes = R.string.error_action_failed,
                    )
                }
            }
        }
    }

    fun onTitleChanged(newTitle: String) {
        if (_uiState.value.showLockedGate) return
        _uiState.update {
            it.copy(
                title = newTitle,
                saveState = SaveState.UNSAVED,
            )
        }
        activeNoteId?.takeIf { _uiState.value.isLocked }?.let { id ->
            sessionManager.putUnlocked(id, newTitle, _uiState.value.content)
        }
        scheduleAutoSave()
    }

    fun onContentChanged(newContent: String) {
        if (_uiState.value.showLockedGate) return
        _uiState.update {
            it.copy(
                content = newContent,
                saveState = SaveState.UNSAVED,
            )
        }
        activeNoteId?.takeIf { _uiState.value.isLocked }?.let { id ->
            sessionManager.putUnlocked(id, _uiState.value.title, newContent)
        }
        scheduleAutoSave()
    }

    private fun scheduleAutoSave() {
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(AUTO_SAVE_DEBOUNCE_MS)
            persistNow()
        }
    }

    fun saveManually() {
        autoSaveJob?.cancel()
        viewModelScope.launch {
            persistNow()
        }
    }

    fun flushPendingChangesAndClose(onFinished: () -> Unit) {
        if (isClosing) return
        isClosing = true
        autoSaveJob?.cancel()
        viewModelScope.launch {
            try {
                if (!_uiState.value.showLockedGate) {
                    persistNow(forceIfModified = true)
                }
                activeNoteId?.let { id ->
                    if (_uiState.value.isLocked) {
                        sessionManager.lockNote(id)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to flush note changes on close", e)
            }
            onFinished()
        }
    }

    fun lockCurrentNoteAfterAuth(onResult: (CryptoResult<Unit>) -> Unit) {
        autoSaveJob?.cancel()
        viewModelScope.launch {
            try {
                if (activeNoteId == null) {
                    val created = persistNow(forceIfModified = true)
                    if (!created) {
                        onResult(CryptoResult.Error(IllegalStateException("Write something before locking")))
                        return@launch
                    }
                } else {
                    persistNow(forceIfModified = true)
                }
                val noteId = activeNoteId ?: return@launch
                when (val res = notesRepository.lockNote(noteId)) {
                    is CryptoResult.Success -> {
                        loadedLockedNote = notesRepository.getNoteById(noteId)
                        sessionManager.putUnlocked(noteId, _uiState.value.title, _uiState.value.content)
                        _uiState.update {
                            it.copy(
                                isLocked = true,
                                isSessionUnlocked = true,
                                showLockedGate = false,
                                saveState = SaveState.SAVED_ENCRYPTED,
                            )
                        }
                        onResult(res)
                    }
                    else -> onResult(res)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to lock current note", e)
                onResult(CryptoResult.Error(e))
            }
        }
    }

    fun removeLockAfterAuth(onResult: (CryptoResult<Unit>) -> Unit) {
        autoSaveJob?.cancel()
        val noteId = activeNoteId ?: return
        viewModelScope.launch {
            try {
                persistNow(forceIfModified = true)
                when (val res = notesRepository.unlockAndRemoveProtection(noteId)) {
                    is CryptoResult.Success -> {
                        loadedLockedNote = null
                        sessionManager.lockNote(noteId)
                        _uiState.update {
                            it.copy(
                                isLocked = false,
                                isSessionUnlocked = false,
                                showLockedGate = false,
                                saveState = SaveState.SAVED,
                            )
                        }
                        onResult(res)
                    }
                    else -> onResult(res)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove lock from current note", e)
                onResult(CryptoResult.Error(e))
            }
        }
    }

    fun reLockSessionNow() {
        autoSaveJob?.cancel()
        viewModelScope.launch {
            try {
                persistNow(forceIfModified = true)
                activeNoteId?.let { id ->
                    sessionManager.lockNote(id)
                    loadedLockedNote = notesRepository.getNoteById(id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to re-lock note cleanly", e)
            }
            _uiState.update {
                it.copy(
                    title = "",
                    content = "",
                    isSessionUnlocked = false,
                    showLockedGate = true,
                )
            }
        }
    }

    fun openRenameDialog() {
        _uiState.update { it.copy(showRenameDialog = true) }
    }

    fun dismissRenameDialog() {
        _uiState.update { it.copy(showRenameDialog = false) }
    }

    fun renameFromDialog(newTitle: String) {
        _uiState.update {
            it.copy(
                title = newTitle.trim(),
                showRenameDialog = false,
            )
        }
        saveManually()
    }

    fun openDeleteDialog() {
        _uiState.update { it.copy(showDeleteDialog = true) }
    }

    fun dismissDeleteDialog() {
        _uiState.update { it.copy(showDeleteDialog = false) }
    }

    fun deleteNote(onDeleted: () -> Unit) {
        if (isClosing) return
        isClosing = true
        autoSaveJob?.cancel()
        val idToDelete = activeNoteId
        _uiState.update { it.copy(showDeleteDialog = false) }
        viewModelScope.launch {
            try {
                if (idToDelete != null) {
                    sessionManager.lockNote(idToDelete)
                    notesRepository.deleteNote(idToDelete)
                }
                onDeleted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                isClosing = false
                Log.w(TAG, "Failed to delete note", e)
                _uiState.update { it.copy(statusMessageRes = R.string.error_action_failed) }
            }
        }
    }

    fun showStatusMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message, statusMessageRes = null) }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null, statusMessageRes = null) }
    }

    private suspend fun persistNow(forceIfModified: Boolean = false): Boolean =
        persistMutex.withLock {
            val current = _uiState.value
            if (!current.isLoaded || current.showLockedGate) return@withLock false

            val isBlankDraft = activeNoteId == null && current.title.isBlank() && current.content.isBlank()
            if (isBlankDraft) {
                _uiState.update { it.copy(saveState = SaveState.IDLE) }
                return@withLock false
            }

            val hasChanges = current.title != lastSavedTitle || current.content != lastSavedContent
            if (!hasChanges && !forceIfModified) {
                _uiState.update {
                    it.copy(
                        saveState = when {
                            activeNoteId == null -> SaveState.IDLE
                            it.isLocked -> SaveState.SAVED_ENCRYPTED
                            else -> SaveState.SAVED
                        },
                    )
                }
                return@withLock true
            }
            if (!hasChanges && activeNoteId != null) return@withLock true

            _uiState.update { it.copy(saveState = SaveState.SAVING) }
            val targetId = activeNoteId ?: UUID.randomUUID().toString()

            return@withLock withContext(NonCancellable) {
                try {
                    val folderId = activeFolderId.ifBlank { notesRepository.getDefaultFolderId() }
                    if (current.isLocked) {
                        when (
                            val result = notesRepository.saveLockedNoteContent(
                                targetId,
                                folderId,
                                current.title,
                                current.content,
                            )
                        ) {
                            is CryptoResult.Success -> {
                                activeNoteId = result.value.id
                                activeFolderId = result.value.folderId
                                loadedLockedNote = result.value
                                lastSavedTitle = current.title
                                lastSavedContent = current.content
                                sessionManager.putUnlocked(result.value.id, current.title, current.content)
                                _uiState.update {
                                    it.copy(
                                        noteId = activeNoteId,
                                        folderId = activeFolderId,
                                        saveState = SaveState.SAVED_ENCRYPTED,
                                    )
                                }
                                true
                            }

                            CryptoResult.AuthenticationRequired -> {
                                _uiState.update { it.copy(saveState = SaveState.AUTH_REQUIRED) }
                                false
                            }

                            CryptoResult.KeyInvalidated -> {
                                _uiState.update {
                                    it.copy(
                                        isKeyInvalidated = true,
                                        saveState = SaveState.ERROR,
                                        statusMessageRes = R.string.note_auth_key_changed,
                                    )
                                }
                                false
                            }

                            is CryptoResult.Error -> {
                                Log.w(TAG, "Failed to save encrypted note", result.cause)
                                _uiState.update {
                                    it.copy(
                                        saveState = SaveState.ERROR,
                                        statusMessageRes = R.string.error_save_failed,
                                    )
                                }
                                false
                            }
                        }
                    } else {
                        val saved = notesRepository.saveNote(
                            id = targetId,
                            folderId = folderId,
                            title = current.title,
                            content = current.content,
                        )
                        activeNoteId = saved.id
                        activeFolderId = saved.folderId
                        lastSavedTitle = saved.title
                        lastSavedContent = saved.content
                        _uiState.update {
                            it.copy(
                                noteId = activeNoteId,
                                folderId = activeFolderId,
                                saveState = SaveState.SAVED,
                            )
                        }
                        true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to persist note", e)
                    _uiState.update {
                        it.copy(
                            saveState = SaveState.ERROR,
                            statusMessageRes = R.string.error_save_failed,
                        )
                    }
                    false
                }
            }
        }

    override fun onCleared() {
        autoSaveJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val TAG = "NoteEditorViewModel"
        const val AUTO_SAVE_DEBOUNCE_MS = 800L

        fun provideFactory(
            noteId: String?,
            folderId: String?,
            notesRepository: NotesRepository,
            sessionManager: UnlockedNoteSessionManager,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return NoteEditorViewModel(
                    noteId,
                    folderId,
                    notesRepository,
                    sessionManager,
                ) as T
            }
        }
    }
}
