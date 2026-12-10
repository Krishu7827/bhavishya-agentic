// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.media

import android.content.Context
import android.graphics.Rect
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.SessionTrace
import site.bhavishya.agent.utils.XLog

/**
 * Q167/Q178: after Bhavishya starts a song or video, ads are handled with no AI and no touch from the user.
 * For [WATCH_MS] the app that is playing is watched (accessibility events, debounced):
 *  - a tappable "Skip / Skip ad / विज्ञापन छोड़ें" button → tapped as soon as it appears;
 *  - an ad that can't be skipped ("Ad", "Sponsored", "विज्ञापन" on screen, no Skip) → music muted, and the
 *    sound comes back when the ad is gone. Momo says it once, short.
 * By button text, not by app — the same code works for YouTube, Spotify, JioSaavn, any player.
 */
object AdWatch {
    private const val TAG = "AdWatch"
    private const val WATCH_MS = 5 * 60_000L
    private const val CHECK_MS = 350L
    private const val GONE_MS = 1_500L

    private val skip = Regex(
        "^(skip( ad| ads| trial)?|skip ad[s]?\\s*[›>]?|विज्ञापन छोड़ें|छोड़ें|स्किप करें|skip karein)\\s*[›>]?$",
        RegexOption.IGNORE_CASE,
    )
    private val adLabel = Regex(
        "^(ad|ads|sponsored|advertisement|promoted|विज्ञापन|प्रायोजित)(\\s*[·•:\\-].*)?$|^ad \\d|^ad · |\\bad \\d+ of \\d+\\b|^your video will play after ad",
        RegexOption.IGNORE_CASE,
    )

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var pkg: String? = null
    @Volatile private var until = 0L
    private var muted = false
    private var adSeenAt = 0L
    private var told = false
    private var skipped = 0
    private val check = Runnable { look() }

    private val audio get() = BhavishyaApplication.instance.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Called by play_media once something starts playing in [packageName]. */
    fun start(packageName: String) {
        main.post {
            if (pkg != packageName) restore()
            pkg = packageName
            until = SystemClock.elapsedRealtime() + WATCH_MS
            told = false
            skipped = 0
            XLog.i(TAG, "watching $packageName for ads")
            SessionTrace.event("ad_watch", "app" to packageName)
            main.removeCallbacks(check)
            main.postDelayed(check, 1_000)
        }
    }

    /** From the accessibility service: something changed on screen. */
    fun onEvent(event: AccessibilityEvent?) {
        val p = pkg ?: return
        if (event == null || event.packageName?.toString() != p) return
        if (SystemClock.elapsedRealtime() > until) { stop(); return }
        main.removeCallbacks(check)
        main.postDelayed(check, CHECK_MS)
    }

    private fun stop() {
        main.removeCallbacks(check)
        restore()
        pkg = null
    }

    private fun look() {
        val p = pkg ?: return
        if (SystemClock.elapsedRealtime() > until) { stop(); return }
        val service = BhavishyaAccessibilityService.getInstance() ?: return
        val root = service.rootInActiveWindow
        if (root == null || root.packageName?.toString() != p) {
            // The player went to the background: an ad can still play, but we can't see it; keep checking slowly.
            main.postDelayed(check, 2_000); return
        }
        var skipNode: AccessibilityNodeInfo? = null
        var adOnScreen = false
        walk(root) { n ->
            if (!n.isVisibleToUser) return@walk
            val label = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
            if (label.isEmpty() || label.length > 60) return@walk
            if (skipNode == null && skip.matches(label) && n.isEnabled) skipNode = n
            if (adLabel.containsMatchIn(label)) adOnScreen = true
        }
        val target = skipNode?.let { clickable(it) }
        if (target != null) {
            val ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK) || tapCenter(service, target)
            XLog.i(TAG, "skip ad: $ok")
            if (ok) {
                skipped++; SessionTrace.event("ad_skipped", "app" to p, "count" to skipped)
                site.bhavishya.agent.ui.momo.MomoEvents.emit(site.bhavishya.agent.ui.momo.MomoEvent.AdSkipped)
            }
            main.postDelayed(check, 800)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (adOnScreen) {
            adSeenAt = now
            if (!muted) mute()
        } else if (muted && now - adSeenAt > GONE_MS) {
            restore()
        }
        // While an ad may be counting down to its Skip button, look again soon even without events.
        main.postDelayed(check, if (adOnScreen) 700 else 2_500)
    }

    private fun mute() {
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0) }
        muted = true
        XLog.i(TAG, "unskippable ad: muted")
        SessionTrace.event("ad_muted", "app" to pkg)
        if (!told) {
            told = true
            val app = BhavishyaApplication.instance
            site.bhavishya.agent.floating.FloatingCircleManager.peek(
                site.bhavishya.agent.ui.momo.MomoLocale.text(app, R.string.ad_muted_line))
        }
    }

    private fun restore() {
        if (!muted) return
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
        muted = false
        XLog.i(TAG, "ad gone: sound back")
        SessionTrace.event("ad_unmuted", "app" to pkg)
    }

    private fun clickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 4) {
            if (n.isClickable && n.isEnabled) return n
            n = n.parent; depth++
        }
        return node
    }

    private fun tapCenter(service: BhavishyaAccessibilityService, node: AccessibilityNodeInfo): Boolean {
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (r.isEmpty) return false
        return runCatching { service.performTap(r.centerX(), r.centerY()) }.getOrDefault(false)
    }

    private fun walk(node: AccessibilityNodeInfo?, visit: (AccessibilityNodeInfo) -> Unit) {
        if (node == null) return
        visit(node)
        for (i in 0 until node.childCount) walk(node.getChild(i), visit)
    }
}
