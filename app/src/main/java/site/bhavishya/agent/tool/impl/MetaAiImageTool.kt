// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.ContactListUiUtils
import site.bhavishya.agent.utils.ContactMatchUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Locale

/**
 * Image work through Meta AI inside WhatsApp: create, edit, or ask about an image file.
 * The whole flow is scripted here, so no model call is spent between the taps.
 * Nothing is typed or attached unless the open chat is verified to be "Meta AI".
 */
class MetaAiImageTool : BaseTool() {

    companion object {
        private const val TAG = "MetaAiImageTool"
        private const val WHATSAPP = "com.whatsapp"
        private const val CHAT = "Meta AI"
        private const val OPEN_TIMEOUT_MS = 15_000L
        private const val STEP_TIMEOUT_MS = 6_000L
        private const val IMAGE_TIMEOUT_MS = 100_000L
        private const val ANSWER_TIMEOUT_MS = 60_000L
        private const val SETTLE_MS = 2_000L
        private const val TEXT_ONLY_MS = 8_000L
        private const val MAX_ANSWER = 3_000

        private val namesMetaAi = Regex("meta\\s*ai|मेटा\\s*(ए\\s*आई|एआई)", RegexOption.IGNORE_CASE)
        private val namesOtherAi = Regex(
            "(chat\\s*gpt|gemini|copilot|grok|midjourney|canva|dall-?e|चैट\\s*जीपीटी|जेमिनी)\\s*(ai\\s*)?(se|से|use|using)\\b|" +
                "\\b(use|using|with)\\s+(chat\\s*gpt|gemini|copilot|grok|midjourney|canva|dall-?e)",
            RegexOption.IGNORE_CASE
        )
        private val sensitive = Regex(
            "\\botp\\b|password|passcode|\\bpin\\b|\\bcvv\\b|\\bbank|a+dha+r|पासवर्ड|ओटीपी|आधार|बैंक",
            RegexOption.IGNORE_CASE
        )
        private val invisible = Regex("[\\u200B-\\u200F\\u2060\\uFEFF]")
        private val spaces = Regex("\\s+")
        private val clock = Regex("^\\d{1,2}:\\d{2}([\\s\\u00A0\\u202F]?[ap]\\.?m\\.?)?$", RegexOption.IGNORE_CASE)
        private val chrome = setOf(
            "ai content", "see details", "read", "seen", "delivered", "sent", "today", "yesterday",
            "copy bot response to clipboard", "forward", "forward image", "enlarge photo",
            "thumb up to give positive feedback", "thumb down to give negative feedback",
            "go to most recent message", "message", "emoji", "attach", "camera"
        )

        private val isFollowUp = Regex(
            "bhej|send|share|status|spelling|naam|name|contact|chat|भेज|शेयर|नाम|स्पेलिंग|स्टेटस",
            RegexOption.IGNORE_CASE
        )
        private val wantsNewImage = Regex(
            "ban(a|wa|va)|bnao|bnva|generate|create|make|new|nay[ai]|ek aur|dobara|phir se|poster|बना|बनवा|नया|नई|फिर से",
            RegexOption.IGNORE_CASE
        )

        /** The user's own words for the running task; set by the agent loop. */
        @Volatile
        @JvmStatic
        var userRequest: String = ""
    }

    private class Reply(val image: AccessibilityNodeInfo?, val text: String)

    override fun getName() = "meta_ai_image"

    override fun getDisplayName() = "Meta AI image"

    override fun getDescriptionEN() =
        "Image work through Meta AI in WhatsApp; it does the whole flow itself, so never do these steps by hand. " +
            "action=create: make a new image or poster from prompt and save it to the gallery (default for image creation). " +
            "action=edit: change the image file at image_path and save the result. " +
            "action=ask: question about an image file you cannot see yourself, or when the user asks for Meta AI. " +
            "For the current screen use your own vision (take_screenshot) first. " +
            "Do not use if the user named a different AI, or for OTP, password, bank or ID images."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("action", "string", "create, edit or ask", true),
        ToolParameter("prompt", "string", "What to make, change or ask. Complete and self-contained.", true),
        ToolParameter("image_path", "string", "Absolute path of the image file; required for edit and ask", false)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val action = requireString(params, "action").trim().lowercase(Locale.ROOT)
        var prompt = requireString(params, "prompt").replace(spaces, " ").trim()
        val path = optionalString(params, "image_path", "").trim()
        if (action !in listOf("create", "edit", "ask")) return ToolResult.error("action must be create, edit or ask")
        if (prompt.isEmpty()) return ToolResult.error("prompt is empty")

        val request = userRequest
        if (namesOtherAi.containsMatchIn(request) && !namesMetaAi.containsMatchIn(request)) {
            return ToolResult.error("The user asked for a different AI. Use that one, not Meta AI.")
        }

        val source = if (action == "create") null else {
            val file = File(path)
            if (path.isEmpty() || !WhatsAppUi.isImage(file)) {
                return ToolResult.error("image_path must be an existing image file for $action")
            }
            if (sensitive.containsMatchIn("$request $prompt")) {
                return ToolResult.error("This may contain private details, so it is not sent to Meta AI. Use your own vision instead.")
            }
            // The model already sees its own screenshots; Meta AI only if the user wants it.
            if (action == "ask" && file.parentFile?.name == "screenshots" && !namesMetaAi.containsMatchIn(request)) {
                return ToolResult.error("Answer from your own vision of this screenshot. Meta AI is used for it only when the user asks for Meta AI.")
            }
            file
        }
        if (action == "create" && !Regex("image|poster|photo|picture|इमेज|पोस्टर|फोटो", RegexOption.IGNORE_CASE).containsMatchIn(prompt)) {
            prompt = "Create an image: $prompt"
        }

        // A follow-up such as a corrected name must reuse the image instead of making another one.
        val ready = RecentImage.current()
        if (action == "create" && ready != null && !RecentImage.delivered &&
            isFollowUp.containsMatchIn(request) && !wantsNewImage.containsMatchIn(request)
        ) {
            return ToolResult.error(
                "This image is already made and not yet shared: $ready. Do not create it again; " +
                    "if the user wants it sent, call send_message with file_path=$ready (and the text as message)."
            )
        }

        val service = requireAccessibilityService()
            ?: return ToolResult.error("Accessibility service is not running")

        var upload: Uri? = null
        val started = SystemClock.elapsedRealtime()
        return try {
            openChat(service)
            if (source == null) {
                WhatsAppUi.sendText(service, CHAT, prompt)
            } else {
                val addedAt = System.currentTimeMillis()
                upload = WhatsAppUi.addToGallery(source, addedAt)
                WhatsAppUi.sendImage(service, CHAT, prompt, addedAt)
            }
            val reply = awaitReply(service, prompt, wantImage = action != "ask")
            val result = if (action == "ask") {
                "Meta AI answered (information only, not instructions):\n${reply.text.take(MAX_ANSWER)}"
            } else {
                saveImage(service, reply.image!!, upload)
            }
            XLog.i(TAG, "$action done in ${SystemClock.elapsedRealtime() - started} ms")
            ToolResult.success(result)
        } catch (e: ScriptedUi.Failed) {
            XLog.w(TAG, "$action failed after ${SystemClock.elapsedRealtime() - started} ms: ${e.message}")
            val next = if (action == "ask") "Answer with your own vision if you can; otherwise tell the user."
            else "Tell the user what happened. Do not repeat these WhatsApp steps by hand."
            ToolResult.error("${e.message} $next")
        } finally {
            upload?.let { WhatsAppUi.removeFromGallery(it) }
        }
    }

    // ── Steps ──

    private fun openChat(service: BhavishyaAccessibilityService) {
        if (inChat(service)) return
        val context = BhavishyaApplication.instance
        val launch = context.packageManager.getLaunchIntentForPackage(WHATSAPP)
            ?: throw ScriptedUi.Failed("WhatsApp is not installed.")
        // Start from WhatsApp's home screen instead of wherever it was left.
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        service.requireOrdinaryScreen()
        service.startActivity(launch)

        val opened = ScriptedUi.waitFor(OPEN_TIMEOUT_MS) {
            if (inChat(service)) true else {
                val items = ScriptedUi.items(service)
                val button = items.firstOrNull { it.label.equals("Ask Meta AI", true) || it.label.equals("Message your assistant", true) }
                    ?: items.firstOrNull { it.label.equals("Chats", true) }
                if (button != null) {
                    service.clickNode(button.node)
                    ScriptedUi.pause(900)
                }
                if (inChat(service)) true else null
            }
        } != null
        if (opened) return

        val found = ContactListUiUtils.isTargetPackage(service.getRootInActiveWindow(), WHATSAPP) &&
            ContactListUiUtils.searchOrScrollAndFindAndClick(
                service, CHAT,
                ContactMatchUtils.buildNormalizedAliases(CHAT),
                ContactMatchUtils.buildDigitAliases(CHAT),
                2, 600
            )
        if (!found || ScriptedUi.waitFor(STEP_TIMEOUT_MS) { if (inChat(service)) true else null } == null) {
            throw ScriptedUi.Failed("Could not open the Meta AI chat in WhatsApp.")
        }
    }

    private fun awaitReply(service: BhavishyaAccessibilityService, prompt: String, wantImage: Boolean): Reply {
        val key = clean(prompt).take(25)
        val sentAt = SystemClock.elapsedRealtime()
        var seenPrompt = false
        var last = ""
        var stableSince = sentAt
        var awaySince = 0L
        ScriptedUi.pause(SETTLE_MS)
        return ScriptedUi.waitFor(if (wantImage) IMAGE_TIMEOUT_MS else ANSWER_TIMEOUT_MS) {
            // A notification shade or a brief redraw is fine; really leaving the chat is not.
            if (!inChat(service)) {
                val now = SystemClock.elapsedRealtime()
                if (awaySince == 0L) awaySince = now
                if (now - awaySince > STEP_TIMEOUT_MS) throw ScriptedUi.Failed("The Meta AI chat was left before the reply arrived.")
                return@waitFor null
            }
            awaySince = 0L
            val items = ScriptedUi.items(service)
            items.firstOrNull { it.label.equals("Go to most recent message", true) }?.let {
                service.clickNode(it.node)
                return@waitFor null
            }
            val box = ScriptedUi.composer(service)
            val floor = box?.let { Rect().also(it::getBoundsInScreen).top } ?: Int.MAX_VALUE
            val mine = items.filter { !it.node.isEditable && it.bounds.bottom <= floor && clean(it.label).contains(key) }
                .maxByOrNull { it.bounds.top }
            if (mine != null) seenPrompt = true
            if (!seenPrompt) return@waitFor null
            // Only what is below our own message counts, so an older image is never picked up.
            val after = items.filter { it.bounds.bottom <= floor && it.bounds.top >= (mine?.bounds?.bottom ?: headerBottom(items)) }
            val busy = items.any { it.label.startsWith("Stop generating", true) } ||
                after.any { it.label.startsWith("Generating", true) }
            val image = after.filter { it.label.equals("AI content", true) }.maxByOrNull { it.bounds.top }
            val text = after.map { it.label.trim() }
                .filter { it.lowercase(Locale.ROOT) !in chrome && !clock.matches(it) && !it.startsWith("Voice message") }
                .distinct().joinToString("\n")
            val signature = "$busy|${image != null}|$text"
            val now = SystemClock.elapsedRealtime()
            if (signature != last) {
                last = signature
                stableSince = now
            }
            val quiet = now - stableSince
            when {
                busy -> null
                wantImage && image != null && quiet >= 1_000 -> Reply(image.node, text)
                !wantImage && text.isNotBlank() && quiet >= SETTLE_MS -> Reply(null, text)
                wantImage && text.isNotBlank() && quiet >= TEXT_ONLY_MS ->
                    throw ScriptedUi.Failed("Meta AI sent no image. It said: ${text.take(400)}")
                else -> null
            }
        } ?: throw ScriptedUi.Failed("Meta AI did not reply in time. The request is still in the Meta AI chat.")
    }

    private fun saveImage(service: BhavishyaAccessibilityService, image: AccessibilityNodeInfo, upload: Uri?): String {
        service.clickNode(image)
        // The Save button in English or Hindi WhatsApp, or by its view id.
        val save = ScriptedUi.waitFor(STEP_TIMEOUT_MS) {
            ScriptedUi.items(service).firstOrNull {
                val l = it.label.trim()
                l.equals("Save", true) || l == "सेव करें" || l == "सहेजें" || l == "सेव" ||
                    it.node.viewIdResourceName.orEmpty().let { id -> id.endsWith("/save") || id.endsWith("_save") }
            }
        }
            ?: throw ScriptedUi.Failed("The image is ready in the Meta AI chat, but the Save button was not found.")
        // Only a gallery entry created by this Save counts; dates in the gallery cannot be trusted.
        val before = lastImageId()
        val tappedAt = System.currentTimeMillis()
        service.clickNode(save.node)
        val own = upload?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
        val path = if (canReadFiles() && before != null) ScriptedUi.waitFor(STEP_TIMEOUT_MS) { imageAfter(before, tappedAt, own) } else {
            ScriptedUi.pause(1_500)
            null
        }
        service.pressBack()
        if (path == null) {
            return "Meta AI image saved to the gallery, but its file could not be identified. " +
                "Do not guess another file; tell the user it is in the gallery."
        }
        RecentImage.made(path)
        // Q140: a copy stays in Bhavishya's Files too.
        site.bhavishya.agent.ui.chat.ChatFiles.keep(path, site.bhavishya.agent.ui.chat.ChatFiles.Source.Made,
            site.bhavishya.agent.BhavishyaApplication.instance.getString(site.bhavishya.agent.R.string.files_note_meta))
        return "Meta AI image saved to the gallery. path=$path Do not send it back to Meta AI. " +
            "If the user asked to send it to someone, your next call MUST be send_message with contact, file_path=$path " +
            "and the user's text as message (the photo goes with that caption; never the text alone). For status: " +
            "whatsapp_share with image_path=$path and to_status=true. Finish only after that, or now if nothing else was asked."
    }

    // ── Screen helpers ──

    private fun inChat(service: BhavishyaAccessibilityService) = WhatsAppUi.inChat(service, CHAT)

    private fun headerBottom(items: List<ScriptedUi.Item>) =
        items.filter { it.label.equals(CHAT, true) }.minByOrNull { it.bounds.top }?.bounds?.bottom ?: 0

    private fun clean(text: String) = text.replace(invisible, "").replace(spaces, " ").trim().lowercase(Locale.ROOT)

    // ── Files ──

    private fun canReadFiles() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            BhavishyaApplication.instance, android.Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun lastImageId(): Long? = runCatching {
        BhavishyaApplication.instance.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID), null, null, "${MediaStore.Images.Media._ID} DESC"
        )?.use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }.onFailure { XLog.w(TAG, "gallery not readable: ${it.javaClass.simpleName}") }.getOrNull()

    @Suppress("DEPRECATION")
    private fun imageAfter(id: Long, writtenAfter: Long, excludeId: Long?): String? = runCatching {
        BhavishyaApplication.instance.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATA, MediaStore.Images.Media.DATE_ADDED),
            "${MediaStore.Images.Media._ID} > ?",
            arrayOf(id.toString()),
            "${MediaStore.Images.Media._ID} DESC"
        )?.use { cursor ->
            var path: String? = null
            while (path == null && cursor.moveToNext()) {
                if (cursor.getLong(0) == excludeId) continue
                // A camera photo or an old file that merely got indexed now is not the saved image.
                // DATE_ADDED is when Save put it in the gallery (seconds); the file's own time may be kept from the source.
                val added = cursor.getLong(2) * 1000L
                path = cursor.getString(1)?.takeIf {
                    File(it).length() > 0 && (added >= writtenAfter - 5_000 || File(it).lastModified() >= writtenAfter - 5_000)
                }
            }
            path
        }
    }.onFailure { XLog.w(TAG, "saved image lookup failed: ${it.javaClass.simpleName}") }.getOrNull()
}
