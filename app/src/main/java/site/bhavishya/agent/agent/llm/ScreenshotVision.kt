// Copyright 2026 Bhavishya. All rights reserved.
// Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent.llm

import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.ImageContent
import dev.langchain4j.data.message.TextContent
import dev.langchain4j.data.message.UserMessage
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Base64

/**
 * Lets the agent actually *see* the screen. The backend model (Kimi K2.5 on Bedrock) accepts
 * OpenAI `image_url` parts, so a successful `take_screenshot` is followed by one user message
 * carrying the JPEG. Only the newest screenshot is kept as an image; older ones turn into text
 * so a long task doesn't resend megabytes of pixels (and burn the user's daily quota) every round.
 */
object ScreenshotVision {
    private const val TAG = "ScreenshotVision"
    /** Prefix that marks our screenshot messages, so we can find and shrink them later. */
    const val CAPTION = "Screenshot of the current screen (from take_screenshot). Use it together with get_screen_info; tap with node IDs when the element exists in the tree, use coordinates only for things the tree does not show."
    const val OMITTED = "[older screenshot omitted — call take_screenshot again if you need to see the screen]"
    /** Upload cap for one screenshot. TakeScreenshotTool writes ~100–250 KB JPEGs. */
    private const val MAX_BYTES = 1_500_000L

    /** Builds the image message for a screenshot file, or null if the file is missing/too big. */
    /** A picture the user attached in the chat (📎), shown to the model with its own caption. */
    fun attachedImageMessage(path: String): UserMessage? = imageMessage(path, ATTACHED_CAPTION)

    const val ATTACHED_CAPTION = "Image the user attached to this request. Its file path is in the request (\"[Attached file: …]\"), " +
        "so tools like whatsapp_share can send it."

    fun imageMessage(path: String): UserMessage? = imageMessage(path, CAPTION)

    fun imageMessage(path: String, caption: String): UserMessage? {
        val file = File(path.trim())
        if (!file.isFile || file.length() == 0L || file.length() > MAX_BYTES) {
            XLog.w(TAG, "screenshot not usable: exists=${file.isFile} bytes=${file.length()}")
            return null
        }
        val mime = if (file.name.endsWith(".png", ignoreCase = true)) "image/png" else "image/jpeg"
        return try {
            val b64 = Base64.getEncoder().encodeToString(file.readBytes())
            UserMessage.from(TextContent.from(caption), ImageContent.from(b64, mime))
        } catch (e: Exception) {
            XLog.w(TAG, "screenshot read failed: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun isScreenshotMessage(msg: ChatMessage): Boolean =
        msg is UserMessage && msg.contents().any { it is ImageContent }

    /** Replaces every screenshot image except the newest with a short text placeholder. */
    fun keepOnlyLatestImage(messages: MutableList<ChatMessage>) {
        val last = messages.indexOfLast { isScreenshotMessage(it) }
        if (last < 0) return
        for (i in 0 until last) {
            if (isScreenshotMessage(messages[i])) messages[i] = UserMessage.from(OMITTED)
        }
    }

    /** Text length of a user message that may also hold images (singleText() throws on those). */
    fun textLength(msg: UserMessage): Int =
        msg.contents().sumOf { if (it is TextContent) it.text().length else 0 }
}
