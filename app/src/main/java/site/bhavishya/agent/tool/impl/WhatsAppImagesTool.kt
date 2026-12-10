// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.io.FileOutputStream

/**
 * Q168: "WhatsApp pe Rahul ki photo dekh ke batao". Opens the chat, opens the last [count] photos one by one full
 * screen, keeps each in Files as "Received", and returns their paths — the agent attaches them to the AI as images.
 * Code does the taps (no AI rounds); only looking at the photos is the AI's job.
 */
class WhatsAppImagesTool : BaseTool() {
    companion object {
        private const val TAG = "WhatsAppImages"
        private const val MAX = 5
        private val photoLabel = Regex("^(photo|image|picture|फ़ोटो|फोटो|तस्वीर|चित्र)\\b", RegexOption.IGNORE_CASE)
        private val photoId = Regex("image|thumb|media|photo", RegexOption.IGNORE_CASE)
    }

    override fun getName() = "whatsapp_read_images"
    override fun getDisplayName() = BhavishyaApplication.instance.getString(R.string.tool_name_wa_images)
    override fun getDescriptionEN() =
        "Read the photos someone sent on WhatsApp: opens the chat, opens the newest photos full screen and gives them " +
            "to you as images (also kept in the user's Files). Use this for 'WhatsApp pe X ki photo dekh ke batao'. " +
            "count = how many of the newest photos (default 3)."
    override fun getDescriptionCN() = getDescriptionEN()
    override fun getParameters() = listOf(
        ToolParameter("contact", "string", "Person or group name as the user said it", true),
        ToolParameter("count", "integer", "How many of the newest photos, 1-5 (default 3)", false),
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val contact = requireString(params, "contact")
        val count = (params["count"] as? Number)?.toInt()?.coerceIn(1, MAX) ?: 3
        val service = requireAccessibilityService(2_000) ?: return ToolResult.error("Accessibility service is not running")
        return try {
            val chat = WhatsAppFinder.open(service, contact)
            ScriptedUi.pause(600)
            val shots = mutableListOf<String>()
            // Newest photos are at the bottom of the chat; open them from the newest up.
            val thumbs = photos(service).sortedByDescending { it.bottom }.take(count)
            if (thumbs.isEmpty()) return ToolResult.error("No photos are visible in the chat with $chat (scroll up to older ones only if the user asks).")
            for ((i, r) in thumbs.withIndex()) {
                if (!service.performTap(r.centerX(), r.centerY())) continue
                ScriptedUi.pause(1_300) // full-screen viewer opens and loads
                val bmp: Bitmap = service.takeScreenshot(5_000) ?: continue
                val file = File(BhavishyaApplication.instance.cacheDir, "wa_photo_${System.currentTimeMillis()}_$i.jpg")
                FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                val kept = ChatFiles.keep(file.absolutePath, ChatFiles.Source.Received,
                    BhavishyaApplication.instance.getString(R.string.files_note_wa_photo, chat))
                shots.add((kept ?: file).absolutePath)
                service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                ScriptedUi.pause(700)
            }
            if (shots.isEmpty()) return ToolResult.error("The photos in the chat with $chat could not be opened.")
            XLog.i(TAG, "read ${shots.size} photo(s) from $chat")
            ToolResult.success("Opened ${shots.size} photo(s) from $chat, newest first. " +
                shots.joinToString(" ") { "path=$it" } + " — they are attached as images; describe what is in them.")
        } catch (e: ScriptedUi.Failed) {
            ToolResult.error(e.message ?: "Could not read the photos.")
        }
    }

    /** Photo thumbnails in the open chat: labelled as photos, or image views of a decent size. */
    private fun photos(service: site.bhavishya.agent.service.BhavishyaAccessibilityService): List<Rect> {
        val out = mutableListOf<Rect>()
        val minSide = (BhavishyaApplication.instance.resources.displayMetrics.density * 90).toInt()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isVisibleToUser) {
                val label = n.contentDescription?.toString().orEmpty()
                val id = n.viewIdResourceName.orEmpty().substringAfter('/')
                val r = Rect().also { n.getBoundsInScreen(it) }
                val big = r.width() >= minSide && r.height() >= minSide
                if (big && (photoLabel.containsMatchIn(label) || (n.className?.toString()?.endsWith("ImageView") == true && photoId.containsMatchIn(id)))) {
                    if (out.none { Rect.intersects(it, r) }) out.add(r)
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(service.getRootInActiveWindow())
        return out
    }
}
