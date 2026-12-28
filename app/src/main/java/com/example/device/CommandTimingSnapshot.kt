package com.example.device

/**
 * Per-command timing breakdown emitted on every local action, AI action plan, and streaming Q&A turn.
 */
data class CommandTimingSnapshot(
    val speechMs: Long = 0L,
    val aiMs: Long = 0L,
    val actionMs: Long = 0L,
    val totalMs: Long = 0L,
    val source: String = "",
    val summary: String = "",
    val isError: Boolean = false
) {
    fun formatCompact(): String {
        val parts = buildList {
            if (speechMs > 0L) add("Speech ${speechMs}ms") else add("Speech 0ms")
            add("AI ${aiMs}ms")
            add("Action ${actionMs}ms")
            add("Total ${totalMs}ms")
        }
        return parts.joinToString(" • ")
    }
}
