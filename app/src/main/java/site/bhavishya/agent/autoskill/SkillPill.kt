// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import site.bhavishya.agent.utils.XLog
import kotlin.math.abs

/**
 * The small bar Skills show over other apps while teaching or running: a status line and up to two
 * buttons (Ho gaya / Aage / Roko). Drawn in the accessibility service's own overlay window, so it
 * needs no extra permission, never takes keyboard focus and is never part of the screen a skill
 * reads. Drag it up or down if it covers something. Any thread.
 */
object SkillPill {
    private const val TAG = "SkillPill"
    private const val GOLD = 0xFFE2AD5E.toInt()
    private const val INK = 0xFF15110A.toInt()
    private const val BG = 0xF21E1A17.toInt()

    private val main = Handler(Looper.getMainLooper())
    private var view: LinearLayout? = null
    private var label: TextView? = null
    private var owner: AccessibilityService? = null
    private var params: WindowManager.LayoutParams? = null

    class Button(val text: String, val primary: Boolean, val onClick: () -> Unit)

    fun show(service: AccessibilityService, text: String, vararg buttons: Button) {
        val list = buttons.toList()
        main.post { draw(service, text, list) }
    }

    fun update(text: String) = main.post { label?.text = text }

    fun hide() = main.post { remove() }

    private fun remove() {
        val v = view ?: return
        runCatching { (owner?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.removeView(v) }
        view = null
        label = null
        owner = null
        params = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun draw(service: AccessibilityService, text: String, buttons: List<Button>) {
        remove()
        try {
            val d = service.resources.displayMetrics.density
            fun px(v: Int) = (v * d).toInt()
            val bar = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(14), px(8), px(8), px(8))
                background = GradientDrawable().apply {
                    cornerRadius = px(24).toFloat()
                    setColor(BG)
                    setStroke(px(1), GOLD)
                }
            }
            val line = TextView(service).apply {
                this.text = text
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 13.5f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (service.resources.displayMetrics.widthPixels * 0.55f).toInt()
            }
            bar.addView(line)
            buttons.forEach { b ->
                val chip = TextView(service).apply {
                    this.text = b.text
                    textSize = 13.5f
                    setTextColor(if (b.primary) INK else GOLD)
                    setPadding(px(12), px(6), px(12), px(6))
                    background = GradientDrawable().apply {
                        cornerRadius = px(16).toFloat()
                        if (b.primary) setColor(GOLD) else setStroke(px(1), GOLD)
                    }
                    setOnClickListener {
                        XLog.i(TAG, "tap '${b.text}'")
                        runCatching { b.onClick() }.onFailure { XLog.e(TAG, "pill action failed", it) }
                    }
                }
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginStart = px(8)
                bar.addView(chip, lp)
            }
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
            p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            p.y = px(44)
            p.title = "BhavishyaSkillPill"
            // Drag the bar by its text to move it out of the way.
            val slop = ViewConfiguration.get(service).scaledTouchSlop
            var downY = 0f
            var startY = 0
            line.setOnTouchListener { _: View, e: MotionEvent ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downY = e.rawY; startY = p.y; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = e.rawY - downY
                        if (abs(dy) > slop) {
                            p.y = (startY + dy).toInt().coerceIn(0, service.resources.displayMetrics.heightPixels - px(80))
                            runCatching { (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(bar, p) }
                        }
                        true
                    }
                    else -> true
                }
            }
            (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(bar, p)
            view = bar
            label = line
            owner = service
            params = p
        } catch (e: Exception) {
            XLog.w(TAG, "overlay unavailable", e)
        }
    }
}
