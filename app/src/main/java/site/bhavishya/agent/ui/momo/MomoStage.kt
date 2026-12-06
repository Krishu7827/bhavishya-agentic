// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package site.bhavishya.agent.ui.momo

import site.bhavishya.agent.R
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.ui.chat.BhavishyaColors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sign

/** One thing Momo can suggest. [prefill] goes into the composer; [action] opens something instead. */
data class MomoIdea(
    val id: String,
    val text: String,
    val cta: String,
    val prefill: String? = null,
    val action: String? = null,
    val trick: Boolean = false,
)

/** Momo's lines live in strings_momo.xml (one key per line, three languages); arrays pick at random. */
internal object MomoLines {
    fun one(context: Context, @androidx.annotation.StringRes id: Int): String = runCatching { context.getString(id) }.getOrDefault("")
    fun any(context: Context, @androidx.annotation.ArrayRes id: Int): String =
        runCatching { context.resources.getStringArray(id).random() }.getOrDefault("")
}

private enum class Mode { Home, Held, Flying, Ground, Tween, Sulk, Sleep }

/**
 * Everything Momo is doing inside the app, in one place: where he is, how he feels, what he says.
 * The header and the stage both read it. Numbers come from [MomoTuning].
 */
@Stable
class MomoBrain internal constructor(private val context: Context) {
    // Position (px, in the stage's coordinates) and look
    var x by mutableFloatStateOf(0f)
        internal set
    var y by mutableFloatStateOf(0f)
        internal set
    internal var homeX = 0f
    internal var homeY = 0f
    internal var floorY = 0f
    internal var widthPx = 0f
    internal var sizePx = 0f
    private var mode by mutableStateOf(Mode.Home)
    internal var squash by mutableFloatStateOf(1f)
    internal var spin by mutableFloatStateOf(0f)
    internal var lookX by mutableFloatStateOf(0f)
    internal var lookY by mutableFloatStateOf(0f)

    // Feelings
    var react by mutableStateOf(MomoReact.None)
        private set
    private var reactUntil = 0L
    var bubble by mutableStateOf<String?>(null)
        private set
    private var bubbleUntil = 0L
    var idea by mutableStateOf<MomoIdea?>(null)
        internal set
    var heat by mutableIntStateOf(0)
        private set
    private var phewUntil = 0L

    // Timers fed by the screen
    internal var waitingSince: Long? = null
    internal var stepSince: Long? = null
    internal var canSuggest = false
    internal var ideasSource: () -> List<MomoIdea> = { emptyList() }
    internal var lastInput = System.currentTimeMillis()

    private var vx = 0f
    private var vy = 0f
    private var thrown = false
    private var maxImpact = 0f
    private val taps = ArrayDeque<Long>()
    private val throwsAt = ArrayDeque<Long>()
    private var sulkUntil = 0L
    private var seq = 0
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private var tween: Tween? = null
    private var demoHeat: Int? = null

    private class Tween(val fx: Float, val fy: Float, val tx: Float, val ty: Float, val arc: Float, val t0: Long, val dur: Long, val walk: Boolean, val done: (() -> Unit)?)

    val isAtHome: Boolean get() = mode == Mode.Home || (mode == Mode.Tween && y < homeY + sizePx)
    val isSleeping: Boolean get() = mode == Mode.Sleep
    val fx: MomoFx get() = MomoFx(react = effectiveReact(), heat = heat, phew = System.currentTimeMillis() < phewUntil, lookX = lookX, lookY = lookY)
    val walking: Boolean get() = tween?.walk == true

    private val bubblesOn get() = MomoPrefs.on(MomoPrefs.Switch.Bubbles)
    private val now get() = System.currentTimeMillis()

    private fun effectiveReact(): MomoReact = when {
        now < reactUntil -> react
        mode == Mode.Sulk -> MomoReact.Sulk
        mode == Mode.Held -> MomoReact.Held
        mode == Mode.Flying -> MomoReact.Flying
        else -> MomoReact.None
    }

    private fun feel(r: MomoReact, ms: Long) { react = r; reactUntil = now + ms }
    private fun say(text: String, ms: Long = MomoTuning.TOUCH_BUBBLE_MS) {
        if (!bubblesOn) return
        bubble = text; bubbleUntil = now + ms
    }
    private fun later(ms: Long, block: () -> Unit) { val s = seq; timers += (now + ms) to { if (s == seq) block() } }
    private fun sound(s: MomoSound) = MomoSounds.play(s)

    private fun tweenTo(tx: Float, ty: Float, arc: Float, dur: Long, walk: Boolean = false, done: (() -> Unit)? = null) {
        tween = Tween(x, y, tx, ty, arc, now, dur, walk, done)
    }

    fun hopHome() {
        mode = Mode.Tween; spin = 0f
        tweenTo(homeX, homeY, sizePx * 2f, 750) { mode = Mode.Home }
    }

    // ---------- the frame ----------
    internal fun frame(dtSec: Float, density: Float) {
        val t = now
        // timers
        val due = timers.filter { it.first <= t }
        if (due.isNotEmpty()) { timers.removeAll(due); due.forEach { it.second() } }
        if (bubble != null && t > bubbleUntil) bubble = null
        // heat from the last progress
        val newHeat = demoHeat ?: run {
            val (since, stages) = when {
                stepSince != null -> stepSince to MomoTuning.workingHeat
                waitingSince != null -> waitingSince to MomoTuning.thinkingHeat
                else -> null to null
            }
            if (since == null || stages == null) 0 else {
                val e = (t - since) / 1000
                when { e >= stages[2] -> 3; e >= stages[1] -> 2; e >= stages[0] -> 1; else -> 0 }
            }
        }
        if (newHeat != heat) {
            if (newHeat == 2) sound(MomoSound.Hiss)
            heat = newHeat
        }
        squash += (1f - squash) * (dtSec * 12f).coerceAtMost(1f)
        // tween
        tween?.let { tw ->
            val p = ((t - tw.t0).toFloat() / tw.dur).coerceIn(0f, 1f)
            val e = if (tw.walk) p else if (p < .5f) 2 * p * p else 1 - (-2 * p + 2).let { it * it } / 2
            x = tw.fx + (tw.tx - tw.fx) * e
            y = tw.fy + (tw.ty - tw.fy) * e - tw.arc * 4 * p * (1 - p) - if (tw.walk) abs(kotlin.math.sin(p * Math.PI.toFloat() * 6)) * 3 * density else 0f
            if (p >= 1f) { tween = null; tw.done?.invoke() }
        }
        when (mode) {
            Mode.Home, Mode.Sleep -> { x = homeX; y = homeY }
            Mode.Flying -> physics(dtSec, density)
            Mode.Sulk -> if (t > sulkUntil) {
                mode = Mode.Ground; feel(MomoReact.Sniff, 1100); say(MomoLines.one(context, R.string.momo_sulk_end)); sound(MomoSound.Sniff)
                later(1200) { hopHome() }
            }
            else -> Unit
        }
        // idling: ideas, then sleep
        val idle = t - lastInput
        if (mode == Mode.Home && idea == null && canSuggest && idle >= MomoTuning.IDLE_BEFORE_IDEA_MS &&
            MomoPrefs.on(MomoPrefs.Switch.Ideas) && MomoPrefs.ideasShownToday < MomoPrefs.ideasPerDay
        ) startIdea(force = false)
        if (mode == Mode.Home && idea == null && waitingSince == null && stepSince == null && idle >= MomoTuning.SLEEP_AFTER_MS) mode = Mode.Sleep
    }

    private fun physics(dt: Float, density: Float) {
        vy += MomoTuning.GRAVITY_DP * density * dt
        x += vx * dt; y += vy * dt; spin += vx * dt * 0.3f / density
        val maxX = widthPx - sizePx
        if (x < 0f) { x = 0f; vx = -vx * MomoTuning.WALL_BOUNCE; sound(MomoSound.Bonk) }
        if (x > maxX) { x = maxX; vx = -vx * MomoTuning.WALL_BOUNCE; sound(MomoSound.Bonk) }
        if (y < 0f) { y = 0f; vy = -vy * 0.5f }
        if (y >= floorY) {
            y = floorY
            val imp = vy / density
            maxImpact = maxOf(maxImpact, imp)
            if (imp > 380f) {
                vy = -vy * MomoTuning.FLOOR_BOUNCE; vx *= 0.7f; squash = 0.75f
                if (imp > 900f) sound(MomoSound.Thud)
            } else { vx = 0f; vy = 0f; spin = 0f; land() }
        }
    }

    private fun land() {
        mode = Mode.Ground; squash = 0.72f
        val angry = thrown || maxImpact > MomoTuning.ANGRY_IMPACT_DP
        if (!angry) { feel(MomoReact.Oof, 900); say(MomoLines.one(context, R.string.momo_land_soft)); later(1000) { hopHome() }; return }
        sound(MomoSound.Grumble)
        val t = now
        while (throwsAt.isNotEmpty() && t - throwsAt.first() > MomoTuning.SULK_WINDOW_MS) throwsAt.removeFirst()
        throwsAt.addLast(t)
        feel(MomoReact.Angry, MomoTuning.ANGRY_MS); say(MomoLines.any(context, R.array.momo_angry))
        if (throwsAt.size >= MomoTuning.SULK_THROWS) {
            throwsAt.clear()
            later(MomoTuning.ANGRY_MS) {
                mode = Mode.Sulk; sulkUntil = now + MomoTuning.SULK_MS; react = MomoReact.None
                tweenTo(14f * (sizePx / 60f), floorY, sizePx / 2, 600)
                say(MomoLines.one(context, R.string.momo_sulk), 2000); sound(MomoSound.Hmph)
            }
            return
        }
        later(MomoTuning.ANGRY_MS) { feel(MomoReact.Back, MomoTuning.BACK_TURNED_MS) }
        later(MomoTuning.ANGRY_MS + MomoTuning.BACK_TURNED_MS) { feel(MomoReact.Sniff, 1100); say(MomoLines.one(context, R.string.momo_forgive), 1400); sound(MomoSound.Sniff) }
        later(MomoTuning.ANGRY_MS + MomoTuning.BACK_TURNED_MS + 1200) { hopHome() }
    }

    // ---------- touch ----------
    internal fun onDown(): Boolean {
        lastInput = now
        if (mode == Mode.Sleep) {
            mode = Mode.Home; feel(MomoReact.None, 0); say(MomoLines.any(context, R.array.momo_wake)); sound(MomoSound.Hello)
            return false
        }
        return true
    }

    internal fun tap() {
        if (mode == Mode.Sulk) { say(MomoLines.one(context, R.string.momo_sulk_tap), 1200); sound(MomoSound.Hmph); return }
        val t = now
        while (taps.isNotEmpty() && t - taps.first() > MomoTuning.DIZZY_WINDOW_MS) taps.removeFirst()
        taps.addLast(t)
        if (taps.size >= MomoTuning.DIZZY_TAPS) {
            taps.clear(); feel(MomoReact.Dizzy, 2200); say(MomoLines.any(context, R.array.momo_ov_dizzy), 2200); sound(MomoSound.Dizzy); return
        }
        val pick = listOf(MomoReact.Wink, MomoReact.Happy, MomoReact.Blush, MomoReact.Oof).filter { it != react }.random()
        feel(pick, 700)
        if (pick == MomoReact.Oof) squash = 0.84f
        if (pick == MomoReact.Happy) say(MomoLines.one(context, R.string.momo_tap_1), 1100)
        sound(MomoSound.Pop)
        MomoPrefs.markTrick("tap")
    }

    internal fun startPet() {
        if (mode == Mode.Sulk) {
            seq++; mode = Mode.Ground; feel(MomoReact.Happy, 1100); say(MomoLines.one(context, R.string.momo_forgiven), 1600); sound(MomoSound.Coo)
            later(1200) { hopHome() }
            return
        }
        feel(MomoReact.Pet, 60_000); say(MomoLines.any(context, R.array.momo_ov_pet), 2000); sound(MomoSound.Purr)
        MomoPrefs.markTrick("pet")
    }

    internal fun purrTick() { if (react == MomoReact.Pet && now < reactUntil) sound(MomoSound.Purr) }

    internal fun endPet() { if (react == MomoReact.Pet && now < reactUntil) { feel(MomoReact.Happy, 800); sound(MomoSound.Coo) } }

    internal fun giggle(first: Boolean) {
        if (mode == Mode.Sulk) return
        if (first) { say(MomoLines.any(context, R.array.momo_ov_tickle), 1600); sound(MomoSound.Giggle); MomoPrefs.markTrick("tickle") }
        feel(MomoReact.Giggle, 600)
    }

    internal fun pickUp() {
        seq++; tween = null; idea = null
        mode = Mode.Held; react = MomoReact.None; reactUntil = 0; maxImpact = 0f; thrown = false
        say(MomoLines.one(context, R.string.momo_held_1), 1000); sound(MomoSound.Pop)
    }

    internal fun moveBy(d: Offset) {
        x = (x + d.x).coerceIn(-sizePx / 6, widthPx - sizePx * 5 / 6)
        y = (y + d.y).coerceIn(-sizePx / 6, floorY)
    }

    internal fun release(vxPx: Float, vyPx: Float, density: Float, fresh: Boolean) {
        mode = Mode.Flying
        val ax = if (fresh) vxPx else 0f
        val ay = if (fresh) vyPx else 0f
        vx = ax.coerceIn(-2600f * density, 2600f * density); vy = ay.coerceIn(-2600f * density, 2600f * density)
        thrown = hypot(ax, ay) / density > MomoTuning.THROW_SPEED_DP
        maxImpact = 0f
        if (thrown) sound(MomoSound.Whoosh)
    }

    // ---------- what the app tells him ----------
    internal fun phew() { phewUntil = now + 1000; feel(MomoReact.Sniff, 900); sound(MomoSound.Phew) }

    internal fun celebrate() { sound(MomoSound.Ding) }

    internal fun startIdea(force: Boolean) {
        if (mode == Mode.Sleep) mode = Mode.Home
        if (mode != Mode.Home || idea != null) return
        val next = ideasSource().firstOrNull { !MomoPrefs.isSnoozed(it.id) && !(it.trick && MomoPrefs.trickDone(it.id.removePrefix("trick_"))) }
            ?: return
        seq++; lastInput = now; mode = Mode.Tween
        val left = sizePx * 0.66f
        tweenTo(widthPx * 0.55f, floorY, sizePx * 1.1f, 800) {
            tweenTo(left, floorY, 0f, 1100, walk = true) {
                mode = Mode.Ground; idea = next; MomoPrefs.noteIdeaShown(); sound(MomoSound.Ting)
            }
        }
        if (force) Unit
    }

    /** "Haan, karo" (yes=true) or "Baad mein". The caller acts on [MomoIdea.prefill] / [MomoIdea.action]. */
    fun endIdea(yes: Boolean) {
        val it = idea ?: return
        if (!yes) MomoPrefs.snooze(it.id)
        if (it.trick) MomoPrefs.markTrick(it.id.removePrefix("trick_"))
        idea = null; lastInput = now
        feel(if (yes) MomoReact.Happy else MomoReact.Wink, 800); sound(if (yes) MomoSound.Coo else MomoSound.Pop)
        later(600) { hopHome() }
    }

    /** Settings → "Mood dekho": every reaction once, in a row. */
    fun playDemo() {
        seq++; tween = null; mode = Mode.Home; idea = null
        val steps = listOf<Triple<MomoReact?, Int?, Long>>(
            Triple(MomoReact.Happy, null, 1300), Triple(MomoReact.Pet, null, 1500), Triple(MomoReact.Giggle, null, 1300),
            Triple(MomoReact.Dizzy, null, 1700), Triple(null, 1, 1300), Triple(null, 2, 1500), Triple(null, 3, 1700),
            Triple(MomoReact.Angry, null, 1500), Triple(MomoReact.Back, null, 1300), Triple(MomoReact.Happy, null, 1300),
        )
        var at = 0L
        steps.forEach { (r, h, d) ->
            later(at) {
                demoHeat = h
                if (r != null) feel(r, d) else { react = MomoReact.None; reactUntil = 0 }
                when (r) {
                    MomoReact.Pet -> sound(MomoSound.Purr); MomoReact.Giggle -> sound(MomoSound.Giggle)
                    MomoReact.Dizzy -> sound(MomoSound.Dizzy); MomoReact.Angry -> sound(MomoSound.Grumble)
                    MomoReact.Happy -> sound(MomoSound.Pop); else -> if (h == 2) sound(MomoSound.Hiss)
                }
            }
            at += d
        }
        later(at) { demoHeat = null; react = MomoReact.None; reactUntil = 0; sound(MomoSound.Ding) }
    }
}

@Composable
fun rememberMomoBrain(): MomoBrain {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember { MomoSounds.init(ctx); MomoBrain(ctx) }
}

/**
 * The layer Momo lives on. Put it over the whole screen; it only takes touches on Momo himself
 * and on the idea card. [homeInRoot] is where his seat in the header is, [floorInRoot] the top of
 * the composer (he lands there when thrown).
 */
@Composable
fun MomoStage(
    brain: MomoBrain,
    mood: MomoMood,
    homeInRoot: Offset?,
    floorInRoot: Float?,
    colors: BhavishyaColors,
    onIdea: (MomoIdea) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val sizeDp = 60.dp
    val sizePx = with(density) { sizeDp.toPx() }
    var stageOrigin by remember { mutableStateOf(Offset.Zero) }
    val haptics = LocalHapticFeedback.current

    // The frame loop
    LaunchedEffect(brain) {
        var last = 0L
        while (true) {
            withFrameNanos { ns ->
                val dt = if (last == 0L) 0.016f else ((ns - last) / 1e9f).coerceAtMost(0.05f)
                last = ns
                brain.frame(dt, density.density)
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { c ->
                stageOrigin = c.positionInRoot()
                brain.widthPx = c.size.width.toFloat()
                brain.sizePx = sizePx
                homeInRoot?.let { brain.homeX = it.x - stageOrigin.x; brain.homeY = it.y - stageOrigin.y }
                brain.floorY = ((floorInRoot ?: (stageOrigin.y + c.size.height)) - stageOrigin.y) - sizePx - with(density) { 6.dp.toPx() }
            },
    ) {
        // keep home/floor fresh when they move (keyboard, header growing)
        LaunchedEffect(homeInRoot, floorInRoot, stageOrigin) {
            homeInRoot?.let { brain.homeX = it.x - stageOrigin.x; brain.homeY = it.y - stageOrigin.y }
            floorInRoot?.let { brain.floorY = it - stageOrigin.y - sizePx - with(density) { 6.dp.toPx() } }
        }

        val shownMood = if (brain.isSleeping) MomoMood.Sleeping else mood
        Box(
            Modifier
                .offset { IntOffset(brain.x.roundToInt(), brain.y.roundToInt()) }
                .size(sizeDp)
                .graphicsLayer {
                    rotationZ = brain.spin
                    scaleY = brain.squash
                    scaleX = 2f - brain.squash
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.9f)
                }
                .pointerInput(brain) {
                    val slop = MomoTuning.MOVE_SLOP_DP * density.density
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!brain.onDown()) return@awaitEachGesture
                        val vt = VelocityTracker()
                        fun stagePos(p: Offset) = Offset(brain.x + p.x, brain.y + p.y)
                        vt.addPosition(down.uptimeMillis, stagePos(down.position))
                        var mode = 0 // 0 pending · 1 pet · 2 rub · 3 held
                        var total = Offset.Zero
                        var lastSign = 0f
                        var reversals = 0
                        var giggling = false
                        var lastMove = down.uptimeMillis
                        var purrAt = down.uptimeMillis + 750
                        while (true) {
                            val wait = MomoTuning.HOLD_FOR_PET_MS - (android.os.SystemClock.uptimeMillis() - down.uptimeMillis)
                            val ev = if (mode == 0) withTimeoutOrNull(wait.coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
                            if (ev == null) {
                                mode = 1; brain.startPet()
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                continue
                            }
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) {
                                when (mode) {
                                    0 -> { brain.tap(); haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                    1 -> brain.endPet()
                                    3 -> {
                                        val v = vt.calculateVelocity()
                                        brain.release(v.x, v.y, density.density, fresh = ch.uptimeMillis - lastMove < 80)
                                    }
                                }
                                break
                            }
                            val d = ch.positionChange()
                            if (d != Offset.Zero) lastMove = ch.uptimeMillis
                            total += d
                            vt.addPosition(ch.uptimeMillis, stagePos(ch.position))
                            when (mode) {
                                0 -> if (total.getDistance() > slop) mode = 2
                                1 -> {
                                    if (total.getDistance() > slop * 1.2f) { mode = 3; brain.pickUp() }
                                    else if (ch.uptimeMillis >= purrAt) { brain.purrTick(); purrAt = ch.uptimeMillis + 750 }
                                }
                                3 -> brain.moveBy(d)
                                else -> Unit
                            }
                            if (mode == 2 && abs(d.x) > 3f) {
                                val s = sign(d.x)
                                if (lastSign != 0f && s != lastSign) reversals++
                                lastSign = s
                                if (reversals >= MomoTuning.GIGGLE_REVERSALS) { brain.giggle(first = !giggling); giggling = true }
                            }
                            ch.consume()
                        }
                    }
                },
        ) {
            Momo(mood = shownMood, size = sizeDp, fx = brain.fx)
        }

        // Speech bubble: under the header tag when he is home, above him elsewhere
        val text = brain.bubble
        AnimatedVisibility(
            visible = text != null && brain.idea == null,
            enter = fadeIn() + scaleIn(initialScale = 0.9f),
            exit = fadeOut() + scaleOut(targetScale = 0.9f),
            modifier = Modifier.offset {
                val w = with(density) { 220.dp.toPx() }
                val left = (brain.x + sizePx / 2 - w / 2).coerceIn(8f, (brain.widthPx - w - 8f).coerceAtLeast(8f))
                val top = if (brain.isAtHome) brain.homeY + sizePx + with(density) { 44.dp.toPx() } else brain.y - with(density) { 44.dp.toPx() }
                IntOffset(left.roundToInt(), top.coerceAtLeast(0f).roundToInt())
            },
        ) {
            Box(Modifier.width(220.dp), contentAlignment = Alignment.Center) {
                Text(
                    text.orEmpty(),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .shadow(6.dp, RoundedCornerShape(50))
                        .clip(RoundedCornerShape(50))
                        .background(colors.aiBubble)
                        .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(50))
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }

        // Idea card: Momo walked down to say one thing
        val idea = brain.idea
        if (idea != null) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.aiBubble,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .offset { IntOffset(0, (brain.floorY - with(density) { 128.dp.toPx() }).roundToInt()) }
                    .fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(idea.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp, color = colors.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IdeaButton(androidx.compose.ui.res.stringResource(R.string.idea_later), primary = false, colors = colors, modifier = Modifier.weight(1f)) { brain.endIdea(false) }
                        IdeaButton(idea.cta, primary = true, colors = colors, modifier = Modifier.weight(1f)) {
                            brain.endIdea(true); onIdea(idea)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IdeaButton(label: String, primary: Boolean, colors: BhavishyaColors, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (primary) colors.accent else colors.surface2,
        modifier = modifier.heightIn(min = 44.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 11.dp)) {
            Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = if (primary) colors.onAccent else colors.textPrimary)
        }
    }
}
