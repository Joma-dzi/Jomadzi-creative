package com.groo.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.notes.InMemoryNotesRepository
import com.groo.app.data.settings.AppearanceMode
import com.groo.app.security.UnlockedNoteSessionManager
import com.groo.app.ui.notes.NoteEditorViewModel
import com.groo.app.ui.notes.SaveState
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrooAppRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @After
    fun cleanUpDatabaseAndSettings() = runBlocking {
        val app = composeRule.activity.application as GrooApplication
        val db = GrooDatabase.getInstance(app)
        db.openHelper.writableDatabase.apply {
            execSQL("DELETE FROM `notes`")
            execSQL("DELETE FROM `tasks`")
            execSQL("DELETE FROM `note_folders` WHERE `id` != '${GrooDatabase.DEFAULT_NOTES_FOLDER_ID}'")
            execSQL("DELETE FROM `task_folders` WHERE `id` != '${GrooDatabase.DEFAULT_TASKS_FOLDER_ID}'")
        }
        app.container.settingsRepository.setAppearanceMode(AppearanceMode.AUTOMATIC)
        app.container.unlockedNoteSessionManager.lockAll()
    }

    @Test
    fun `selector is centered search starts collapsed as icon button and settings roundtrip works`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("groo_wordmark").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_notes").assertIsSelected()
        composeRule.onNodeWithTag("search_toggle_button").assertIsDisplayed()
        assertTrue(
            "Search input must be collapsed by default",
            composeRule.onAllNodesWithTag("search_input").fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithTag("folder_strip").assertIsDisplayed()

        // Verify Notes/Tasks selector is horizontally centered relative to the full screen width
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val selectorBounds = composeRule.onNodeWithTag("section_selector").fetchSemanticsNode().boundsInRoot
        val searchBounds = composeRule.onNodeWithTag("search_toggle_button").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected section_selector to be centered (rootCenter=${rootBounds.center.x}, selectorCenter=${selectorBounds.center.x})",
            abs(selectorBounds.center.x - rootBounds.center.x) <= 2f,
        )
        assertTrue(
            "Expected search button not to overlap section_selector",
            searchBounds.left >= selectorBounds.right,
        )

        // Minimalist empty state: heading present, instructional subtitle removed
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("No notes in this folder").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("notes_empty_state").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("Tap the plus button", substring = true).fetchSemanticsNodes().isEmpty(),
        )

        // Expand and collapse search smoothly
        composeRule.onNodeWithTag("search_toggle_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithTag("search_input").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("search_input").performTextInput("hello")
        composeRule.onNodeWithTag("search_clear_button").assertIsDisplayed()
        composeRule.onNodeWithTag("search_close_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithTag("search_toggle_button").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("search_input").fetchSemanticsNodes().isEmpty()
        }

        // Switch to Tasks: no "No active tasks" card shown, Completed (0) rendered cleanly
        composeRule.onNodeWithTag("tab_tasks").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Completed (0)").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("tab_tasks").assertIsSelected()
        assertTrue(
            "Expected no active empty-state card",
            composeRule.onAllNodesWithTag("tasks_active_empty_state").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected 'No active tasks' text to be removed",
            composeRule.onAllNodesWithText("No active tasks").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithText("Tap the plus button", substring = true).fetchSemanticsNodes().isEmpty(),
        )

        // Open Settings and return; Tasks selection should be preserved
        composeRule.onNodeWithTag("settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithTag("appearance_dark").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("Created by Tadiwanashe Joel Madzivanyika"))
        composeRule.onNodeWithTag("settings_developer_attribution").assertIsDisplayed()
        composeRule.onNodeWithText("Version 2.2").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tab_tasks").assertIsSelected()
    }

    @Test
    fun `create edit rename and delete note`() {
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("No notes in this folder").fetchSemanticsNodes().isNotEmpty()
        }

        // Create a note via FAB
        composeRule.onNodeWithTag("groo_fab").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("note_title_input").performTextInput("Meeting thoughts")
        composeRule.onNodeWithTag("note_content_input").performTextInput("Keep the UI minimal and calm.")

        // Navigate back (flushes pending autosave immediately)
        composeRule.onNodeWithTag("editor_back_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Meeting thoughts").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("editor_back_button").fetchSemanticsNodes().isEmpty()
        }

        composeRule.onNodeWithText("Meeting thoughts").assertIsDisplayed()
        composeRule.onNodeWithText("Keep the UI minimal and calm.").assertIsDisplayed()

        // Re-open note and edit
        composeRule.onNodeWithText("Meeting thoughts").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_title_input").performTextReplacement("Updated thoughts")
        composeRule.onNodeWithTag("editor_back_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Updated thoughts").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("editor_back_button").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Updated thoughts").assertIsDisplayed()

        // Delete from overflow menu with confirmation
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("No notes in this folder").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("notes_empty_state").assertIsDisplayed()
    }

    @Test
    fun `create edit complete revert and delete task without description`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tab_tasks").performClick()
        composeRule.waitForIdle()

        // Create task (simplified: title only, no description field)
        composeRule.onNodeWithTag("groo_fab").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Add task").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            composeRule.onAllNodesWithText("Description").fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithTag("confirm_task_button").assertIsDisplayed()
        composeRule.onNodeWithText("Add task").assertIsDisplayed()
        composeRule.onNodeWithTag("task_title_input").performTextInput("Write milestone tests")
        composeRule.onNodeWithTag("confirm_task_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Write milestone tests").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Write milestone tests").assertIsDisplayed()
        composeRule.onNodeWithTag("tasks_list").performScrollToNode(hasText("Completed (0)"))
        composeRule.onNodeWithText("Completed (0)").assertIsDisplayed()
        composeRule.onNodeWithTag("tasks_list").performScrollToNode(hasText("No completed tasks"))
        composeRule.onNodeWithText("No completed tasks").assertIsDisplayed()
        composeRule.onNodeWithTag("tasks_list").performScrollToNode(hasText("Write milestone tests"))

        // Edit task by tapping the row
        composeRule.onNodeWithText("Write milestone tests").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("task_title_input").performTextReplacement("Verify milestone tests")
        composeRule.onNodeWithTag("confirm_task_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Verify milestone tests").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Verify milestone tests").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("Write milestone tests").fetchSemanticsNodes().isEmpty(),
        )

        // Complete task via circular checkbox
        composeRule.onNodeWithContentDescription("Mark task as completed").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Completed (1)").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            composeRule.onAllNodesWithTag("tasks_active_empty_state").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithText("No active tasks").fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithText("Completed (1)").assertIsDisplayed()
        composeRule.onNodeWithText("Verify milestone tests").assertIsDisplayed()

        // Collapse and re-expand completed section
        composeRule.onNodeWithTag("completed_section_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("completed_section_toggle").performClick()
        composeRule.waitForIdle()

        // Revert task to active
        composeRule.onNodeWithContentDescription("Mark task as active").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Completed (0)").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Completed (0)").assertIsDisplayed()

        // Delete task via overflow menu with confirmation
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Verify milestone tests").fetchSemanticsNodes().isEmpty()
        }

        assertTrue(
            composeRule.onAllNodesWithTag("tasks_active_empty_state").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithText("No active tasks").fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithText("Completed (0)").assertIsDisplayed()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `note editor debounces autosave permanently by 800ms`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val notesRepo = InMemoryNotesRepository()
            val sessionManager = UnlockedNoteSessionManager()
            val vm = NoteEditorViewModel(
                initialNoteId = null,
                initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                notesRepository = notesRepo,
                sessionManager = sessionManager,
            )
            advanceUntilIdle()

            vm.onTitleChanged("Draft title")
            vm.onContentChanged("Draft body")
            assertEquals(SaveState.UNSAVED, vm.uiState.value.saveState)

            // Before 800ms elapsed, nothing persisted yet
            advanceTimeBy(700)
            assertEquals(0, notesRepo.observeNotes(GrooDatabase.DEFAULT_NOTES_FOLDER_ID, "").first().size)

            // After 800ms debounce, saved persistently
            advanceTimeBy(150)
            advanceUntilIdle()
            assertEquals(SaveState.SAVED, vm.uiState.value.saveState)
            val savedNotes = notesRepo.observeNotes(GrooDatabase.DEFAULT_NOTES_FOLDER_ID, "").first()
            assertEquals(1, savedNotes.size)
            assertEquals("Draft title", savedNotes.first().title)
            assertEquals("Draft body", savedNotes.first().content)
            assertEquals(GrooDatabase.DEFAULT_NOTES_FOLDER_ID, savedNotes.first().folderId)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
