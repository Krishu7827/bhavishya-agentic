// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.wakeword

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.RoundedCorner
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.XLog
import kotlin.math.sin

/**
 * Siri-style glow around all four screen edges. Touches pass straight through; the middle of the
 * screen stays clear. Hardware-accelerated canvas, animates only while visible (no idle cost).
 *
 * States: DETECTED (bright flash) → LISTENING (breathing) → PROCESSING (slow, softer) → hidden.
 * Drawn in the accessibility overlay layer when the service is on (trusted, full opacity),
 * otherwise in the app-overlay layer Bhavishya already has permission for (≤ 0.8 opacity so
 * Android 12+ keeps passing touches through).
 */
object EdgeGlow {
    enum class Mode { DETECTED, LISTENING, PROCESSING }

    private const val TAG = "EdgeGlow"
    private val main = Handler(Looper.getMainLooper())
    private var view: GlowView? = null
    private var wm: WindowManager? = null

    fun show(context: Context, mode: Mode) = main.post {
        // Never over a payment/banking app: they block transactions while another app draws on screen.
        if (site.bhavishya.agent.floating.FloatingCircleManager.isSuspendedForSecureApp) return@post
        val v = view
        if (v != null) { v.mode = mode; return@post }
        attach(context, mode)
    }

    fun setMode(mode: Mode) = main.post { view?.mode = mode }

    fun hide() = main.post {
        val v = view ?: return@post
        view = null
        v.animate().alpha(0f).setDuration(320).withEndAction {
            v.stop()
            runCatching { wm?.removeView(v) }
        }.start()
    }

    val isShowing: Boolean get() = view != null

    private fun attach(context: Context, mode: Mode) {
        val a11y = BhavishyaAccessibilityService.getInstance()
        val (ctx, type, alpha) = when {
            a11y != null -> Triple(a11y as Context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 1f)
            Settings.canDrawOverlays(context) ->
                Triple(context.applicationContext, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0.8f)
            else -> { XLog.w(TAG, "no overlay permission; glow skipped"); return }
        }
        val manager = ctx.getSystemService(WindowManager::class.java) ?: return
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.alpha = alpha
            title = "BhavishyaEdgeGlow"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
            } else {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val v = GlowView(ctx).also { it.mode = mode; it.alpha = 0f }
        try {
            manager.addView(v, lp)
            wm = manager; view = v
            v.start()
            v.animate().alpha(1f).setDuration(180).start()
        } catch (e: Exception) {
            XLog.e(TAG, "addView failed", e)
        }
    }

    private class GlowView(context: Context) : View(context) {
        var mode: Mode = Mode.DETECTED
            set(value) { if (field != value) { field = value; modeSince = System.nanoTime() } }
        private var modeSince = System.nanoTime()
        private val dp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics)
        // Siri-like spectrum with the Bhavishya gold in it.
        private val colors = intArrayOf(
            Color.parseColor("#3D7BFF"), Color.parseColor("#9B5CFF"), Color.parseColor("#FF4FA0"),
            Color.parseColor("#FF8A3D"), Color.parseColor("#F4DAA0"), Color.parseColor("#2FD5FF"),
            Color.parseColor("#3D7BFF"),
        )
        private val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val middle = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rect = RectF()
        private val matrix = Matrix()
        private var shader: SweepGradient? = null
        private var angle = 0f
        private var radius = 40 * dp
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { invalidate() }
        }

        fun start() { if (!anim.isStarted) anim.start() }
        fun stop() { anim.cancel() }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val r = rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius
                if (r != null && r > 0) radius = r.toFloat()
            }
        }

        override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            shader = SweepGradient(w / 2f, h / 2f, colors, null)
            outer.shader = shader; middle.shader = shader; inner.shader = shader
        }

        override fun onDraw(canvas: Canvas) {
            val s = shader ?: return
            val t = (System.nanoTime() - modeSince) / 1e9f
            val (speed, base, pulse) = when (mode) {
                Mode.DETECTED -> Triple(220f, 1.25f - minOf(t, 0.5f) * 0.5f, 0f)   // bright flash settling down
                Mode.LISTENING -> Triple(110f, 1f, 0.22f)
                Mode.PROCESSING -> Triple(55f, 0.7f, 0.08f)
            }
            angle = (angle + speed / 60f) % 360f
            matrix.setRotate(angle, width / 2f, height / 2f)
            s.setLocalMatrix(matrix)
            val k = base * (1f + pulse * sin(t * 2f * Math.PI.toFloat() * 0.9f))
            val alpha = if (mode == Mode.PROCESSING) 170 else 235

            outer.strokeWidth = 26 * dp * k; outer.alpha = (alpha * 0.55f).toInt()
            outer.maskFilter = BlurMaskFilter(18 * dp * k, BlurMaskFilter.Blur.NORMAL)
            middle.strokeWidth = 10 * dp * k; middle.alpha = (alpha * 0.8f).toInt()
            middle.maskFilter = BlurMaskFilter(6 * dp * k, BlurMaskFilter.Blur.NORMAL)
            inner.strokeWidth = 2.5f * dp; inner.alpha = alpha

            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, radius, radius, outer)
            canvas.drawRoundRect(rect, radius, radius, middle)
            val i = inner.strokeWidth / 2f
            rect.inset(i, i)
            canvas.drawRoundRect(rect, radius - i, radius - i, inner)
        }
    }
}
