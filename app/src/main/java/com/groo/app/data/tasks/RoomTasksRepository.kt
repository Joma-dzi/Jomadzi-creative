package com.groo.app.data.tasks

import androidx.room.withTransaction
import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.db.SqlLikeEscaper
import com.groo.app.data.db.TaskEntity
import com.groo.app.data.db.TaskFolderEntity
import com.groo.app.data.notes.DeleteFolderResult
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class RoomTasksRepository(
    private val database: GrooDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : TasksRepository {

    private val folderDao = database.taskFolderDao()
    private val taskDao = database.taskDao()

    override val folders: Flow<List<TaskFolder>> = folderDao.observeFolders()
        .distinctUntilChanged()
        .map { folderEntities ->
            folderEntities.map { entity ->
                TaskFolder(
                    id = entity.id,
                    name = entity.name,
                    isDefault = entity.isDefault,
                    createdAt = entity.createdAt,
                    updatedAt = entity.updatedAt,
                    taskCount = 0,
                )
            }
        }

    override fun observeTasks(folderId: String, searchQuery: String): Flow<List<Task>> {
        val trimmed = searchQuery.trim()
        val source = if (trimmed.isEmpty()) {
            taskDao.observeTasksByFolder(folderId)
        } else {
            taskDao.searchTasksInFolder(folderId, SqlLikeEscaper.escape(trimmed))
        }
        return source.map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun getDefaultFolderId(): String {
        val existing = folderDao.getDefaultFolder() ?: folderDao.getOldestFolder()
        if (existing != null) return existing.id
        val now = clock()
        val fallback = TaskFolderEntity(
            id = GrooDatabase.DEFAULT_TASKS_FOLDER_ID,
            name = GrooDatabase.DEFAULT_FOLDER_NAME,
            isDefault = true,
            createdAt = now,
            updatedAt = now,
        )
        folderDao.insert(fallback)
        return fallback.id
    }

    override suspend fun createFolder(name: String): TaskFolder {
        val cleanName = name.trim().ifEmpty { GrooDatabase.DEFAULT_FOLDER_NAME }
        val now = clock()
        val entity = TaskFolderEntity(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            isDefault = false,
            createdAt = now,
            updatedAt = now,
        )
        folderDao.insert(entity)
        return TaskFolder(
            id = entity.id,
            name = entity.name,
            isDefault = entity.isDefault,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            taskCount = 0,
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
            taskDao.deleteByFolderId(folderId)
            folderDao.deleteById(folderId)
            if (target.isDefault) {
                folderDao.getOldestFolder()?.let { nextDefault ->
                    folderDao.setDefault(nextDefault.id, true)
                }
            }
            DeleteFolderResult.Deleted
        }
    }

    override suspend fun createTask(folderId: String, title: String): Task {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "Task title must not be blank" }
        val validFolderId = resolveValidFolderId(folderId)
        val now = clock()
        val entity = TaskEntity(
            id = UUID.randomUUID().toString(),
            folderId = validFolderId,
            title = cleanTitle,
            isCompleted = false,
            createdAt = now,
            updatedAt = now,
            completedAt = null,
        )
        taskDao.upsert(entity)
        return entity.toDomain()
    }

    override suspend fun updateTaskTitle(id: String, title: String) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        taskDao.updateTitle(id, cleanTitle, clock())
    }

    override suspend fun setTaskCompleted(id: String, completed: Boolean) {
        val now = clock()
        taskDao.setCompleted(
            id = id,
            isCompleted = completed,
            completedAt = if (completed) now else null,
            updatedAt = now,
        )
    }

    override suspend fun toggleTaskCompletion(id: String) {
        val existing = taskDao.getTaskById(id) ?: return
        setTaskCompleted(id, !existing.isCompleted)
    }

    override suspend fun deleteTask(id: String) {
        taskDao.deleteById(id)
    }

    private suspend fun resolveValidFolderId(requestedFolderId: String): String {
        if (requestedFolderId.isNotBlank() && folderDao.getFolderById(requestedFolderId) != null) {
            return requestedFolderId
        }
        return getDefaultFolderId()
    }

    private fun TaskEntity.toDomain(): Task = Task(
        id = id,
        folderId = folderId,
        title = title,
        isCompleted = isCompleted,
        createdAt = createdAt,
        updatedAt = updatedAt,
        completedAt = completedAt,
    )
}
