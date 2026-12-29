package com.groo.app.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.groo.app.ui.components.GrooIcons
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.groo.app.data.notes.Note
import com.groo.app.ui.components.EmptyState

@Composable
fun NotesScreen(
    notes: List<Note>,
    isSearching: Boolean,
    onOpenNote: (Note) -> Unit,
    onRenameNote: (Note) -> Unit,
    onToggleLockNote: (Note) -> Unit,
    onShareNote: (Note) -> Unit,
    onDeleteNote: (Note) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (notes.isEmpty()) {
        EmptyState(
            icon = if (isSearching) GrooIcons.SearchOffRounded else GrooIcons.EditNoteOutlined,
            title = stringResource(
                if (isSearching) R.string.search_notes_empty_title else R.string.notes_empty_title,
            ),
            modifier = modifier.fillMaxSize(),
            testTag = if (isSearching) "notes_search_empty_state" else "notes_empty_state",
        )
    } else {
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .testTag("notes_list"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 6.dp,
                bottom = 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                items = notes,
                key = { it.id },
                contentType = { if (it.isLocked) "locked_note" else "note" },
            ) { note ->
                NoteCard(
                    note = note,
                    onOpen = { onOpenNote(note) },
                    onRename = { onRenameNote(note) },
                    onToggleLock = { onToggleLockNote(note) },
                    onShare = { onShareNote(note) },
                    onDelete = { onDeleteNote(note) },
                )
            }
        }
    }
}
