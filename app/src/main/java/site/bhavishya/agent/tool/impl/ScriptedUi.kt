// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.agent.PermissionConsentSession
import site.bhavishya.agent.service.BhavishyaAccessibilityService

/** Small helpers for tools that script a screen themselves, without a model call between taps. */
internal object ScriptedUi {
    private const val POLL_MS = 250L

    class Item(val label: String, val bounds: Rect, val node: AccessibilityNodeInfo)

    /** A step failed; the message is shown to the model. */
    class Failed(message: String) : Exception(message)

    /** Returns [probe]'s first non-null value, or null after [timeoutMs]. Stops when the task is stopped. */
    fun <T : Any> waitFor(timeoutMs: Long, probe: () -> T?): T? {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            PermissionConsentSession.checkCancellation()
            probe()?.let { return it }
            if (SystemClock.elapsedRealtime() >= end) return null
            pause(POLL_MS)
        }
    }

    fun pause(ms: Long) {
        Thread.sleep(ms)
        PermissionConsentSession.checkCancellation()
    }

    /** Visible nodes that carry a text or description. */
    fun items(service: BhavishyaAccessibilityService): List<Item> {
        val found = ArrayList<Item>()
        walk(service.getRootInActiveWindow()) { node ->
            val label = (node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription)?.toString()
            if (!label.isNullOrBlank() && node.isVisibleToUser) {
                found.add(Item(label, Rect().also { node.getBoundsInScreen(it) }, node))
            }
        }
        return found
    }

    fun nodes(service: BhavishyaAccessibilityService, matches: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val found = ArrayList<AccessibilityNodeInfo>()
        walk(service.getRootInActiveWindow()) { node ->
            if (node.isVisibleToUser && matches(node)) found.add(node)
        }
        return found
    }

    fun editables(service: BhavishyaAccessibilityService) =
        nodes(service) { it.isEditable || it.className?.contains("EditText") == true }

    /** The bottom-most text field: the message box in a chat. */
    fun composer(service: BhavishyaAccessibilityService) = editables(service).maxByOrNull { bottomOf(it) }

    fun bottomOf(node: AccessibilityNodeInfo): Int = Rect().also { node.getBoundsInScreen(it) }.bottom

    fun click(service: BhavishyaAccessibilityService, what: String, timeoutMs: Long = 6_000, matches: (String) -> Boolean) {
        val item = waitFor(timeoutMs) { items(service).firstOrNull { matches(it.label) } }
            ?: throw Failed("$what not found.")
        if (!service.clickNode(item.node)) throw Failed("$what could not be tapped.")
        pause(350)
    }

    /** Starts an activity; through the accessibility service when possible, so it also works in the background. */
    fun start(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val service = BhavishyaAccessibilityService.getInstance()
        if (service != null) {
            service.requireOrdinaryScreen()
            service.startActivity(intent)
        } else {
            PermissionConsentSession.checkCancellation()
            BhavishyaApplication.instance.startActivity(intent)
        }
    }

    private fun walk(node: AccessibilityNodeInfo?, visit: (AccessibilityNodeInfo) -> Unit) {
        if (node == null) return
        visit(node)
        for (i in 0 until node.childCount) walk(node.getChild(i), visit)
    }
}
