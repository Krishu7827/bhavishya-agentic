// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.labs

import site.bhavishya.agent.R
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog

/**
 * Labs (Settings → Tools → Labs), all OFF by default. With everything off the app behaves exactly
 * as before; these switches let the team try the stricter flow before making it the default.
 *
 *  - [alwaysAsk]: send_message / send_file / make_call show a Momo approval card in the notch first.
 *  - [autopilot]: that card offers "aage se mat poochna" — approved contacts skip the card later.
 *  - [undo]: auto-replies wait 5 s with an Undo button before they are sent.
 */
object Labs {
    private const val TAG = "Labs"
    private const val KEY_ALWAYS_ASK = "LABS_ALWAYS_ASK"
    private const val KEY_AUTOPILOT = "LABS_AUTOPILOT"
    private const val KEY_UNDO = "LABS_UNDO"
    private const val KEY_AUTOPILOT_CONTACTS = "LABS_AUTOPILOT_CONTACTS"

    // Card buttons, in the app's language. The answer is checked here, never by the agent.
    private val YES get() = t(R.string.labs_yes)
    private val YES_ALWAYS get() = t(R.string.labs_yes_always)
    private val NO get() = t(R.string.labs_no)
    private const val ASK_MS = 3 * 60_000L
    private const val UNDO_MS = 5_000L
    val UNDO: String get() = t(R.string.common_undo)

    private fun t(id: Int, vararg args: Any): String =
        site.bhavishya.agent.ui.momo.MomoLocale.text(site.bhavishya.agent.BhavishyaApplication.instance, id, *args)

    /** Tools that act for the user in the outside world. */
    private val GATED = setOf("send_message", "send_file", "make_call")

    private fun flag(key: String) = runCatching { KVUtils.getString(key, "0") == "1" }.getOrDefault(false)
    private fun setFlag(key: String, on: Boolean) { KVUtils.putString(key, if (on) "1" else "0") }

    @JvmStatic fun alwaysAsk(): Boolean = flag(KEY_ALWAYS_ASK)
    @JvmStatic fun autopilot(): Boolean = flag(KEY_AUTOPILOT)
    @JvmStatic fun undo(): Boolean = flag(KEY_UNDO)
    fun setAlwaysAsk(on: Boolean) = setFlag(KEY_ALWAYS_ASK, on).also { XLog.i(TAG, "alwaysAsk=$on") }
    fun setAutopilot(on: Boolean) = setFlag(KEY_AUTOPILOT, on).also { XLog.i(TAG, "autopilot=$on") }
    fun setUndo(on: Boolean) = setFlag(KEY_UNDO, on).also { XLog.i(TAG, "undo=$on") }

    private fun autopilotContacts(): Set<String> =
        KVUtils.getString(KEY_AUTOPILOT_CONTACTS, "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun addAutopilotContact(contact: String) {
        val all = autopilotContacts() + contact.trim().lowercase()
        KVUtils.putString(KEY_AUTOPILOT_CONTACTS, all.joinToString("\n"))
        XLog.i(TAG, "autopilot contact added: $contact")
    }

    /**
     * Called by ToolRegistry before a tool runs. Returns null to go ahead, or an error result
     * when the user said no (or didn't answer). Does nothing unless [alwaysAsk] is on.
     */
    fun gate(toolName: String, params: Map<String, Any>): ToolResult? {
        if (!alwaysAsk() || toolName !in GATED) return null
        val contact = (params["contact"] as? String)?.trim().orEmpty()
        if (autopilot() && contact.isNotEmpty() && contact.lowercase() in autopilotContacts()) {
            XLog.i(TAG, "gate skipped by autopilot: $toolName → $contact")
            return null
        }
        val who = contact.ifEmpty { "?" }
        val question = when (toolName) {
            "send_message" -> t(R.string.labs_confirm_msg, who, (params["message"] as? String).orEmpty().take(120))
            "make_call" -> t(R.string.labs_confirm_call, who)
            else -> t(R.string.labs_confirm_file, (params["file_path"] as? String).orEmpty().substringAfterLast('/'))
        }
        val yes = YES
        val yesAlways = YES_ALWAYS
        val options = buildList {
            add(yes)
            if (autopilot() && contact.isNotEmpty() && toolName == "send_message") add(yesAlways)
            add(NO)
        }
        val answer = FloatingCircleManager.askBlocking(question, options, ASK_MS)?.trim()
        XLog.i(TAG, "gate $toolName → answer=$answer")
        return when (answer) {
            yes -> null
            yesAlways -> { addAutopilotContact(contact); null }
            else -> ToolResult.error("The user did not approve this action (${answer ?: "no answer"}). Do not retry it; tell the user it was not done and finish.")
        }
    }

    /**
     * Auto-reply Undo window. Returns true if the user tapped Undo (don't send).
     * Off unless [undo] is on.
     */
    @JvmStatic
    fun undoAutoReply(contact: String, reply: String): Boolean {
        if (!undo()) return false
        val undo = UNDO
        val answer = FloatingCircleManager.askBlocking(t(R.string.labs_undo_toast, contact, reply.take(80)), listOf(undo), UNDO_MS)
        val undone = answer?.trim() == undo
        XLog.i(TAG, "auto-reply undo window: contact=$contact undone=$undone")
        return undone
    }
}
