// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Intent
import android.net.Uri
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.XLog

/** Calling and messaging by name, shared by the make_call and send_message tools. */
object ContactActions {
    private const val TAG = "ContactActions"

    const val NO_CONTACTS =
        "Phone contacts cannot be read: the user was asked and did not give contacts access. Don't ask again or ask for a number. Open the Phone app, search " +
            "the name, offer the matches with ask_user, then tap the chosen one's call button."

    @JvmStatic
    fun sendWhatsApp(service: BhavishyaAccessibilityService, contact: String, message: String): ToolResult = guard {
        val chat = WhatsAppFinder.open(service, contact)
        WhatsAppUi.sendText(service, chat, message)
        ToolResult.success("Sent '$message' to $chat on WhatsApp.")
    }

    @JvmStatic
    fun callWhatsApp(video: Boolean, contact: String): ToolResult = guard {
        val service = BhavishyaAccessibilityService.getConnectedInstance(2_000)
            ?: throw ScriptedUi.Failed("Accessibility service is not running.")
        val chat = WhatsAppFinder.open(service, contact)
        val wanted = if (video) "Video call" else "Voice call"
        fun button(label: String) = ScriptedUi.items(service)
            .firstOrNull { it.label.equals(label, true) || it.label.startsWith("$label ", true) }
        var direct = ScriptedUi.waitFor(2_500) { button(wanted) }
        if (direct == null) {
            ScriptedUi.click(service, "Call button", 2_000) { it.equals("Call", true) || it.equals("Calls", true) }
            direct = ScriptedUi.waitFor(2_500) { button(wanted) }
        }
        val target = direct ?: throw ScriptedUi.Failed("The $wanted button was not found; the chat with $chat is open.")
        WhatsAppUi.requireChat(service, chat)
        if (!service.clickNode(target.node)) throw ScriptedUi.Failed("The $wanted button could not be tapped.")
        // Some versions ask once more before ringing.
        ScriptedUi.waitFor(1_500) { ScriptedUi.items(service).firstOrNull { it.label.equals("Call", true) } }
            ?.let { service.clickNode(it.node) }
        val ringing = ScriptedUi.waitFor(4_000) {
            if (ScriptedUi.items(service).any { callScreen.containsMatchIn(it.label) }) true else null
        }
        ToolResult.success(
            if (ringing != null) "WhatsApp ${wanted.lowercase()} to $chat started."
            else "The $wanted button for $chat was tapped; the call screen was not confirmed."
        )
    }

    @JvmStatic
    fun callPhone(contact: String): ToolResult = guard {
        when (val result = ContactResolver.resolveAsking(contact)) {
            is ContactResolver.Result.Found -> {
                ScriptedUi.start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(result.contact.number))))
                ToolResult.success("Dialer opened for ${result.contact.name}. The user taps Call.")
            }
            is ContactResolver.Result.Ambiguous -> ToolResult.error(
                "Not sure which contact \"$contact\" is: ${result.options.joinToString { it.name }}. Ask the user."
            )
            ContactResolver.Result.Missing ->
                ToolResult.error(if (ContactResolver.readable()) "No contact like \"$contact\"." else NO_CONTACTS)
        }
    }

    private val callScreen = Regex("end call|leave call|hang up|^calling|^ringing", RegexOption.IGNORE_CASE)

    private fun guard(block: () -> ToolResult): ToolResult = try {
        block()
    } catch (e: ScriptedUi.Failed) {
        XLog.w(TAG, "contact action failed")
        ToolResult.error(e.message ?: "Could not do it.")
    } catch (e: android.content.ActivityNotFoundException) {
        ToolResult.error("The app needed for this is not installed.")
    }
}
