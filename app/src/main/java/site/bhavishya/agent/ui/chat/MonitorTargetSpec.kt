// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.chat

data class MonitorTargetSpec(
    val label: String,
    val app: String,
    val tone: String = "Casual",
    /** More targets chosen together with [label]. */
    val others: List<String> = emptyList(),
    /** Tone per target name; a target without one uses [tone]. */
    val tones: Map<String, String> = emptyMap(),
    /** "Kab tak": wall-clock end of the auto-reply, 0 = always (Hamesha). */
    val untilMs: Long = 0L,
) {
    val displayLabel: String
        get() = "$label on $app"

    companion object {
        val supportedApps = listOf("WhatsApp", "Telegram", "Messages", "LINE", "WeChat")
    }
}

object MonitorTargetParser {
    fun fromTaskText(text: String): MonitorTargetSpec? {
        val app = extractApp(text)
        val label = extractLabel(text)
        if (label.isEmpty()) {
            return null
        }
        return MonitorTargetSpec(label = label, app = app)
    }

    private fun extractApp(text: String): String {
        val lower = text.lowercase()
        return when {
            Regex("""\bwhats\s*app\b""").containsMatchIn(lower) -> "WhatsApp"
            Regex("""\btelegram\b""").containsMatchIn(lower) -> "Telegram"
            Regex("""\bwe\s*chat\b""").containsMatchIn(lower) -> "WeChat"
            Regex("""\bline\b""").containsMatchIn(lower) -> "LINE"
            Regex("""\b(messages|google messages|sms)\b""").containsMatchIn(lower) -> "Messages"
            else -> "WhatsApp"
        }
    }

    private fun extractLabel(text: String): String {
        val lower = text.lowercase()
        var cleaned = lower
        val removeWords = listOf(
            "monitoring", "monitor", "auto-reply", "auto reply", "watching", "watch",
            "on whatsapp", "on telegram", "on messages", "on google messages", "on sms", "on wechat", "on line",
            "messages", "message", "'s", "'s", "for", "from",
            "please", "can you", "start", "enable", "begin", "help me",
        )
        for (word in removeWords) {
            cleaned = cleaned.replace(word, " ")
        }
        cleaned = cleaned.replace(Regex("\\s+"), " ").trim()
        return if (cleaned.isNotEmpty()) cleaned.replaceFirstChar { it.uppercase() } else ""
    }
}
