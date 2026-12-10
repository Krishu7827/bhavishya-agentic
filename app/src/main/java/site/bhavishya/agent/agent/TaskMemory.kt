// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

import android.os.SystemClock
import site.bhavishya.agent.utils.XLog

/**
 * The last task, for 15 minutes (v4, Q127): what was asked, how it ended, and the people, apps and
 * chats its tools touched. The next request gets a short summary in the system prompt, so
 * "usko bhi bhejo", "same person", "phir se bhejo" or "wahi app" mean what the user means — with no
 * extra AI call. Nothing is stored on disk; it is gone after 15 minutes or a restart.
 *
 * Generic on purpose: it reads the usual parameter names of any tool (contact/contacts/name/to,
 * app/package_name, chat), never app-specific code.
 */
object TaskMemory {
    private const val TAG = "TaskMemory"
    private const val TTL_MS = 15 * 60_000L
    private const val MAX_RESULT = 220

    private class Last(val task: String, val result: String, val ok: Boolean, val people: List<String>, val apps: List<String>, val at: Long)

    @Volatile private var last: Last? = null

    // The running task
    @Volatile private var task = ""
    private val people = LinkedHashSet<String>()
    private val apps = LinkedHashSet<String>()

    private val PERSON_KEYS = setOf("contact", "contacts", "contact_name", "name", "to", "recipient", "recipients", "person", "chat", "chat_name", "number", "phone")
    private val APP_KEYS = setOf("app", "app_name", "package_name", "package", "target_app")
    private val PAIR = Regex("([a-z_]+)=([^,{}]+)")

    @Synchronized
    fun begin(request: String) {
        // The summary of the task before must survive into this one; only the running fields reset.
        task = request.trim().take(300)
        people.clear()
        apps.clear()
    }

    /** A tool finished; [params] is its parameter map as text ("{contacts=Rahul, message=hi}"). */
    @Synchronized
    fun noteTool(tool: String, params: String, ok: Boolean) {
        if (!ok || params.isBlank()) return
        PAIR.findAll(params).forEach { m ->
            val key = m.groupValues[1].lowercase()
            val value = m.groupValues[2].trim()
            if (value.isEmpty() || value.length > 60 || value.equals("null", true)) return@forEach
            when (key) {
                in PERSON_KEYS -> value.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { people.add(it) }
                in APP_KEYS -> apps.add(value)
            }
        }
        if (tool.startsWith("whatsapp")) apps.add("WhatsApp")
    }

    @Synchronized
    fun end(result: String, ok: Boolean) {
        if (task.isBlank()) return
        last = Last(task, result.trim().replace(Regex("\\s+"), " ").take(MAX_RESULT), ok, people.toList().take(5), apps.toList().take(3), SystemClock.elapsedRealtime())
        XLog.d(TAG, "remembered the last task (${people.size} people, ${apps.size} apps)")
        task = ""
    }

    /** The prompt lines for [request], or "" when there is no recent task (or it is the same one still running). */
    fun promptSection(request: String): String {
        val l = last ?: return ""
        val age = SystemClock.elapsedRealtime() - l.at
        if (age > TTL_MS) { last = null; return "" }
        if (l.task == request.trim().take(300)) return ""
        val minutes = (age / 60_000L).coerceAtLeast(0)
        return buildString {
            append("\n\n## The task just before this one (${if (minutes == 0L) "under a minute" else "$minutes min"} ago)\n")
            append("Asked: \"${l.task}\". ${if (l.ok) "Result" else "It failed"}: \"${l.result}\".\n")
            if (l.people.isNotEmpty()) append("People in it: ${l.people.joinToString()}.\n")
            if (l.apps.isNotEmpty()) append("Apps in it: ${l.apps.joinToString()}.\n")
            append("If the new request says \"usko\", \"unko\", \"same person\", \"wahi\", \"phir se\", \"again\" or leaves out who/which app, ")
            append("it means these. If a name could match more than one contact, ask with ask_user and never guess.\n")
        }
    }
}
