// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.service

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import site.bhavishya.agent.utils.XLog

/**
 * Flashes a gold outline around whatever the agent is about to tap, so the user sees what it
 * is doing. Drawn in the accessibility service's own overlay: touches pass straight through,
 * it is never the active window, and it never delays the tap.
 */
object TapHighlight {

    private const val TAG = "TapHighlight"
    private const val SHOW_MS = 650L
    private const val GOLD = 0xFFE2AD5E.toInt()

    private val main = Handler(Looper.getMainLooper())
    private var view: OutlineView? = null
    private var owner: AccessibilityService? = null
    private var fade: ValueAnimator? = null

    /** Outline [bounds] (screen coordinates). Any thread. */
    @JvmStatic
    fun show(service: AccessibilityService, bounds: Rect) {
        if (bounds.isEmpty) return
        val copy = Rect(bounds)
        main.post { draw(service, copy, ring = false) }
    }

    /** A small ring at a tapped point. Any thread. */
    @JvmStatic
    fun showPoint(service: AccessibilityService, x: Int, y: Int) {
        val r = (service.resources.displayMetrics.density * 22).toInt()
        val bounds = Rect(x - r, y - r, x + r, y + r)
        main.post { draw(service, bounds, ring = true) }
    }

    /** Gone at once (before a screenshot). Waits until it is off screen. Any thread but main. */
    @JvmStatic
    fun hideNow() {
        val current = view ?: return
        if (current.visibility != View.VISIBLE) return
        val done = java.util.concurrent.CountDownLatch(1)
        main.post {
            fade?.cancel()
            view?.visibility = View.GONE
            done.countDown()
        }
        runCatching { done.await(200, java.util.concurrent.TimeUnit.MILLISECONDS) }
        runCatching { Thread.sleep(34) } // one frame for the window to redraw
    }

    /** The service is going away: drop the window it owns. */
    @JvmStatic
    fun release(service: AccessibilityService) = main.post {
        if (owner !== service) return@post
        fade?.cancel()
        view?.let { v -> runCatching { (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } }
        view = null
        owner = null
    }

    private fun draw(service: AccessibilityService, bounds: Rect, ring: Boolean) {
        val v = ensureView(service) ?: return
        fade?.cancel()
        v.target.set(bounds)
        v.ring = ring
        v.alpha = 1f
        v.visibility = View.VISIBLE
        v.invalidate()
        fade = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = SHOW_MS
            startDelay = 150
            addUpdateListener { v.alpha = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (v.alpha <= 0.01f) v.visibility = View.GONE
                }
            })
            start()
        }
    }

    private fun ensureView(service: AccessibilityService): OutlineView? {
        if (owner === service && view != null) return view
        owner?.let { release(it) }
        return try {
            val v = OutlineView(service)
            v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            params.title = "BhavishyaTapHighlight"
            (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, params)
            v.visibility = View.GONE
            view = v
            owner = service
            v
        } catch (e: Exception) {
            XLog.w(TAG, "overlay unavailable", e)
            null
        }
    }

    private class OutlineView(context: Context) : View(context) {
        val target = Rect()
        var ring = false
        private val origin = IntArray(2)
        private val box = RectF()
        private val density = context.resources.displayMetrics.density
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            color = GOLD
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x26E2AD5E
        }

        override fun onDraw(canvas: Canvas) {
            if (target.isEmpty) return
            // Bounds are in screen coordinates; the window may not start at 0,0.
            getLocationOnScreen(origin)
            val pad = 3 * density
            box.set(target.left - origin[0] - pad, target.top - origin[1] - pad,
                target.right - origin[0] + pad, target.bottom - origin[1] + pad)
            val radius = if (ring) box.width() / 2 else 10 * density
            canvas.drawRoundRect(box, radius, radius, fill)
            canvas.drawRoundRect(box, radius, radius, stroke)
        }
    }
}
