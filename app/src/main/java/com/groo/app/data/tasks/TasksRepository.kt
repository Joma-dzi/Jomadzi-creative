package com.groo.app.data.tasks

import com.groo.app.data.notes.DeleteFolderResult
import kotlinx.coroutines.flow.Flow

interface TasksRepository {
    val folders: Flow<List<TaskFolder>>

    fun observeTasks(folderId: String, searchQuery: String = ""): Flow<List<Task>>

    suspend fun getDefaultFolderId(): String

    suspend fun createFolder(name: String): TaskFolder

    suspend fun renameFolder(folderId: String, newName: String)

    suspend fun deleteFolder(folderId: String): DeleteFolderResult

    suspend fun createTask(folderId: String, title: String): Task

    suspend fun updateTaskTitle(id: String, title: String)

    suspend fun setTaskCompleted(id: String, completed: Boolean)

    suspend fun toggleTaskCompletion(id: String)

    suspend fun deleteTask(id: String)
}
