// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.XLog

/**
 * Finds a saved element on the current screen with one walk of the accessibility tree
 * (Bhavishya's own overlays are never part of it). Layer 1 of a skill run; [recover] is layer 2.
 */
object NodeFinder {
    private const val TAG = "SkillFind"
    private const val MAX_NODES = 700
    private const val MAX_SCROLLS = 6

    class Seen(val node: AccessibilityNodeInfo, val facts: NodeFacts)

    /** Visible elements that carry a name or can be tapped / typed into. */
    fun snapshot(service: BhavishyaAccessibilityService): List<Seen> {
        val root = service.getRootInActiveWindow() ?: return emptyList()
        val dm = service.resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1).toFloat()
        val h = dm.heightPixels.coerceAtLeast(1).toFloat()
        val out = ArrayList<Seen>(128)
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        val r = Rect()
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val n = stack.removeLast()
            visited++
            val visible = n.isVisibleToUser
            if (visible) {
                val text = n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
                val desc = n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
                val id = n.viewIdResourceName
                if (text != null || desc != null || id != null || n.isClickable || n.isEditable || n.isLongClickable) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty) {
                        out.add(
                            Seen(
                                n,
                                NodeFacts(
                                    id = id,
                                    text = if (n.isEditable) null else text,
                                    desc = desc,
                                    cls = n.className?.toString(),
                                    label = if (n.isEditable) hint(n) else if (text == null && desc == null) innerText(n) else null,
                                    x = r.exactCenterX() / w,
                                    y = r.exactCenterY() / h,
                                    clickable = n.isClickable || n.isLongClickable,
                                    editable = n.isEditable,
                                ),
                            )
                        )
                    }
                }
            }
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.addLast(it) }
        }
        return out
    }

    /** Package of the app in front, or null. */
    fun frontPackage(service: BhavishyaAccessibilityService): String? =
        service.getRootInActiveWindow()?.packageName?.toString()

    /**
     * The element for [want], or null. [action] decides what counts: SET_TEXT needs a text field.
     * [relaxed]: recovery pass (changed id allowed, other app in front allowed).
     */
    fun find(
        service: BhavishyaAccessibilityService,
        want: Find,
        action: StepAction,
        mustText: Boolean,
        strict: Boolean,
        relaxed: Boolean,
    ): Seen? {
        if (!relaxed && !want.pkg.isNullOrBlank()) {
            val front = frontPackage(service)
            if (front != null && front != want.pkg) return null
        }
        val seen = snapshot(service)
        val cands = seen.asSequence()
            .filter { if (action == StepAction.SET_TEXT) it.facts.editable else true }
            .map { LocatorScore.Scored(it, LocatorScore.score(want, it.facts, mustText, relaxed), it.facts) }
            .toList()
        val min = if (relaxed) LocatorScore.MIN_RELAXED else LocatorScore.MIN
        val best = LocatorScore.best(cands, want, min, strict) ?: return null
        XLog.d(TAG, "found '${want.shown ?: want.id}' score=${best.score} relaxed=$relaxed")
        return best.item
    }

    /**
     * Layer 2: relaxed matching, closing a known popup (only "not now / later / skip / close"
     * buttons), then scrolling the main list to look for it.
     */
    fun recover(
        service: BhavishyaAccessibilityService,
        want: Find,
        action: StepAction,
        mustText: Boolean,
        strict: Boolean,
    ): Seen? {
        find(service, want, action, mustText, strict, relaxed = true)?.let { return it }

        if (dismissPopup(service)) {
            ScreenSignal.await(1_500L) { find(service, want, action, mustText, strict, relaxed = true) }?.let { return it }
        }

        val scroller = mainScroller(service) ?: return null
        for (i in 1..MAX_SCROLLS) {
            val v = ScreenSignal.version
            val moved = runCatching {
                service.performNodeAction(scroller, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)
            }.getOrDefault(false)
            if (!moved) break
            ScreenSignal.awaitChange(v, 800L)
            ScreenSignal.awaitQuiet(120L, 600L)
            find(service, want, action, mustText, strict, relaxed = true)?.let {
                XLog.i(TAG, "found after $i scroll(s)")
                return it
            }
        }
        return null
    }

    private val DISMISS = listOf(
        "not now", "later", "maybe later", "skip", "no thanks", "close", "dismiss", "got it",
        "अभी नहीं", "बाद में", "छोड़ें", "बंद करें",
    )

    /** Taps one "not now / skip / close" style button if a popup shows one. */
    fun dismissPopup(service: BhavishyaAccessibilityService): Boolean {
        val hit = snapshot(service).firstOrNull { s ->
            val label = s.facts.text ?: s.facts.desc ?: s.facts.label
            s.facts.clickable && !s.facts.editable && label != null && label.length <= 20 &&
                DISMISS.any { d -> TextMatch.norm(label) == TextMatch.norm(d) }
        } ?: return false
        XLog.i(TAG, "closing popup via '${hit.facts.text ?: hit.facts.desc}'")
        return runCatching { service.clickNode(hit.node) }.getOrDefault(false)
    }

    /** The biggest scrollable area on screen. */
    private fun mainScroller(service: BhavishyaAccessibilityService): AccessibilityNodeInfo? {
        val root = service.getRootInActiveWindow() ?: return null
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val n = stack.removeLast()
            visited++
            if (n.isScrollable && n.isVisibleToUser) {
                n.getBoundsInScreen(r)
                val area = r.width().toLong() * r.height().toLong()
                if (area > bestArea) { bestArea = area; best = n }
            }
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.addLast(it) }
        }
        return best
    }

    /** True when any of [texts] is on screen (whole words). */
    fun anyText(service: BhavishyaAccessibilityService, texts: List<String>): String? {
        if (texts.isEmpty()) return null
        val shown = snapshot(service).mapNotNull { it.facts.text ?: it.facts.desc }
        for (t in texts) {
            if (t.isBlank()) continue
            shown.firstOrNull { TextMatch.containsWords(it, t) || TextMatch.similarity(it, t) >= 0.9 }?.let { return t }
        }
        return null
    }

    /** All plain texts on screen (for "what appeared after the last tap"). */
    fun screenTexts(service: BhavishyaAccessibilityService): Set<String> =
        snapshot(service).mapNotNull { it.facts.text ?: it.facts.desc }.map { it.take(60) }.toSet()

    private fun hint(n: AccessibilityNodeInfo): String? =
        if (android.os.Build.VERSION.SDK_INT >= 26) n.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.take(80) else null

    /** First text inside a container (an icon button with a caption), two levels deep. */
    fun innerText(n: AccessibilityNodeInfo, depth: Int = 0): String? {
        if (depth > 2) return null
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val t = (c.text ?: c.contentDescription)?.toString()?.trim()
            if (!t.isNullOrEmpty()) return t.take(80)
            innerText(c, depth + 1)?.let { return it }
        }
        return null
    }
}
