// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.service.AutoReplyManager
import site.bhavishya.agent.utils.XLog

/**
 * "Auto-reply on for Rahul" by voice used to save the spoken word as the contact, which then never
 * matched the chat ("Rahul Sharma"). This finds the real chat/contact name: from the app's recent
 * chats first, then saved contacts. One clear match is used; several are offered to the user as
 * choices (tap or say it); none keeps the name as said.
 */
object AutoReplyContactPicker {
    private const val TAG = "AutoReplyPicker"
    private const val ASK_MS = 60_000L
    private const val NONE = "Koi nahi"

    /**
     * True when the last [pick] kept the name as said without checking it anywhere (no match in recent chats and the
     * user did not give contacts access), so the tool can tell the AI it may not match the chat.
     */
    @JvmStatic
    @Volatile
    var lastUnverified = false
        private set

    private fun rank(wanted: String, app: String): List<Triple<String, Int, Boolean>> {
        val recent = runCatching { AutoReplyManager.getInstance().recentSendersForApp(app) }.getOrDefault(emptyList())
        val saved = runCatching { ContactResolver.names() }.getOrDefault(emptyList())
        XLog.i(TAG, "'$wanted': recent=${recent.size}, saved=${saved.size}")
        return (recent.map { it to true } + saved.map { it to false })
            .distinctBy { it.first.lowercase() }
            .mapNotNull { (name, isRecent) -> ContactResolver.score(name, wanted)?.let { Triple(name, it, isRecent) } }
            // Better match first; between equals, a chat seen in the app wins.
            .sortedWith(compareBy({ it.second }, { if (it.third) 0 else 1 }))
    }

    /** Blocking (agent thread). Returns the name to monitor, or null when the user said none. */
    @JvmStatic
    fun pick(query: String, app: String): String? {
        lastUnverified = false
        val wanted = query.trim()
        val lower = wanted.lowercase()
        if (wanted.isEmpty() || lower.startsWith("unknown") || lower.startsWith("unsaved")) return wanted
        var ranked = rank(wanted, app)
        // Not in recent chats, and contacts can't be read: ask for contacts once, then look again (Q210).
        // Groups and recent chats never need this — they match above without contacts.
        if (ranked.isEmpty() && !ContactResolver.readable()) {
            if (site.bhavishya.agent.tool.ToolAccess.askFor(site.bhavishya.agent.tool.ToolAccess.Need.Contacts, "auto_reply")) {
                ranked = rank(wanted, app)
            } else {
                lastUnverified = true
            }
        }
        XLog.i(TAG, "'$wanted' → ${ranked.size} candidates")
        if (ranked.isEmpty()) return wanted
        val exact = ranked.filter { it.second == 0 }
        if (exact.size == 1) return exact[0].first
        if (ranked.size == 1) return ranked[0].first
        val options = ranked.take(3).map { it.first }
        val answer = FloatingCircleManager.askBlocking("\"$wanted\" — kiske liye auto-reply?", options + NONE, ASK_MS)?.trim()
            ?: return options.first()
        if (answer.equals(NONE, ignoreCase = true)) return null
        options.firstOrNull { it.equals(answer, ignoreCase = true) }?.let { return it }
        // Said a different name: best match for that, else as said.
        return ranked.firstOrNull { ContactResolver.score(it.first, answer) != null }?.first ?: answer
    }
}
