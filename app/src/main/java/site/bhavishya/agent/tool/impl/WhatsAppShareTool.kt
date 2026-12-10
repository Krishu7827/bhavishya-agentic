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
import site.bhavishya.agent.ui.chat.ChatFiles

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
        "Share any file (photo, PDF, document, zip — file_path) or an image (image_path) with an optional caption, or one " +
            "message, on WhatsApp to 1-5 contacts in one step; opens each " +
            "chat directly, so never search or scroll for them by hand. to_status=true opens the share screen for the " +
            "user's status and asks them before posting. Doubtful names are shown to the user to choose. Only send what the user asked for."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("contacts", "string", "Contact names or numbers separated by commas; not needed for status", false),
        ToolParameter("image_path", "string", "Absolute path of the image to send, or last for the image just made", false),
        ToolParameter("file_path", "string", "Absolute path of any file to send (PDF, document, zip, photo)", false),
        ToolParameter("message", "string", "Message text, or the caption for the image", false),
        ToolParameter("to_status", "boolean", "Put the image on WhatsApp status instead of sending to contacts", false)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        // Q146: any file, in one step. Photos keep the gallery route below; other files go through WhatsApp's own share.
        val anyFile = optionalString(params, "file_path", "").trim()
        val toStatus = optionalBoolean(params, "to_status", false)
        if (anyFile.isNotEmpty() && !anyFile.equals("last", true)) {
            val f = File(anyFile)
            if (!f.isFile) return ToolResult.error("file_path must be an existing file.")
            if (!WhatsAppUi.isImage(f) || !toStatus) return sendFile(f, params)
        }
        val asked = optionalString(params, "image_path", "").trim().ifEmpty { anyFile }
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
        // Q209: photos go through Android's share straight into the chat, like any file — no gallery-tile guessing,
        // so it works the same in Hindi WhatsApp and with any clock format.
        if (image != null) return sendFile(image, params)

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
        if (image != null && sent.isNotEmpty()) {
            RecentImage.delivered(image.absolutePath)
            // Q140: Bhavishya keeps a copy of what it sent, with who it went to.
            ChatFiles.keep(image.absolutePath, ChatFiles.Source.Sent, sentNote(sent))
        }
        val summary = buildString {
            if (sent.isNotEmpty()) append("Sent to: ${sent.joinToString()}. Do not send to them again. ")
            if (failed.isNotEmpty()) {
                append("Not confirmed as sent: ${failed.joinToString("; ")}. Follow what each failure says; ")
                append("then call whatsapp_share again" + keep(image) + ". Do not do it by hand.")
            }
        }.trim()
        return if (sent.isEmpty()) ToolResult.error(summary) else ToolResult.success(summary)
    }

    private fun sentNote(to: List<String>) =
        site.bhavishya.agent.BhavishyaApplication.instance.getString(site.bhavishya.agent.R.string.files_note_sent, to.joinToString(", "), "WhatsApp")

    /**
     * Any file, photos included (Q146, Q209), with the message as its caption. A saved number opens that chat's
     * preview straight away (WhatsApp's "jid" share); otherwise WhatsApp's own "Send to…" screen → search → the
     * contact → Send. Each chat is verified by its title after sending.
     */
    private fun sendFile(file: File, params: Map<String, Any>): ToolResult {
        val names = optionalString(params, "contacts", "").split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (names.isEmpty()) return ToolResult.error("Give at least one contact.")
        if (names.size > MAX_CONTACTS) return ToolResult.error("At most $MAX_CONTACTS contacts at a time.")
        val service = requireAccessibilityService() ?: return ToolResult.error("Accessibility service is not running")
        val ctx = site.bhavishya.agent.BhavishyaApplication.instance
        val kept = ChatFiles.keep(file.absolutePath, ChatFiles.Source.Sent) ?: file
        val caption = optionalString(params, "message", "").trim()
        val sent = ArrayList<String>()
        val failed = ArrayList<String>()
        for (name in names) {
            val problem = try {
                fun share() = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType(ChatFiles.mimeOf(kept))
                    .putExtra(android.content.Intent.EXTRA_STREAM, ChatFiles.uri(ctx, kept))
                    .setPackage(WhatsAppUi.PACKAGE)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .also { if (caption.isNotEmpty()) it.putExtra(android.content.Intent.EXTRA_TEXT, caption) }
                if (!sendToNumber(service, share(), name)) {
                    ScriptedUi.start(share())
                    pickInShareScreen(service, name)
                }
                null
            } catch (e: ScriptedUi.Failed) {
                e.message
            } catch (e: android.content.ActivityNotFoundException) {
                "WhatsApp is not installed."
            }
            if (problem == null) sent.add(name) else failed.add("$name ($problem)")
        }
        if (sent.isNotEmpty()) {
            ChatFiles.addNote(kept, sentNote(sent))
            if (WhatsAppUi.isImage(file)) RecentImage.delivered(file.absolutePath)
        }
        val summary = buildString {
            if (sent.isNotEmpty()) append("Sent ${ChatFiles.shownName(kept)} to: ${sent.joinToString()}. Do not send it again. ")
            if (failed.isNotEmpty()) append("Not confirmed: ${failed.joinToString("; ")}. WhatsApp's share screen may still be open: pick the contact there and tap Send.")
        }.trim()
        return if (sent.isEmpty()) ToolResult.error(summary) else ToolResult.success(summary)
    }

    /** WhatsApp's Send button in any language (label, or its view id). Plain string checks: \\b is unreliable for Hindi. */
    private val sendWords = setOf("send", "भेजें", "भेजो", "bhejo", "bhejein")
    private fun isSend(item: ScriptedUi.Item): Boolean {
        val l = item.label.trim().lowercase()
        return l in sendWords || l.startsWith("send ") ||
            item.node.viewIdResourceName.orEmpty().let { it.endsWith("/send") || it.endsWith("send_btn") }
    }

    /**
     * Fast path for a saved number: WhatsApp opens that chat's preview directly ("jid"), we tap Send and check the
     * chat. False when the number is unknown or the preview didn't come up (then the "Send to" screen is used).
     */
    private fun sendToNumber(service: site.bhavishya.agent.service.BhavishyaAccessibilityService,
                             share: android.content.Intent, name: String): Boolean {
        val contact = (ContactResolver.takeIf { it.readable() }?.resolve(name) as? ContactResolver.Result.Found)?.contact
            ?: return false
        val digits = ContactResolver.international(contact.number) ?: return false
        ScriptedUi.start(share.putExtra("jid", "$digits@s.whatsapp.net"))
        val send = ScriptedUi.waitFor(6_000) {
            if (service.getRootInActiveWindow()?.packageName?.toString() != WhatsAppUi.PACKAGE) null
            else ScriptedUi.items(service).filter { isSend(it) }.maxByOrNull { it.bounds.bottom }
        } ?: return false
        if (!service.clickNode(send.node)) return false
        // Send was tapped: from here never fall back to the share screen, or it could go twice.
        if (ScriptedUi.waitFor(6_000) {
                if (WhatsAppUi.inChat(service, contact.name) || WhatsAppUi.inChat(service, name)) true else null
            } == null
        ) throw ScriptedUi.Failed("Send was tapped in ${contact.name}'s chat but the chat was not confirmed; check it before sending again.")
        return true
    }

    /** WhatsApp "Send to…": search → the one matching contact → Send (→ confirm "Send" if asked). */
    private fun pickInShareScreen(service: site.bhavishya.agent.service.BhavishyaAccessibilityService, name: String) {
        // The search button by its label in English or Hindi, or by its view id.
        val search = ScriptedUi.waitFor(8_000) {
            ScriptedUi.items(service).firstOrNull {
                val l = it.label.trim()
                l.equals("Search", true) || l.equals("Search…", true) || l == "खोजें" || l == "सर्च करें" ||
                    it.node.viewIdResourceName.orEmpty().endsWith("/menuitem_search")
            }
        } ?: throw ScriptedUi.Failed("WhatsApp's share screen did not open.")
        if (!service.clickNode(search.node)) throw ScriptedUi.Failed("Could not open search in WhatsApp's share screen.")
        val box = ScriptedUi.waitFor(4_000) { ScriptedUi.editables(service).firstOrNull() } ?: throw ScriptedUi.Failed("The search box did not open.")
        // "Momo Testing Group" → "Momo Testing", like the chat search (WhatsAppFinder.clean).
        val query = WhatsAppFinder.clean(name)
        if (!service.setNodeText(box, query)) throw ScriptedUi.Failed("Could not type the name.")
        ScriptedUi.pause(900)
        val boxBottom = ScriptedUi.bottomOf(box)
        val rows = ScriptedUi.waitFor(4_000) {
            ScriptedUi.items(service).filter { it.bounds.top > boxBottom && it.label.contains(query, ignoreCase = true) && it.label.length < 80 }
                .distinctBy { it.label.lowercase() }.takeIf { it.isNotEmpty() }
        } ?: throw ScriptedUi.Failed("No contact named $name in WhatsApp.")
        val exact = rows.filter { it.label.equals(name, true) || it.label.equals(query, true) }
        val pick = when {
            exact.size == 1 -> exact[0]
            rows.size == 1 -> rows[0]
            else -> throw ScriptedUi.Failed("More than one contact matches $name (${rows.take(4).joinToString { it.label }}). Ask the user which one.")
        }
        if (!service.clickNode(pick.node)) throw ScriptedUi.Failed("Could not select $name.")
        ScriptedUi.pause(500)
        val first = ScriptedUi.waitFor(6_000) { ScriptedUi.items(service).firstOrNull { isSend(it) } }
            ?: throw ScriptedUi.Failed("WhatsApp's Send button was not found.")
        if (!service.clickNode(first.node)) throw ScriptedUi.Failed("Could not tap Send.")
        ScriptedUi.pause(600)
        // Some versions ask "Send to X?" or show a preview with its own Send.
        repeat(2) {
            if (WhatsAppUi.inChat(service, pick.label) || WhatsAppUi.inChat(service, name)) return@repeat
            val more = ScriptedUi.waitFor(2_500) { ScriptedUi.items(service).firstOrNull { isSend(it) } }
            if (more != null) { service.clickNode(more.node); ScriptedUi.pause(600) }
        }
        if (ScriptedUi.waitFor(6_000) { if (WhatsAppUi.inChat(service, pick.label) || WhatsAppUi.inChat(service, name)) true else null } == null) {
            throw ScriptedUi.Failed("The file was not confirmed as sent to $name.")
        }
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
