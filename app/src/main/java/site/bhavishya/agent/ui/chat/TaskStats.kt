// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import site.bhavishya.agent.utils.KVUtils

/**
 * The finished-task card (Q77/Q78): time taken, steps, tokens and how the internet was — shown
 * only when the task is over, never live while it runs. Stored in the chat as one SYSTEM line with
 * a marker, so it survives saving and reopening the chat.
 */
data class TaskStats(
    val ms: Long,
    val steps: Int,
    val tokens: String,
    val net: Net,
    val ok: Boolean,
) {
    enum class Net { Wifi, Good, Ok, Weak, Off }

    fun encode(): String = "$MARK$ms|$steps|${tokens.replace("|", "")}|${net.name}|${if (ok) 1 else 0}"

    companion object {
        const val MARK = "⟦task⟧"

        fun isStats(content: String) = content.startsWith(MARK)

        fun decode(content: String): TaskStats? = runCatching {
            val p = content.removePrefix(MARK).split('|')
            TaskStats(p[0].toLong(), p[1].toInt(), p[2], Net.valueOf(p[3]), p.getOrNull(4) != "0")
        }.getOrNull()

        /** How the connection is right now (Wi-Fi, or mobile speed). */
        fun network(context: Context): Net = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return Net.Off
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return Net.Off
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return Net.Off
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return Net.Wifi
            val kbps = caps.linkDownstreamBandwidthKbps
            when {
                kbps >= 10_000 -> Net.Good
                kbps >= 1_500 -> Net.Ok
                else -> Net.Weak
            }
        }.getOrDefault(Net.Off)

        /** "1m 12s" / "8s". */
        fun duration(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(1)
            return if (s >= 60) "${s / 60}m ${s % 60}s" else "${s}s"
        }
    }
}

/** Chats pinned to the top of the sidebar (Q111). */
object ChatPins {
    private const val KEY = "chat_pins"

    fun all(): Set<String> = KVUtils.getString(KEY, "").split('\n').filter { it.isNotBlank() }.toSet()

    fun isPinned(id: String?): Boolean = id != null && id in all()

    fun toggle(id: String) {
        val now = all().toMutableSet()
        if (!now.add(id)) now.remove(id)
        KVUtils.putString(KEY, now.joinToString("\n"))
    }
}
