// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

import org.json.JSONArray
import site.bhavishya.agent.utils.KVUtils

/**
 * Q177: standing instructions the user gives Momo ("ab se consent kam poochho", "YouTube ka mic use karo").
 * Session log: such messages got a paragraph starting "मैं समझा!" and were forgotten by the next task. Now the AI
 * saves them with the remember_rule tool, every task's prompt carries them, and Settings → My rules lists them.
 */
object MyRules {
    private const val KEY = "my_rules"
    private const val MAX = 30

    fun all(): List<String> = runCatching {
        val a = JSONArray(KVUtils.getString(KEY, "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    fun add(rule: String): Boolean {
        val r = rule.trim().take(200)
        if (r.isEmpty()) return false
        val list = all().filterNot { it.equals(r, ignoreCase = true) }.toMutableList()
        list.add(0, r)
        KVUtils.putString(KEY, JSONArray(list.take(MAX)).toString())
        site.bhavishya.agent.ui.momo.MomoEvents.emit(site.bhavishya.agent.ui.momo.MomoEvent.RuleSaved)
        return true
    }

    fun remove(rule: String) {
        KVUtils.putString(KEY, JSONArray(all().filterNot { it == rule }).toString())
    }

    fun promptSection(): String {
        val rules = all()
        if (rules.isEmpty()) return ""
        return buildString {
            append("\n## The user's standing rules (they set these; follow them in every task)\n")
            rules.forEach { append("- ").append(it).append('\n') }
        }
    }
}
