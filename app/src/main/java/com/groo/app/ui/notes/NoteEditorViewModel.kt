package com.groo.app.ui.notes

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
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

@Immutable
data class EditorFocusRequest(
    val blockId: String,
    val cursorPosition: Int,
    val token: Long,
)

@Immutable
data class NoteEditorUiState(
    val noteId: String? = null,
    val folderId: String = "",
    val title: String = "",
    val content: String = "",
    val blocks: List<NoteContentBlock> = listOf(
        NoteContentBlock.Paragraph(id = INITIAL_EMPTY_BLOCK_ID, text = ""),
    ),
    val focusedBlockId: String? = null,
    val pendingFocusRequest: EditorFocusRequest? = null,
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
) {
    val checklistItems: List<ChecklistItem>
        get() = NoteContentCodec.extractChecklistItems(blocks)

    val isChecklistFocused: Boolean
        get() = focusedBlockId != null &&
            blocks.any { it.id == focusedBlockId && it is NoteContentBlock.Checklist }
}

private const val INITIAL_EMPTY_BLOCK_ID = "initial_empty_paragraph"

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
    private var nextFocusToken = 1L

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
                            val parsedBlocks = NoteContentCodec.parse(cached.content)
                            _uiState.update {
                                it.copy(
                                    noteId = existing.id,
                                    folderId = existing.folderId,
                                    title = cached.title,
                                    content = cached.content,
                                    blocks = parsedBlocks,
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
                                    blocks = listOf(NoteContentBlock.Paragraph(id = NoteContentCodec.newBlockId(), text = "")),
                                    focusedBlockId = null,
                                    pendingFocusRequest = null,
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
                        val parsedBlocks = NoteContentCodec.parse(existing.content)
                        _uiState.update {
                            it.copy(
                                noteId = existing.id,
                                folderId = existing.folderId,
                                title = existing.title,
                                content = existing.content,
                                blocks = parsedBlocks,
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
                        val parsedBlocks = NoteContentCodec.parse(content)
                        sessionManager.putUnlocked(locked.id, title, content)
                        _uiState.update {
                            it.copy(
                                title = title,
                                content = content,
                                blocks = parsedBlocks,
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
        var contentForCache = ""
        var isLocked = false
        var updated = false
        _uiState.update {
            if (it.showLockedGate) return@update it
            updated = true
            contentForCache = it.content
            isLocked = it.isLocked
            it.copy(
                title = newTitle,
                saveState = SaveState.UNSAVED,
            )
        }
        if (!updated) return
        activeNoteId?.takeIf { isLocked }?.let { id ->
            sessionManager.putUnlocked(id, newTitle, contentForCache)
        }
        scheduleAutoSave()
    }

    fun onContentChanged(newContent: String) {
        if (_uiState.value.showLockedGate) return
        val parsedBlocks = NoteContentCodec.parse(newContent)
        var titleForCache = ""
        var isLocked = false
        var updated = false
        _uiState.update {
            if (it.showLockedGate) return@update it
            updated = true
            titleForCache = it.title
            isLocked = it.isLocked
            it.copy(
                content = newContent,
                blocks = parsedBlocks,
                saveState = SaveState.UNSAVED,
            )
        }
        if (!updated) return
        activeNoteId?.takeIf { isLocked }?.let { id ->
            sessionManager.putUnlocked(id, titleForCache, newContent)
        }
        scheduleAutoSave()
    }

    fun onFocusedBlockChanged(blockId: String?) {
        if (_uiState.value.focusedBlockId == blockId) return
        _uiState.update { it.copy(focusedBlockId = blockId) }
    }

    fun consumeFocusRequest(token: Long) {
        _uiState.update { state ->
            if (state.pendingFocusRequest?.token == token) {
                state.copy(pendingFocusRequest = null)
            } else {
                state
            }
        }
    }

    fun onParagraphChanged(blockId: String, newText: String) {
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Paragraph }
            if (index == -1) return@updateBlocks null
            val current = blocks[index]
            if (current.text == newText) return@updateBlocks null
            val updated = blocks.toMutableList()
            updated[index] = NoteContentBlock.Paragraph(id = blockId, text = newText)
            updated to null
        }
    }

    fun onParagraphBackspaceAtStart(blockId: String) {
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Paragraph }
            if (index <= 0) return@updateBlocks null
            val current = blocks[index]
            val prev = blocks[index - 1]
            val updated = blocks.toMutableList()
            when (prev) {
                is NoteContentBlock.Paragraph -> {
                    val cursor = prev.text.length
                    updated[index - 1] = prev.copy(text = prev.text + current.text)
                    updated.removeAt(index)
                    updated to createFocusRequest(prev.id, cursor)
                }

                is NoteContentBlock.Checklist -> {
                    if (current.text.isEmpty()) {
                        updated.removeAt(index)
                    }
                    updated to createFocusRequest(prev.id, prev.text.length)
                }
            }
        }
    }

    fun onChecklistTextChanged(blockId: String, newText: String) {
        val clean = NoteContentCodec.stripSentinel(newText)
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Checklist }
            if (index == -1) return@updateBlocks null
            val current = blocks[index] as NoteContentBlock.Checklist
            if (current.text == clean) return@updateBlocks null
            val updated = blocks.toMutableList()
            updated[index] = current.copy(text = clean)
            updated to null
        }
    }

    fun onToggleChecklistItem(blockId: String) {
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Checklist }
            if (index == -1) return@updateBlocks null
            val current = blocks[index] as NoteContentBlock.Checklist
            val updated = blocks.toMutableList()
            updated[index] = current.copy(isChecked = !current.isChecked)
            updated to null
        }
    }

    fun onInsertChecklistAtCursor(cursorPosition: Int? = null) {
        updateBlocks { blocks ->
            val focusedId = _uiState.value.focusedBlockId
            val focusedIndex = focusedId?.let { id -> blocks.indexOfFirst { it.id == id } } ?: -1
            val updated = blocks.toMutableList()

            if (focusedIndex == -1) {
                if (updated.size == 1 && updated[0] is NoteContentBlock.Paragraph && updated[0].text.isEmpty()) {
                    val reusedId = updated[0].id
                    updated[0] = NoteContentBlock.Checklist(id = reusedId, text = "", isChecked = false)
                    return@updateBlocks updated to createFocusRequest(reusedId, 0)
                }
                val newId = NoteContentCodec.newBlockId()
                updated.add(NoteContentBlock.Checklist(id = newId, text = "", isChecked = false))
                return@updateBlocks updated to createFocusRequest(newId, 0)
            }

            when (val focused = updated[focusedIndex]) {
                is NoteContentBlock.Checklist -> {
                    val newId = NoteContentCodec.newBlockId()
                    updated.add(
                        focusedIndex + 1,
                        NoteContentBlock.Checklist(id = newId, text = "", isChecked = false),
                    )
                    updated to createFocusRequest(newId, 0)
                }

                is NoteContentBlock.Paragraph -> {
                    val text = focused.text
                    if (text.isEmpty()) {
                        updated[focusedIndex] = NoteContentBlock.Checklist(
                            id = focused.id,
                            text = "",
                            isChecked = false,
                        )
                        return@updateBlocks updated to createFocusRequest(focused.id, 0)
                    }

                    val pos = (cursorPosition ?: text.length).coerceIn(0, text.length)
                    val lineStart = text.lastIndexOf('\n', (pos - 1).coerceAtLeast(0))
                        .let { if (pos == 0 || it == -1) 0 else it + 1 }
                    val lineEnd = text.indexOf('\n', pos).let { if (it == -1) text.length else it }
                    val currentLine = text.substring(lineStart, lineEnd)
                    val newId = NoteContentCodec.newBlockId()
                    val newChecklist = NoteContentBlock.Checklist(id = newId, text = "", isChecked = false)

                    when {
                        currentLine.isBlank() -> {
                            val before = if (lineStart > 0) text.substring(0, lineStart - 1) else ""
                            val after = if (lineEnd < text.length) text.substring(lineEnd + 1) else ""
                            val replacements = buildList {
                                if (lineStart > 0) add(NoteContentBlock.Paragraph(id = focused.id, text = before))
                                add(newChecklist)
                                if (lineEnd < text.length) {
                                    add(
                                        NoteContentBlock.Paragraph(
                                            id = if (lineStart == 0) focused.id else NoteContentCodec.newBlockId(),
                                            text = after,
                                        ),
                                    )
                                }
                            }
                            updated.removeAt(focusedIndex)
                            updated.addAll(focusedIndex, replacements)
                        }

                        pos == 0 -> {
                            updated.add(focusedIndex, newChecklist)
                        }

                        pos == text.length -> {
                            updated.add(focusedIndex + 1, newChecklist)
                        }

                        else -> {
                            val before = text.substring(0, pos).trimEnd('\n')
                            val after = text.substring(pos).trimStart('\n')
                            val replacements = buildList {
                                if (before.isNotEmpty()) {
                                    add(NoteContentBlock.Paragraph(id = focused.id, text = before))
                                }
                                add(newChecklist)
                                if (after.isNotEmpty()) {
                                    add(
                                        NoteContentBlock.Paragraph(
                                            id = if (before.isEmpty()) focused.id else NoteContentCodec.newBlockId(),
                                            text = after,
                                        ),
                                    )
                                }
                            }
                            updated.removeAt(focusedIndex)
                            updated.addAll(focusedIndex, replacements)
                        }
                    }
                    updated to createFocusRequest(newId, 0)
                }
            }
        }
    }

    fun onChecklistEnterOnEmpty(blockId: String) {
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Checklist }
            if (index == -1) return@updateBlocks null
            val updated = blocks.toMutableList()
            updated[index] = NoteContentBlock.Paragraph(id = blockId, text = "")
            updated to createFocusRequest(blockId, 0)
        }
    }

    fun onChecklistSplitOrEnter(
        blockId: String,
        beforeText: String,
        afterLines: List<String>,
    ) {
        val cleanBefore = NoteContentCodec.stripSentinel(beforeText)
        val cleanAfter = afterLines.map { NoteContentCodec.stripSentinel(it) }
            .ifEmpty { listOf("") }
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Checklist }
            if (index == -1) return@updateBlocks null
            val current = blocks[index] as NoteContentBlock.Checklist
            val updated = blocks.toMutableList()
            updated[index] = current.copy(text = cleanBefore)

            val inserted = cleanAfter.map { lineText ->
                NoteContentBlock.Checklist(
                    id = NoteContentCodec.newBlockId(),
                    text = lineText,
                    isChecked = false,
                )
            }
            updated.addAll(index + 1, inserted)
            val focusTarget = inserted.last()
            val targetCursor = if (inserted.size == 1) 0 else focusTarget.text.length
            updated to createFocusRequest(focusTarget.id, targetCursor)
        }
    }

    fun onChecklistBackspaceOnEmpty(blockId: String) {
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Checklist }
            if (index == -1) return@updateBlocks null
            val updated = blocks.toMutableList()
            if (updated.size == 1) {
                updated[0] = NoteContentBlock.Paragraph(id = blockId, text = "")
                return@updateBlocks updated to createFocusRequest(blockId, 0)
            }
            updated.removeAt(index)
            val targetIndex = (index - 1).coerceAtLeast(0)
            val targetBlock = updated[targetIndex]
            val targetCursor = if (index > 0) targetBlock.text.length else 0
            updated to createFocusRequest(targetBlock.id, targetCursor)
        }
    }

    fun onChecklistBackspaceAtStart(blockId: String, currentText: String) {
        val clean = NoteContentCodec.stripSentinel(currentText)
        updateBlocks { blocks ->
            val index = blocks.indexOfFirst { it.id == blockId && it is NoteContentBlock.Checklist }
            if (index == -1) return@updateBlocks null
            val updated = blocks.toMutableList()
            if (index > 0 && updated[index - 1] is NoteContentBlock.Paragraph) {
                val prev = updated[index - 1] as NoteContentBlock.Paragraph
                val mergedText = if (prev.text.isEmpty()) clean else prev.text + "\n" + clean
                val cursor = if (prev.text.isEmpty()) 0 else prev.text.length + 1
                updated[index - 1] = prev.copy(text = mergedText)
                updated.removeAt(index)
                updated to createFocusRequest(prev.id, cursor)
            } else {
                updated[index] = NoteContentBlock.Paragraph(id = blockId, text = clean)
                updated to createFocusRequest(blockId, 0)
            }
        }
    }

    fun focusEndOfLastBlock() {
        val last = _uiState.value.blocks.lastOrNull() ?: return
        _uiState.update {
            it.copy(
                focusedBlockId = last.id,
                pendingFocusRequest = createFocusRequest(last.id, last.text.length),
            )
        }
    }

    private fun createFocusRequest(blockId: String, cursorPosition: Int): EditorFocusRequest =
        EditorFocusRequest(
            blockId = blockId,
            cursorPosition = cursorPosition.coerceAtLeast(0),
            token = nextFocusToken++,
        )

    private inline fun updateBlocks(
        transform: (List<NoteContentBlock>) -> Pair<List<NoteContentBlock>, EditorFocusRequest?>?,
    ) {
        if (_uiState.value.showLockedGate) return
        var serializedContent: String? = null
        var titleForCache = ""
        var isLocked = false

        _uiState.update { current ->
            if (current.showLockedGate) return@update current
            val result = transform(current.blocks) ?: return@update current
            val (nextBlocks, focusRequest) = result
            val nextContent = NoteContentCodec.serialize(nextBlocks)
            serializedContent = nextContent
            titleForCache = current.title
            isLocked = current.isLocked
            current.copy(
                blocks = nextBlocks,
                content = nextContent,
                focusedBlockId = focusRequest?.blockId ?: current.focusedBlockId,
                pendingFocusRequest = focusRequest ?: current.pendingFocusRequest,
                saveState = SaveState.UNSAVED,
            )
        }

        val updatedContent = serializedContent ?: return
        activeNoteId?.takeIf { isLocked }?.let { id ->
            sessionManager.putUnlocked(id, titleForCache, updatedContent)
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

    fun flushPendingChanges(
        reLockIfProtected: Boolean = false,
        updateSessionCache: Boolean = true,
    ) {
        if (isClosing) return
        autoSaveJob?.cancel()
        val current = _uiState.value
        if (!current.isLoaded || current.showLockedGate) return

        val snapshot = PersistSnapshot(
            title = current.title,
            content = current.content,
            isLocked = current.isLocked,
            isLoaded = current.isLoaded,
            showLockedGate = current.showLockedGate,
        )
        val shouldReLock = reLockIfProtected && current.isLocked && current.isSessionUnlocked

        if (shouldReLock) {
            activeNoteId?.let { sessionManager.lockNote(it) }
            _uiState.update {
                it.copy(
                    title = "",
                    content = "",
                    blocks = listOf(NoteContentBlock.Paragraph(id = NoteContentCodec.newBlockId(), text = "")),
                    focusedBlockId = null,
                    pendingFocusRequest = null,
                    isSessionUnlocked = false,
                    showLockedGate = true,
                )
            }
        }

        viewModelScope.launch {
            try {
                persistNow(
                    forceIfModified = true,
                    updateSessionCache = updateSessionCache && !shouldReLock,
                    snapshot = snapshot,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to flush note changes", e)
            }
        }
    }

    fun flushPendingChangesAndClose(onFinished: () -> Unit) {
        if (isClosing) return
        isClosing = true
        autoSaveJob?.cancel()
        viewModelScope.launch {
            try {
                if (!_uiState.value.showLockedGate) {
                    persistNow(forceIfModified = true, updateSessionCache = false)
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
                    blocks = listOf(NoteContentBlock.Paragraph(id = NoteContentCodec.newBlockId(), text = "")),
                    focusedBlockId = null,
                    pendingFocusRequest = null,
                    isSessionUnlocked = false,
                    showLockedGate = true,
                )
            }
        }
    }

    fun openRenameDialog() {
        if (_uiState.value.showLockedGate) return
        _uiState.update {
            if (it.showLockedGate) it else it.copy(showRenameDialog = true)
        }
    }

    fun dismissRenameDialog() {
        _uiState.update { it.copy(showRenameDialog = false) }
    }

    fun renameFromDialog(newTitle: String) {
        if (_uiState.value.showLockedGate) return
        val trimmed = newTitle.trim()
        var shouldSave = false
        var contentForCache = ""
        var isLocked = false
        _uiState.update {
            if (it.showLockedGate) return@update it
            shouldSave = true
            contentForCache = it.content
            isLocked = it.isLocked
            it.copy(
                title = trimmed,
                showRenameDialog = false,
            )
        }
        if (!shouldSave) return
        activeNoteId?.takeIf { isLocked }?.let { id ->
            sessionManager.putUnlocked(id, trimmed, contentForCache)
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

    private data class PersistSnapshot(
        val title: String,
        val content: String,
        val isLocked: Boolean,
        val isLoaded: Boolean,
        val showLockedGate: Boolean,
    )

    private suspend fun persistNow(
        forceIfModified: Boolean = false,
        updateSessionCache: Boolean = true,
        snapshot: PersistSnapshot? = null,
    ): Boolean =
        persistMutex.withLock {
            val current = snapshot ?: _uiState.value.let {
                PersistSnapshot(
                    title = it.title,
                    content = it.content,
                    isLocked = it.isLocked,
                    isLoaded = it.isLoaded,
                    showLockedGate = it.showLockedGate,
                )
            }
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
                                if (updateSessionCache) {
                                    sessionManager.putUnlocked(result.value.id, current.title, current.content)
                                }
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
