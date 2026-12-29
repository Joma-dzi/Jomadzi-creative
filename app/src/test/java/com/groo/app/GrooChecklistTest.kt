package com.groo.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.notes.InMemoryNotesRepository
import com.groo.app.data.settings.AppearanceMode
import com.groo.app.security.InMemoryAesGcmNoteCryptoManager
import com.groo.app.security.UnlockedNoteSessionManager
import com.groo.app.ui.notes.NoteContentBlock
import com.groo.app.ui.notes.NoteContentCodec
import com.groo.app.ui.notes.NoteEditorScreen
import com.groo.app.ui.notes.NoteEditorViewModel
import com.groo.app.ui.notes.SaveState
import com.groo.app.ui.theme.GrooTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrooChecklistTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `codec round trips empty plain multiline and mixed checklist notes losslessly`() {
        val samples = listOf(
            "",
            "Plain note without checklist",
            "Line 1\n\nLine 2\nLine 3",
            "- [ ] Buy milk",
            "- [x] Walk the dog",
            "- [ ] ",
            "- [x] ",
            "Intro paragraph\n- [ ] Milk\n- [x] Eggs\nMiddle paragraph\n- [ ] Bread\nOutro",
            "Top\n\n- [ ] Item\n\nBottom",
            "- [ ] First\n",
        )

        for (raw in samples) {
            val parsed = NoteContentCodec.parse(raw)
            val reserialized = NoteContentCodec.serialize(parsed)
            assertEquals("Round-trip failed for: <$raw>", raw, reserialized)
        }
    }

    @Test
    fun `codec preserves duplicate text items with unique ids and handles uppercase X`() {
        val raw = "- [ ] Repeat\n- [X] Repeat\n- [ ] Repeat"
        val blocks = NoteContentCodec.parse(raw)
        assertEquals(3, blocks.size)
        val items = NoteContentCodec.extractChecklistItems(blocks)
        assertEquals(3, items.size)
        assertEquals(setOf(items[0].id, items[1].id, items[2].id).size, 3)
        assertEquals(listOf(0, 1, 2), items.map { it.position })
        assertFalse(items[0].isChecked)
        assertTrue(items[1].isChecked)
        assertFalse(items[2].isChecked)
        assertEquals("clean", NoteContentCodec.stripSentinel("${NoteContentCodec.CURSOR_SENTINEL}clean"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `insert checklist enter exit backspace and independent toggles persist accurately`() = runTest {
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

            // Insert checklist item on empty note
            vm.onInsertChecklistAtCursor()
            assertEquals(1, vm.uiState.value.blocks.size)
            val first = vm.uiState.value.blocks[0] as NoteContentBlock.Checklist
            assertFalse(first.isChecked)
            assertEquals(first.id, vm.uiState.value.pendingFocusRequest?.blockId)

            // Type text into first item and press Enter to create second item
            vm.onChecklistTextChanged(first.id, "Milk")
            vm.onChecklistSplitOrEnter(first.id, "Milk", listOf(""))
            assertEquals(2, vm.uiState.value.blocks.size)
            val second = vm.uiState.value.blocks[1] as NoteContentBlock.Checklist
            assertNotEquals(first.id, second.id)
            assertEquals("", second.text)
            assertEquals(0, vm.uiState.value.pendingFocusRequest?.cursorPosition)

            // Type text into second item and toggle only first item
            vm.onChecklistTextChanged(second.id, "Eggs")
            vm.onToggleChecklistItem(first.id)
            assertTrue((vm.uiState.value.blocks[0] as NoteContentBlock.Checklist).isChecked)
            assertFalse((vm.uiState.value.blocks[1] as NoteContentBlock.Checklist).isChecked)

            // Press Enter on second item -> creates empty third item, then Enter on empty -> exits to Paragraph
            vm.onChecklistSplitOrEnter(second.id, "Eggs", listOf(""))
            val thirdId = vm.uiState.value.blocks[2].id
            assertTrue(vm.uiState.value.blocks[2] is NoteContentBlock.Checklist)
            vm.onChecklistEnterOnEmpty(thirdId)
            assertTrue(vm.uiState.value.blocks[2] is NoteContentBlock.Paragraph)
            vm.onParagraphChanged(thirdId, "Call Alex later")

            // Insert empty item after paragraph and delete it via Backspace on empty
            vm.onFocusedBlockChanged(thirdId)
            vm.onInsertChecklistAtCursor(cursorPosition = "Call Alex later".length)
            assertEquals(4, vm.uiState.value.blocks.size)
            val fourthId = vm.uiState.value.blocks[3].id
            vm.onChecklistBackspaceOnEmpty(fourthId)
            assertEquals(3, vm.uiState.value.blocks.size)
            assertEquals("Call Alex later", vm.uiState.value.blocks[2].text)

            // Debounced autosave persists exact mixed content
            assertEquals(SaveState.UNSAVED, vm.uiState.value.saveState)
            advanceTimeBy(850)
            advanceUntilIdle()
            assertEquals(SaveState.SAVED, vm.uiState.value.saveState)

            val savedNoteId = vm.uiState.value.noteId!!
            val reopened = NoteEditorViewModel(
                initialNoteId = savedNoteId,
                initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                notesRepository = repo,
                sessionManager = session,
            )
            advanceUntilIdle()

            val reloadedBlocks = reopened.uiState.value.blocks
            assertEquals(3, reloadedBlocks.size)
            val r0 = reloadedBlocks[0] as NoteContentBlock.Checklist
            val r1 = reloadedBlocks[1] as NoteContentBlock.Checklist
            val r2 = reloadedBlocks[2] as NoteContentBlock.Paragraph
            assertEquals("Milk", r0.text)
            assertTrue(r0.isChecked)
            assertEquals("Eggs", r1.text)
            assertFalse(r1.isChecked)
            assertEquals("Call Alex later", r2.text)

            // Backspace at start of non-empty checklist item converts to paragraph preserving text
            reopened.onChecklistBackspaceAtStart(r0.id, "Milk")
            assertTrue(reopened.uiState.value.blocks[0] is NoteContentBlock.Paragraph)
            assertEquals("Milk", reopened.uiState.value.blocks[0].text)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `split paragraph in middle and multiline paste keep checklist structure intact`() = runTest {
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

            val pId = vm.uiState.value.blocks[0].id
            vm.onParagraphChanged(pId, "Top line\nBottom line")
            vm.onFocusedBlockChanged(pId)
            vm.onInsertChecklistAtCursor(cursorPosition = 9) // Right after "Top line\n"
            assertEquals(3, vm.uiState.value.blocks.size)
            assertEquals("Top line", vm.uiState.value.blocks[0].text)
            assertTrue(vm.uiState.value.blocks[1] is NoteContentBlock.Checklist)
            assertEquals("Bottom line", vm.uiState.value.blocks[2].text)

            // Multiline paste into checklist item produces consecutive unchecked items
            val cId = vm.uiState.value.blocks[1].id
            vm.onChecklistSplitOrEnter(cId, "Item A", listOf("Item B", "Item C"))
            assertEquals(5, vm.uiState.value.blocks.size)
            assertEquals("Item A", (vm.uiState.value.blocks[1] as NoteContentBlock.Checklist).text)
            assertEquals("Item B", (vm.uiState.value.blocks[2] as NoteContentBlock.Checklist).text)
            assertEquals("Item C", (vm.uiState.value.blocks[3] as NoteContentBlock.Checklist).text)
            assertEquals("Bottom line", (vm.uiState.value.blocks[4] as NoteContentBlock.Paragraph).text)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `locked note preserves checklist text and checked states when encrypted`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val repo = InMemoryNotesRepository(cryptoManager = InMemoryAesGcmNoteCryptoManager())
            val session = UnlockedNoteSessionManager()
            val vm = NoteEditorViewModel(
                initialNoteId = null,
                initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                notesRepository = repo,
                sessionManager = session,
            )
            advanceUntilIdle()

            vm.onTitleChanged("Secret checklist")
            vm.onInsertChecklistAtCursor()
            val itemId = vm.uiState.value.blocks[0].id
            vm.onChecklistTextChanged(itemId, "Passport")
            vm.onToggleChecklistItem(itemId)
            advanceTimeBy(850)
            advanceUntilIdle()

            vm.lockCurrentNoteAfterAuth { }
            advanceUntilIdle()
            val noteId = vm.uiState.value.noteId!!
            val rawStored = repo.getNoteById(noteId)!!
            assertTrue(rawStored.isLocked)
            assertEquals("", rawStored.content)

            // Reopen after clearing unlocked session and authenticate
            session.lockAll()
            val reopened = NoteEditorViewModel(
                initialNoteId = noteId,
                initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                notesRepository = repo,
                sessionManager = session,
            )
            advanceUntilIdle()
            assertTrue(reopened.uiState.value.showLockedGate)

            reopened.onLockedNoteAuthenticated()
            advanceUntilIdle()
            val restored = reopened.uiState.value.blocks[0] as NoteContentBlock.Checklist
            assertEquals("Passport", restored.text)
            assertTrue(restored.isChecked)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `compose toolbar inserts interactive circular checkboxes and persists across reopen in dark mode`() {
        val repo = InMemoryNotesRepository()
        val session = UnlockedNoteSessionManager()
        val vm = NoteEditorViewModel(
            initialNoteId = null,
            initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
            notesRepository = repo,
            sessionManager = session,
        )

        composeRule.setContent {
            GrooTheme(appearanceMode = AppearanceMode.DARK) {
                NoteEditorScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitUntil(3_000) { vm.uiState.value.isLoaded }

        composeRule.onNodeWithTag("editor_formatting_toolbar").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_checklist_button").assertIsDisplayed()

        // Insert first checklist item and type text
        composeRule.onNodeWithTag("editor_checklist_button").performClick()
        composeRule.waitUntil(3_000) { vm.uiState.value.blocks.firstOrNull() is NoteContentBlock.Checklist }
        val firstId = vm.uiState.value.blocks[0].id
        composeRule.onNodeWithTag("checklist_checkbox_$firstId").assertIsDisplayed().assertIsOff()
        composeRule.onNodeWithTag("checklist_input_$firstId").performTextInput("Buy coffee")

        // Insert second checklist item and type text
        composeRule.onNodeWithTag("editor_checklist_button").performClick()
        composeRule.waitUntil(3_000) { vm.uiState.value.blocks.size == 2 }
        val secondId = vm.uiState.value.blocks[1].id
        composeRule.onNodeWithTag("checklist_input_$secondId").performTextInput("Read chapter 3")

        // Check first item only; second stays unchecked
        composeRule.onNodeWithTag("checklist_checkbox_$firstId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checklist_checkbox_$firstId").assertIsOn()
        composeRule.onNodeWithTag("checklist_checkbox_$secondId").assertIsOff()

        // Flush save and verify repository content
        composeRule.onNodeWithTag("editor_back_button").performClick()
        composeRule.waitUntil(3_000) { vm.uiState.value.noteId != null }

        val savedNote = kotlinx.coroutines.runBlocking {
            repo.observeNotes(GrooDatabase.DEFAULT_NOTES_FOLDER_ID, "").first().single()
        }
        assertEquals("- [x] Buy coffee\n- [ ] Read chapter 3", savedNote.content)
        assertTrue(
            composeRule.onAllNodesWithText("Buy coffee", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithContentDescription("Uncheck checklist item").fetchSemanticsNodes().size == 1,
        )
    }

    @Test
    fun `reopening saved checklist note in light mode restores exact items and checked states`() {
        val repo = InMemoryNotesRepository()
        val session = UnlockedNoteSessionManager()
        val saved = kotlinx.coroutines.runBlocking {
            repo.saveNote(
                id = "checklist_note_1",
                folderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                title = "Groceries",
                content = "Before list\n- [x] Apples\n- [ ] Bananas\nAfter list",
            )
        }
        val reopenedVm = NoteEditorViewModel(
            initialNoteId = saved.id,
            initialFolderId = saved.folderId,
            notesRepository = repo,
            sessionManager = session,
        )

        composeRule.setContent {
            GrooTheme(appearanceMode = AppearanceMode.LIGHT) {
                NoteEditorScreen(viewModel = reopenedVm, onNavigateBack = {})
            }
        }
        composeRule.waitUntil(3_000) { reopenedVm.uiState.value.isLoaded }

        val items = reopenedVm.uiState.value.checklistItems
        assertEquals(2, items.size)
        assertEquals("Apples", items[0].text)
        assertTrue(items[0].isChecked)
        assertEquals("Bananas", items[1].text)
        assertFalse(items[1].isChecked)

        composeRule.onNodeWithTag("checklist_checkbox_${items[0].id}").assertIsDisplayed().assertIsOn()
        composeRule.onNodeWithTag("checklist_checkbox_${items[1].id}").assertIsDisplayed().assertIsOff()
        composeRule.onNodeWithText("Before list").assertIsDisplayed()
        composeRule.onNodeWithText("After list").assertIsDisplayed()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `solo empty checklist item converts back to empty paragraph on backspace`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val repo = InMemoryNotesRepository()
            val vm = NoteEditorViewModel(
                initialNoteId = null,
                initialFolderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
                notesRepository = repo,
                sessionManager = UnlockedNoteSessionManager(),
            )
            advanceUntilIdle()
            vm.onInsertChecklistAtCursor()
            val id = vm.uiState.value.blocks[0].id
            assertTrue(vm.uiState.value.blocks[0] is NoteContentBlock.Checklist)

            vm.onChecklistBackspaceOnEmpty(id)
            assertEquals(1, vm.uiState.value.blocks.size)
            assertTrue(vm.uiState.value.blocks[0] is NoteContentBlock.Paragraph)
            assertEquals("", vm.uiState.value.content)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `preview text strips internal checklist markers while preserving user brackets and all states`() {
        // Exact reported case
        assertEquals("Nzjzjx...", NoteContentCodec.toPreviewText("- [ ] Nzjzjx..."))

        // Checked, unchecked, uppercase X, multiple items
        assertEquals(
            "Milk\nEggs\nBread",
            NoteContentCodec.toPreviewText("- [ ] Milk\n- [x] Eggs\n- [X] Bread"),
        )

        // Empty checklist items only
        assertEquals("", NoteContentCodec.toPreviewText("- [ ] "))
        assertEquals("", NoteContentCodec.toPreviewText("- [ ] \n- [x] "))

        // Empty checklist items mixed with real items
        assertEquals(
            "Buy coffee\nWalk dog",
            NoteContentCodec.toPreviewText("- [ ] \n- [ ] Buy coffee\n- [x] \n- [x] Walk dog"),
        )

        // Mixed normal paragraphs and checklist sections
        assertEquals(
            "Intro paragraph\nItem one\nItem two\n\nMiddle paragraph\nItem three",
            NoteContentCodec.toPreviewText(
                "Intro paragraph\n- [ ] Item one\n- [x] Item two\n\nMiddle paragraph\n- [ ] Item three",
            ),
        )

        // Legitimate user-typed square brackets remain intact
        assertEquals(
            "See [v2] notes\nCheck [API] and [] cases\nInline - [ ] sample",
            NoteContentCodec.toPreviewText(
                "See [v2] notes\n- [ ] Check [API] and [] cases\nInline - [ ] sample",
            ),
        )

        // Ordinary plain notes remain unchanged
        assertEquals("Plain text\nSecond line", NoteContentCodec.toPreviewText("Plain text\nSecond line"))
        assertEquals("", NoteContentCodec.toPreviewText(""))
    }

    @Test
    fun `note card renders clean checklist preview without raw markers`() {
        val note = com.groo.app.data.notes.Note(
            id = "preview_note_1",
            folderId = GrooDatabase.DEFAULT_NOTES_FOLDER_ID,
            title = "Kzkz",
            content = "- [ ] Nzjzjx\n- [x] Done item\n- [ ] ",
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
        )

        composeRule.setContent {
            GrooTheme(appearanceMode = AppearanceMode.LIGHT) {
                com.groo.app.ui.notes.NoteCard(
                    note = note,
                    onOpen = {},
                    onRename = {},
                    onToggleLock = {},
                    onShare = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("Kzkz").assertIsDisplayed()
        composeRule.onNodeWithText("Nzjzjx\nDone item").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("- [ ]", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithText("[x]", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }
}
