package com.groo.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.notes.DeleteFolderResult
import com.groo.app.data.notes.InMemoryNotesRepository
import com.groo.app.data.settings.AppearanceMode
import com.groo.app.data.settings.InMemorySettingsRepository
import com.groo.app.data.tasks.InMemoryTasksRepository
import com.groo.app.data.tasks.Task
import com.groo.app.security.AndroidKeystoreNoteCryptoManager
import com.groo.app.security.CryptoResult
import com.groo.app.security.InMemoryAesGcmNoteCryptoManager
import com.groo.app.security.UnlockedNoteSessionManager
import com.groo.app.ui.folders.FolderChipItem
import com.groo.app.ui.folders.FolderStrip
import com.groo.app.ui.home.FolderCategory
import com.groo.app.ui.home.HomeSection
import com.groo.app.ui.home.HomeViewModel
import com.groo.app.ui.notes.NoteEditorViewModel
import com.groo.app.ui.notes.SaveState
import com.groo.app.ui.settings.SettingsScreen
import com.groo.app.ui.settings.SettingsViewModel
import com.groo.app.ui.tasks.TasksScreen
import com.groo.app.ui.theme.GrooTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrooMilestone2Test {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `context aware search filters notes and tasks independently within selected folder`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val notesRepo = InMemoryNotesRepository()
            val tasksRepo = InMemoryTasksRepository()
            val sessionManager = UnlockedNoteSessionManager()

            val workNoteFolder = notesRepo.createFolder("Work")
            val workTaskFolder = tasksRepo.createFolder("Work")

            notesRepo.saveNote("n1", GrooDatabase.DEFAULT_NOTES_FOLDER_ID, "Grocery List", "Buy Oat milk and coffee")
            val secretNote = notesRepo.saveNote("n2", GrooDatabase.DEFAULT_NOTES_FOLDER_ID, "Secret Vault", "Private milk code")
            assertTrue(notesRepo.lockNote(secretNote.id) is CryptoResult.Success)
            notesRepo.saveNote("n3", workNoteFolder.id, "Sprint Notes", "Discuss milk delivery app")

            tasksRepo.createTask(GrooDatabase.DEFAULT_TASKS_FOLDER_ID, "Buy milk today")
            tasksRepo.createTask(GrooDatabase.DEFAULT_TASKS_FOLDER_ID, "Call Alice")
            tasksRepo.createTask(workTaskFolder.id, "Milk vendor follow-up")

            val vm = HomeViewModel(
                notesRepository = notesRepo,
                tasksRepository = tasksRepo,
                sessionManager = sessionManager,
                searchDebounceMs = 0L,
            )
            val collectJob = launch { vm.uiState.collect {} }
            advanceUntilIdle()

            // Search in default Notes folder: matches unlocked note content/title case-insensitively,
            // excludes locked note and excludes note in other folder.
            vm.updateSearchQuery("MILK")
            advanceUntilIdle()
            assertEquals(listOf("n1"), vm.uiState.value.notes.map { it.id })

            // Switch to Work note folder: only Work note matches
            vm.selectFolder(workNoteFolder.id)
            advanceUntilIdle()
            assertEquals(listOf("n3"), vm.uiState.value.notes.map { it.id })

            // Clear search restores full default folder contents (including locked redacted entry)
            vm.selectFolder(GrooDatabase.DEFAULT_NOTES_FOLDER_ID)
            vm.clearSearchQuery()
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.notes.size)

            // Switch to Tasks: searches only task titles within selected Tasks folder
            vm.selectSection(HomeSection.TASKS)
            advanceUntilIdle()
            vm.updateSearchQuery("milk")
            advanceUntilIdle()
            assertEquals(listOf("Buy milk today"), vm.uiState.value.activeTasks.map { it.title })

            // Clearing task search restores all tasks in default folder
            vm.clearSearchQuery()
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.activeTasks.size)

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `folders are independent support cascade delete and block deleting last folder`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val notesRepo = InMemoryNotesRepository()
            val tasksRepo = InMemoryTasksRepository()
            val sessionManager = UnlockedNoteSessionManager()

            // Cannot delete last remaining folder in either category
            assertEquals(
                DeleteFolderResult.CannotDeleteLastFolder,
                notesRepo.deleteFolder(GrooDatabase.DEFAULT_NOTES_FOLDER_ID),
            )
            assertEquals(
                DeleteFolderResult.CannotDeleteLastFolder,
                tasksRepo.deleteFolder(GrooDatabase.DEFAULT_TASKS_FOLDER_ID),
            )

            // Create folders independently
            val notesIdeas = notesRepo.createFolder("Ideas")
            notesRepo.saveNote("note-a", notesIdeas.id, "Idea 1", "Body")
            val tasksErrands = tasksRepo.createFolder("Errands")
            tasksRepo.createTask(tasksErrands.id, "Pick up package")

            assertEquals(2, notesRepo.folders.first().size)
            assertEquals(2, tasksRepo.folders.first().size)

            // Rename folder
            notesRepo.renameFolder(notesIdeas.id, "Archive")
            assertEquals("Archive", notesRepo.folders.first().first { it.id == notesIdeas.id }.name)

            // Deleting note folder cascades its notes and leaves task folders untouched
            val vm = HomeViewModel(notesRepo, tasksRepo, sessionManager, searchDebounceMs = 0L)
            val collectJob = launch { vm.uiState.collect {} }
            advanceUntilIdle()

            vm.deleteFolder(FolderCategory.NOTES, notesIdeas.id, "At least one folder must remain.")
            advanceUntilIdle()

            assertEquals(1, notesRepo.folders.first().size)
            assertNull(notesRepo.getNoteById("note-a"))
            assertEquals(2, tasksRepo.folders.first().size)
            assertEquals(1, tasksRepo.observeTasks(tasksErrands.id, "").first().size)

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `editing task preserves completion status folder and creation metadata without duplicating`() = runTest {
        val tasksRepo = InMemoryTasksRepository(clock = { 1_000L })
        val workFolder = tasksRepo.createFolder("Work")
        val created = tasksRepo.createTask(workFolder.id, "Initial title")
        tasksRepo.setTaskCompleted(created.id, true)
        val beforeEdit = tasksRepo.observeTasks(workFolder.id, "").first().single()

        tasksRepo.updateTaskTitle(created.id, "Updated title")
        val allInWork = tasksRepo.observeTasks(workFolder.id, "").first()
        assertEquals(1, allInWork.size)
        val afterEdit = allInWork.single()
        assertEquals(created.id, afterEdit.id)
        assertEquals("Updated title", afterEdit.title)
        assertTrue(afterEdit.isCompleted)
        assertEquals(workFolder.id, afterEdit.folderId)
        assertEquals(beforeEdit.createdAt, afterEdit.createdAt)
        assertEquals(beforeEdit.completedAt, afterEdit.completedAt)
    }

    @Test
    fun `note encryption blanks plaintext enforces AAD handles errors and expires sessions`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            var nowElapsed = 0L
            val crypto = InMemoryAesGcmNoteCryptoManager()
            val notesRepo = InMemoryNotesRepository(cryptoManager = crypto)
            val sessionManager = UnlockedNoteSessionManager(
                sessionTimeoutMs = 5_000L,
                clockElapsedMs = { nowElapsed },
            )

            // Save and lock a note
            val saved = notesRepo.saveNote(
                id = "secret-1",
                folderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                title = "Top Secret",
                content = "Sensitive journal text",
            )
            val lockResult = notesRepo.lockNote(saved.id)
            assertTrue(lockResult is CryptoResult.Success)

            val lockedRecord = notesRepo.getNoteById(saved.id)!!
            assertTrue(lockedRecord.isLocked)
            assertEquals("", lockedRecord.title)
            assertEquals("", lockedRecord.content)
            assertNotNull(lockedRecord.encryptedTitle)
            assertNotNull(lockedRecord.encryptedContent)
            assertNotEquals("Top Secret", lockedRecord.encryptedTitle)
            assertNotEquals("Sensitive journal text", lockedRecord.encryptedContent)

            // AAD prevents cross-note or cross-field ciphertext swapping
            val wrongNoteDecrypt = crypto.decryptField(
                noteId = "other-note-id",
                fieldName = AndroidKeystoreNoteCryptoManager.FIELD_TITLE,
                ciphertextBase64 = lockedRecord.encryptedTitle!!,
            )
            assertTrue(wrongNoteDecrypt is CryptoResult.Error)

            val wrongFieldDecrypt = crypto.decryptField(
                noteId = saved.id,
                fieldName = AndroidKeystoreNoteCryptoManager.FIELD_CONTENT,
                ciphertextBase64 = lockedRecord.encryptedTitle,
            )
            assertTrue(wrongFieldDecrypt is CryptoResult.Error)

            // Editor starts gated when no active session exists
            val editorVm = NoteEditorViewModel(
                initialNoteId = saved.id,
                initialFolderId = saved.folderId,
                notesRepository = notesRepo,
                sessionManager = sessionManager,
            )
            advanceUntilIdle()
            assertTrue(editorVm.uiState.value.showLockedGate)
            assertEquals("", editorVm.uiState.value.content)

            // Unlock succeeds and populates session
            editorVm.onLockedNoteAuthenticated()
            advanceUntilIdle()
            assertFalse(editorVm.uiState.value.showLockedGate)
            assertEquals("Top Secret", editorVm.uiState.value.title)
            assertEquals("Sensitive journal text", editorVm.uiState.value.content)
            assertEquals(SaveState.SAVED_ENCRYPTED, editorVm.uiState.value.saveState)

            // Session expires after timeout
            nowElapsed = 6_000L
            assertNull(sessionManager.getUnlocked(saved.id))

            // Manual re-lock wipes plaintext from editor UI state
            editorVm.reLockSessionNow()
            advanceUntilIdle()
            assertTrue(editorVm.uiState.value.showLockedGate)
            assertEquals("", editorVm.uiState.value.title)
            assertEquals("", editorVm.uiState.value.content)

            // Auth required & invalidated key error states propagate cleanly
            crypto.requireAuthentication = true
            assertEquals(
                CryptoResult.AuthenticationRequired,
                notesRepo.decryptLockedNote(lockedRecord),
            )
            crypto.requireAuthentication = false
            crypto.keyInvalidated = true
            assertEquals(
                CryptoResult.KeyInvalidated,
                notesRepo.decryptLockedNote(lockedRecord),
            )
            crypto.keyInvalidated = false

            // Permanent unlock restores plaintext fields and clears ciphertext columns
            assertTrue(notesRepo.unlockAndRemoveProtection(saved.id) is CryptoResult.Success)
            val unlocked = notesRepo.getNoteById(saved.id)!!
            assertFalse(unlocked.isLocked)
            assertEquals("Top Secret", unlocked.title)
            assertEquals("Sensitive journal text", unlocked.content)
            assertNull(unlocked.encryptedTitle)
            assertNull(unlocked.encryptedContent)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `settings screen shows only appearance and about groo with no font or autosave controls`() {
        val settingsRepo = InMemorySettingsRepository()
        val settingsVm = SettingsViewModel(settingsRepo)

        composeRule.setContent {
            GrooTheme {
                SettingsScreen(
                    viewModel = settingsVm,
                    onNavigateBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Retained real settings exist
        composeRule.onNodeWithText("APPEARANCE").assertIsDisplayed()
        composeRule.onNodeWithText("Theme").assertIsDisplayed()
        composeRule.onNodeWithText("Automatic").assertIsDisplayed()
        composeRule.onNodeWithText("Light").assertIsDisplayed()
        composeRule.onNodeWithText("Dark").assertIsDisplayed()

        // Appearance option updates repository
        composeRule.onNodeWithTag("appearance_dark").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            settingsVm.settings.value.appearanceMode == AppearanceMode.DARK
        }
        assertEquals(AppearanceMode.DARK, settingsVm.settings.value.appearanceMode)

        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("Created by Tadiwanashe Joel Madzivanyika"))
        composeRule.onNodeWithText("ABOUT").assertIsDisplayed()
        composeRule.onNodeWithText("About Groo").assertIsDisplayed()
        composeRule.onNodeWithText("Version 2.2").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_developer_attribution").assertIsDisplayed()
        composeRule.onNodeWithText("Created by Tadiwanashe Joel Madzivanyika").assertIsDisplayed()

        // Removed settings, font preference, autosave toggle, and placeholders must not exist
        listOf(
            "Font preference",
            "Inter",
            "Jakarta",
            "NOTES",
            "Automatic saving",
            "Future",
            "Planned",
            "Coming Soon",
            "SECURITY",
            "WIDGETS",
            "Screenshot protection",
            "Password protection",
            "Biometric authentication",
            "Encryption key management",
            "Show note names",
            "session only",
        ).forEach { forbidden ->
            assertTrue(
                "Expected Settings not to contain '$forbidden'",
                composeRule.onAllNodesWithText(forbidden, substring = true, ignoreCase = true)
                    .fetchSemanticsNodes()
                    .isEmpty(),
            )
        }
    }

    @Test
    fun `folder strip displays folder names without numerical counters`() {
        composeRule.setContent {
            GrooTheme {
                FolderStrip(
                    folders = listOf(
                        FolderChipItem("f1", "General", 4),
                        FolderChipItem("f2", "Personal", 12),
                        FolderChipItem("f3", "Work", 0),
                    ),
                    selectedFolderId = "f1",
                    onSelectFolder = {},
                    onCreateFolder = {},
                    onOpenFolderManager = {},
                    onFolderLongPress = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("General").assertIsDisplayed()
        composeRule.onNodeWithText("Personal").assertIsDisplayed()
        composeRule.onNodeWithText("Work").assertIsDisplayed()
        listOf("0", "4", "12").forEach { counter ->
            assertTrue(
                "Expected folder strip not to show counter '$counter'",
                composeRule.onAllNodesWithText(counter, substring = true).fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun `room migration 1 to 2 preserves notes and tasks inside default folders and enforces cascade`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val dbName = "groo_migration_test_${System.nanoTime()}.db"
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper: SupportSQLiteOpenHelper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `notes` (
                                `id` TEXT NOT NULL PRIMARY KEY,
                                `title` TEXT NOT NULL,
                                `content` TEXT NOT NULL,
                                `created_at` INTEGER NOT NULL,
                                `updated_at` INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE `tasks` (
                                `id` TEXT NOT NULL PRIMARY KEY,
                                `title` TEXT NOT NULL,
                                `description` TEXT NOT NULL,
                                `is_completed` INTEGER NOT NULL,
                                `created_at` INTEGER NOT NULL,
                                `updated_at` INTEGER NOT NULL,
                                `completed_at` INTEGER
                            )
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )

        val db = helper.writableDatabase
        db.execSQL(
            "INSERT INTO `notes` (`id`, `title`, `content`, `created_at`, `updated_at`) VALUES ('n1', 'Legacy note', 'Old body', 100, 200)",
        )
        db.execSQL(
            "INSERT INTO `tasks` (`id`, `title`, `description`, `is_completed`, `created_at`, `updated_at`, `completed_at`) VALUES ('t1', 'Legacy task', 'Old desc', 1, 300, 400, 450)",
        )

        GrooDatabase.MIGRATION_1_2.migrate(db)
        db.execSQL("PRAGMA foreign_keys = ON")

        // Verify default folders created
        db.query("SELECT `id`, `name`, `is_default` FROM `note_folders`").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(GrooDatabase.DEFAULT_NOTES_FOLDER_ID, c.getString(0))
            assertEquals("General", c.getString(1))
            assertEquals(1, c.getInt(2))
        }
        db.query("SELECT `id`, `name`, `is_default` FROM `task_folders`").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(GrooDatabase.DEFAULT_TASKS_FOLDER_ID, c.getString(0))
            assertEquals("General", c.getString(1))
            assertEquals(1, c.getInt(2))
        }

        // Verify note migrated intact with default folder and is_locked = 0
        db.query("SELECT `folder_id`, `title`, `content`, `is_locked`, `created_at`, `updated_at` FROM `notes` WHERE `id` = 'n1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(GrooDatabase.DEFAULT_NOTES_FOLDER_ID, c.getString(0))
            assertEquals("Legacy note", c.getString(1))
            assertEquals("Old body", c.getString(2))
            assertEquals(0, c.getInt(3))
            assertEquals(100L, c.getLong(4))
            assertEquals(200L, c.getLong(5))
        }

        // Verify task migrated intact without description column
        db.query("PRAGMA table_info(`tasks`)").use { c ->
            val columns = mutableListOf<String>()
            while (c.moveToNext()) columns.add(c.getString(1))
            assertFalse("Expected description column to be dropped", columns.contains("description"))
            assertTrue(columns.contains("folder_id"))
        }
        db.query("SELECT `folder_id`, `title`, `is_completed`, `created_at`, `updated_at`, `completed_at` FROM `tasks` WHERE `id` = 't1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(GrooDatabase.DEFAULT_TASKS_FOLDER_ID, c.getString(0))
            assertEquals("Legacy task", c.getString(1))
            assertEquals(1, c.getInt(2))
            assertEquals(300L, c.getLong(3))
            assertEquals(400L, c.getLong(4))
            assertEquals(450L, c.getLong(5))
        }

        // Verify foreign key ON DELETE CASCADE works
        db.execSQL("INSERT INTO `note_folders` (`id`, `name`, `is_default`, `created_at`, `updated_at`) VALUES ('f2', 'Temp', 0, 500, 500)")
        db.execSQL("INSERT INTO `notes` (`id`, `folder_id`, `title`, `content`, `is_locked`, `encrypted_title`, `encrypted_content`, `created_at`, `updated_at`) VALUES ('n2', 'f2', 'T', 'B', 0, NULL, NULL, 500, 500)")
        db.execSQL("DELETE FROM `note_folders` WHERE `id` = 'f2'")
        db.query("SELECT COUNT(*) FROM `notes` WHERE `id` = 'n2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }

        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun `tasks screen renders no empty active card across empty and completed scenarios`() {
        val completedTasks = (1..5).map { idx ->
            Task(
                id = "c$idx",
                folderId = GrooDatabase.DEFAULT_TASKS_FOLDER_ID,
                title = "Done $idx",
                isCompleted = true,
                createdAt = idx.toLong(),
                updatedAt = idx.toLong(),
                completedAt = idx.toLong(),
            )
        }
        val activeState = androidx.compose.runtime.mutableStateOf<List<Task>>(emptyList())
        val completedState = androidx.compose.runtime.mutableStateOf<List<Task>>(emptyList())
        val expandedState = androidx.compose.runtime.mutableStateOf(true)

        composeRule.setContent {
            GrooTheme {
                TasksScreen(
                    activeTasks = activeState.value,
                    completedTasks = completedState.value,
                    isSearching = false,
                    isCompletedExpanded = expandedState.value,
                    onToggleCompletedExpanded = { expandedState.value = !expandedState.value },
                    onToggleTaskCompletion = {},
                    onEditTask = {},
                    onDeleteTask = {},
                )
            }
        }

        // Scenario 1: 0 active, 0 completed
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("No active tasks").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Completed (0)").assertIsDisplayed()
        composeRule.onNodeWithText("No completed tasks").assertIsDisplayed()

        // Scenario 2: 0 active, 5 completed
        composeRule.runOnIdle { completedState.value = completedTasks }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("No active tasks").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Completed (5)").assertIsDisplayed()
        composeRule.onNodeWithText("Done 1").assertIsDisplayed()

        // Collapse completed section
        composeRule.onNodeWithTag("completed_section_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Done 1").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("completed_section_toggle").performClick()
        composeRule.waitForIdle()

        // Scenario 3: active tasks exist
        composeRule.runOnIdle {
            activeState.value = listOf(
                Task("a1", GrooDatabase.DEFAULT_TASKS_FOLDER_ID, "Active task", false, 10L, 10L, null),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Active task").assertIsDisplayed()
        composeRule.onNodeWithText("Completed (5)").assertIsDisplayed()

        // Scenario 4: all active tasks completed (active becomes empty again)
        composeRule.runOnIdle { activeState.value = emptyList() }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("No active tasks").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Completed (5)").assertIsDisplayed()
    }

    @Test
    fun `note editor serializes concurrent saves and guards double close`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val baseRepo = InMemoryNotesRepository()
            val delayedRepo = object : com.groo.app.data.notes.NotesRepository by baseRepo {
                override suspend fun saveNote(
                    id: String,
                    folderId: String,
                    title: String,
                    content: String,
                ): com.groo.app.data.notes.Note {
                    delay(100)
                    return baseRepo.saveNote(id, folderId, title, content)
                }
            }
            val vm = NoteEditorViewModel(
                initialNoteId = null,
                initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                notesRepository = delayedRepo,
                sessionManager = UnlockedNoteSessionManager(),
            )
            advanceUntilIdle()

            vm.onTitleChanged("Race test")
            vm.onContentChanged("Single saved record")

            var closeCount = 0
            vm.saveManually()
            vm.flushPendingChangesAndClose { closeCount++ }
            vm.flushPendingChangesAndClose { closeCount++ }
            advanceUntilIdle()

            val allNotes = baseRepo.observeNotes(GrooDatabase.DEFAULT_NOTES_FOLDER_ID, "").first()
            assertEquals("Concurrent save + close must not duplicate note", 1, allNotes.size)
            assertEquals("Double close must invoke callback only once", 1, closeCount)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `home view model never leaks notes from previous folder during slow folder switch`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val baseNotesRepo = InMemoryNotesRepository()
            val workFolder = baseNotesRepo.createFolder("Work")
            val generalNote = baseNotesRepo.saveNote(
                "g1",
                GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                "General secret",
                "Belongs to general",
            )
            val workNote = baseNotesRepo.saveNote(
                "w1",
                workFolder.id,
                "Work item",
                "Belongs to work",
            )
            val notesRepo = object : com.groo.app.data.notes.NotesRepository by baseNotesRepo {
                override fun observeNotes(
                    folderId: String,
                    searchQuery: String,
                ): Flow<List<com.groo.app.data.notes.Note>> {
                    return if (folderId == workFolder.id) {
                        kotlinx.coroutines.flow.flow {
                            delay(200)
                            emit(listOf(workNote))
                        }
                    } else {
                        baseNotesRepo.observeNotes(folderId, searchQuery)
                    }
                }
            }
            val vm = HomeViewModel(
                notesRepository = notesRepo,
                tasksRepository = InMemoryTasksRepository(),
                sessionManager = UnlockedNoteSessionManager(),
                searchDebounceMs = 0L,
            )
            val job = launch { vm.uiState.collect {} }
            advanceUntilIdle()
            assertEquals(listOf(generalNote.id), vm.uiState.value.notes.map { it.id })

            // Switch to Work folder before its delayed query emits
            vm.selectFolder(workFolder.id)
            testScheduler.runCurrent()
            assertEquals(workFolder.id, vm.uiState.value.selectedNoteFolderId)
            assertTrue(
                "Previous folder notes must not leak under new folder selection",
                vm.uiState.value.notes.isEmpty(),
            )

            advanceUntilIdle()
            assertEquals(listOf(workNote.id), vm.uiState.value.notes.map { it.id })
            job.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
