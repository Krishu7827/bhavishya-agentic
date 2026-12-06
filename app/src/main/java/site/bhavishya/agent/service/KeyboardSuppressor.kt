// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import site.bhavishya.agent.utils.XLog

/**
 * Bhavishya never types with the on-screen keyboard — it injects text (ACTION_SET_TEXT, paste,
 * or the accessibility input connection). So the keyboard is useless while the agent works and
 * only covers the screen (and the next button the agent needs).
 *
 * Rule:
 *  - While a task runs, or for a moment around any text injection (auto-reply too), the soft
 *    keyboard is kept HIDDEN system-wide (AccessibilityService soft-keyboard show mode). Focusing
 *    or tapping a field no longer opens it; one already open closes at once.
 *  - When that ends, the field the agent typed into loses focus first, then the normal mode comes
 *    back — so the keyboard does not pop up after typing either.
 *  - Never inside Bhavishya's own screens: when the user is in our app (e.g. typing the next task
 *    in chat) the keyboard works normally.
 *  - Android resets the mode itself if the accessibility service stops, so it can't get stuck.
 *
 * Cost: one binder call when the state flips; nothing per frame, no effect on task speed.
 */
object KeyboardSuppressor {
    private const val TAG = "KeyboardSuppressor"
    private const val INJECT_WINDOW_MS = 2_500L

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val recheck = Runnable { apply("inject window over") }

    @Volatile private var taskRunning = false
    @Volatile private var injectUntil = 0L
    @Volatile private var appVisible = false
    private var hidden = false

    fun onTaskStarted() {
        taskRunning = true
        apply("task started")
    }

    fun onTaskEnded() {
        taskRunning = false
        apply("task ended")
    }

    /** Called right before any text injection into another app (also outside tasks, e.g. auto-reply). */
    fun onInjecting() {
        injectUntil = SystemClock.uptimeMillis() + INJECT_WINDOW_MS
        apply("injecting text")
        runCatching {
            main.removeCallbacks(recheck)
            main.postDelayed(recheck, INJECT_WINDOW_MS + 50)
        }
    }

    /** Bhavishya's own activity came to the front / went away. */
    fun onAppVisibility(visible: Boolean) {
        if (appVisible == visible) return
        appVisible = visible
        apply(if (visible) "our app in front" else "our app in background")
    }

    /** Fresh service connection: start from the system default, then re-apply our state. */
    fun onServiceConnected(service: AccessibilityService) {
        synchronized(this) {
            runCatching { service.softKeyboardController.setShowMode(AccessibilityService.SHOW_MODE_AUTO) }
            hidden = false
        }
        apply("service connected")
    }

    @Synchronized
    private fun apply(why: String) {
        val service = BhavishyaAccessibilityService.getInstance()
        if (service == null) {
            hidden = false
            return
        }
        val want = (taskRunning || SystemClock.uptimeMillis() < injectUntil) && !appVisible
        if (want == hidden) return
        try {
            if (!want) releaseForeignFocus(service)
            val mode = if (want) AccessibilityService.SHOW_MODE_HIDDEN else AccessibilityService.SHOW_MODE_AUTO
            val ok = service.softKeyboardController.setShowMode(mode)
            if (ok) hidden = want
            XLog.i(TAG, "keyboard ${if (want) "HIDDEN" else "AUTO"} ok=$ok ($why; task=$taskRunning, appVisible=$appVisible)")
        } catch (e: Exception) {
            XLog.e(TAG, "setShowMode failed ($why)", e)
        }
    }

    /** Drop input focus from the field the agent typed into, so restoring the mode can't reopen the keyboard. */
    private fun releaseForeignFocus(service: BhavishyaAccessibilityService) {
        val focused = runCatching { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull() ?: return
        try {
            if (focused.isEditable && focused.packageName?.toString() != service.packageName) {
                val cleared = focused.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
                XLog.d(TAG, "cleared input focus in ${focused.packageName}: $cleared")
            }
        } catch (e: Exception) {
            XLog.w(TAG, "clear focus failed: ${e.message}")
        }
    }
}
