// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityWindowInfo
import site.bhavishya.agent.service.BhavishyaAccessibilityService

/**
 * Q102 (general stuck handling): tells the model, as a plain fact, when another window sits on top
 * of the app — a dialog, a popup, a system alert. No app-specific rules and no automatic clicks:
 * the model decides what to do (close it, go back, or ask the user).
 */
object OverlayProbe {
    /** One line for the model, or null when nothing is on top. Never throws. */
    fun describe(): String? = runCatching {
        val svc = BhavishyaAccessibilityService.getInstance() ?: return null
        val own = svc.packageName
        val windows = svc.windows
        try {
            val screen = Rect()
            windows.forEach { w -> val r = Rect(); w.getBoundsInScreen(r); screen.union(r) }
            val area = (screen.width().toLong() * screen.height()).coerceAtLeast(1L)
            // Windows are ordered top-first by layer; look at what sits above the main app window.
            val sorted = windows.sortedByDescending { it.layer }
            val main = sorted.lastOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: return null
            for (w in sorted) {
                if (w === main) break
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD || w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
                if (w.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) continue
                val pkg = runCatching { w.root?.let { r -> try { r.packageName?.toString() } finally { r.recycle() } } }.getOrNull()
                if (pkg == own) continue // Momo and his cards
                if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && pkg == "com.android.systemui") continue // status bar, shade
                val r = Rect(); w.getBoundsInScreen(r)
                val pct = (r.width().toLong() * r.height() * 100 / area).toInt()
                if (pct < 3) continue
                val kind = if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM) "system window" else "popup/dialog window"
                val title = w.title?.toString()?.takeIf { it.isNotBlank() }?.let { " titled \"${it.take(40)}\"" }.orEmpty()
                return "Note: a $kind$title from ${pkg ?: "another app"} is on top of the app, covering about $pct% of the screen."
            }
            null
        } finally {
            windows.forEach { it.recycle() }
        }
    }.getOrNull()
}
