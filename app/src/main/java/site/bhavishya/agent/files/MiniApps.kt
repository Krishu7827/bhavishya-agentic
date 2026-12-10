// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.files

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Locale

/**
 * Mini apps (Q131, Q150, Q151, Q155, Q158, Q159): a web app from a zip (HTML/CSS/JS) installed inside
 * Bhavishya. Each lives in its own folder and runs on its own made-up web address, so its saved data
 * (localStorage) stays its own and survives updates: bringing the same zip again replaces the files
 * and keeps the data ("Updated").
 */
object MiniApps {
    private const val TAG = "MiniApps"
    private const val K_APPS = "mini_apps"
    private const val K_ALLOW = "mini_app_allow_"

    data class App(val id: String, val name: String, val dirPath: String, val entry: String, val icon: String?, val zipName: String, val at: Long) {
        val dir: File get() = File(dirPath)
        /** Its own web address: a different origin per app keeps each app's data apart. */
        val host: String get() = "$id.mini.bhavishya"
    }

    fun all(): List<App> = runCatching {
        val arr = JSONArray(KVUtils.getString(K_APPS, "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            App(o.optString("id"), o.optString("name"), o.optString("dir"), o.optString("entry"),
                o.optString("icon").takeIf { it.isNotEmpty() }, o.optString("zip"), o.optLong("at"))
        }.filter { File(it.dirPath, it.entry).isFile }
    }.getOrDefault(emptyList()).sortedByDescending { it.at }

    fun find(id: String?): App? = all().firstOrNull { it.id == id }

    private fun save(list: List<App>) {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(JSONObject().put("id", a.id).put("name", a.name).put("dir", a.dirPath).put("entry", a.entry)
                .put("icon", a.icon ?: "").put("zip", a.zipName).put("at", a.at))
        }
        KVUtils.putString(K_APPS, arr.toString())
    }

    /**
     * Installs the web app the inspector found ([r] with an entry page). Same zip name or same title as
     * an installed app → that app is updated in place (its data stays). Returns the app and whether
     * it was an update. Blocking.
     */
    fun install(r: FileInspector.Report, context: Context = BhavishyaApplication.instance): Pair<App, Boolean>? = runCatching {
        val entry = r.entry ?: return null
        val sourceDir = if (r.root.isDirectory) r.root else entry.parentFile ?: return null
        val zipName = r.source.name.substringAfter('_').ifBlank { r.source.name }
        val existing = all().firstOrNull { it.zipName.equals(zipName, true) || it.name.equals(r.title, true) }
        val id = existing?.id ?: (r.title + zipName + System.nanoTime()).hashCode().toUInt().toString(36)
        val target = File(File(ChatFiles.dir(context), ChatFiles.APPS).apply { mkdirs() }, id)
        if (target.exists()) target.deleteRecursively()
        sourceDir.copyRecursively(target, overwrite = true)
        val rel = entry.relativeTo(sourceDir).path
        val icon = findIcon(target, File(target, rel))
        val app = App(id, r.title.take(40), target.absolutePath, rel, icon, zipName, System.currentTimeMillis())
        save(listOf(app) + all().filter { it.id != id })
        ChatFiles.register(target, ChatFiles.Source.Unpacked, note = "Mini app", name = app.name, context = context)
        XLog.i(TAG, "${if (existing != null) "updated" else "installed"} a mini app (${r.files.size} files)")
        site.bhavishya.agent.utils.SessionTrace.event("mini_app", "name" to app.name, "updated" to (existing != null), "files" to r.files.size)
        app to (existing != null)
    }.onFailure { XLog.w(TAG, "install failed: ${it.message}") }.getOrNull()

    fun delete(id: String, context: Context = BhavishyaApplication.instance) {
        val app = find(id) ?: return
        runCatching { app.dir.deleteRecursively() }
        save(all().filter { it.id != id })
        ChatFiles.entries(context) // drops the gone folder from the index
        runCatching { ShortcutManagerCompat.removeDynamicShortcuts(context, listOf("mini_$id")) }
    }

    /** apple-touch-icon / manifest icon / favicon / icon.png, relative to the app folder. */
    private fun findIcon(dir: File, index: File): String? = runCatching {
        val head = index.readText().take(20_000)
        val linked = Regex("<link[^>]+rel=[\"'](apple-touch-icon|icon|shortcut icon)[\"'][^>]*href=[\"']([^\"'?#]+)", RegexOption.IGNORE_CASE)
            .findAll(head).map { it.groupValues[2] }.toList()
        val candidates = linked + listOf("icon.png", "icon-192.png", "logo.png", "favicon.png", "apple-touch-icon.png")
        candidates.asSequence().map { File(index.parentFile, it.removePrefix("/")) }
            .firstOrNull { it.isFile && it.extension.lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg", "webp") }
            ?.relativeTo(dir)?.path
    }.getOrNull()

    /** The app's icon, or a coloured circle with its first letter (Q158). */
    fun iconBitmap(app: App, px: Int): Bitmap {
        app.icon?.let { rel ->
            runCatching { BitmapFactory.decodeFile(File(app.dir, rel).absolutePath) }.getOrNull()?.let { src ->
                return Bitmap.createScaledBitmap(src, px, px, true)
            }
        }
        val colors = intArrayOf(0xFFE8833A.toInt(), 0xFF4C8DF6.toInt(), 0xFF2EAD6B.toInt(), 0xFFB45CE0.toInt(), 0xFFE0565B.toInt(), 0xFF1FA7A0.toInt())
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors[(app.name.hashCode() and 0x7fffffff) % colors.size] }
        c.drawCircle(px / 2f, px / 2f, px / 2f, fill)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt(); textSize = px * 0.46f; textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val letter = app.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•"
        c.drawText(letter, px / 2f, px / 2f - (text.descent() + text.ascent()) / 2f, text)
        return bmp
    }

    /** "Add to home screen": its own icon, opening straight into the app (Q159). */
    fun addToHome(context: Context, app: App): Boolean = runCatching {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val intent = Intent(context, site.bhavishya.agent.ui.files.MiniAppActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(site.bhavishya.agent.ui.files.MiniAppActivity.EXTRA_ID, app.id)
        val info = ShortcutInfoCompat.Builder(context, "mini_${app.id}")
            .setShortLabel(app.name.take(24))
            .setLongLabel(app.name)
            .setIcon(IconCompat.createWithAdaptiveBitmap(padded(iconBitmap(app, 192))))
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, info, null)
    }.onFailure { XLog.w(TAG, "pin failed: ${it.message}") }.getOrDefault(false)

    /** Adaptive icons crop the edges: the picture sits in the middle 2/3. */
    private fun padded(src: Bitmap): Bitmap {
        val size = 288
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(0xFFFFFFFF.toInt())
        val inner = 176
        val left = (size - inner) / 2f
        c.drawBitmap(Bitmap.createScaledBitmap(src, inner, inner, true), left, left, null)
        return out
    }

    // ---------------------------------------------------------------- phone features (Q155)

    enum class Feature { Camera, Mic, Location }

    /** null = not asked yet; true/false = the user's remembered answer for this app. */
    fun allowed(id: String, f: Feature): Boolean? =
        when (KVUtils.getString(K_ALLOW + id + "_" + f.name, "")) { "y" -> true; "n" -> false; else -> null }

    fun remember(id: String, f: Feature, yes: Boolean) = KVUtils.putString(K_ALLOW + id + "_" + f.name, if (yes) "y" else "n")
}
