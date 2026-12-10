// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.service

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import site.bhavishya.agent.ui.momo.MomoOverlay

/**
 * v4 bug: Momo and his cards sat on top of the keyboard. Overlay windows can't see another app's
 * keyboard, but the accessibility service can: on window changes it finds the keyboard window and
 * tells Momo where its top edge is (or that it closed). Debounced, main thread, no polling.
 */
object KeyboardWatch {
    // Session log: the keyboard opens through in-between tops (1439 → 994 in ~220 ms); wait until it settles.
    private const val DEBOUNCE_MS = 300L
    private val main = Handler(Looper.getMainLooper())
    private val check = Runnable { measure() }

    fun onEvent(type: Int) {
        if (type != AccessibilityEvent.TYPE_WINDOWS_CHANGED && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        main.removeCallbacks(check)
        main.postDelayed(check, DEBOUNCE_MS)
    }

    private fun measure() {
        val service = BhavishyaAccessibilityService.getInstance() ?: return
        val top = runCatching {
            val r = Rect()
            service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let {
                it.getBoundsInScreen(r)
                if (r.height() > 0) r.top else -1
            } ?: -1
        }.getOrDefault(-1)
        MomoOverlay.setKeyboardTop(top)
    }
}
