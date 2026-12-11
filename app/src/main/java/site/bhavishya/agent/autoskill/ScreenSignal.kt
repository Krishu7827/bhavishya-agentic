// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import site.bhavishya.agent.agent.PermissionConsentSession

/**
 * Event-driven waiting for Skills: no fixed sleeps. The accessibility service bumps [version] on
 * every screen change; [await] re-checks only after a change (at most every [MIN_GAP_MS]), plus a
 * slow safety check for screens that change without events (web views). Toasts ("Saved
 * successfully") are not in the screen tree, so the last few are kept here for checking results.
 */
object ScreenSignal {
    private const val MIN_GAP_MS = 60L
    private const val SAFETY_TICK_MS = 700L
    private const val SLICE_MS = 250L
    private const val TOAST_KEEP = 6

    private val lock = java.lang.Object()

    @Volatile
    var version: Long = 0L
        private set

    private class Toast(val at: Long, val text: String)
    private val toasts = ArrayDeque<Toast>()

    /** From BhavishyaAccessibilityService.onAccessibilityEvent (main thread). Cheap. */
    @JvmStatic
    fun onEvent(event: AccessibilityEvent?, ownPackage: String) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_SELECTED -> bump()
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (pkg == ownPackage) return
                if (event.className?.toString()?.contains("Toast") != true) return
                val text = event.text.joinToString(" ").trim()
                if (text.isEmpty()) return
                synchronized(toasts) {
                    toasts.addLast(Toast(SystemClock.elapsedRealtime(), text.take(120)))
                    while (toasts.size > TOAST_KEEP) toasts.removeFirst()
                }
                bump()
            }
        }
    }

    private fun bump() = synchronized(lock) {
        version++
        lock.notifyAll()
    }

    /** Toast texts shown since [sinceElapsed] (SystemClock.elapsedRealtime). */
    fun toastsSince(sinceElapsed: Long): List<String> = synchronized(toasts) {
        toasts.filter { it.at >= sinceElapsed }.map { it.text }
    }

    /**
     * Runs [probe] until it returns a value or [timeoutMs] passes. Stops at once when the run is
     * cancelled (throws InterruptedException).
     */
    fun <T : Any> await(timeoutMs: Long, probe: () -> T?): T? {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        var seen = Long.MIN_VALUE
        var lastProbe = 0L
        while (true) {
            PermissionConsentSession.checkCancellation()
            val now = SystemClock.elapsedRealtime()
            if (version != seen || now - lastProbe >= SAFETY_TICK_MS) {
                val gap = now - lastProbe
                if (gap < MIN_GAP_MS) Thread.sleep(MIN_GAP_MS - gap)
                seen = version
                lastProbe = SystemClock.elapsedRealtime()
                probe()?.let { return it }
            }
            val left = end - SystemClock.elapsedRealtime()
            if (left <= 0) return null
            synchronized(lock) {
                if (version == seen) lock.wait(minOf(left, SLICE_MS))
            }
        }
    }

    /** Waits until the screen changes after [from] (a [version] read before acting). False on timeout. */
    fun awaitChange(from: Long, timeoutMs: Long): Boolean {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            PermissionConsentSession.checkCancellation()
            if (version != from) return true
            val left = end - SystemClock.elapsedRealtime()
            if (left <= 0) return false
            synchronized(lock) {
                if (version == from) lock.wait(minOf(left, SLICE_MS))
            }
        }
    }

    /** Waits until no screen change for [quietMs] (an app settling after a tap), at most [maxMs]. */
    fun awaitQuiet(quietMs: Long, maxMs: Long) {
        val end = SystemClock.elapsedRealtime() + maxMs
        while (true) {
            val left = end - SystemClock.elapsedRealtime()
            if (left <= 0) return
            if (!awaitChange(version, minOf(quietMs, left))) return
        }
    }
}
