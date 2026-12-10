// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/*
 * The i-Beer glass (Q92, Q96, Q97). While you hold Momo a glass of orange chutney sits behind him
 * and sloshes with the phone's tilt (only the picture: tilting never drops him). Drop him on the
 * bottom strip and the glass tips over, the chutney floods the bottom of the screen, Momo goes
 * with the wave and it all drains away — with a surprise now and then.
 */

/** How Momo leaves when dropped. Add a value here (and its path in [PourView.momoAt]) for more. */
enum class Surprise(val weight: Int) {
    /** The normal spill: slides out with the wave, flailing. */
    Spill(70),
    /** Grabs the rim with one hand, hangs there and waves, then lets go. */
    Hang(10),
    /** A tiny umbrella opens and he floats down. */
    Umbrella(9),
    /** Surfs the chutney wave across the screen. */
    Surf(8),
    /** Rare: bounces back up once ("Arre nahi!"), then goes. */
    Bounce(3);

    companion object {
        private var last: Surprise? = null

        /** Random by weight; never the same surprise twice in a row (the normal spill may repeat). */
        fun pick(): Surprise {
            val choices = entries.filter { it == Spill || it != last }
            var r = Random.nextInt(choices.sumOf { it.weight })
            val s = choices.first { r -= it.weight; r < 0 }
            last = s
            return s
        }
    }
}

/** Colours of the chutney. */
internal object Chutney {
    const val TOP = 0xFFFFA43A.toInt()
    const val DEEP = 0xFFE8650A.toInt()
    const val FOAM = 0xE6FFF3E0.toInt()
    const val GLASS = 0x66FFFFFF
    const val SHINE = 0x40FFFFFF
}

/**
 * Draws the glass behind Momo in his 120-unit box ([left], [top], size [m] in px).
 * [tiltDeg] is the chutney surface angle (from the phone's tilt), [slosh] -1..1 a wave push from
 * dragging, [level] how full (0..1), [t] ms for the little waves and bubbles.
 */
internal class GlassPainter {
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Chutney.GLASS }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Chutney.SHINE; strokeCap = Paint.Cap.ROUND }
    private val fluid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val foam = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Chutney.FOAM }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x80FFFFFF.toInt() }
    private val body = Path()
    private val wave = Path()

    /** The glass outline in px for a box at (left, top) of size m. */
    fun outline(left: Float, top: Float, m: Float): Path {
        val u = m / 120f
        body.reset()
        body.moveTo(left + 12 * u, top + 34 * u)
        body.lineTo(left + 108 * u, top + 34 * u)
        body.lineTo(left + 99 * u, top + 119 * u)
        body.quadTo(left + 98 * u, top + 123 * u, left + 93 * u, top + 123 * u)
        body.lineTo(left + 27 * u, top + 123 * u)
        body.quadTo(left + 22 * u, top + 123 * u, left + 21 * u, top + 119 * u)
        body.close()
        return body
    }

    fun draw(c: Canvas, left: Float, top: Float, m: Float, tiltDeg: Float, slosh: Float, level: Float, t: Float) {
        val u = m / 120f
        val outline = outline(left, top, m)
        c.save()
        c.clipPath(outline)
        val mid = top + (123 - level.coerceIn(0f, 1f) * 89) * u
        val slope = kotlin.math.tan(Math.toRadians(tiltDeg.coerceIn(-40f, 40f).toDouble())).toFloat()
        wave.reset()
        wave.moveTo(left, top + 130 * u)
        var x = 0f
        while (x <= 120f) {
            val px = left + x * u
            val y = mid + (x - 60f) * slope * u +
                sin(x * 0.16f + t * 0.007f) * (1.4f + abs(slosh) * 3f) * u +
                sin(x * 0.07f - t * 0.004f) * slosh * 4f * u
            wave.lineTo(px, y)
            x += 6f
        }
        wave.lineTo(left + 120 * u, top + 130 * u)
        wave.close()
        fluid.shader = LinearGradient(0f, mid - 10 * u, 0f, top + 123 * u, Chutney.TOP, Chutney.DEEP, Shader.TileMode.CLAMP)
        c.drawPath(wave, fluid)
        // Foam along the surface and a few bubbles rising.
        for (i in 0 until 7) {
            val fx = 18f + i * 14f
            val fy = mid + (fx - 60f) * slope * u + sin(fx * 0.16f + t * 0.007f) * 1.4f * u
            c.drawCircle(left + fx * u, fy, (2.2f + (i % 3)) * u, foam)
        }
        for (i in 0 until 5) {
            val p = ((t * 0.00045f + i * 0.21f) % 1f)
            val bx = left + (30f + i * 15f + sin(t * 0.003f + i) * 3f) * u
            val by = top + (120f - p * (120f - (mid - top) / u)) * u
            c.drawCircle(bx, by, (1.2f + i % 2) * u, bubble)
        }
        c.restore()
        glass.strokeWidth = 2.2f * u
        c.drawPath(outline, glass)
        shine.strokeWidth = 3f * u
        c.drawLine(left + 18 * u, top + 42 * u, left + 24 * u, top + 108 * u, shine)
    }
}

/**
 * Full-screen, touch-through window that plays the drop: tip → pour → flood → Momo goes with it
 * (the [surprise]) → drain with bubbles. Calls [onEnd] when it is over.
 */
@SuppressLint("ViewConstructor")
internal class PourView(
    context: Context,
    /** Momo's box on screen when he was dropped (px, screen coordinates = this view's). */
    private val startLeft: Float,
    private val startTop: Float,
    private val m: Float,
    private val surprise: Surprise,
    private val onSound: (MomoSound) -> Unit,
    private val onEnd: () -> Unit,
) : View(context) {
    private val glass = GlassPainter()
    private val paths = MomoPaths()
    private val scope = CanvasDrawScope()
    private val density = Density(context)
    private val born = SystemClock.uptimeMillis()
    private val flood = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stream = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Chutney.TOP }
    private val foam = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Chutney.FOAM }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xCCFFFFFF.toInt() }
    private val prop = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MomoInk.TEXT
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MomoInk.CARD }
    private val path = Path()
    private val fired = HashSet<String>()
    private var ended = false
    /** Pour toward the screen centre. */
    private val towardLeft: Boolean = startLeft + m / 2f > context.resources.displayMetrics.widthPixels / 2f

    /** How long each surprise takes (ms). */
    private val total: Float = when (surprise) {
        Surprise.Spill -> 2600f
        Surprise.Hang -> 3200f
        Surprise.Umbrella -> 3400f
        Surprise.Surf -> 3000f
        Surprise.Bounce -> 3300f
    }

    /** When the flood starts draining. */
    private val drainAt: Float = total - 950f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun once(key: String, block: () -> Unit) {
        if (fired.add(key)) block()
    }

    private fun ease(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3 - 2 * c)
    }

    private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = (SystemClock.uptimeMillis() - born).toFloat()
        if (t >= total) {
            if (!ended) { ended = true; post { onEnd() } }
            return
        }
        val u = m / 120f
        val dir = if (towardLeft) -1f else 1f

        // ---- the glass: tips over, empties, fades
        val tip = ease(seg(t, 0f, 450f)) * 108f * dir
        val pour = seg(t, 380f, 1150f)
        val glassAlpha = 1f - seg(t, 1250f, 1650f)
        once("whoosh") { onSound(MomoSound.Whoosh) }
        val pivotX = startLeft + 60 * u
        val pivotY = startTop + 123 * u
        if (glassAlpha > 0f) {
            canvas.save()
            canvas.rotate(tip, pivotX, pivotY)
            val save = canvas.saveLayerAlpha(0f, 0f, w, h, (glassAlpha * 255).toInt())
            glass.draw(canvas, startLeft, startTop, m, tiltDeg = -tip, slosh = 0.6f, level = 0.5f * (1f - pour), t = t)
            canvas.restoreToCount(save)
            canvas.restore()
        }

        // ---- the stream from the lip down to the flood
        val floodTop = floodLevel(t, h)
        val lipX = pivotX + dir * 60 * u
        val lipY = startTop + 50 * u
        if (t in 330f..1180f) {
            val thick = sin(PI.toFloat() * seg(t, 330f, 1180f)) * 9f * u
            stream.strokeWidth = max(1f, thick)
            path.reset()
            path.moveTo(lipX, lipY)
            path.quadTo(lipX + dir * 40 * u, lipY + 10 * u, lipX + dir * 70 * u, floodTop)
            canvas.drawPath(path, stream)
        }

        // ---- the flood across the bottom, with waves; then it drains off the edge
        if (floodTop < h) {
            once("splash") { onSound(MomoSound.Splash) }
            path.reset()
            path.moveTo(0f, h + 10f)
            var x = 0f
            val amp = 9f * u * (1f - seg(t, drainAt, total) * 0.6f)
            while (x <= w + 12f) {
                val y = floodTop + sin(x * 0.012f + t * 0.006f * dir) * amp + sin(x * 0.03f - t * 0.004f) * amp * 0.4f
                path.lineTo(x, y)
                x += 12f
            }
            path.lineTo(w, h + 10f)
            path.close()
            flood.shader = LinearGradient(0f, floodTop, 0f, h, Chutney.TOP, Chutney.DEEP, Shader.TileMode.CLAMP)
            canvas.drawPath(path, flood)
            var fx = 10f
            while (fx < w) {
                val fy = floodTop + sin(fx * 0.012f + t * 0.006f * dir) * amp
                canvas.drawCircle(fx, fy, 3.2f * u + (fx % 3f), foam)
                fx += 26f
            }
        }
        // Bubbles while it drains
        if (t > drainAt) {
            once("bubbles") { onSound(MomoSound.Bubbles) }
            bubble.strokeWidth = 1.6f * u
            for (i in 0 until 9) {
                val p = ((t - drainAt) / 900f + i * 0.13f) % 1f
                val bx = w * (0.08f + i * 0.105f) + sin(t * 0.004f + i) * 6f * u
                val by = h - p * (h - floodTop + 60 * u)
                canvas.drawCircle(bx, by, (3f + i % 3 * 1.5f) * u * (1f - p * 0.4f), bubble)
            }
        }

        // ---- Momo
        val at = momoAt(t, w, h, u, dir, floodTop)
        if (at != null) drawMomo(canvas, at, u, t)
        if (surprise == Surprise.Bounce && t in 1300f..2100f && at != null) {
            once("boing") { onSound(MomoSound.Boing) }
            val text = MomoLocale.text(context, site.bhavishya.agent.R.string.momo_drop_bounce)
            val tw = label.measureText(text)
            val bx = (at.x + 60 * u - tw / 2f).coerceIn(12f, w - tw - 12f)
            val by = at.y + 10 * u
            val r = RectF(bx - 12f, by - label.textSize - 8f, bx + tw + 12f, by + 10f)
            canvas.drawRoundRect(r, r.height() / 2f, r.height() / 2f, labelBg)
            canvas.drawText(text, bx, by, label)
        }
        postInvalidateOnAnimation()
    }

    /** Where the flood's surface is: rises, holds, then drains below the screen. */
    private fun floodLevel(t: Float, h: Float): Float {
        val full = h * 0.78f
        val rise = ease(seg(t, 420f, 1250f))
        val drain = ease(seg(t, drainAt, total))
        val y = h - (h - full) * rise
        return y + (h + 80f - y) * drain
    }

    private data class Pose(val x: Float, val y: Float, val rot: Float, val mood: MomoMood, val react: MomoReact, val prop: Int = 0)

    /** Momo's box (top-left), rotation and mood at time [t] for the chosen surprise. */
    private fun momoAt(t: Float, w: Float, h: Float, u: Float, dir: Float, floodTop: Float): Pose? {
        val m = 120 * u
        val lipX = startLeft + 60 * u + dir * 60 * u - m / 2f
        val lipY = startTop + 10 * u
        val onFlood = floodTop - m * 0.78f
        // Out of the glass with the first of the pour.
        val out = ease(seg(t, 300f, 900f))
        val baseX = startLeft + (lipX + dir * 40 * u - startLeft) * out
        val baseY = startTop + (onFlood - startTop) * out
        return when (surprise) {
            Surprise.Spill -> {
                val ride = seg(t, 900f, drainAt)
                val x = baseX + dir * ride * w * 0.25f
                Pose(x, if (t < 900f) baseY else onFlood, sin(t * 0.03f) * 16f * (1f - ride * 0.5f), MomoMood.Error, MomoReact.Flying)
            }
            Surprise.Hang -> {
                if (t < 1500f) {
                    val swing = sin(t * 0.006f) * 10f
                    Pose(lipX + dir * 6 * u, lipY + 30 * u, swing, MomoMood.Waving, MomoReact.Happy)
                } else {
                    val f = seg(t, 1500f, 1900f)
                    val y = lipY + 30 * u + (onFlood - lipY - 30 * u) * f * f
                    Pose(lipX + dir * 6 * u, if (t < 1900f) y else onFlood, f * 25f * dir, MomoMood.Error, MomoReact.Flying)
                }
            }
            Surprise.Umbrella -> {
                val d = ease(seg(t, 350f, drainAt))
                val x = lipX + dir * 30 * u + sin(t * 0.004f) * 18f * u
                val y = lipY + (onFlood - lipY) * d
                Pose(x, y, sin(t * 0.004f) * 8f, MomoMood.Done, MomoReact.Happy, prop = 1)
            }
            Surprise.Surf -> {
                val ride = ease(seg(t, 800f, total - 300f))
                val x = baseX + dir * ride * (w + m)
                Pose(x, if (t < 800f) baseY else onFlood - 6 * u + sin(t * 0.01f) * 4f * u, -dir * 12f, MomoMood.Done, MomoReact.Happy, prop = 2)
            }
            Surprise.Bounce -> {
                if (t < 1300f) Pose(baseX, if (t < 900f) baseY else onFlood, sin(t * 0.03f) * 12f, MomoMood.Error, MomoReact.Flying)
                else {
                    val b = seg(t, 1300f, 2100f)
                    val hop = sin(PI.toFloat() * b) * h * 0.22f
                    Pose(baseX, onFlood - hop, 0f, MomoMood.Asking, MomoReact.Oof)
                }
            }
        }
    }

    private fun drawMomo(canvas: Canvas, p: Pose, u: Float, t: Float) {
        val m = 120 * u
        when (p.prop) {
            1 -> { // umbrella
                prop.color = 0xFFFF5A7A.toInt()
                val cx = p.x + m / 2f
                val top = p.y - 18 * u
                canvas.drawArc(RectF(cx - 44 * u, top - 26 * u, cx + 44 * u, top + 26 * u), 180f, 180f, true, prop)
                prop.color = 0xFF5A3B2E.toInt()
                prop.strokeWidth = 3f * u
                canvas.drawLine(cx, top, cx + 4 * u, p.y + 44 * u, prop)
            }
            2 -> { // surfboard
                prop.color = 0xFF2EC4B6.toInt()
                canvas.drawRoundRect(RectF(p.x - 4 * u, p.y + 112 * u, p.x + m + 4 * u, p.y + 122 * u), 6 * u, 6 * u, prop)
            }
        }
        scope.draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(canvas), Size(width.toFloat(), height.toFloat())) {
            translate(p.x, p.y) {
                rotate(p.rot, Offset(m / 2f, m * 0.6f)) {
                    scale(u, u, pivot = Offset.Zero) {
                        drawMomo(p.mood, paths, blinking = false, waveDeg = sin(t * 0.018f) * 18f, fx = MomoFx(react = p.react), cycle = (t % 1800f) / 1800f)
                    }
                }
            }
        }
    }
}

/** The bottom strip you drop Momo on: a soft glowing band that lights up when he is over it. */
@SuppressLint("ViewConstructor")
internal class DropZoneView(context: Context) : View(context) {
    private val dm = context.resources.displayMetrics
    private val band = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, dm)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    var hot = false
        set(v) {
            if (field == v) return
            field = v
            if (v) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        band.shader = LinearGradient(0f, 0f, 0f, h,
            if (hot) 0x00FF8A1F else 0x00000000,
            if (hot) 0xE6FF8A1F.toInt() else 0x99000000.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, band)
        val label = MomoLocale.text(context, if (hot) site.bhavishya.agent.R.string.momo_drop_release else site.bhavishya.agent.R.string.momo_drop_here)
        canvas.drawText(label, w / 2f, h - TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 34f, dm), text)
    }
}
