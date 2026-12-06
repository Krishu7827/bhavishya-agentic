// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog

/**
 * "Momo ne kya kiya": the last things Momo did on his own (auto-replies), kept on this phone only,
 * so Kaam can show them. Only a record; nothing reads it to decide anything.
 */
object MomoLog {
    private const val KEY = "MOMO_DONE_LOG"
    private const val MAX = 50

    data class Entry(val at: Long, val contact: String, val text: String, val app: String)

    @JvmStatic
    fun addReply(contact: String, text: String, app: String) {
        runCatching {
            val arr = JSONArray(KVUtils.getString(KEY, "[]"))
            val next = JSONArray()
            next.put(JSONObject().put("at", System.currentTimeMillis()).put("c", contact).put("t", text.take(200)).put("a", app))
            for (i in 0 until minOf(arr.length(), MAX - 1)) next.put(arr.get(i))
            KVUtils.putString(KEY, next.toString())
        }.onFailure { XLog.w("MomoLog", "add failed: ${it.message}") }
    }

    /** Newest first. */
    fun recent(limit: Int = 10): List<Entry> = runCatching {
        val arr = JSONArray(KVUtils.getString(KEY, "[]"))
        (0 until minOf(arr.length(), limit)).map { i ->
            val o = arr.getJSONObject(i)
            Entry(o.optLong("at"), o.optString("c"), o.optString("t"), o.optString("a"))
        }
    }.getOrDefault(emptyList())

    fun clear() = KVUtils.putString(KEY, "[]")
}
