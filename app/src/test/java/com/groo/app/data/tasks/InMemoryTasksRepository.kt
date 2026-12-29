package com.groo.app.data.tasks

import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.notes.DeleteFolderResult
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class InMemoryTasksRepository(
    initialFolders: List<TaskFolder> = listOf(
        TaskFolder(
            id = GrooDatabase.DEFAULT_TASKS_FOLDER_ID,
            name = GrooDatabase.DEFAULT_FOLDER_NAME,
            isDefault = true,
            createdAt = 0L,
            updatedAt = 0L,
        ),
    ),
    initialTasks: List<Task> = emptyList(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) : TasksRepository {

    private val _folders = MutableStateFlow(initialFolders)
    private val _tasks = MutableStateFlow(initialTasks.sortedByDescending { it.createdAt })

    override val folders: Flow<List<TaskFolder>> = combine(_folders, _tasks) { folderList, taskList ->
        val counts = taskList.groupingBy { it.folderId }.eachCount()
        folderList.sortedWith(compareByDescending<TaskFolder> { it.isDefault }.thenBy { it.createdAt })
            .map { it.copy(taskCount = counts[it.id] ?: 0) }
    }

    override fun observeTasks(folderId: String, searchQuery: String): Flow<List<Task>> {
        val trimmed = searchQuery.trim().lowercase()
        return _tasks.map { list ->
            list.filter { task ->
                task.folderId == folderId && (trimmed.isEmpty() || task.title.lowercase().contains(trimmed))
            }.sortedWith(compareBy<Task> { it.isCompleted }.thenByDescending { it.createdAt })
        }
    }

    override suspend fun getDefaultFolderId(): String {
        return _folders.value.firstOrNull { it.isDefault }?.id
            ?: _folders.value.first().id
    }

    override suspend fun createFolder(name: String): TaskFolder {
        val now = clock()
        val folder = TaskFolder(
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
        _tasks.update { list -> list.filterNot { it.folderId == folderId } }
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

    override suspend fun createTask(folderId: String, title: String): Task {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "Task title must not be blank" }
        val validFolderId = _folders.value.firstOrNull { it.id == folderId }?.id ?: getDefaultFolderId()
        val now = clock()
        val task = Task(
            id = UUID.randomUUID().toString(),
            folderId = validFolderId,
            title = cleanTitle,
            isCompleted = false,
            createdAt = now,
            updatedAt = now,
            completedAt = null,
        )
        _tasks.update { listOf(task) + it }
        return task
    }

    override suspend fun updateTaskTitle(id: String, title: String) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        val now = clock()
        _tasks.update { list ->
            list.map { if (it.id == id) it.copy(title = cleanTitle, updatedAt = now) else it }
        }
    }

    override suspend fun setTaskCompleted(id: String, completed: Boolean) {
        val now = clock()
        _tasks.update { list ->
            list.map { task ->
                if (task.id == id) {
                    task.copy(
                        isCompleted = completed,
                        updatedAt = now,
                        completedAt = if (completed) now else null,
                    )
                } else {
                    task
                }
            }
        }
    }

    override suspend fun toggleTaskCompletion(id: String) {
        val now = clock()
        _tasks.update { list ->
            list.map { task ->
                if (task.id == id) {
                    val nextCompleted = !task.isCompleted
                    task.copy(
                        isCompleted = nextCompleted,
                        updatedAt = now,
                        completedAt = if (nextCompleted) now else null,
                    )
                } else {
                    task
                }
            }
        }
    }

    override suspend fun deleteTask(id: String) {
        _tasks.update { list -> list.filterNot { it.id == id } }
    }
}
