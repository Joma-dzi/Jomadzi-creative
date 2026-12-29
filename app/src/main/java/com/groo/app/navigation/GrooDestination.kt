package com.groo.app.navigation

import android.net.Uri

sealed interface GrooDestination {
    val route: String

    data object Home : GrooDestination {
        override val route: String = "home"
    }

    data object NoteEditorNew : GrooDestination {
        const val ARG_FOLDER_ID = "folderId"
        override val route: String = "note_editor_new?$ARG_FOLDER_ID={$ARG_FOLDER_ID}"

        fun createRoute(folderId: String?): String {
            return if (folderId.isNullOrBlank()) {
                "note_editor_new"
            } else {
                "note_editor_new?$ARG_FOLDER_ID=${Uri.encode(folderId)}"
            }
        }
    }

    data object NoteEditorExisting : GrooDestination {
        const val ARG_NOTE_ID = "noteId"
        override val route: String = "note_editor/{$ARG_NOTE_ID}"

        fun createRoute(noteId: String): String = "note_editor/${Uri.encode(noteId)}"
    }

    data object Settings : GrooDestination {
        override val route: String = "settings"
    }
}
