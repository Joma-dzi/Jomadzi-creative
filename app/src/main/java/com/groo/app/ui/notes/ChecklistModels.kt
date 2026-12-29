package com.groo.app.ui.notes

import androidx.compose.runtime.Immutable
import java.util.UUID

/**
 * Structured checklist item belonging to a single note.
 * Stored as part of the note's content so plain and encrypted notes stay synchronized
 * without coupling note checklists to the app's Tasks section.
 */
@Immutable
data class ChecklistItem(
    val id: String,
    val text: String,
    val isChecked: Boolean,
    val position: Int,
)

@Immutable
sealed interface NoteContentBlock {
    val id: String
    val text: String

    @Immutable
    data class Paragraph(
        override val id: String,
        override val text: String,
    ) : NoteContentBlock

    @Immutable
    data class Checklist(
        override val id: String,
        override val text: String,
        val isChecked: Boolean,
    ) : NoteContentBlock
}

/**
 * Lossless codec converting between a note's persisted text content and structured blocks.
 *
 * Format:
 * - Unchecked checklist line: `- [ ] <text>`
 * - Checked checklist line:   `- [x] <text>` (also parses `- [X]`)
 * - All other consecutive lines are grouped into [NoteContentBlock.Paragraph] blocks
 *   with internal newlines preserved identically.
 *
 * Existing plain-text notes parse into a single [NoteContentBlock.Paragraph] unchanged,
 * and `serialize(parse(s)) == s` holds for all input strings.
 */
object NoteContentCodec {
    const val UNCHECKED_PREFIX = "- [ ] "
    const val CHECKED_PREFIX = "- [x] "
    const val CURSOR_SENTINEL = '\u200B'

    private val checklistLineRegex = Regex("""^- \[([ xX])\](?: (.*))?$""")

    fun newBlockId(): String = UUID.randomUUID().toString()

    fun stripSentinel(text: String): String =
        if (CURSOR_SENTINEL in text) text.replace(CURSOR_SENTINEL.toString(), "") else text

    fun parse(
        rawContent: String,
        idGenerator: () -> String = ::newBlockId,
    ): List<NoteContentBlock> {
        if (rawContent.isEmpty()) {
            return listOf(NoteContentBlock.Paragraph(id = idGenerator(), text = ""))
        }

        val lines = rawContent.split('\n')
        val blocks = mutableListOf<NoteContentBlock>()
        val paragraphBuffer = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuffer.isNotEmpty()) {
                blocks += NoteContentBlock.Paragraph(
                    id = idGenerator(),
                    text = paragraphBuffer.joinToString("\n"),
                )
                paragraphBuffer.clear()
            }
        }

        for (line in lines) {
            val match = checklistLineRegex.matchEntire(line)
            if (match != null) {
                flushParagraph()
                val checked = match.groupValues[1].equals("x", ignoreCase = true)
                val itemText = stripSentinel(match.groupValues[2])
                blocks += NoteContentBlock.Checklist(
                    id = idGenerator(),
                    text = itemText,
                    isChecked = checked,
                )
            } else {
                paragraphBuffer += stripSentinel(line)
            }
        }
        flushParagraph()

        return blocks.ifEmpty {
            listOf(NoteContentBlock.Paragraph(id = idGenerator(), text = ""))
        }
    }

    fun serialize(blocks: List<NoteContentBlock>): String {
        if (blocks.isEmpty()) return ""
        return blocks.joinToString("\n") { block ->
            when (block) {
                is NoteContentBlock.Paragraph -> stripSentinel(block.text)
                is NoteContentBlock.Checklist -> {
                    val prefix = if (block.isChecked) CHECKED_PREFIX else UNCHECKED_PREFIX
                    prefix + stripSentinel(block.text)
                }
            }
        }
    }

    fun extractChecklistItems(blocks: List<NoteContentBlock>): List<ChecklistItem> {
        var pos = 0
        val items = mutableListOf<ChecklistItem>()
        for (block in blocks) {
            if (block is NoteContentBlock.Checklist) {
                items += ChecklistItem(
                    id = block.id,
                    text = block.text,
                    isChecked = block.isChecked,
                    position = pos++,
                )
            }
        }
        return items
    }

    fun hasVisibleContent(blocks: List<NoteContentBlock>): Boolean {
        return blocks.any { block ->
            when (block) {
                is NoteContentBlock.Checklist -> true
                is NoteContentBlock.Paragraph -> block.text.isNotBlank()
            }
        }
    }

    /**
     * Converts persisted note content into clean plain text for note card previews.
     * Strips only internal leading checklist line markers (`- [ ] `, `- [x] `, `- [X] `)
     * while preserving checklist item text, normal paragraphs, and user-typed square brackets.
     */
    fun toPreviewText(rawContent: String): String {
        if (rawContent.isEmpty()) return ""
        val lines = rawContent.split('\n')
        val output = mutableListOf<String>()
        var previousWasBlank = false

        for (line in lines) {
            val match = checklistLineRegex.matchEntire(line)
            val cleanedLine = if (match != null) {
                val itemText = stripSentinel(match.groupValues[2])
                if (itemText.isBlank()) continue
                itemText
            } else {
                stripSentinel(line)
            }

            if (cleanedLine.isBlank()) {
                if (output.isNotEmpty() && !previousWasBlank) {
                    output += ""
                    previousWasBlank = true
                }
            } else {
                output += cleanedLine
                previousWasBlank = false
            }
        }

        while (output.isNotEmpty() && output.last().isBlank()) {
            output.removeAt(output.lastIndex)
        }
        return output.joinToString("\n").trim()
    }
}
