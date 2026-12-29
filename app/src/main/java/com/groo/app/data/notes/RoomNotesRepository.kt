package com.groo.app.data.notes

import androidx.room.withTransaction
import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.db.NoteEntity
import com.groo.app.data.db.NoteFolderEntity
import com.groo.app.data.db.SqlLikeEscaper
import com.groo.app.security.AndroidKeystoreNoteCryptoManager
import com.groo.app.security.CryptoResult
import com.groo.app.security.NoteCryptoManager
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class RoomNotesRepository(
    private val database: GrooDatabase,
    private val cryptoManager: NoteCryptoManager,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : NotesRepository {

    private val folderDao = database.noteFolderDao()
    private val noteDao = database.noteDao()

    override val folders: Flow<List<NoteFolder>> = folderDao.observeFolders()
        .distinctUntilChanged()
        .map { folderEntities ->
            folderEntities.map { entity ->
                NoteFolder(
                    id = entity.id,
                    name = entity.name,
                    isDefault = entity.isDefault,
                    createdAt = entity.createdAt,
                    updatedAt = entity.updatedAt,
                    noteCount = 0,
                )
            }
        }

    override fun observeNotes(folderId: String, searchQuery: String): Flow<List<Note>> {
        val trimmed = searchQuery.trim()
        val source = if (trimmed.isEmpty()) {
            noteDao.observeNotesByFolder(folderId)
        } else {
            noteDao.searchUnlockedNotesInFolder(folderId, SqlLikeEscaper.escape(trimmed))
        }
        return source.map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun getDefaultFolderId(): String {
        val existing = folderDao.getDefaultFolder() ?: folderDao.getOldestFolder()
        if (existing != null) return existing.id
        val now = clock()
        val fallback = NoteFolderEntity(
            id = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
            name = GrooDatabase.DEFAULT_FOLDER_NAME,
            isDefault = true,
            createdAt = now,
            updatedAt = now,
        )
        folderDao.insert(fallback)
        return fallback.id
    }

    override suspend fun createFolder(name: String): NoteFolder {
        val cleanName = name.trim().ifEmpty { GrooDatabase.DEFAULT_FOLDER_NAME }
        val now = clock()
        val entity = NoteFolderEntity(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            isDefault = false,
            createdAt = now,
            updatedAt = now,
        )
        folderDao.insert(entity)
        return NoteFolder(
            id = entity.id,
            name = entity.name,
            isDefault = entity.isDefault,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            noteCount = 0,
        )
    }

    override suspend fun renameFolder(folderId: String, newName: String) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        folderDao.rename(folderId, cleanName, clock())
    }

    override suspend fun deleteFolder(folderId: String): DeleteFolderResult {
        return database.withTransaction {
            val target = folderDao.getFolderById(folderId) ?: return@withTransaction DeleteFolderResult.NotFound
            if (folderDao.getFolderCount() <= 1) {
                return@withTransaction DeleteFolderResult.CannotDeleteLastFolder
            }
            noteDao.deleteByFolderId(folderId)
            folderDao.deleteById(folderId)
            if (target.isDefault) {
                folderDao.getOldestFolder()?.let { nextDefault ->
                    folderDao.setDefault(nextDefault.id, true)
                }
            }
            DeleteFolderResult.Deleted
        }
    }

    override suspend fun getNoteById(id: String): Note? {
        return noteDao.getNoteById(id)?.toDomain()
    }

    override suspend fun saveNote(
        id: String,
        folderId: String,
        title: String,
        content: String,
    ): Note {
        val now = clock()
        val validFolderId = resolveValidFolderId(folderId)
        val existing = noteDao.getNoteById(id)
        if (existing != null && existing.isLocked) {
            // Never overwrite a locked note with plaintext.
            return existing.toDomain()
        }
        val entity = NoteEntity(
            id = id,
            folderId = existing?.folderId ?: validFolderId,
            title = title,
            content = content,
            isLocked = false,
            encryptedTitle = null,
            encryptedContent = null,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        noteDao.upsert(entity)
        return entity.toDomain()
    }

    override suspend fun saveLockedNoteContent(
        id: String,
        folderId: String,
        title: String,
        content: String,
    ): CryptoResult<Note> {
        val encTitle = cryptoManager.encryptField(
            noteId = id,
            fieldName = AndroidKeystoreNoteCryptoManager.FIELD_TITLE,
            plaintext = title,
        )
        if (encTitle !is CryptoResult.Success) {
            return when (encTitle) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(encTitle.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }
        val encContent = cryptoManager.encryptField(
            noteId = id,
            fieldName = AndroidKeystoreNoteCryptoManager.FIELD_CONTENT,
            plaintext = content,
        )
        if (encContent !is CryptoResult.Success) {
            return when (encContent) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(encContent.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }

        val now = clock()
        val existing = noteDao.getNoteById(id)
        val validFolderId = existing?.folderId ?: resolveValidFolderId(folderId)
        val entity = NoteEntity(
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
        noteDao.upsert(entity)
        return CryptoResult.Success(entity.toDomain())
    }

    override suspend fun lockNote(noteId: String): CryptoResult<Unit> {
        val existing = noteDao.getNoteById(noteId)
            ?: return CryptoResult.Error(IllegalArgumentException("Note not found"))
        if (existing.isLocked) return CryptoResult.Success(Unit)

        val encTitle = cryptoManager.encryptField(
            noteId = existing.id,
            fieldName = AndroidKeystoreNoteCryptoManager.FIELD_TITLE,
            plaintext = existing.title,
        )
        if (encTitle !is CryptoResult.Success) {
            return encTitle.mapUnitError()
        }
        val encContent = cryptoManager.encryptField(
            noteId = existing.id,
            fieldName = AndroidKeystoreNoteCryptoManager.FIELD_CONTENT,
            plaintext = existing.content,
        )
        if (encContent !is CryptoResult.Success) {
            return encContent.mapUnitError()
        }

        noteDao.saveLockedNote(
            id = existing.id,
            encryptedTitle = encTitle.value,
            encryptedContent = encContent.value,
            updatedAt = clock(),
        )
        return CryptoResult.Success(Unit)
    }

    override suspend fun unlockAndRemoveProtection(noteId: String): CryptoResult<Unit> {
        val existing = noteDao.getNoteById(noteId)
            ?: return CryptoResult.Error(IllegalArgumentException("Note not found"))
        if (!existing.isLocked) return CryptoResult.Success(Unit)

        val decrypted = decryptLockedNote(existing.toDomain())
        if (decrypted !is CryptoResult.Success) {
            return decrypted.mapUnitError()
        }

        noteDao.saveUnlockedNote(
            id = existing.id,
            title = decrypted.value.first,
            content = decrypted.value.second,
            updatedAt = clock(),
        )
        return CryptoResult.Success(Unit)
    }

    override suspend fun decryptLockedNote(note: Note): CryptoResult<Pair<String, String>> {
        if (!note.isLocked) return CryptoResult.Success(note.title to note.content)
        val encTitle = note.encryptedTitle
            ?: return CryptoResult.Error(IllegalStateException("Missing encrypted title"))
        val encContent = note.encryptedContent
            ?: return CryptoResult.Error(IllegalStateException("Missing encrypted content"))

        val decTitle = cryptoManager.decryptField(
            noteId = note.id,
            fieldName = AndroidKeystoreNoteCryptoManager.FIELD_TITLE,
            ciphertextBase64 = encTitle,
        )
        if (decTitle !is CryptoResult.Success) {
            return when (decTitle) {
                CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
                CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
                is CryptoResult.Error -> CryptoResult.Error(decTitle.cause)
                is CryptoResult.Success -> error("Unreachable")
            }
        }
        val decContent = cryptoManager.decryptField(
            noteId = note.id,
            fieldName = AndroidKeystoreNoteCryptoManager.FIELD_CONTENT,
            ciphertextBase64 = encContent,
        )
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
        noteDao.renameUnlockedNote(id, newTitle.trim(), clock())
    }

    override suspend fun deleteNote(id: String) {
        noteDao.deleteById(id)
    }

    private suspend fun resolveValidFolderId(requestedFolderId: String): String {
        if (requestedFolderId.isNotBlank() && folderDao.getFolderById(requestedFolderId) != null) {
            return requestedFolderId
        }
        return getDefaultFolderId()
    }

    private fun NoteEntity.toDomain(): Note = Note(
        id = id,
        folderId = folderId,
        title = title,
        content = content,
        isLocked = isLocked,
        encryptedTitle = encryptedTitle,
        encryptedContent = encryptedContent,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun CryptoResult<*>.mapUnitError(): CryptoResult<Unit> = when (this) {
        CryptoResult.AuthenticationRequired -> CryptoResult.AuthenticationRequired
        CryptoResult.KeyInvalidated -> CryptoResult.KeyInvalidated
        is CryptoResult.Error -> CryptoResult.Error(cause)
        is CryptoResult.Success -> CryptoResult.Success(Unit)
    }
}
