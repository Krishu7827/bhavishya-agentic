// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.sin

/**
 * Q202: inside the app, held Momo sits on a round silver-foil pattal (like a street-food momo plate) with a small
 * chutney katori on its rim. Tilting the phone moves only the katori's chutney. The overlay outside the app keeps its
 * own behaviour for now (Q207). Drawn on a 120×120 grid inside Momo's box, behind him.
 */
internal class PattalPainter {
    private val foil = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF9EA3A8.toInt() }
    private val ridge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x55FFFFFF }
    private val crease = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x337A7F86 }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
    private val bowl = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bowlEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF8F959B.toInt() }
    private val fluid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
    private val oval = RectF()
    private val cup = Path()
    private val wave = Path()

    fun draw(c: Canvas, left: Float, top: Float, m: Float, tiltDeg: Float, slosh: Float, t: Float) {
        val u = m / 120f
        // Soft shadow, then the plate (a flat foil oval under Momo's bottom).
        oval.set(left + 2 * u, top + 103 * u, left + 118 * u, top + 127 * u)
        c.drawOval(oval, shadow)
        oval.set(left + 0 * u, top + 98 * u, left + 120 * u, top + 122 * u)
        foil.shader = RadialGradient(left + 46 * u, top + 104 * u, 70 * u,
            intArrayOf(0xFFF7F8F9.toInt(), 0xFFD3D7DB.toInt(), 0xFFAEB3B8.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawOval(oval, foil)
        // Pressed ridges of a foil plate and a few crinkles.
        ridge.strokeWidth = 1.1f * u
        for (i in 1..3) {
            val k = i * 9f
            oval.set(left + k * u, top + (98 + k * 0.2f) * u, left + (120 - k) * u, top + (122 - k * 0.2f) * u)
            c.drawOval(oval, ridge)
        }
        crease.strokeWidth = 0.8f * u
        c.drawLine(left + 20 * u, top + 108 * u, left + 34 * u, top + 113 * u, crease)
        c.drawLine(left + 82 * u, top + 104 * u, left + 96 * u, top + 109 * u, crease)
        rim.strokeWidth = 1.4f * u
        oval.set(left + 0 * u, top + 98 * u, left + 120 * u, top + 122 * u)
        c.drawOval(oval, rim)

        // The katori on the right rim: a small steel bowl, chutney inside that follows the tilt.
        val bx = left + 104 * u
        val by = top + 96 * u
        val r = 12 * u
        cup.reset()
        cup.moveTo(bx - r, by)
        cup.quadTo(bx - r, by + r * 1.05f, bx, by + r * 1.05f)
        cup.quadTo(bx + r, by + r * 1.05f, bx + r, by)
        cup.close()
        bowl.shader = LinearGradient(bx - r, by, bx + r, by + r, 0xFFE9ECEF.toInt(), 0xFF9CA2A8.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(cup, bowl)
        c.save()
        c.clipPath(cup)
        val slope = kotlin.math.tan(Math.toRadians(tiltDeg.coerceIn(-35f, 35f).toDouble())).toFloat()
        val level = by + r * 0.22f
        wave.reset()
        wave.moveTo(bx - r, by + r * 1.2f)
        var x = -r
        while (x <= r) {
            val y = level + x * slope + sin(x / u * 0.35f + t * 0.008f) * (0.6f + abs(slosh) * 2f) * u
            wave.lineTo(bx + x, y)
            x += 2 * u
        }
        wave.lineTo(bx + r, by + r * 1.2f)
        wave.close()
        fluid.shader = LinearGradient(0f, level - 3 * u, 0f, by + r, Chutney.TOP, Chutney.DEEP, Shader.TileMode.CLAMP)
        c.drawPath(wave, fluid)
        c.restore()
        bowlEdge.strokeWidth = 1.3f * u
        c.drawLine(bx - r, by, bx + r, by, bowlEdge)
        c.drawCircle(bx - r * 0.45f, by + r * 0.45f, 1.4f * u, shine)
    }
}
