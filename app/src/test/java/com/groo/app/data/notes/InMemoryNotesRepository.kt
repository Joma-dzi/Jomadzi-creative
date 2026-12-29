package com.groo.app.data.notes

import com.groo.app.data.db.GrooDatabase
import com.groo.app.security.AndroidKeystoreNoteCryptoManager
import com.groo.app.security.CryptoResult
import com.groo.app.security.InMemoryAesGcmNoteCryptoManager
import com.groo.app.security.NoteCryptoManager
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class InMemoryNotesRepository(
    initialFolders: List<NoteFolder> = listOf(
        NoteFolder(
            id = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
            name = GrooDatabase.DEFAULT_FOLDER_NAME,
            isDefault = true,
            createdAt = 0L,
            updatedAt = 0L,
        ),
    ),
    initialNotes: List<Note> = emptyList(),
    private val cryptoManager: NoteCryptoManager = InMemoryAesGcmNoteCryptoManager(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) : NotesRepository {

    private val _folders = MutableStateFlow(initialFolders)
    private val _notes = MutableStateFlow(initialNotes.sortedByDescending { it.updatedAt })

    override val folders: Flow<List<NoteFolder>> = combine(_folders, _notes) { folderList, noteList ->
        val counts = noteList.groupingBy { it.folderId }.eachCount()
        folderList.sortedWith(compareByDescending<NoteFolder> { it.isDefault }.thenBy { it.createdAt })
            .map { it.copy(noteCount = counts[it.id] ?: 0) }
    }

    override fun observeNotes(folderId: String, searchQuery: String): Flow<List<Note>> {
        val trimmed = searchQuery.trim().lowercase()
        return _notes.map { list ->
            list.filter { note ->
                note.folderId == folderId && (
                    trimmed.isEmpty() ||
                        (!note.isLocked && (
                            note.title.lowercase().contains(trimmed) ||
                                note.content.lowercase().contains(trimmed)
                            ))
                    )
            }.sortedByDescending { it.updatedAt }
        }
    }

    override suspend fun getDefaultFolderId(): String {
        return _folders.value.firstOrNull { it.isDefault }?.id
            ?: _folders.value.first().id
    }

    override suspend fun createFolder(name: String): NoteFolder {
        val now = clock()
        val folder = NoteFolder(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { GrooDatabase.DEFAULT_FOLDER_NAME },
            isDefault = false,
            createdAt = now,
            updatedAt = now,
        )
        _folders.update { it + folder }
        return folder
    }

    override suspend fun renameFolder(folderId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val now = clock()
        _folders.update { list ->
            list.map { if (it.id == folderId) it.copy(name = clean, updatedAt = now) else it }
        }
    }

    override suspend fun deleteFolder(folderId: String): DeleteFolderResult {
        val currentFolders = _folders.value
        val target = currentFolders.firstOrNull { it.id == folderId } ?: return DeleteFolderResult.NotFound
        if (currentFolders.size <= 1) return DeleteFolderResult.CannotDeleteLastFolder
        _notes.update { list -> list.filterNot { it.folderId == folderId } }
        _folders.update { list ->
            val remaining = list.filterNot { it.id == folderId }
            if (target.isDefault && remaining.isNotEmpty()) {
                val oldestId = remaining.minBy { it.createdAt }.id
                remaining.map { if (it.id == oldestId) it.copy(isDefault = true) else it }
            } else {
                remaining
            }
        }
        return DeleteFolderResult.Deleted
    }

    override suspend fun getNoteById(id: String): Note? = _notes.value.firstOrNull { it.id == id }

    override suspend fun saveNote(id: String, folderId: String, title: String, content: String): Note {
        val now = clock()
        val existing = _notes.value.firstOrNull { it.id == id }
        if (existing != null && existing.isLocked) return existing
        val validFolderId = existing?.folderId
            ?: _folders.value.firstOrNull { it.id == folderId }?.id
            ?: getDefaultFolderId()
        val saved = Note(
            id = id,
            folderId = validFolderId,
            title = title,
            content = content,
            isLocked = false,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        _notes.update { list ->
            (list.filterNot { it.id == id } + saved).sortedByDescending { it.updatedAt }
        }
        return saved
    }

    override suspend fun saveLockedNoteContent(
        id: String,
        folderId: String,
        title: String,
        content: String,
    ): CryptoResult<Note> {
        val encTitle = cryptoManager.encryptField(id, AndroidKeystoreNoteCryptoManager.FIELD_TITLE, title)
        if (encTitle !is CryptoResult.Success) {
            return when (encTitle) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(encTitle.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }
        val encContent = cryptoManager.encryptField(id, AndroidKeystoreNoteCryptoManager.FIELD_CONTENT, content)
        if (encContent !is CryptoResult.Success) {
            return when (encContent) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(encContent.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }
        val now = clock()
        val existing = _notes.value.firstOrNull { it.id == id }
        val validFolderId = existing?.folderId ?: getDefaultFolderId()
        val saved = Note(
            id = id,
            folderId = validFolderId,
            title = "",
            content = "",
            isLocked = true,
            encryptedTitle = encTitle.value,
            encryptedContent = encContent.value,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        _notes.update { list ->
            (list.filterNot { it.id == id } + saved).sortedByDescending { it.updatedAt }
        }
        return CryptoResult.Success(saved)
    }

    override suspend fun lockNote(noteId: String): CryptoResult<Unit> {
        val existing = getNoteById(noteId) ?: return CryptoResult.Error(IllegalArgumentException("Not found"))
        if (existing.isLocked) return CryptoResult.Success(Unit)
        return when (val result = saveLockedNoteContent(existing.id, existing.folderId, existing.title, existing.content)) {
            is CryptoResult.Success -> CryptoResult.Success(Unit)
            CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
            CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
            is CryptoResult.Error -> CryptoResult.Error(result.cause)
        }
    }

    override suspend fun unlockAndRemoveProtection(noteId: String): CryptoResult<Unit> {
        val existing = getNoteById(noteId) ?: return CryptoResult.Error(IllegalArgumentException("Not found"))
        if (!existing.isLocked) return CryptoResult.Success(Unit)
        val decrypted = decryptLockedNote(existing)
        if (decrypted !is CryptoResult.Success) {
            return when (decrypted) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(decrypted.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }
        val now = clock()
        val unlocked = existing.copy(
            title = decrypted.value.first,
            content = decrypted.value.second,
            isLocked = false,
            encryptedTitle = null,
            encryptedContent = null,
            updatedAt = now,
        )
        _notes.update { list -> (list.filterNot { it.id == noteId } + unlocked).sortedByDescending { it.updatedAt } }
        return CryptoResult.Success(Unit)
    }

    override suspend fun decryptLockedNote(note: Note): CryptoResult<Pair<String, String>> {
        if (!note.isLocked) return CryptoResult.Success(note.title to note.content)
        val encTitle = note.encryptedTitle ?: return CryptoResult.Error(IllegalStateException("Missing encrypted title"))
        val encContent = note.encryptedContent ?: return CryptoResult.Error(IllegalStateException("Missing encrypted content"))
        val decTitle = cryptoManager.decryptField(note.id, AndroidKeystoreNoteCryptoManager.FIELD_TITLE, encTitle)
        if (decTitle !is CryptoResult.Success) {
            return when (decTitle) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(decTitle.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }
        val decContent = cryptoManager.decryptField(note.id, AndroidKeystoreNoteCryptoManager.FIELD_CONTENT, encContent)
        if (decContent !is CryptoResult.Success) {
            return when (decContent) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(decContent.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }
        return CryptoResult.Success(decTitle.value to decContent.value)
    }

    override suspend fun renameNote(id: String, newTitle: String) {
        val now = clock()
        _notes.update { list ->
            list.map { if (it.id == id && !it.isLocked) it.copy(title = newTitle.trim(), updatedAt = now) else it }
                .sortedByDescending { it.updatedAt }
        }
    }

    override suspend fun deleteNote(id: String) {
        _notes.update { list -> list.filterNot { it.id == id } }
    }
}
