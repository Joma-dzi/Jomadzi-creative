package com.groo.app.data.notes

import androidx.compose.runtime.Immutable

@Immutable
data class NoteFolder(
    val id: String,
    val name: String,
    val isDefault: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val noteCount: Int = 0,
)
