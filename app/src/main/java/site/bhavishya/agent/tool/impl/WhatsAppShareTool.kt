// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.XLog
import java.io.File

/** Sends an image or a message to up to five WhatsApp chats by opening each chat directly. */
class WhatsAppShareTool : BaseTool() {

    companion object {
        private const val TAG = "WhatsAppShareTool"
        private const val MAX_CONTACTS = 5
        private const val ASK_MS = 60_000L
        private const val YES = "Haan, post karo"
    }

    private val yes = Regex("^(haan|han|ha|yes|ok|okay|post|kar do|हाँ|हां|कर दो)", RegexOption.IGNORE_CASE)

    override fun getName() = "whatsapp_share"

    override fun getDisplayName() = "WhatsApp share"

    override fun getDescriptionEN() =
        "Share an image file (with optional caption) or one message on WhatsApp to 1-5 contacts in one step; opens each " +
            "chat directly, so never search or scroll for them by hand. to_status=true opens the share screen for the " +
            "user's status and asks them before posting. Doubtful names are shown to the user to choose. Only send what the user asked for."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("contacts", "string", "Contact names or numbers separated by commas; not needed for status", false),
        ToolParameter("image_path", "string", "Absolute path of the image to send, or last for the image just made", false),
        ToolParameter("message", "string", "Message text, or the caption for the image", false),
        ToolParameter("to_status", "boolean", "Put the image on WhatsApp status instead of sending to contacts", false)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val asked = optionalString(params, "image_path", "").trim()
        val path = if (asked.equals("last", ignoreCase = true)) RecentImage.current().orEmpty() else asked
        val message = optionalString(params, "message", "").trim()
        val image = if (path.isEmpty()) null else File(path).takeIf { WhatsAppUi.isImage(it) }
            ?: return ToolResult.error("image_path must be an existing image file.")

        if (optionalBoolean(params, "to_status", false)) {
            if (image == null) return ToolResult.error("A status needs image_path.")
            return try {
                status(image, message)
            } catch (e: ScriptedUi.Failed) {
                ToolResult.error(e.message ?: "Could not open the status share.")
            } catch (e: android.content.ActivityNotFoundException) {
                ToolResult.error("WhatsApp is not installed.")
            }
        }

        val names = optionalString(params, "contacts", "").split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (names.isEmpty()) return ToolResult.error("Give at least one contact.")
        if (names.size > MAX_CONTACTS) return ToolResult.error("At most $MAX_CONTACTS contacts at a time.")
        if (image == null && message.isEmpty()) return ToolResult.error("Give image_path or message.")

        val service = requireAccessibilityService() ?: return ToolResult.error("Accessibility service is not running")
        val sent = ArrayList<String>()
        val failed = ArrayList<String>()
        val uploads = ArrayList<Uri>()
        try {
            for (name in names) {
                // Each chat is found and verified before anything goes to it.
                var chat = name
                val problem = try {
                    chat = WhatsAppFinder.open(service, name)
                    deliver(service, chat, image, message, uploads)
                } catch (e: ScriptedUi.Failed) {
                    XLog.w(TAG, "one chat could not be opened")
                    e.message
                }
                if (problem == null) sent.add(chat) else failed.add("$name ($problem)")
            }
        } finally {
            if (uploads.isNotEmpty()) {
                // WhatsApp takes its own copy when sending; give it a moment first.
                if (sent.isNotEmpty()) runCatching { Thread.sleep(3_000) }
                uploads.forEach { WhatsAppUi.removeFromGallery(it) }
            }
        }
        if (image != null && sent.isNotEmpty()) RecentImage.delivered(image.absolutePath)
        val summary = buildString {
            if (sent.isNotEmpty()) append("Sent to: ${sent.joinToString()}. Do not send to them again. ")
            if (failed.isNotEmpty()) {
                append("Not confirmed as sent: ${failed.joinToString("; ")}. Follow what each failure says; ")
                append("then call whatsapp_share again" + keep(image) + ". Do not do it by hand.")
            }
        }.trim()
        return if (sent.isEmpty()) ToolResult.error(summary) else ToolResult.success(summary)
    }

    private fun keep(image: File?) =
        if (image == null) "" else " with image_path=${image.absolutePath} (do not create the image again)"

    /** Null when sent, otherwise what went wrong. */
    private fun deliver(
        service: BhavishyaAccessibilityService, chat: String, image: File?, message: String, uploads: MutableList<Uri>
    ): String? = try {
        if (image != null) {
            // Added just before attaching: the picker tile is recognised by its time.
            val addedAt = System.currentTimeMillis()
            uploads.add(WhatsAppUi.addToGallery(image, addedAt))
            WhatsAppUi.sendImage(service, chat, message, addedAt)
        } else {
            WhatsAppUi.sendText(service, chat, message)
        }
        ScriptedUi.pause(600)
        null
    } catch (e: ScriptedUi.Failed) {
        XLog.w(TAG, "one chat failed: ${e.message}")
        e.message
    }

    private fun status(image: File, caption: String): ToolResult {
        val context = BhavishyaApplication.instance
        val folder = File(context.cacheDir, "share").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val copy = File(folder, "status_${System.currentTimeMillis()}.${image.extension.ifEmpty { "jpg" }}")
        image.copyTo(copy, overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
        val intent = Intent(Intent.ACTION_SEND)
            .setPackage(WhatsAppUi.PACKAGE)
            .setType(WhatsAppUi.mimeOf(copy.extension))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (caption.isNotEmpty()) intent.putExtra(Intent.EXTRA_TEXT, caption)
        ScriptedUi.start(intent)
        val service = requireAccessibilityService()
        val picked = service != null && ScriptedUi.waitFor(5_000) {
            ScriptedUi.items(service).firstOrNull { it.label.equals("My status", true) }
        }?.let { service.clickNode(it.node) } == true
        if (!picked || service == null) {
            return ToolResult.success("WhatsApp share is open with the image. Stop here; the user picks My status and presses Send.")
        }
        val answer = FloatingCircleManager.askBlocking("Status post kar doon?", listOf(YES, "Nahi"), ASK_MS)
        if (answer == null || !yes.containsMatchIn(answer)) {
            return ToolResult.success("The image is ready for My status but was not posted. Stop here.")
        }
        // One Send on the share list and, on some versions, one more on the status preview.
        var taps = 0
        while (taps < 2) {
            val send = ScriptedUi.waitFor(if (taps == 0) 5_000 else 3_000) {
                if (service.getRootInActiveWindow()?.packageName?.toString() != WhatsAppUi.PACKAGE) null
                else ScriptedUi.items(service).firstOrNull { it.label.equals("Send", true) }
            } ?: break
            if (!service.clickNode(send.node)) break
            taps++
            ScriptedUi.pause(1_200)
        }
        if (taps == 0) return ToolResult.error("The Send button was not found; the user has to press it.")
        RecentImage.delivered(image.absolutePath)
        return ToolResult.success("Send was tapped for My status. Do not repeat it.")
    }
}
