// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Intent
import android.os.Environment
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.files.FileInspector
import site.bhavishya.agent.files.FileInspector.Act
import site.bhavishya.agent.files.MiniApps
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Locale

/**
 * open_file (Q161): finds a file (a path, a name like "kal wala bill", or the newest zip/PDF/photo in
 * Downloads or in Bhavishya's Files), looks inside it with the same code as the 📎 card, and presses
 * the same buttons the user would (run a web app, open, save, play…). The model reads a ready summary
 * — it never unpacks or guesses anything itself.
 */
class OpenFileTool : BaseTool() {
    override fun getName() = "open_file"
    override fun getDisplayName() = "Opening a file"

    override fun getDescriptionEN() =
        "Find and open a file on the phone. Give path, or query (part of its name, e.g. \"bill\"), or latest " +
            "(zip|pdf|image|video|audio|any) for the newest one in Downloads or Bhavishya's Files. Without action it only " +
            "reports what the file is and which actions fit. action: run (web app/zip with index.html), open, album, " +
            "save_gallery, save_phone, play, install (asks the user first). Never unzip or read files yourself."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("path", "string", "Absolute path, if known", false),
        ToolParameter("query", "string", "Part of the file name to look for", false),
        ToolParameter("latest", "string", "zip | pdf | image | video | audio | any — the newest such file", false),
        ToolParameter("action", "string", "run | open | album | save_gallery | save_phone | play | install (empty = just describe)", false),
    )

    override fun execute(params: @JvmSuppressWildcards Map<String, Any>): ToolResult {
        val file = find(
            optionalString(params, "path", "").trim(),
            optionalString(params, "query", "").trim(),
            optionalString(params, "latest", "").trim().lowercase(Locale.ROOT),
        ) ?: return ToolResult.error("No matching file found in Downloads or Bhavishya's Files." + hiddenDownloadsHint() +
            " Otherwise ask the user which file, or to attach it with 📎.")
        val r = FileInspector.inspect(file)
        val action = optionalString(params, "action", "").trim().lowercase(Locale.ROOT)
        val describe = "${r.title}: ${r.summary.ifBlank { r.inside.name }} (path ${file.absolutePath}). " +
            "Fits: ${r.actions.joinToString { it.name.lowercase(Locale.ROOT) }}."
        if (action.isEmpty()) return ToolResult.success(describe)
        val ctx = BhavishyaApplication.instance
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        return when (action) {
            "run", "add_home" -> {
                if (r.entry == null) return ToolResult.error("This is not a web app. $describe")
                val (app, updated) = MiniApps.install(r) ?: return ToolResult.error("Could not set up the mini app.")
                main.post { site.bhavishya.agent.ui.files.MiniAppActivity.start(ctx, app.id) }
                ToolResult.success("${if (updated) "Updated and opened" else "Opened"} the mini app \"${app.name}\" inside Bhavishya. Finish now.")
            }
            "open" -> { main.post { ChatFiles.open(ctx, r.files.firstOrNull() ?: file) }; ToolResult.success("Opened ${r.title}. Finish now.") }
            "album" -> {
                val imgs = r.files.filter { ChatFiles.kindOf(it) == ChatFiles.Kind.Image }.ifEmpty { return ToolResult.error("No photos in it.") }
                main.post { site.bhavishya.agent.ui.files.FileViewerActivity.start(ctx, imgs, 0) }
                ToolResult.success("Showing ${imgs.size} photos. Finish now.")
            }
            "save_gallery" -> {
                // Session test 8 Dec: a downloaded reel (video) got "Saved 0 photo(s)" reported as success.
                val media = r.files.ifEmpty { listOf(file) }
                    .filter { ChatFiles.kindOf(it) == ChatFiles.Kind.Image || ChatFiles.kindOf(it) == ChatFiles.Kind.Video }
                if (media.isEmpty()) return ToolResult.error("It has no photos or videos to put in the gallery. $describe")
                val saved = ChatFiles.saveToGallery(ctx, media)
                if (saved == 0) ToolResult.error("Could not save it to the gallery. $describe")
                else ToolResult.success("Saved $saved of ${media.size} to the gallery (photos: Pictures/Bhavishya, videos: Movies/Bhavishya). Finish now.")
            }
            "save_phone" -> ToolResult.success("Saved ${ChatFiles.saveToDownloads(ctx, r.files.ifEmpty { listOf(file) })} file(s) to Downloads/Bhavishya.")
            "play" -> {
                val m = r.files.firstOrNull { ChatFiles.kindOf(it) in setOf(ChatFiles.Kind.Video, ChatFiles.Kind.Audio) } ?: file
                main.post { ChatFiles.openOutside(ctx, m) }
                ToolResult.success("Playing ${m.name}. Finish now.")
            }
            "install" -> ToolResult.error("Installing is the user's choice: tell them to tap Install on the file's card in the chat.")
            else -> ToolResult.error("Unknown action. $describe")
        }
    }

    /**
     * Session test 8 Dec: a reel Chrome had just downloaded was invisible here, because without "All files access"
     * Android hides other apps' downloads from Bhavishya. Tell the AI the generic way round it.
     */
    private fun hiddenDownloadsHint(): String =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && !Environment.isExternalStorageManager())
            " Files another app downloaded (e.g. Chrome) are hidden from Bhavishya without All files access: open the " +
                "download from that app's notification or its Downloads list and use Share → Bhavishya, then call open_file again."
        else ""

    private fun find(path: String, query: String, latest: String): File? {
        if (path.isNotEmpty()) File(path).takeIf { it.exists() }?.let { return it }
        val kept = ChatFiles.entries().map { it.file }
        val downloads = runCatching {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).walkTopDown().maxDepth(2)
                .filter { it.isFile && !it.name.startsWith(".") }.toList()
        }.getOrDefault(emptyList())
        val pool = (downloads + kept).distinctBy { it.absolutePath }.sortedByDescending { it.lastModified() }
        if (query.isNotEmpty()) {
            val q = query.lowercase(Locale.ROOT)
            pool.firstOrNull { ChatFiles.shownName(it).lowercase(Locale.ROOT).contains(q) }?.let { return it }
            ChatFiles.entries().firstOrNull { it.name.lowercase(Locale.ROOT).contains(q) || it.note.lowercase(Locale.ROOT).contains(q) }?.let { return it.file }
        }
        if (latest.isNotEmpty()) {
            val want = when (latest) {
                "zip" -> setOf(ChatFiles.Kind.Zip); "pdf" -> setOf(ChatFiles.Kind.Pdf); "image", "photo" -> setOf(ChatFiles.Kind.Image)
                "video" -> setOf(ChatFiles.Kind.Video); "audio", "music" -> setOf(ChatFiles.Kind.Audio); else -> null
            }
            return pool.firstOrNull { want == null || ChatFiles.kindOf(it) in want }
        }
        return null
    }
}

/**
 * share_file (Q146): sends any file through another app (Telegram, Gmail, Drive, …) via Android's
 * share screen opened straight in that app. The agent then picks the person on screen and sends.
 */
class ShareFileTool : BaseTool() {
    override fun getName() = "share_file"
    override fun getDisplayName() = "Sharing a file"

    override fun getDescriptionEN() =
        "Send a file (any type) through an app other than WhatsApp — e.g. Telegram, Gmail, Drive, Messages. Opens that " +
            "app's share screen with the file attached; then pick the person or place on screen and send. For WhatsApp use " +
            "whatsapp_share(file_path=…) instead."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("file_path", "string", "Absolute path of the file", true),
        ToolParameter("app", "string", "App name, e.g. Telegram, Gmail, Drive", true),
        ToolParameter("message", "string", "Optional text to go with it", false),
    )

    override fun execute(params: @JvmSuppressWildcards Map<String, Any>): ToolResult {
        val file = File(requireString(params, "file_path").trim())
        if (!file.isFile) return ToolResult.error("File not found: ${file.absolutePath}")
        val appName = requireString(params, "app").trim()
        val ctx = BhavishyaApplication.instance
        val pkg = packageFor(appName) ?: return ToolResult.error("$appName is not installed (or not found by that name).")
        val kept = ChatFiles.keep(file.absolutePath, ChatFiles.Source.Sent, ctx.getString(R.string.files_note_shared, appName)) ?: file
        val send = Intent(Intent.ACTION_SEND)
            .setType(ChatFiles.mimeOf(kept))
            .putExtra(Intent.EXTRA_STREAM, ChatFiles.uri(ctx, kept))
            .setPackage(pkg)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        optionalString(params, "message", "").takeIf { it.isNotBlank() }?.let { send.putExtra(Intent.EXTRA_TEXT, it) }
        return try {
            ScriptedUi.start(send)
            ToolResult.success("$appName's share screen is open with ${ChatFiles.shownName(kept)} attached. Now pick the person/place " +
                "on screen (use its search if needed) and tap Send. Do not ask the user to do it.")
        } catch (e: Exception) {
            XLog.w("ShareFile", "share failed: ${e.message}")
            ToolResult.error("$appName could not take this file.")
        }
    }

    private fun packageFor(name: String): String? {
        val pm = BhavishyaApplication.instance.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = runCatching { pm.queryIntentActivities(launcher, 0) }.getOrDefault(emptyList())
        val q = name.lowercase(Locale.ROOT).replace(" ", "")
        return apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.ROOT).replace(" ", "") == q }?.activityInfo?.packageName
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.ROOT).replace(" ", "").contains(q) }?.activityInfo?.packageName
    }
}
