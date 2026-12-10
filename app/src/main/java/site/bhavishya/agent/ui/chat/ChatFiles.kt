// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.chat

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Locale

/**
 * Everything that goes into or out of a task, kept by Bhavishya (Q140–Q144, Q160, Q163):
 * your 📎 attachments, images Momo made (Meta AI, camera), every file Momo sent to someone, files
 * shared into Bhavishya and unpacked zips/folders. Screenshots Momo takes while working stay out.
 *
 * - Stored in the app's own files folder ([dir]), so Android never clears it by itself (the old
 *   cache folder is moved over once).
 * - A small index (index.json) remembers where each file came from, which chat it belongs to and a
 *   one-line note ("Sent to Rahul · WhatsApp").
 * - Deleting here only removes Bhavishya's copy: the gallery and sent messages are untouched.
 */
object ChatFiles {
    private const val TAG = "ChatFiles"
    private const val MAX_SIDE = 1600
    private const val DIR = "bhavishya_files"
    private const val INDEX = "index.json"
    private const val THUMBS = ".thumbs"
    const val FOLDERS = "folders"
    const val APPS = "apps"

    enum class Source { You, Made, Sent, Shared, Unpacked, Received }

    enum class Kind { Image, Pdf, Text, Table, Json, Video, Audio, Zip, Apk, Doc, Folder, MiniApp, Other }

    data class Entry(
        val id: String,
        val path: String,
        val name: String,
        val kind: Kind,
        val source: Source,
        val chatId: String?,
        val note: String,
        val at: Long,
        val size: Long,
    ) {
        val file: File get() = File(path)
    }

    /** "Clear old files" choices in Settings (Q163). */
    enum class Clear(val label: Int) {
        Older3Months(R.string.st_clear_3m),
        Older1Year(R.string.st_clear_1y),
        AllButApps(R.string.st_clear_all),
    }

    /** The chat on screen; files made or sent while a task runs belong to it. Set by the chat screen. */
    @Volatile var currentChatId: String? = null

    private val lock = Any()
    @Volatile private var migrated = false

    fun dir(context: Context = BhavishyaApplication.instance): File {
        val d = File(context.filesDir, DIR).apply { mkdirs() }
        if (!migrated) {
            migrated = true
            // v3 kept files in the cache, which Android may clear: move them over once.
            File(context.cacheDir, "chat_files").listFiles()?.forEach { f ->
                if (f.isFile) runCatching { f.copyTo(File(d, f.name), overwrite = false); f.delete() }
            }
        }
        return d
    }

    // ---------------------------------------------------------------- the index

    private fun indexFile(context: Context) = File(dir(context), INDEX)

    private fun readIndex(context: Context): MutableList<Entry> = runCatching {
        val arr = JSONArray(indexFile(context).takeIf { it.isFile }?.readText() ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Entry(
                id = o.optString("id"),
                path = o.optString("path"),
                name = o.optString("name"),
                kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.Other),
                source = runCatching { Source.valueOf(o.optString("source")) }.getOrDefault(Source.You),
                chatId = o.optString("chat").takeIf { it.isNotEmpty() },
                note = o.optString("note"),
                at = o.optLong("at"),
                size = o.optLong("size"),
            )
        }.toMutableList()
    }.getOrDefault(mutableListOf())

    private fun writeIndex(context: Context, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().put("id", e.id).put("path", e.path).put("name", e.name).put("kind", e.kind.name)
                .put("source", e.source.name).put("chat", e.chatId ?: "").put("note", e.note).put("at", e.at).put("size", e.size))
        }
        runCatching { indexFile(context).writeText(arr.toString()) }.onFailure { XLog.w(TAG, "index not saved: ${it.message}") }
    }

    /** Every kept file, newest first. Files that vanished are dropped; files without an entry get one. */
    fun entries(context: Context = BhavishyaApplication.instance): List<Entry> = synchronized(lock) {
        val d = dir(context)
        val list = readIndex(context).filter { File(it.path).exists() }.toMutableList()
        list.forEach { entryNameCache[it.path] = it.name }
        val known = list.mapTo(HashSet()) { File(it.path).canonicalPath }
        d.listFiles()?.filter { it.isFile && it.name != INDEX && !it.name.startsWith(".") }?.forEach { f ->
            if (f.canonicalPath !in known) list += entryFor(f, Source.You, null, "")
        }
        writeIndex(context, list)
        list.sortedByDescending { it.at }
    }

    fun entryOf(file: File, context: Context = BhavishyaApplication.instance): Entry? {
        val path = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        return entries(context).firstOrNull { runCatching { File(it.path).canonicalPath }.getOrNull() == path }
    }

    private fun entryFor(f: File, source: Source, chatId: String?, note: String, name: String = shownName(f)) = Entry(
        id = f.name.hashCode().toUInt().toString(16) + f.lastModified().toString(36),
        path = f.absolutePath,
        name = name,
        kind = kindOf(f),
        source = source,
        chatId = chatId,
        note = note,
        at = if (f.isDirectory) System.currentTimeMillis() else f.lastModified().takeIf { it > 0 } ?: System.currentTimeMillis(),
        size = sizeOf(f),
    )

    private fun add(context: Context, e: Entry) = synchronized(lock) {
        val list = readIndex(context).filter { it.path != e.path }.toMutableList()
        list += e
        writeIndex(context, list)
    }

    /** Updates the note of a kept file ("Sent to Rahul · WhatsApp"); several notes are joined. */
    fun addNote(file: File, note: String, context: Context = BhavishyaApplication.instance) = synchronized(lock) {
        val list = readIndex(context)
        val i = list.indexOfFirst { it.path == file.absolutePath }
        if (i < 0) return@synchronized
        val old = list[i]
        val joined = listOf(old.note, note).filter { it.isNotBlank() }.distinct().joinToString(" · ").take(160)
        // Sent just now: it moves to the top of Recent and shows on that task's card.
        list[i] = old.copy(note = joined, at = System.currentTimeMillis(), chatId = currentChatId ?: old.chatId,
            source = if (old.source == Source.You && note.isNotBlank()) Source.Sent else old.source)
        writeIndex(context, list)
    }

    fun register(file: File, source: Source, note: String = "", name: String? = null, context: Context = BhavishyaApplication.instance): Entry {
        val e = entryFor(file, source, currentChatId, note, name ?: shownName(file))
        entryNameCache[file.absolutePath] = e.name
        add(context, e)
        site.bhavishya.agent.utils.SessionTrace.event("file_kept", "name" to e.name, "kind" to e.kind.name, "source" to source.name,
            "note" to note, "size" to e.size, "chat" to e.chatId)
        return e
    }

    // ---------------------------------------------------------------- bringing files in

    /**
     * Copies a picked or shared file in (any type). Pictures are made a sensible size (long side
     * ≤ 1600 px, JPEG) so they can also be shown to the AI. Blocking: call off the main thread.
     */
    fun import(context: Context, uri: Uri, source: Source = Source.You): File? = runCatching {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty()
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val safe = safeName(name)
        val stamp = System.currentTimeMillis()
        val out: File = if (mime.startsWith("image/") && !mime.contains("gif") && !mime.contains("svg")) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
            val bmp = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null
            File(dir(context), "${stamp}_${safe.substringBeforeLast('.')}.jpg").also { f ->
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                bmp.recycle()
            }
        } else {
            val withExt = if (!safe.contains('.')) safe + extensionFor(mime) else safe
            File(dir(context), "${stamp}_$withExt").also { f ->
                resolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: return null
            }
        }
        register(out, source, context = context)
        out
    }.onFailure { XLog.w(TAG, "import failed: ${it.message}") }.getOrNull()

    /**
     * A whole folder picked with 📎 (Q149): copied into Bhavishya (within the same limits as a zip),
     * then inspected like one. Blocking.
     */
    fun importFolder(context: Context, tree: Uri): File? = runCatching {
        val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, tree) ?: return null
        val name = safeName(root.name ?: "Folder")
        val target = File(File(dir(context), FOLDERS).apply { mkdirs() }, "${System.currentTimeMillis()}_$name")
        var files = 0
        var bytes = 0L
        fun copy(doc: androidx.documentfile.provider.DocumentFile, into: File, depth: Int) {
            if (depth > 8) return
            into.mkdirs()
            for (child in doc.listFiles()) {
                if (files >= site.bhavishya.agent.files.FileInspector.MAX_FILES || bytes >= site.bhavishya.agent.files.FileInspector.MAX_BYTES) return
                val childName = safeName(child.name ?: continue)
                if (child.isDirectory) copy(child, File(into, childName), depth + 1)
                else if (child.isFile) {
                    val out = File(into, childName)
                    context.contentResolver.openInputStream(child.uri)?.use { input -> out.outputStream().use { bytes += input.copyTo(it) } }
                    files++
                }
            }
        }
        copy(root, target, 0)
        register(target, Source.You, name = root.name ?: name, context = context)
        target
    }.onFailure { XLog.w(TAG, "folder import failed: ${it.message}") }.getOrNull()

    /**
     * A file a task made or sent (Meta AI image, camera photo, a PDF sent on WhatsApp): Bhavishya
     * keeps its own copy (Q140) and notes where it went. Returns the kept file. Any thread.
     */
    fun keep(path: String, source: Source, note: String = "", context: Context = BhavishyaApplication.instance): File? = runCatching {
        val src = File(path)
        if (!src.isFile) return null
        val d = dir(context)
        if (src.canonicalPath.startsWith(d.canonicalPath)) {
            // Already ours (e.g. a 📎 file sent on): just add the note.
            if (entryOf(src, context) == null) register(src, source, note, context = context) else if (note.isNotBlank()) addNote(src, note, context)
            return src
        }
        // The same picture kept twice (made, then sent): reuse the copy, add the note.
        entries(context).firstOrNull { it.size == src.length() && it.name == shownName(src) }?.let { e ->
            if (note.isNotBlank()) addNote(e.file, note, context)
            return e.file
        }
        val out = File(d, "${System.currentTimeMillis()}_${safeName(src.name)}")
        src.copyTo(out, overwrite = true)
        register(out, source, note, name = src.name, context = context)
        out
    }.onFailure { XLog.w(TAG, "keep failed: ${it.message}") }.getOrNull()

    // ---------------------------------------------------------------- tags in messages

    private val ATTACHED = Regex("\\[Attached file: ([^\\]]+)]\\n?")

    /** The line a message carries so tasks can use the file. */
    fun tag(f: File) = "[Attached file: ${f.absolutePath}]"

    fun attachedIn(content: String): List<File> = ATTACHED.findAll(content).map { File(it.groupValues[1].trim()) }.toList()

    fun withoutTags(content: String): String = ATTACHED.replace(content, "").trim()

    // ---------------------------------------------------------------- what a file is

    fun kindOf(f: File): Kind {
        if (f.isDirectory) return if (f.parentFile?.name == APPS) Kind.MiniApp else Kind.Folder
        return when (f.extension.lowercase(Locale.ROOT)) {
            "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp" -> Kind.Image
            "pdf" -> Kind.Pdf
            "txt", "md", "log", "html", "htm", "css", "js", "ts", "kt", "java", "py", "xml", "yml", "yaml", "sh", "ini", "srt" -> Kind.Text
            "csv", "tsv" -> Kind.Table
            "json" -> Kind.Json
            "mp4", "mkv", "webm", "mov", "3gp", "avi" -> Kind.Video
            "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr" -> Kind.Audio
            "zip" -> Kind.Zip
            "apk" -> Kind.Apk
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "epub" -> Kind.Doc
            else -> Kind.Other
        }
    }

    fun isImage(f: File) = kindOf(f) == Kind.Image

    fun mimeOf(f: File): String = when (kindOf(f)) {
        Kind.Image -> when (f.extension.lowercase(Locale.ROOT)) { "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/jpeg" }
        Kind.Pdf -> "application/pdf"
        Kind.Table -> "text/csv"
        Kind.Json -> "application/json"
        Kind.Text -> if (f.extension.lowercase(Locale.ROOT) in setOf("html", "htm")) "text/html" else "text/plain"
        Kind.Zip -> "application/zip"
        Kind.Apk -> "application/vnd.android.package-archive"
        else -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase(Locale.ROOT)) ?: "*/*"
    }

    private fun extensionFor(mime: String): String =
        android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { ".$it" } ?: ""

    /** The name people see ("Invoice.pdf"), without the time stamp. */
    fun shownName(f: File): String {
        entryNameCache[f.absolutePath]?.let { return it }
        val n = f.name
        return if (Regex("^\\d{11,}_.+").matches(n)) n.substringAfter('_') else n
    }

    private val entryNameCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun safeName(name: String): String =
        name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").trim().take(80).ifEmpty { "file" }

    fun sizeOf(f: File): Long = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()

    fun sizeText(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> "${bytes shr 10} KB"
        else -> "$bytes B"
    }

    // ---------------------------------------------------------------- previews

    /** A small picture of an image or of a PDF's first page, cached. Blocking. */
    fun thumb(f: File, px: Int): Bitmap? = runCatching {
        val cache = File(File(dir(), THUMBS).apply { mkdirs() }, "${f.absolutePath.hashCode().toUInt()}_${f.lastModified()}_$px.jpg")
        if (cache.isFile) return BitmapFactory.decodeFile(cache.absolutePath)
        val bmp = when (kindOf(f)) {
            Kind.Image -> {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= px) s *= 2
                BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
            }
            Kind.Pdf -> pdfPage(f, 0, px)
            else -> null
        } ?: return null
        cache.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        bmp
    }.getOrNull()

    fun pdfPageCount(f: File): Int = runCatching {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            // Q174/Q179: a locked PDF opens with its saved password; an Aadhaar file tries the UIDAI one first.
            runCatching { site.bhavishya.agent.files.PdfLock.renderer(fd, f).use { it.pageCount } }
                .recoverCatching { if (it is SecurityException && site.bhavishya.agent.files.PdfLock.autoUnlock(f)) {
                    ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd2 ->
                        site.bhavishya.agent.files.PdfLock.renderer(fd2, f).use { r -> r.pageCount } }
                } else throw it }
                .getOrThrow()
        }
    }.getOrDefault(0)

    /** Page [index] of a PDF drawn [widthPx] wide on white (Android's own PDF tool). Blocking. */
    fun pdfPage(f: File, index: Int, widthPx: Int): Bitmap? = runCatching {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            site.bhavishya.agent.files.PdfLock.renderer(fd, f).use { r ->
                if (index !in 0 until r.pageCount) return null
                r.openPage(index).use { page ->
                    val w = widthPx.coerceIn(64, 2200)
                    val h = (w.toFloat() * page.height / page.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }.onFailure { XLog.w(TAG, "pdf page failed: ${it.message}") }.getOrNull()

    /**
     * The first [max] pages of a PDF as JPEG files for the AI to look at (Q153), cached. Blocking.
     */
    fun pdfPagesForAi(f: File, max: Int = 3): List<File> {
        val pages = pdfPageCount(f)
        if (pages == 0) return emptyList()
        val folder = File(File(dir(), THUMBS).apply { mkdirs() }, "ai_${f.absolutePath.hashCode().toUInt()}_${f.lastModified()}").apply { mkdirs() }
        return (0 until minOf(pages, max)).mapNotNull { i ->
            val out = File(folder, "page_${i + 1}.jpg")
            if (!out.isFile) {
                val bmp = pdfPage(f, i, 1400) ?: return@mapNotNull null
                out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                bmp.recycle()
            }
            out
        }
    }

    // ---------------------------------------------------------------- open, share, save

    fun uri(context: Context, f: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)

    /** Opens in another app (video, music, documents the in-app viewer can't show). */
    fun openOutside(context: Context, f: File): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri(context, f), mimeOf(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.onFailure { XLog.w(TAG, "open failed: ${it.message}") }.getOrDefault(false)

    /** Opens inside Bhavishya (Q143), or outside for video and music. */
    fun open(context: Context, f: File) {
        when (kindOf(f)) {
            Kind.Video, Kind.Audio, Kind.Doc, Kind.Apk, Kind.Other -> if (!openOutside(context, f)) site.bhavishya.agent.ui.files.FileViewerActivity.start(context, f)
            else -> site.bhavishya.agent.ui.files.FileViewerActivity.start(context, f)
        }
    }

    fun share(context: Context, files: List<File>) {
        val list = files.filter { it.isFile }
        if (list.isEmpty()) return
        runCatching {
            val send = if (list.size == 1) {
                Intent(Intent.ACTION_SEND).setType(mimeOf(list[0])).putExtra(Intent.EXTRA_STREAM, uri(context, list[0]))
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(list.map { uri(context, it) }))
            }
            context.startActivity(Intent.createChooser(send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { XLog.w(TAG, "share failed: ${it.message}") }
    }

    /** Copies pictures into the phone's gallery (Pictures/Bhavishya). Returns how many. Blocking. */
    fun saveToGallery(context: Context, files: List<File>): Int = files.count { f ->
        runCatching {
            // Videos go to Movies/Bhavishya (a downloaded reel is a video, not a photo); everything else as before.
            val video = kindOf(f) == Kind.Video
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, shownName(f))
                put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(f))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.MediaColumns.RELATIVE_PATH,
                    (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Bhavishya")
            }
            val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val uri = context.contentResolver.insert(collection, values) ?: return@runCatching false
            context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
            true
        }.getOrDefault(false)
    }

    /** Copies files into Downloads/Bhavishya (music, videos, documents). Returns how many. Blocking. */
    fun saveToDownloads(context: Context, files: List<File>): Int = files.count { f ->
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, shownName(f))
                    put(MediaStore.Downloads.MIME_TYPE, mimeOf(f))
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Bhavishya")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
                context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
            } else {
                val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Bhavishya").apply { mkdirs() }
                f.copyTo(File(d, shownName(f)), overwrite = true)
            }
            true
        }.getOrDefault(false)
    }

    /** Removes Bhavishya's copies only (Q160). Mini apps go through [site.bhavishya.agent.files.MiniApps.delete]. */
    fun delete(context: Context, list: List<Entry>) = synchronized(lock) {
        list.forEach { e -> runCatching { if (e.file.isDirectory) e.file.deleteRecursively() else e.file.delete() } }
        val gone = list.mapTo(HashSet()) { it.path }
        writeIndex(context, readIndex(context).filter { it.path !in gone })
    }

    // ---------------------------------------------------------------- space (Q163)

    fun totalBytes(context: Context): Long = sizeOf(dir(context))

    fun sizeLabel(context: Context): String = sizeText(totalBytes(context))

    /** Clears old files; returns how many went. Never automatic. Blocking. */
    fun clear(context: Context, how: Clear): Int {
        val now = System.currentTimeMillis()
        val day = 24 * 60 * 60_000L
        val pick = entries(context).filter { e ->
            e.kind != Kind.MiniApp && when (how) {
                Clear.Older3Months -> now - e.at > 90 * day
                Clear.Older1Year -> now - e.at > 365 * day
                Clear.AllButApps -> true
            }
        }
        delete(context, pick)
        if (how == Clear.AllButApps) runCatching { File(dir(context), THUMBS).deleteRecursively() }
        return pick.size
    }

    /** Files Momo made or sent during a task that ended at [endAt] and took [ms] (for the finished-task card). */
    fun fromTask(chatId: String?, endAt: Long, ms: Long): List<Entry> {
        val from = endAt - ms - 3_000L
        val to = endAt + 3_000L
        return entries().filter { (it.source == Source.Made || it.source == Source.Sent) && it.at in from..to && (chatId == null || it.chatId == null || it.chatId == chatId) }
    }
}
