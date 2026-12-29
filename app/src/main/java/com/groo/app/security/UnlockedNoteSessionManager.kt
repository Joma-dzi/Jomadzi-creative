package com.groo.app.security

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

data class UnlockedNoteContent(
    val title: String,
    val content: String,
    val unlockedAtElapsedMs: Long,
)

/**
 * Process-scoped in-memory cache of decrypted protected note sessions.
 * Automatically expires entries after [sessionTimeoutMs] and clears all
 * entries when the app leaves the foreground.
 */
class UnlockedNoteSessionManager(
    private val sessionTimeoutMs: Long = DEFAULT_SESSION_TIMEOUT_MS,
    private val clockElapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val sessions = ConcurrentHashMap<String, UnlockedNoteContent>()

    fun putUnlocked(noteId: String, title: String, content: String) {
        sessions[noteId] = UnlockedNoteContent(
            title = title,
            content = content,
            unlockedAtElapsedMs = clockElapsedMs(),
        )
    }

    fun getUnlocked(noteId: String): UnlockedNoteContent? {
        val entry = sessions[noteId] ?: return null
        val elapsed = clockElapsedMs() - entry.unlockedAtElapsedMs
        return if (elapsed in 0..sessionTimeoutMs) {
            entry
        } else {
            sessions.remove(noteId)
            null
        }
    }

    fun lockNote(noteId: String) {
        sessions.remove(noteId)
    }

    fun lockAll() {
        sessions.clear()
    }

    companion object {
        const val DEFAULT_SESSION_TIMEOUT_MS = 300_000L // 5 minutes
    }
}
