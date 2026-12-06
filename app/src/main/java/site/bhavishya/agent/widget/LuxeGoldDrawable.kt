// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.widget

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The brand gold for classic Views — identical to Compose `Luxe.goldBrush`:
 *   linear-gradient(112deg, #9C642D 0%, #E2AD5E 30%, #F4DAA0 52%, #C47A36 100%)
 * + 1px champagne hairline (#FFF3CA @ 42%) + 1px inner top highlight (white @ 50%).
 * (XML <gradient> can't do 4 stops or 112°, hence a Drawable.)
 */
class LuxeGoldDrawable(
    private var radiusPx: Float,
    private val densityPx: Float,
    private val oval: Boolean = false,
) : Drawable() {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = densityPx
        color = HAIRLINE
    }
    private val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = densityPx * 0.9f
    }
    private val rect = RectF()
    private val rimRect = RectF()

    fun setRadius(px: Float) { radiusPx = px; invalidateSelf() }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds)
        val half = rim.strokeWidth / 2f
        rimRect.set(rect.left + half, rect.top + half, rect.right - half, rect.bottom - half)
        val w = rect.width(); val h = rect.height()
        val rad = Math.toRadians(ANGLE)
        val dx = sin(rad).toFloat(); val dy = (-cos(rad)).toFloat()
        val len = abs(w * dx) + abs(h * dy)
        val cx = rect.centerX(); val cy = rect.centerY()
        fill.shader = LinearGradient(
            cx - dx * len / 2f, cy - dy * len / 2f, cx + dx * len / 2f, cy + dy * len / 2f,
            COLORS, STOPS, Shader.TileMode.CLAMP,
        )
        highlight.shader = LinearGradient(
            rect.left, 0f, rect.right, 0f,
            intArrayOf(0x00FFFFFF, 0x80FFFFFF.toInt(), 0x80FFFFFF.toInt(), 0x00FFFFFF),
            floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        val r = if (oval) rect.height() / 2f else radiusPx.coerceAtMost(rect.height() / 2f)
        canvas.drawRoundRect(rect, r, r, fill)
        canvas.drawRoundRect(rimRect, r, r, rim)
        if (!oval) {
            val y = rect.top + densityPx * 1.2f
            canvas.drawLine(rect.left + r, y, rect.right - r, y, highlight)
        }
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha; rim.alpha = alpha * 0x6B / 255; highlight.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private const val ANGLE = 112.0
        private const val HAIRLINE = 0x6BFFF3CA
        val COLORS = intArrayOf(0xFF9C642D.toInt(), 0xFFE2AD5E.toInt(), 0xFFF4DAA0.toInt(), 0xFFC47A36.toInt())
        val STOPS = floatArrayOf(0f, 0.30f, 0.52f, 1f)

        private fun light(): Boolean = runCatching { !site.bhavishya.agent.ui.chat.ThemeManager.isDark() }.getOrDefault(false)

        /** Text / icons on the primary button: ink on gold (Noir), the theme's on-accent on light themes. */
        val ON_GOLD: Int
            get() = if (light()) site.bhavishya.agent.ui.chat.ThemeManager.getColors().textOnAccent else 0xFF1A1006.toInt()

        /**
         * The primary button background with a soft press ripple. Noir: brand gold gradient.
         * Light themes (Sunrise, Sage, Lavender): the theme's own solid primary colour.
         */
        @JvmStatic
        fun pressable(radiusPx: Float, densityPx: Float, oval: Boolean = false): Drawable {
            if (light()) {
                val fill = android.graphics.drawable.GradientDrawable().apply {
                    setColor(site.bhavishya.agent.ui.chat.ThemeManager.getColors().accent)
                    if (oval) shape = android.graphics.drawable.GradientDrawable.OVAL else cornerRadius = radiusPx
                }
                return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), fill, null)
            }
            return RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), LuxeGoldDrawable(radiusPx, densityPx, oval), null)
        }
    }
}
