package com.groo.app.data.notes

import com.groo.app.security.CryptoResult
import kotlinx.coroutines.flow.Flow

sealed interface DeleteFolderResult {
    data object Deleted : DeleteFolderResult
    data object CannotDeleteLastFolder : DeleteFolderResult
    data object NotFound : DeleteFolderResult
}

interface NotesRepository {
    val folders: Flow<List<NoteFolder>>

    fun observeNotes(folderId: String, searchQuery: String = ""): Flow<List<Note>>

    suspend fun getDefaultFolderId(): String

    suspend fun createFolder(name: String): NoteFolder

    suspend fun renameFolder(folderId: String, newName: String)

    suspend fun deleteFolder(folderId: String): DeleteFolderResult

    suspend fun getNoteById(id: String): Note?

    suspend fun saveNote(id: String, folderId: String, title: String, content: String): Note

    suspend fun saveLockedNoteContent(
        id: String,
        folderId: String,
        title: String,
        content: String,
    ): CryptoResult<Note>

    suspend fun lockNote(noteId: String): CryptoResult<Unit>

    suspend fun unlockAndRemoveProtection(noteId: String): CryptoResult<Unit>

    suspend fun decryptLockedNote(note: Note): CryptoResult<Pair<String, String>>

    suspend fun renameNote(id: String, newTitle: String)

    suspend fun deleteNote(id: String)
}
