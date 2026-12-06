// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.utils

/** Turns the model's text before a tool call into one short line for chat, notch and voice. */
object StatusSummary {
    private const val MAX = 90
    private val sentenceEnd = Regex("(?<=[.!?।])\\s+|\\n+")
    private val intent = Regex("^(let me|let's|i'll|i will|i need to|i'm going to|now i|trying|opening|searching|looking|checking|going)\\b", RegexOption.IGNORE_CASE)
    private val lead = Regex("^(now,?\\s+)?(let me|let's|i'll|i will|i need to|i'm going to)\\s+(now\\s+)?(try to\\s+|try\\s+)?", RegexOption.IGNORE_CASE)

    fun from(content: String): String? {
        val sentences = MarkdownLite.plain(content).split(sentenceEnd).map { it.trim() }.filter { it.isNotEmpty() }
        if (sentences.isEmpty()) return null
        var line = sentences.lastOrNull { intent.containsMatchIn(it) } ?: sentences.last()
        line = line.replace(lead, "").trim().trimEnd('.', ':')
        if (line.length > MAX) {
            val cut = line.lastIndexOf(' ', MAX)
            line = line.take(if (cut > MAX / 2) cut else MAX).trimEnd(',', ';', ' ') + "…"
        }
        return line.replaceFirstChar { it.uppercase() }.takeIf { it.isNotBlank() }
    }
}
