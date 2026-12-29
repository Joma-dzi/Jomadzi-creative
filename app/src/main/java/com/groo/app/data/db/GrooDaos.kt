package com.groo.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteFolderDao {
    @Query("SELECT * FROM note_folders ORDER BY is_default DESC, created_at ASC")
    fun observeFolders(): Flow<List<NoteFolderEntity>>

    @Query("SELECT * FROM note_folders WHERE id = :id LIMIT 1")
    suspend fun getFolderById(id: String): NoteFolderEntity?

    @Query("SELECT * FROM note_folders WHERE is_default = 1 ORDER BY created_at ASC LIMIT 1")
    suspend fun getDefaultFolder(): NoteFolderEntity?

    @Query("SELECT * FROM note_folders ORDER BY created_at ASC LIMIT 1")
    suspend fun getOldestFolder(): NoteFolderEntity?

    @Query("SELECT COUNT(*) FROM note_folders")
    suspend fun getFolderCount(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(folder: NoteFolderEntity)

    @Query("UPDATE note_folders SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE note_folders SET is_default = :isDefault WHERE id = :id")
    suspend fun setDefault(id: String, isDefault: Boolean)

    @Query("DELETE FROM note_folders WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TaskFolderDao {
    @Query("SELECT * FROM task_folders ORDER BY is_default DESC, created_at ASC")
    fun observeFolders(): Flow<List<TaskFolderEntity>>

    @Query("SELECT * FROM task_folders WHERE id = :id LIMIT 1")
    suspend fun getFolderById(id: String): TaskFolderEntity?

    @Query("SELECT * FROM task_folders WHERE is_default = 1 ORDER BY created_at ASC LIMIT 1")
    suspend fun getDefaultFolder(): TaskFolderEntity?

    @Query("SELECT * FROM task_folders ORDER BY created_at ASC LIMIT 1")
    suspend fun getOldestFolder(): TaskFolderEntity?

    @Query("SELECT COUNT(*) FROM task_folders")
    suspend fun getFolderCount(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(folder: TaskFolderEntity)

    @Query("UPDATE task_folders SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE task_folders SET is_default = :isDefault WHERE id = :id")
    suspend fun setDefault(id: String, isDefault: Boolean)

    @Query("DELETE FROM task_folders WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE folder_id = :folderId ORDER BY updated_at DESC")
    fun observeNotesByFolder(folderId: String): Flow<List<NoteEntity>>

    /**
     * Context-aware, folder-scoped case-insensitive search.
     * Locked notes are strictly excluded so protected titles and content
     * can never be inferred or exposed through search queries.
     */
    @Query(
        """
        SELECT * FROM notes
        WHERE folder_id = :folderId
          AND is_locked = 0
          AND (
              LOWER(title) LIKE '%' || LOWER(:escapedQuery) || '%' ESCAPE '\'
              OR LOWER(content) LIKE '%' || LOWER(:escapedQuery) || '%' ESCAPE '\'
          )
        ORDER BY updated_at DESC
        """,
    )
    fun searchUnlockedNotesInFolder(
        folderId: String,
        escapedQuery: String,
    ): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: String): NoteEntity?

    @Upsert
    suspend fun upsert(note: NoteEntity)

    @Query("UPDATE notes SET title = :title, updated_at = :updatedAt WHERE id = :id AND is_locked = 0")
    suspend fun renameUnlockedNote(id: String, title: String, updatedAt: Long)

    @Query(
        """
        UPDATE notes
        SET title = '',
            content = '',
            is_locked = 1,
            encrypted_title = :encryptedTitle,
            encrypted_content = :encryptedContent,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun saveLockedNote(
        id: String,
        encryptedTitle: String,
        encryptedContent: String,
        updatedAt: Long,
    )

    @Query(
        """
        UPDATE notes
        SET title = :title,
            content = :content,
            is_locked = 0,
            encrypted_title = NULL,
            encrypted_content = NULL,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun saveUnlockedNote(
        id: String,
        title: String,
        content: String,
        updatedAt: Long,
    )

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM notes WHERE folder_id = :folderId")
    suspend fun deleteByFolderId(folderId: String)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE folder_id = :folderId ORDER BY is_completed ASC, created_at DESC")
    fun observeTasksByFolder(folderId: String): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM tasks
        WHERE folder_id = :folderId
          AND LOWER(title) LIKE '%' || LOWER(:escapedQuery) || '%' ESCAPE '\'
        ORDER BY is_completed ASC, created_at DESC
        """,
    )
    fun searchTasksInFolder(
        folderId: String,
        escapedQuery: String,
    ): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: String): TaskEntity?

    @Upsert
    suspend fun upsert(task: TaskEntity)

    @Query("UPDATE tasks SET title = :title, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateTitle(id: String, title: String, updatedAt: Long)

    @Query(
        """
        UPDATE tasks
        SET is_completed = :isCompleted,
            completed_at = :completedAt,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun setCompleted(id: String, isCompleted: Boolean, completedAt: Long?, updatedAt: Long)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM tasks WHERE folder_id = :folderId")
    suspend fun deleteByFolderId(folderId: String)
}

object SqlLikeEscaper {
    fun escape(query: String): String {
        return query
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
    }
}
