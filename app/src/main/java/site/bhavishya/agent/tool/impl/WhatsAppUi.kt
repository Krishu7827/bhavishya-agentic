// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.ContentValues
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.ContactListUiUtils
import site.bhavishya.agent.utils.UiActionMatchUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Scripted WhatsApp steps. Nothing is typed or sent unless the open chat's title is verified. */
internal object WhatsAppUi {
    private const val TAG = "WhatsAppUi"
    const val PACKAGE = "com.whatsapp"
    private const val STEP_MS = 6_000L
    private const val MAX_SOURCE_BYTES = 15_000_000L

    fun inChat(service: BhavishyaAccessibilityService, chat: String) =
        ContactListUiUtils.isTargetChat(service.getRootInActiveWindow(), PACKAGE, chat)

    fun requireChat(service: BhavishyaAccessibilityService, chat: String) {
        if (!inChat(service, chat)) throw ScriptedUi.Failed("The chat with $chat could not be verified, so nothing was sent.")
    }

    fun sendText(service: BhavishyaAccessibilityService, chat: String, text: String) {
        requireChat(service, chat)
        val box = ScriptedUi.composer(service) ?: throw ScriptedUi.Failed("Message box not found.")
        if (!service.setNodeText(box, text)) throw ScriptedUi.Failed("Could not type the message.")
        val sent = ScriptedUi.waitFor(STEP_MS) {
            requireChat(service, chat)
            val root = service.getRootInActiveWindow() ?: return@waitFor null
            val bounds = android.graphics.Rect()
            ScriptedUi.composer(service)?.getBoundsInScreen(bounds)
            val send = ScriptedUi.items(service).firstOrNull { it.label.equals("Send", true) }?.node
                ?: UiActionMatchUtils.findBestSendAction(root, bounds)
            if (send != null && service.clickNode(send)) true else null
        }
        if (sent == null) throw ScriptedUi.Failed("Send button not found. The text is left as a draft.")
    }

    /** Camera → Gallery → the copy added at [addedAt] (newest) → caption → send. */
    fun sendImage(service: BhavishyaAccessibilityService, chat: String, caption: String, addedAt: Long) {
        requireChat(service, chat)
        ScriptedUi.composer(service)?.let { service.setNodeText(it, "") }
        ScriptedUi.pause(250)
        ScriptedUi.click(service, "Camera button") { it.equals("Camera", true) }
        ScriptedUi.click(service, "Gallery button") { it.equals("Gallery", true) }
        val times = listOf(-60_000L, 0L, 60_000L).flatMap { shift ->
            val at = Date(addedAt + shift)
            listOf(SimpleDateFormat("h:mm", Locale.ENGLISH).format(at), SimpleDateFormat("H:mm", Locale.ENGLISH).format(at))
        }
        val tile = ScriptedUi.waitFor(STEP_MS) {
            ScriptedUi.items(service).filter { it.label.startsWith("Photo, date", true) }
                .minWithOrNull(compareBy<ScriptedUi.Item>({ it.bounds.top }, { it.bounds.left }))
        } ?: throw ScriptedUi.Failed("The gallery picker did not open.")
        // Never attach some other photo of the user's.
        if (times.none { Regex("(?<!\\d)$it(?!\\d)").containsMatchIn(tile.label) }) {
            throw ScriptedUi.Failed("Could not identify the image in the gallery picker, so nothing was sent.")
        }
        service.clickNode(tile.node)

        val box = ScriptedUi.waitFor(STEP_MS) {
            val ready = ScriptedUi.items(service).any { it.label.startsWith("Send", true) }
            if (ready) ScriptedUi.editables(service).maxByOrNull { ScriptedUi.bottomOf(it) } else null
        } ?: throw ScriptedUi.Failed("The photo preview did not open.")
        if (caption.isNotEmpty() && !service.setNodeText(box, caption)) throw ScriptedUi.Failed("Could not add the caption.")
        ScriptedUi.pause(250)
        ScriptedUi.click(service, "Send button") { it.startsWith("Send", true) }
        if (ScriptedUi.waitFor(STEP_MS) { if (inChat(service, chat)) true else null } == null) {
            throw ScriptedUi.Failed("The photo was not confirmed as sent.")
        }
    }

    fun isImage(file: File): Boolean {
        if (!file.isFile || !file.canRead() || file.length() !in 1..MAX_SOURCE_BYTES) return false
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth > 0 && options.outHeight > 0
    }

    /** WhatsApp's picker only shows gallery photos, so a temporary copy is added there. */
    fun addToGallery(source: File, takenAt: Long): Uri {
        val resolver = BhavishyaApplication.instance.contentResolver
        val extension = source.extension.lowercase(Locale.ROOT).ifEmpty { "jpg" }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "bhavishya_$takenAt.$extension")
            put(MediaStore.Images.Media.MIME_TYPE, mimeOf(extension))
            put(MediaStore.Images.Media.DATE_TAKEN, takenAt)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Bhavishya")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        var uri: Uri? = null
        try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
            resolver.openOutputStream(uri)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            }
            return uri
        } catch (e: Exception) {
            uri?.let { removeFromGallery(it) }
            XLog.w(TAG, "gallery copy failed: ${e.javaClass.simpleName}")
            throw ScriptedUi.Failed("Could not prepare the image for WhatsApp (storage permission may be missing).")
        }
    }

    fun removeFromGallery(uri: Uri) {
        runCatching { BhavishyaApplication.instance.contentResolver.delete(uri, null, null) }
            .onFailure { XLog.w(TAG, "temporary image not removed: ${it.javaClass.simpleName}") }
    }

    fun mimeOf(extension: String) = when (extension.lowercase(Locale.ROOT)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }
}
