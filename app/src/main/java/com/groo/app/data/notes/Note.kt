package com.groo.app.data.notes

import androidx.compose.runtime.Immutable

@Immutable
data class Note(
    val id: String,
    val folderId: String,
    val title: String,
    val content: String,
    val isLocked: Boolean = false,
    val encryptedTitle: String? = null,
    val encryptedContent: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)
