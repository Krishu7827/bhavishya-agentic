// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.files

import android.content.Context
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.ui.chat.ChatFiles.Kind
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * The phone's own code looks inside a file, zip or folder the moment it arrives (Q147/Q148) — not the
 * AI. It unpacks zips safely, counts what is inside and decides what it is (a web app, photos,
 * documents, music, an app installer, a code project, a mix). The chat shows a "What's inside" card
 * with 1–3 ready buttons that run directly; the AI only gets a short summary ([promptSection]).
 * Built for a cheaper model: nothing here needs it to be clever.
 */
object FileInspector {
    private const val TAG = "FileInspector"
    const val MAX_BYTES = 200L * 1024 * 1024
    const val MAX_FILES = 2000
    private const val MAX_NESTED = 2
    private const val UNPACKED = "unpacked"

    /** What a zip or folder holds, as one word. */
    enum class Inside { WebApp, Photos, Docs, Media, Installer, Code, Mixed, Single, Empty, TooBig, Locked, Broken }

    /** The buttons the card can show (each runs without the AI, except [Explain] and [Send]). */
    enum class Act { Run, AddHome, Album, SaveGallery, Send, Files, Open, Play, SavePhone, Install, Browse, Explain }

    data class Report(
        val source: File,
        /** The unpacked folder (zip / folder) or the file itself. */
        val root: File,
        val inside: Inside,
        val title: String,
        /** One short line ("3 files · web app · 48 KB"). */
        val summary: String,
        val actions: List<Act>,
        val files: List<File> = emptyList(),
        /** For web apps: the page to open. */
        val entry: File? = null,
        val pages: Int = 0,
        val note: String = "",
    )

    private val cache = ConcurrentHashMap<String, Report>()

    /** Looks at [f] (any thread; zips are unpacked once and cached). */
    fun inspect(f: File, context: Context = BhavishyaApplication.instance): Report {
        val key = f.absolutePath + "|" + f.lastModified()
        cache[key]?.let { return it }
        val report = runCatching { look(f, context) }.getOrElse {
            XLog.w(TAG, "inspect failed: ${it.message}")
            Report(f, f, Inside.Broken, ChatFiles.shownName(f), "", emptyList(), note = it.message.orEmpty())
        }
        cache[key] = report
        site.bhavishya.agent.utils.SessionTrace.event("file_inspected", "name" to report.title, "inside" to report.inside.name,
            "summary" to report.summary, "actions" to report.actions.map { it.name }, "files" to report.files.size)
        return report
    }

    private fun look(f: File, context: Context): Report {
        val name = ChatFiles.shownName(f)
        if (f.isDirectory) return classify(f, f, name, context)
        return when (ChatFiles.kindOf(f)) {
            Kind.Zip -> {
                val out = unpackTarget(f, context)
                val problem = if (out.isDirectory && out.list()?.isNotEmpty() == true) null else unzip(f, out, 0)
                when (problem) {
                    null -> classify(f, out, name.removeSuffix(".zip").removeSuffix(".ZIP"), context)
                    Inside.TooBig -> { out.deleteRecursively(); Report(f, out, Inside.TooBig, name, "", emptyList()) }
                    else -> { out.deleteRecursively(); Report(f, out, problem, name, "", emptyList()) }
                }
            }
            Kind.Pdf -> {
                val pages = ChatFiles.pdfPageCount(f)
                val locked = pages == 0 && PdfLock.state(f) == PdfLock.State.Locked
                Report(f, f, Inside.Single, name, if (locked) "PDF · locked with a password (the user opens it in the viewer) · ${ChatFiles.sizeText(f.length())}"
                    else "PDF · $pages page${if (pages == 1) "" else "s"} · ${ChatFiles.sizeText(f.length())}",
                    listOf(Act.Open, Act.Send), listOf(f), pages = pages)
            }
            Kind.Image -> Report(f, f, Inside.Single, name, "Photo · ${ChatFiles.sizeText(f.length())}", listOf(Act.Open, Act.Send, Act.SaveGallery), listOf(f))
            Kind.Video, Kind.Audio -> Report(f, f, Inside.Single, name, "${if (ChatFiles.kindOf(f) == Kind.Video) "Video" else "Audio"} · ${ChatFiles.sizeText(f.length())}",
                listOf(Act.Play, Act.Send, Act.SavePhone), listOf(f))
            Kind.Apk -> Report(f, f, Inside.Installer, name, "App installer · ${ChatFiles.sizeText(f.length())}", listOf(Act.Install, Act.SavePhone), listOf(f))
            Kind.Text, Kind.Json, Kind.Table -> {
                if (f.extension.lowercase(Locale.ROOT) in setOf("html", "htm")) {
                    Report(f, f.parentFile ?: f, Inside.WebApp, name, "Web page · ${ChatFiles.sizeText(f.length())}", listOf(Act.Run, Act.AddHome), listOf(f), entry = f)
                } else Report(f, f, Inside.Single, name, "${typeWord(ChatFiles.kindOf(f))} · ${ChatFiles.sizeText(f.length())}", listOf(Act.Open, Act.Send), listOf(f))
            }
            else -> Report(f, f, Inside.Single, name, "${typeWord(ChatFiles.kindOf(f))} · ${ChatFiles.sizeText(f.length())}", listOf(Act.Open, Act.Send, Act.SavePhone), listOf(f))
        }
    }

    private fun unpackTarget(zip: File, context: Context): File =
        File(File(ChatFiles.dir(context), UNPACKED).apply { mkdirs() }, "${zip.nameWithoutExtension.take(40)}_${(zip.absolutePath + zip.lastModified()).hashCode().toUInt()}")

    /**
     * Safe unzip (Q152): at most 200 MB and 2000 files, nothing written outside [out], zips inside
     * zips opened up to 2 levels. Returns null when fine, otherwise what went wrong.
     */
    private fun unzip(zip: File, out: File, level: Int): Inside? {
        var bytes = 0L
        var count = 0
        val base = out.canonicalPath + File.separator
        try {
            ZipFile(zip).use { z ->
                val entries = z.entries().toList()
                if (entries.any { it.isEncryptedFlag() }) return Inside.Locked
                if (entries.size > MAX_FILES) return Inside.TooBig
                if (entries.sumOf { it.size.coerceAtLeast(0) } > MAX_BYTES) return Inside.TooBig
                out.mkdirs()
                for (e in entries) {
                    val target = File(out, e.name)
                    // Zip-slip: a name like "../../x" must never leave the folder.
                    if (!target.canonicalPath.startsWith(base) && target.canonicalPath != out.canonicalPath) {
                        XLog.w(TAG, "blocked a path outside the folder: ${e.name.take(60)}")
                        continue
                    }
                    if (e.isDirectory) { target.mkdirs(); continue }
                    if (e.name.startsWith("__MACOSX/") || target.name == ".DS_Store") continue
                    target.parentFile?.mkdirs()
                    z.getInputStream(e).use { input ->
                        target.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                bytes += n
                                if (bytes > MAX_BYTES) return Inside.TooBig // a zip bomb lies about sizes
                                output.write(buf, 0, n)
                            }
                        }
                    }
                    count++
                    if (count > MAX_FILES) return Inside.TooBig
                    if (level < MAX_NESTED && target.extension.equals("zip", true)) {
                        val inner = File(target.parentFile, target.nameWithoutExtension)
                        if (unzip(target, inner, level + 1) == null) target.delete()
                    }
                }
            }
        } catch (e: java.util.zip.ZipException) {
            XLog.w(TAG, "broken zip: ${e.message}")
            return if (e.message.orEmpty().contains("encrypt", ignoreCase = true)) Inside.Locked else Inside.Broken
        }
        return null
    }

    private fun java.util.zip.ZipEntry.isEncryptedFlag(): Boolean =
        runCatching { (javaClass.getDeclaredField("flag").apply { isAccessible = true }.getInt(this) and 1) == 1 }.getOrDefault(false)

    private fun classify(source: File, root: File, title: String, context: Context): Report {
        val all = root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") && "__MACOSX" !in it.path }.toList()
        if (all.isEmpty()) return Report(source, root, Inside.Empty, title, "Empty", emptyList())
        val kinds = all.groupingBy { ChatFiles.kindOf(it) }.eachCount()
        val size = ChatFiles.sizeText(all.sumOf { it.length() })
        val n = all.size
        fun count(k: Kind) = kinds[k] ?: 0
        val html = all.filter { it.extension.lowercase(Locale.ROOT) in setOf("html", "htm") }
        val index = html.filter { it.name.equals("index.html", true) || it.name.equals("index.htm", true) }.minByOrNull { it.path.length }
            ?: html.singleOrNull()
        val codeExt = setOf("py", "kt", "java", "ts", "tsx", "go", "rs", "c", "cpp", "h", "rb", "php", "swift", "gradle", "kts")
        val codeMarkers = all.any { it.name in setOf("package.json", "requirements.txt", "build.gradle", "build.gradle.kts", "pom.xml", "Cargo.toml", "go.mod") } ||
            all.count { it.extension.lowercase(Locale.ROOT) in codeExt } >= 2
        val media = count(Kind.Video) + count(Kind.Audio)
        val docs = count(Kind.Pdf) + count(Kind.Doc) + count(Kind.Table) + count(Kind.Text) + count(Kind.Json)
        return when {
            index != null && runnable(index) ->
                Report(source, root, Inside.WebApp, titleOf(index) ?: title, "$n file${if (n == 1) "" else "s"} · web app · $size",
                    listOf(Act.Run, Act.AddHome, Act.Files), all, entry = index)
            count(Kind.Apk) > 0 && count(Kind.Apk) == n -> Report(source, root, Inside.Installer, title, "App installer · $size", listOf(Act.Install, Act.SavePhone), all)
            codeMarkers -> Report(source, root, Inside.Code, title, "$n files · code project · $size", listOf(Act.Browse, Act.Explain), all,
                note = readme(all))
            count(Kind.Image) == n -> Report(source, root, Inside.Photos, title, "$n photo${if (n == 1) "" else "s"} · $size",
                listOf(Act.Album, Act.SaveGallery, Act.Send), all)
            media == n -> Report(source, root, Inside.Media, title, "$n ${if (count(Kind.Video) > 0) "video/music" else "music"} file${if (n == 1) "" else "s"} · $size",
                listOf(Act.Play, Act.SavePhone), all)
            docs == n -> Report(source, root, Inside.Docs, title, "$n document${if (n == 1) "" else "s"} · $size", listOf(Act.Files, Act.Open, Act.Send), all,
                pages = if (n == 1 && count(Kind.Pdf) == 1) ChatFiles.pdfPageCount(all[0]) else 0)
            else -> Report(source, root, Inside.Mixed, title, mixLine(kinds, n, size), listOf(Act.Files, Act.Explain), all)
        }
    }

    /** A built page that runs as-is (not a project that still needs `npm run build`). */
    private fun runnable(index: File): Boolean = runCatching {
        val head = index.bufferedReader().use { r -> CharArray(16384).let { buf -> String(buf, 0, r.read(buf).coerceAtLeast(0)) } }
        !(head.contains("%PUBLIC_URL%") || Regex("src=[\"'](/)?src/[^\"']+\\.(tsx|ts|jsx)[\"']").containsMatchIn(head))
    }.getOrDefault(true)

    private fun mixLine(kinds: Map<Kind, Int>, n: Int, size: String): String {
        val parts = kinds.entries.sortedByDescending { it.value }.take(3).joinToString(", ") { "${it.value} ${typeWord(it.key).lowercase(Locale.ROOT)}" }
        return "$n files ($parts) · $size"
    }

    private fun typeWord(k: Kind): String = when (k) {
        Kind.Image -> "Photo"; Kind.Pdf -> "PDF"; Kind.Text -> "Text"; Kind.Table -> "Table"; Kind.Json -> "JSON"
        Kind.Video -> "Video"; Kind.Audio -> "Audio"; Kind.Zip -> "Zip"; Kind.Apk -> "App"; Kind.Doc -> "Document"
        Kind.Folder -> "Folder"; Kind.MiniApp -> "Mini app"; Kind.Other -> "File"
    }

    private fun titleOf(html: File): String? = runCatching {
        val head = html.bufferedReader().use { r -> CharArray(8192).let { buf -> String(buf, 0, r.read(buf).coerceAtLeast(0)) } }
        Regex("<title[^>]*>([^<]{1,60})</title>", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun readme(all: List<File>): String = runCatching {
        all.firstOrNull { it.name.lowercase(Locale.ROOT).startsWith("readme") }?.readText()?.take(600)?.trim().orEmpty()
    }.getOrDefault("")

    // ---------------------------------------------------------------- for the AI

    private val ATTACHED = Regex("\\[Attached file: ([^\\]]+)]")

    /**
     * "## Files in this request": what each attached file is, already worked out on the phone, so
     * the model never has to open a zip or guess a type.
     */
    fun promptSection(request: String): String {
        val files = ATTACHED.findAll(request).map { File(it.groupValues[1].trim()) }.filter { it.exists() }.toList()
        if (files.isEmpty()) return ""
        return buildString {
            append("\n\n## Files in this request (already looked at on the phone)\n")
            files.take(5).forEach { f ->
                val r = inspect(f)
                append("- ${r.title}: ${r.summary.ifBlank { r.inside.name }} (path ${f.absolutePath})")
                if (r.root != f) append("; unpacked at ${r.root.absolutePath}")
                if (r.entry != null) append("; opens with open_file(path=${f.absolutePath}, action=run)")
                if (r.inside == Inside.Single && ChatFiles.kindOf(f) == Kind.Pdf && r.pages > 3) {
                    append("; you can see pages 1–3 of ${r.pages} — ask which pages if the answer is not there")
                }
                append('\n')
                when {
                    r.inside == Inside.Code && r.note.isNotBlank() -> append("  README: ${r.note.replace('\n', ' ').take(400)}\n")
                    r.inside in setOf(Inside.Docs, Inside.Mixed, Inside.Code, Inside.Photos) ->
                        append("  Files: ${r.files.take(12).joinToString { it.relativeTo(r.root).path }}${if (r.files.size > 12) " …" else ""}\n")
                    ChatFiles.kindOf(f) in setOf(Kind.Text, Kind.Table, Kind.Json) -> excerpt(f)?.let { append("  Starts with: $it\n") }
                }
            }
            append("Use these files as described; to send one use whatsapp_share(file_path=…) or share_file; to open/run use open_file.\n")
        }
    }

    private fun excerpt(f: File): String? = runCatching {
        f.bufferedReader().use { r -> CharArray(700).let { buf -> String(buf, 0, r.read(buf).coerceAtLeast(0)) } }
            .replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}
