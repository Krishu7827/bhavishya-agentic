// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sin

/**
 * Momo — Bhavishya's mascot, a soft little momo (dumpling).
 *
 * Drawn in code on a 120×120 grid. [MomoMood] says what the agent is doing; [MomoFx] adds what
 * Momo *feels* on top of that: a touch reaction, heat while a step takes long, where he looks.
 * The same drawing is used in the app and on the overlay (see [drawMomo]).
 */
enum class MomoMood {
    Idle, Listening, Thinking, Working, Asking, Done, Error, Sleeping,
    /** Watching you type: eyes glance down toward the keyboard. */
    Reading,
    /** Saying hi: one little arm waves. */
    Waving,
}

/** Short-lived reactions to touch and to what happened. */
enum class MomoReact { None, Wink, Happy, Blush, Giggle, Pet, Dizzy, Angry, Back, Sulk, Held, Flying, Oof, Sniff }

@Immutable
data class MomoFx(
    val react: MomoReact = MomoReact.None,
    /** 0 calm · 1 sweat · 2 steam · 3 steam + red top. */
    val heat: Int = 0,
    /** One big relief puff when a slow step finally moves on. */
    val phew: Boolean = false,
    /** Where the eyes look, -1..1 each way. */
    val lookX: Float = 0f,
    val lookY: Float = 0f,
)

private val Ink = Color(0xFF2B1B2E)
private val Pleat = Color(0xFFE2C49C)
private val Cheek = Color(0x8CFF9E80)
private val Steam = Color(0xFFC9B6A5)
private val Listen = Color(0xFFF26B4F)
private val Spark = Color(0xFFFFC24B)
private val DoneGreen = Color(0xFF2E8B57)
private val Sleepy = Color(0xFF9A8FB8)
private val Hot = Color(0xFFFF4A2E)
private val Heart = Color(0xFFFF6F8B)
private val Drop = Color(0xFF8EC5FF)

private const val BODY =
    "M60 26 C70 26 76 33 80 38 C95 44 106 58 106 77 C106 96 86 105 60 105 C34 105 14 96 14 77 C14 58 25 44 40 38 C44 33 50 26 60 26 Z"
private val PLEATS = listOf(
    "M60 29 C55 37 49 41 40 43", "M60 29 C58 38 55 44 50 48",
    "M60 29 C62 38 65 44 70 48", "M60 29 C65 37 71 41 80 43",
)

private fun p(d: String): Path = PathParser().parsePathString(d).toPath()

internal class MomoPaths {
    val body = p(BODY)
    val pleats = PLEATS.map(::p)
    val smile = p("M54 83 Q60 89 66 83")
    val happyEyes = p("M42 75 Q47 69 52 75 M68 75 Q73 69 78 75")
    val sleepEyes = p("M42 74 Q47 78 52 74 M68 74 Q73 78 78 74")
    val blinkEyes = p("M42.5 74 L51.5 74 M68.5 74 L77.5 74")
    val squeezeEyes = p("M43 70 L51 74.5 L43 79 M77 70 L69 74.5 L77 79")
    val winkRight = p("M68 75 Q73 70 78 75")
    val swirl = p(
        "M47 74 a1.6 1.6 0 1 1 1.6 1.6 a3.2 3.2 0 1 1 -3.2 -3.2 a4.8 4.8 0 1 1 4.8 4.8 " +
            "M73 74 a1.6 1.6 0 1 1 1.6 1.6 a3.2 3.2 0 1 1 -3.2 -3.2 a4.8 4.8 0 1 1 4.8 4.8",
    )
    val angryBrows = p("M39 64 L52 69 M81 64 L68 69")
    val grin = p("M52.5 82.5 Q60 95 67.5 82.5 Z")
    val tongue = p("M56 88.5 Q60 91.5 64 88.5 Z")
    val pout = p("M54.5 89 Q60 84 65.5 89")
    val flat = p("M55 86 L65 86")
    val arm = p("M98 74 C104 70 108 64 109 57")
    val worryMouth = p("M53 87 Q57 83 60 86 Q63 89 67 85")
    val worryBrows = p("M40 64 L51 67 M80 64 L69 67")
    val sweat = p("M92 52 C96 58 98 62 95 65 C92 67 89 64 90 60 Z")
    val steamLines = listOf(
        p("M50 18 C46 13 53 9 49 3"), p("M60 16 C56 10 64 7 60 0"), p("M70 18 C66 13 73 9 69 3"),
        p("M42 22 C38 17 45 13 41 7"), p("M78 22 C74 17 81 13 77 7"),
    )
    val listen = p("M8 66 Q3 76 8 86 M1 60 Q-6 76 1 92 M112 66 Q117 76 112 86 M119 60 Q126 76 119 92")
    val bigStar = p("M98 30 L101 38 L109 41 L101 44 L98 52 L95 44 L87 41 L95 38 Z")
    val smallStar = p("M18 30 L20 35 L25 37 L20 39 L18 44 L16 39 L11 37 L16 35 Z")
    val tinyStar = p("M0 -6 L1.6 -1.6 L6 0 L1.6 1.6 L0 6 L-1.6 1.6 L-6 0 L-1.6 -1.6 Z")
    val heart = p("M0 0 c0 -4 5 -5 6 -1 c1 -4 6 -3 6 1 c0 4 -6 7 -6 7 s-6 -3 -6 -7 z")
    val vein = p("M84 36 Q88 41 84 46 M94 36 Q90 41 94 46")
    val cloud = p("M74 16 a7 7 0 0 1 12 -4 a6 6 0 0 1 10 4 a5 5 0 0 1 -1 10 h-20 a5 5 0 0 1 -1 -10 z")
    val scribble = p("M78 20 l3 -3 l3 3 l3 -3 l3 3")
    val seam = p("M60 50 C58 66 58 84 60 100")
    val question = p("M96 26 Q96 21 100.5 21 Q105 21 105 25.5 Q105 28.5 101 30 L101 33")
    val tick = p("M94 32 L98.5 36.5 L106 28")
    val zz = p("M92 22 H101 L92 32 H101 M104 8 H110 L104 15 H110")
}

@Composable
fun Momo(
    mood: MomoMood,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    animate: Boolean = true,
    fx: MomoFx = MomoFx(),
) {
    val paths = remember { MomoPaths() }
    val t = rememberInfiniteTransition(label = "momo")
    // Gentle breathing for every mood; a quicker bob while working or listening.
    val breathe by t.animateFloat(
        initialValue = 1f, targetValue = 1.035f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathe",
    )
    val bob by t.animateFloat(
        initialValue = 0f, targetValue = -3f,
        animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bob",
    )
    val busy = mood == MomoMood.Working || mood == MomoMood.Listening
    // A blink every ~4 s (eyes open moods only) — the smallest thing that makes him feel alive.
    val blink by t.animateFloat(
        initialValue = 0f, targetValue = 0f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 4200
                0f at 0
                0f at 3900
                1f at 3980
                0f at 4080
            },
        ),
        label = "blink",
    )
    val wave by t.animateFloat(
        initialValue = -18f, targetValue = 18f,
        animationSpec = infiniteRepeatable(tween(340, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "wave",
    )
    // One clock (0..1 every 1.8 s) drives steam, sweat, hearts, stars and kicking feet.
    val cycle by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
        label = "cycle",
    )
    val hop = remember { Animatable(0f) }
    LaunchedEffect(mood) {
        hop.snapTo(0f)
        when (mood) {
            MomoMood.Done -> {
                hop.animateTo(-7f, tween(140)); hop.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
            }
            MomoMood.Error -> {
                repeat(2) { hop.animateTo(3f, tween(60)); hop.animateTo(-3f, tween(60)) }
                hop.animateTo(0f, tween(60))
            }
            else -> Unit
        }
    }
    val isError = mood == MomoMood.Error
    val wiggle = when (fx.react) {
        MomoReact.Giggle -> sin(cycle * 2 * Math.PI.toFloat() * 9f) * 7f
        MomoReact.Dizzy -> sin(cycle * 2 * Math.PI.toFloat() * 2.5f) * 10f
        MomoReact.Pet -> sin(cycle * 2 * Math.PI.toFloat()) * 3f
        else -> 0f
    }
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "Momo" }
            .graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 0.9f)
                rotationZ = if (animate) wiggle else 0f
                if (animate) {
                    scaleY = breathe
                    scaleX = 2f - breathe
                    translationY = (if (busy) bob else 0f) * density + (if (!isError) hop.value * density else 0f)
                    translationX = if (isError) hop.value * density else 0f
                } else if (isError || mood == MomoMood.Done) {
                    translationY = if (!isError) hop.value * density else 0f
                    translationX = if (isError) hop.value * density else 0f
                }
            },
    ) {
        val k = this.size.minDimension / 120f
        scale(k, k, pivot = Offset.Zero) {
            drawMomo(
                mood, paths,
                blinking = animate && blink > 0.5f,
                waveDeg = if (animate) wave else 0f,
                fx = fx,
                cycle = if (animate) cycle else 0.3f,
            )
        }
    }
}

internal fun DrawScope.drawMomo(
    mood: MomoMood,
    s: MomoPaths,
    blinking: Boolean = false,
    waveDeg: Float = 0f,
    fx: MomoFx = MomoFx(),
    cycle: Float = 0f,
) {
    val line = { w: Float -> Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    val r = fx.react
    val back = r == MomoReact.Back || r == MomoReact.Sulk
    // Shadow (fainter while he is in the air)
    val inAir = r == MomoReact.Held || r == MomoReact.Flying
    drawOval(Color.Black.copy(alpha = if (inAir) 0.03f else 0.08f), topLeft = Offset(26f, 104f), size = Size(68f, 10f))
    // Kicking feet when held or flying
    if (inAir) {
        val kick = sin(cycle * 2 * Math.PI.toFloat() * 6f) * 20f
        rotate(kick, pivot = Offset(47f, 100f)) { drawOval(Color(0xFFEFD5B2), Offset(40f, 99f), Size(14f, 10f)) }
        rotate(-kick, pivot = Offset(73f, 100f)) { drawOval(Color(0xFFEFD5B2), Offset(66f, 99f), Size(14f, 10f)) }
    }
    // Dough body
    drawPath(
        s.body,
        Brush.radialGradient(
            0f to Color(0xFFFFFEFA), 0.7f to Color(0xFFFBEBD3), 1f to Color(0xFFEFD5B2),
            center = Offset(48f, 46f), radius = 84f,
        ),
    )
    // Heat (and temper) shows as a red top
    val red = maxOf(
        when (fx.heat) { 3 -> 0.6f; 2 -> 0.15f; else -> 0f },
        when (r) { MomoReact.Angry -> 0.55f; MomoReact.Back -> 0.3f; else -> 0f },
    )
    if (red > 0f) {
        drawPath(
            s.body,
            Brush.verticalGradient(
                0f to Hot, 0.45f to Hot.copy(alpha = 0.4f), 0.75f to Hot.copy(alpha = 0f),
                startY = 26f, endY = 105f,
            ),
            alpha = red,
        )
    }
    drawPath(s.body, Color(0xFFE6CBA6), style = line(1.5f))
    s.pleats.forEach { drawPath(it, Pleat, style = line(2.2f)) }
    drawOval(Color(0xFFF6E2C4), topLeft = Offset(53.5f, 21.5f), size = Size(13f, 9f))
    drawOval(Pleat, topLeft = Offset(53.5f, 21.5f), size = Size(13f, 9f), style = line(1.5f))
    rotate(-25f, pivot = Offset(34f, 62f)) {
        drawOval(Color.White.copy(alpha = 0.7f), topLeft = Offset(26f, 57.5f), size = Size(16f, 9f))
    }

    if (back) {
        drawPath(s.seam, Pleat.copy(alpha = 0.7f), style = line(2f))
    } else {
        // Cheeks: fuller when petted, puffed and redder when angry
        val (cw, ch, cc) = when (r) {
            MomoReact.Angry -> Triple(19f, 12f, Color(0xF2FF6F55))
            MomoReact.Pet, MomoReact.Blush -> Triple(17f, 9f, Color(0xF2FF9E80))
            MomoReact.Giggle, MomoReact.Happy -> Triple(14f, 8f, Color(0xD9FF9E80))
            else -> Triple(14f, 8f, Cheek)
        }
        drawOval(cc, topLeft = Offset(38f - cw / 2, 82f - ch / 2), size = Size(cw, ch))
        drawOval(cc, topLeft = Offset(82f - cw / 2, 82f - ch / 2), size = Size(cw, ch))

        if (mood == MomoMood.Waving) {
            rotate(waveDeg, pivot = Offset(98f, 76f)) {
                drawPath(s.arm, Color(0xFFE6CBA6), style = line(9f))
                drawPath(s.arm, Color(0xFFFBEBD3), style = line(6.5f))
                drawCircle(Color(0xFFFBEBD3), 5.2f, Offset(109f, 56f))
                drawCircle(Color(0xFFE6CBA6), 5.2f, Offset(109f, 56f), style = Stroke(1.4f))
            }
        }
        // Eyes
        when {
            r == MomoReact.Happy || r == MomoReact.Pet || r == MomoReact.Blush ->
                drawPath(s.happyEyes, Ink, style = line(3f))
            r == MomoReact.Giggle || r == MomoReact.Flying || r == MomoReact.Oof ->
                drawPath(s.squeezeEyes, Ink, style = line(3f))
            r == MomoReact.Dizzy -> drawPath(s.swirl, Ink, style = line(2f))
            r == MomoReact.Sniff -> drawPath(s.blinkEyes, Ink, style = line(3f))
            r == MomoReact.Wink -> {
                drawCircle(Ink, 4.6f, Offset(47f, 74f)); drawCircle(Color.White, 1.5f, Offset(48.6f, 72.5f))
                drawPath(s.winkRight, Ink, style = line(3f))
            }
            mood == MomoMood.Done || mood == MomoMood.Waving -> drawPath(s.happyEyes, Ink, style = line(3f))
            mood == MomoMood.Sleeping -> drawPath(s.sleepEyes, Ink, style = line(3f))
            blinking && r != MomoReact.Held && r != MomoReact.Angry -> drawPath(s.blinkEyes, Ink, style = line(3f))
            else -> {
                val base = when (mood) { MomoMood.Thinking -> 71f; MomoMood.Reading -> 76.5f; else -> 74f }
                val dx = (if (mood == MomoMood.Reading) 1.2f else 0f) + fx.lookX.coerceIn(-1f, 1f) * 2.2f
                val y = base + fx.lookY.coerceIn(-1f, 1f) * 2f
                drawCircle(Ink, 4.6f, Offset(47f + dx, y)); drawCircle(Ink, 4.6f, Offset(73f + dx, y))
                drawCircle(Color.White, 1.5f, Offset(48.6f + dx, y - 1.5f)); drawCircle(Color.White, 1.5f, Offset(74.6f + dx, y - 1.5f))
            }
        }
        if (r == MomoReact.Angry) drawPath(s.angryBrows, Ink, style = line(2.8f))
        // Mouth
        when {
            r == MomoReact.Happy || r == MomoReact.Giggle -> {
                drawPath(s.grin, Ink); drawPath(s.tongue, Color(0xFFFF8A73))
            }
            r == MomoReact.Held || r == MomoReact.Flying || r == MomoReact.Oof ->
                drawOval(Ink, topLeft = Offset(56.6f, 82f), size = Size(6.8f, 8f))
            r == MomoReact.Angry -> drawPath(s.pout, Ink, style = line(2.6f))
            r == MomoReact.Dizzy -> drawPath(s.worryMouth, Ink, style = line(2.4f))
            r == MomoReact.Sniff || fx.heat >= 3 -> drawPath(s.flat, Ink, style = line(2.6f))
            mood == MomoMood.Listening || mood == MomoMood.Asking ->
                drawOval(Ink, topLeft = Offset(56.8f, 81.2f), size = Size(6.4f, 7.6f))
            mood == MomoMood.Error -> {
                drawPath(s.worryMouth, Ink, style = line(2.4f))
                drawPath(s.worryBrows, Ink, style = line(2.4f))
            }
            else -> drawPath(s.smile, Ink, style = line(2.6f))
        }
        // Sweat drips while a step takes long (and when something went wrong)
        if (fx.heat >= 1 || mood == MomoMood.Error) {
            val drip = if (fx.heat >= 1) cycle * 9f - 3f else 0f
            translate(0f, drip) { drawPath(s.sweat, Drop.copy(alpha = if (fx.heat >= 1) (1f - cycle).coerceIn(0.2f, 1f) else 1f)) }
        }
    }

    // Steam: rising puffs; faster and more of them when he is really hot, one burst on "phew"
    if (fx.heat >= 2 || fx.phew || (mood == MomoMood.Thinking && fx.heat == 0 && r == MomoReact.None)) {
        val many = fx.heat >= 3 || fx.phew
        val lines = if (many) s.steamLines else s.steamLines.take(3)
        val speed = if (many) 2f else 1f
        lines.forEachIndexed { i, path ->
            val ph = ((cycle * speed) + i / lines.size.toFloat()) % 1f
            val a = when { ph < 0.25f -> ph / 0.25f; else -> 1f - (ph - 0.25f) / 0.75f } * 0.9f
            translate(0f, 6f - ph * 20f) { drawPath(path, Steam.copy(alpha = a.coerceIn(0f, 1f)), style = line(2.6f)) }
        }
    }
    // Hearts float up while petted
    if (r == MomoReact.Pet) {
        listOf(Offset(88f, 34f), Offset(22f, 40f), Offset(70f, 12f)).forEachIndexed { i, o ->
            val ph = (cycle * 1.3f + i / 3f) % 1f
            val a = if (ph < 0.25f) ph / 0.25f else 1f - (ph - 0.25f) / 0.75f
            translate(o.x, o.y + 4f - ph * 20f) {
                scale(0.6f + 0.4f * ph, 0.6f + 0.4f * ph, pivot = Offset(6f, 3f)) { drawPath(s.heart, Heart.copy(alpha = a.coerceIn(0f, 1f))) }
            }
        }
    }
    // Stars circle his head when dizzy
    if (r == MomoReact.Dizzy) {
        rotate(cycle * 360f * 1.6f, pivot = Offset(60f, 16f)) {
            listOf(Offset(60f, 2f), Offset(42f, 26f), Offset(78f, 26f)).forEach { o ->
                translate(o.x, o.y) { drawPath(s.tinyStar, Spark) }
            }
        }
    }
    if (r == MomoReact.Angry) drawPath(s.vein, Color(0xFFE2412C), style = line(2.6f))
    if (r == MomoReact.Sulk) {
        drawPath(s.cloud, Color(0xFFD9D3DB))
        drawPath(s.scribble, Color(0xFF7D6F80), style = line(1.6f))
    }
    if (back || r != MomoReact.None) return
    // Mood extras
    when (mood) {
        MomoMood.Listening -> drawPath(s.listen, Listen, style = line(2.6f))
        MomoMood.Working -> { drawPath(s.bigStar, Spark); drawPath(s.smallStar, Spark) }
        MomoMood.Asking -> {
            drawCircle(Color.White, 13f, Offset(100f, 30f))
            drawCircle(Ink, 13f, Offset(100f, 30f), style = Stroke(2f))
            drawPath(s.question, Ink, style = line(2.4f))
            drawCircle(Ink, 1.6f, Offset(101f, 37.5f))
        }
        MomoMood.Done -> {
            drawCircle(DoneGreen, 13f, Offset(100f, 32f))
            drawPath(s.tick, Color.White, style = line(3f))
        }
        MomoMood.Sleeping -> drawPath(s.zz, Sleepy, style = line(2.4f))
        else -> Unit
    }
}
