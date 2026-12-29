package com.groo.app.data.tasks

import androidx.compose.runtime.Immutable

@Immutable
data class TaskFolder(
    val id: String,
    val name: String,
    val isDefault: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val taskCount: Int = 0,
)
