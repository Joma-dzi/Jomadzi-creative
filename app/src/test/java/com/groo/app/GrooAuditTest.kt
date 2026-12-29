package com.groo.app

import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.notes.InMemoryNotesRepository
import com.groo.app.data.settings.AppSettings
import com.groo.app.data.settings.AppearanceMode
import com.groo.app.data.settings.SettingsRepository
import com.groo.app.security.CryptoResult
import com.groo.app.security.UnlockedNoteSessionManager
import com.groo.app.ui.notes.NoteContentBlock
import com.groo.app.ui.notes.NoteEditorViewModel
import com.groo.app.ui.notes.SaveState
import com.groo.app.ui.settings.SettingsViewModel
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrooAuditTest {

    @Test
    fun `flushPendingChanges persists edits within debounce window without closing editor`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val repo = InMemoryNotesRepository()
            val session = UnlockedNoteSessionManager()
            val vm = NoteEditorViewModel(
                initialNoteId = null,
                initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                notesRepository = repo,
                sessionManager = session,
            )
            advanceUntilIdle()

            vm.onTitleChanged("Quick note")
            vm.onInsertChecklistAtCursor(0)
            val checklistId = (vm.uiState.value.blocks.first() as NoteContentBlock.Checklist).id
            vm.onChecklistTextChanged(checklistId, "Pack charger")
            vm.onToggleChecklistItem(checklistId)

            // Only 200ms elapsed (< 800ms autosave debounce) -> not saved yet
            advanceTimeBy(200L)
            runCurrent()
            assertEquals(SaveState.UNSAVED, vm.uiState.value.saveState)
            assertNull(vm.uiState.value.noteId)

            // App backgrounds -> flushPendingChanges must save immediately and keep editor usable
            vm.flushPendingChanges(reLockIfProtected = false, updateSessionCache = false)
            advanceTimeBy(50L)
            runCurrent()

            val savedId = vm.uiState.value.noteId
            assertNotNull(savedId)
            val savedNote = repo.getNoteById(savedId!!)
            assertNotNull(savedNote)
            assertEquals("Quick note", savedNote!!.title)
            assertEquals("- [x] Pack charger", savedNote.content)
            assertEquals(SaveState.SAVED, vm.uiState.value.saveState)
            assertFalse(vm.uiState.value.showLockedGate)

            // Subsequent edit still saves normally (editor was not marked closing)
            vm.onTitleChanged("Quick note updated")
            vm.flushPendingChanges()
            advanceUntilIdle()
            assertEquals("Quick note updated", repo.getNoteById(savedId)?.title)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `flushPendingChanges re-locks protected note on backgrounding without repopulating session cache`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val repo = InMemoryNotesRepository()
            val session = UnlockedNoteSessionManager()
            val note = repo.saveNote(
                id = "locked-audit-1",
                folderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                title = "Initial Secret",
                content = "Initial Body",
            )
            assertTrue(repo.lockNote(note.id) is CryptoResult.Success)
            session.putUnlocked(note.id, "Initial Secret", "Initial Body")

            val vm = NoteEditorViewModel(
                initialNoteId = note.id,
                initialFolderId = note.folderId,
                notesRepository = repo,
                sessionManager = session,
            )
            advanceUntilIdle()
            assertFalse(vm.uiState.value.showLockedGate)
            assertTrue(vm.uiState.value.isSessionUnlocked)

            // Modify content within debounce window, then simulate app leaving foreground
            vm.onTitleChanged("Updated Secret")
            vm.onContentChanged("Updated Body")
            advanceTimeBy(100L)
            runCurrent()

            vm.flushPendingChanges(reLockIfProtected = true, updateSessionCache = false)
            // Plaintext is scrubbed and lock gate raised synchronously before returning from ON_STOP
            assertTrue(vm.uiState.value.showLockedGate)
            assertFalse(vm.uiState.value.isSessionUnlocked)
            assertEquals("", vm.uiState.value.title)
            assertEquals("", vm.uiState.value.content)
            assertNull(session.getUnlocked(note.id))

            advanceUntilIdle()

            // Session cache remains empty while encrypted storage holds the latest edits
            assertNull(session.getUnlocked(note.id))
            val reloaded = repo.getNoteById(note.id)!!
            assertTrue(reloaded.isLocked)
            val decrypted = repo.decryptLockedNote(reloaded)
            assertTrue(decrypted is CryptoResult.Success)
            assertEquals("Updated Secret" to "Updated Body", (decrypted as CryptoResult.Success).value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `rename dialog actions are blocked while locked gate is visible`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val repo = InMemoryNotesRepository()
            val session = UnlockedNoteSessionManager()
            val note = repo.saveNote(
                id = "locked-rename-1",
                folderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                title = "Private",
                content = "Top secret",
            )
            assertTrue(repo.lockNote(note.id) is CryptoResult.Success)

            val vm = NoteEditorViewModel(
                initialNoteId = note.id,
                initialFolderId = note.folderId,
                notesRepository = repo,
                sessionManager = session,
            )
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showLockedGate)

            vm.openRenameDialog()
            assertFalse(vm.uiState.value.showRenameDialog)

            vm.renameFromDialog("Hijacked Title")
            advanceUntilIdle()

            assertEquals("", vm.uiState.value.title)
            val decrypted = repo.decryptLockedNote(repo.getNoteById(note.id)!!) as CryptoResult.Success
            assertEquals("Private", decrypted.value.first)
            assertEquals("Top secret", decrypted.value.second)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `renameFromDialog updates session cache for unlocked protected note`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val repo = InMemoryNotesRepository()
            val session = UnlockedNoteSessionManager()
            val note = repo.saveNote(
                id = "locked-rename-2",
                folderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                title = "Old Name",
                content = "Body",
            )
            assertTrue(repo.lockNote(note.id) is CryptoResult.Success)
            session.putUnlocked(note.id, "Old Name", "Body")

            val vm = NoteEditorViewModel(
                initialNoteId = note.id,
                initialFolderId = note.folderId,
                notesRepository = repo,
                sessionManager = session,
            )
            advanceUntilIdle()

            vm.renameFromDialog("  New Name  ")
            assertEquals("New Name", session.getUnlocked(note.id)?.title)
            advanceUntilIdle()

            assertEquals("New Name", vm.uiState.value.title)
            val decrypted = repo.decryptLockedNote(repo.getNoteById(note.id)!!) as CryptoResult.Success
            assertEquals("New Name", decrypted.value.first)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `SettingsViewModel handles IOException during appearance write without crashing`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val failingRepo = object : SettingsRepository {
                private val state = MutableStateFlow(AppSettings())
                override val settings: Flow<AppSettings> = state.asStateFlow()
                override suspend fun setAppearanceMode(mode: AppearanceMode) {
                    throw IOException("Disk full")
                }
            }
            val vm = SettingsViewModel(failingRepo)
            vm.setAppearanceMode(AppearanceMode.DARK)
            advanceUntilIdle()
            assertEquals(AppearanceMode.AUTOMATIC, vm.settings.value.appearanceMode)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
