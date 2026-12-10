// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.XLog

/**
 * Q244: the phone's launchable apps go into the model's context (Device Info), so it knows at once that "Zepto",
 * "PhonePe" or a regional app exists and its exact package — no get_installed_apps round trip, no guessing a
 * package that isn't installed. Compact ("Name=package; …", user-installed apps first, at most 220), cached 10 min.
 */
object InstalledAppsContext {
    private const val TAG = "InstalledAppsContext"
    private const val TTL_MS = 10 * 60_000L
    private const val MAX_APPS = 220

    @Volatile private var cached: String? = null
    @Volatile private var cachedAt = 0L

    fun section(): String {
        val now = SystemClock.elapsedRealtime()
        cached?.takeIf { now - cachedAt < TTL_MS }?.let { return it }
        val text = runCatching { build() }.onFailure { XLog.w(TAG, "app list failed: ${it.javaClass.simpleName}") }.getOrDefault("")
        cached = text
        cachedAt = now
        return text
    }

    /** Call after an app is installed or removed (optional; the cache also expires by itself). */
    fun invalidate() { cached = null }

    private fun build(): String {
        val app = BhavishyaApplication.instance
        val pm = app.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val rows = pm.queryIntentActivities(launcher, 0)
            .asSequence()
            .map { it.activityInfo }
            .filter { it.packageName != app.packageName }
            .distinctBy { it.packageName }
            .map { info ->
                val system = (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (info.applicationInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                Triple(info.loadLabel(pm).toString().replace(Regex("[;=\\n]"), " ").trim(), info.packageName, system)
            }
            .filter { it.first.isNotEmpty() }
            .sortedWith(compareBy({ it.third }, { it.first.lowercase() }))   // the user's own apps first
            .toList()
        if (rows.isEmpty()) return ""
        val shown = rows.take(MAX_APPS)
        return buildString {
            append("\n## Installed apps on this phone (").append(rows.size).append(")\n")
            append("Name=package. Use these exact packages with open_app; if an app is not listed it is not installed ")
            append("(say so, or offer the Play Store). Call get_installed_apps only to re-check after an install.\n")
            append(shown.joinToString("; ") { "${it.first}=${it.second}" })
            if (rows.size > shown.size) append("; … ").append(rows.size - shown.size).append(" more system apps")
            append("\n")
        }
    }
}
