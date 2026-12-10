// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.utils

import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Test-session recorder (debug builds only, or when "test_recording" is switched on): everything that
 * happens while you test, as one line of JSON per event — what you said (all of Google's guesses and
 * which one was used), what you typed, every task, every agent step with its tool, parameters and
 * result, the AI's words, Momo's states and cards, what you tapped on him, the wake word, the keyboard,
 * files. Your own notes too: a chat message starting with "#" is saved here and not sent to the AI.
 *
 * File: <app files>/session_trace/trace_<day>.jsonl (a new file each day, capped at 60 MB). Pull it with
 *   adb exec-out run-as site.bhavishya.agent tar -cf - files/session_trace | tar -xf - -C .claude-work
 * Nothing leaves the phone by itself.
 */
object SessionTrace {
    private const val DIR = "session_trace"
    private const val MAX_BYTES = 60L * 1024 * 1024
    private const val MAX_TEXT = 4000

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "SessionTrace").apply { isDaemon = true } }
    private val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    val enabled: Boolean
        get() = site.bhavishya.agent.BuildConfig.DEBUG || KVUtils.getBoolean("test_recording", false)

    /** One event. [data] values are written as text/numbers/booleans; long text is cut at 4000 chars. */
    @JvmStatic
    fun event(type: String, vararg data: Pair<String, Any?>) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        val thread = Thread.currentThread().name
        io.execute {
            runCatching {
                val o = JSONObject().put("t", clock.format(Date(now))).put("ms", now).put("type", type).put("thread", thread)
                data.forEach { (k, v) ->
                    when (v) {
                        null -> Unit
                        is Number, is Boolean -> o.put(k, v)
                        is Collection<*> -> o.put(k, org.json.JSONArray(v.map { it?.toString()?.take(MAX_TEXT) }))
                        else -> o.put(k, v.toString().take(MAX_TEXT))
                    }
                }
                val f = file(now) ?: return@runCatching
                if (f.length() > MAX_BYTES) return@runCatching
                f.appendText(o.toString() + "\n")
            }
        }
    }

    /** Java-friendly: key, value, key, value… */
    @JvmStatic
    fun eventKV(type: String, vararg kv: Any?) {
        if (!enabled) return
        val pairs = kv.toList().chunked(2).filter { it.size == 2 }.map { (k, v) -> k.toString() to v }
        event(type, *pairs.toTypedArray())
    }

    /** A note you wrote while testing ("#yahan galat hua"). */
    fun note(text: String) = event("note", "text" to text)

    private fun file(now: Long): File? {
        val app = runCatching { BhavishyaApplication.instance }.getOrNull() ?: return null
        val dir = File(app.filesDir, DIR).apply { mkdirs() }
        return File(dir, "trace_${day.format(Date(now))}.jsonl")
    }
}
