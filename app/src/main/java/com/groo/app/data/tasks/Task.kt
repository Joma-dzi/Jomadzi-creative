package com.groo.app.data.tasks

import androidx.compose.runtime.Immutable

@Immutable
data class Task(
    val id: String,
    val folderId: String,
    val title: String,
    val isCompleted: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long?,
)
