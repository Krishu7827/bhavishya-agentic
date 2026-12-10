// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.view.animation.BounceInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import androidx.annotation.ArrayRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Momo v4 — Momo on top of other apps is the control surface. ONE Momo outside the app (Q120/Q138).
 *
 * - [sync] is called by FloatingCircleManager (the brain) on every change.
 * - Big while a task runs. When nothing is going on he is tucked: small, dim and half-hidden at the
 *   left or right screen edge, like Android's accessibility button. Tap → full size with the mic
 *   open (and the last result again). No walking, climbing or tips outside the app (those live in
 *   the app only, Q119). Drag him along the screen; let go → he snaps to the nearest side.
 * - The keyboard: he moves above it, and cards never cover it ([setKeyboardTop]).
 * - Agent taps on his spot: he hops aside about his width and stays there (Q136).
 * - [showCard] puts a question / notice / payment / answer / sent-reply card beside him.
 * - Tap → [onTap]. Hold → menu (Stop · Open chat · Hide) plus an ×. While held or while the menu
 *   is open the agent waits ([userBusy]) so a screenshot can't pull the menu away.
 * - Drag → move him; a glass of chutney appears behind him and sloshes with the phone's tilt.
 *   Release → he falls to his shelf. Drop on the bottom strip → a parting line, then the glass
 *   tips and he leaves with the chutney ([PourView], with surprises).
 * - Out of the agent's way: invisible for screenshots and for agent taps that land on him ([duck]).
 */
object MomoOverlay {
    enum class Phase { Off, Starting, Working, Asking, Paying, Listening, Notice, Done, Error, Stopped }

    private const val TAG = "MomoOverlay"
    private val SHOWS = setOf(Phase.Starting, Phase.Working, Phase.Asking, Phase.Paying, Phase.Listening, Phase.Notice)
    private val ENDINGS = setOf(Phase.Done, Phase.Error, Phase.Stopped)
    /** A task is running: the menu offers Stop. */
    private val TASK_PHASES = setOf(Phase.Starting, Phase.Working, Phase.Asking, Phase.Paying)

    /** Tap on Momo. Set by FloatingCircleManager. */
    @Volatile var onTap: (() -> Unit)? = null
    /** Menu choice, × badge, or drop on the bottom strip. Set by FloatingCircleManager. */
    @Volatile var onAction: ((MomoAction) -> Unit)? = null
    /** More menu items (auto-reply). Set by FloatingCircleManager. */
    @Volatile var extraMenu: (() -> List<MomoChip>)? = null
    /** Auto-reply is on: a small green dot on Momo. */
    @Volatile var autoReplyOn = false

    /** The user's finger is on Momo or his menu is open: the agent waits (see FloatingCircleManager). */
    @Volatile var userBusy = false
        private set

    // Card, menu, × badge, drop strip, "Next" pill
    private var card: View? = null
    private var cardLp: WindowManager.LayoutParams? = null
    private var cardModel: MomoCard? = null
    @Volatile private var cardRect: RectF? = null
    private var cardDucked = false
    private var menu: View? = null
    private var menuLp: WindowManager.LayoutParams? = null
    private var badge: MomoCrossView? = null
    private var badgeLp: WindowManager.LayoutParams? = null
    private var zone: DropZoneView? = null
    private var zoneLp: WindowManager.LayoutParams? = null
    private var nextPill: PillView? = null
    private var nextLp: WindowManager.LayoutParams? = null
    private var nextText: String? = null
    private var pour: PourView? = null
    private var lastTapAt = 0L
    private var menuClosedAt = 0L
    private var throwing = false
    private var listening = false
    /** He stays until this time after a task ends (reset while you touch him). */
    private var stayUntil = 0L

    // Tucked at the edge ("resting")
    private var resting = false
    private var restWanted = false
    private var restSince = 0L
    /** Top of the keyboard on screen (px), or -1 when no keyboard is open. */
    @Volatile private var keyboardTop = -1
    /** Where he was before the keyboard pushed him up; he goes back there when it closes. */
    private var yBeforeKeyboard = -1

    // Habits and quirks: at most one every 30–60 s, never during a question or payment,
    // and only blink at the Calm level.
    private var nextHabitAt = 0L
    private var habitUntil = 0L
    private var tasksInRow = 0
    private var lastTaskEndedAt = 0L
    private var lastGiggleAt = 0L

    /** Momo is on screen right now (awake or resting). */
    val isOnScreen: Boolean get() = momo != null
    /** Momo is on screen at full size (not tucked). */
    val isAwake: Boolean get() = momo != null && !resting

    // Bubble priorities (higher wins). Top and touch lines skip the quiet gap between bubbles.
    private const val P_TOP = 6
    private const val P_PROGRESS = 5
    private const val P_TOUCH = 4
    private const val P_HEAT = 3
    private const val P_FUN = 2

    private val main = Handler(Looper.getMainLooper())

    private var ctx: Context? = null
    private var wm: WindowManager? = null
    private var momo: MomoView? = null
    private var momoLp: WindowManager.LayoutParams? = null
    private var bubble: BubbleView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null

    // Task
    private var phase = Phase.Off
    private var action = ""
    private var taskStart = 0L
    private var stepSince = 0L
    private var heat = 0
    private var heatSaid = 0
    private var funSaid = 0
    private var phewUntil = 0L
    private var waveUntil = 0L
    private var shownAt = 0L
    private var hintPending = false
    private var leaving: Runnable? = null

    // Feelings from touch
    private var react = MomoReact.None
    private var reactUntil = 0L

    // Bubbles
    private var bubbleUntil = 0L
    private var bubblePriority = 0
    private var lastBubbleEnd = 0L
    private var pendingProgress: String? = null
    private var pendingProgressAt = 0L

    // Touch
    private var windowAnim: ValueAnimator? = null
    private var fingerDown = false
    private var gesture = 0 // 0 undecided · 1 pet · 2 rub · 3 drag
    private var downX = 0f
    private var downY = 0f
    private var downLpX = 0
    private var downLpY = 0
    private var lastX = 0f
    private var lastMoveX = 0f
    private var lastMoveAt = 0L
    private var lookX = 0f
    private var lookY = 0f
    private var lastSign = 0
    private var reversals = 0

    // Glass tilt (only while held)
    private var sensors: SensorManager? = null
    @Volatile private var tiltDeg = 0f
    private var slosh = 0f
    private val tiltListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val target = Math.toDegrees(atan2(e.values[0].toDouble(), e.values[1].toDouble())).toFloat().coerceIn(-40f, 40f)
            tiltDeg += (target - tiltDeg) * 0.18f // a little lag, like a real liquid
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    // Agent thread side
    @Volatile private var rect: RectF? = null
    private val duckDepth = AtomicInteger(0)
    private var ducked = false
    private var bubbleDucked = false

    /** Momo is on screen and his bubbles carry the progress. */
    @Volatile var carriesStatus = false
        private set

    // ==================== Task state (from the brain) ====================

    /**
     * Follow the task. [allowed] = overlay permission, not thrown away, not inside our own app,
     * no payment app in front. [rest] = he may stay on screen small and dim when nothing is
     * going on. Main thread or any thread.
     */
    fun sync(context: Context, newPhase: Phase, newAction: String, allowed: Boolean, rest: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { sync(context, newPhase, newAction, allowed, rest) }
            return
        }
        val now = SystemClock.uptimeMillis()
        restWanted = rest
        if (throwing) return
        if (!allowed || newPhase == Phase.Off) {
            phase = Phase.Off
            carriesStatus = false
            listening = false
            setNext(null)
            when {
                momo == null && restWanted && !landscape(context) -> { show(context); goRest(instant = true) }
                momo != null && restWanted && !landscape(context) -> if (!resting) goRest()
                momo != null -> leave()
            }
            return
        }
        if (momo == null) {
            // He comes out when called or needed; an ending brings him out only to show its card.
            if (newPhase !in SHOWS && !(newPhase in ENDINGS && cardModel != null)) {
                phase = newPhase
                carriesStatus = false
                return
            }
            show(context)
            if (momo == null) {
                carriesStatus = false
                return
            }
            startTask(now)
            waveUntil = now + 1_100L
        } else if (resting) {
            wake()
            if (newPhase in TASK_PHASES || newPhase == Phase.Listening) startTask(now)
        }
        val old = phase
        phase = newPhase
        listening = newPhase == Phase.Listening
        if (newPhase !in ENDINGS) {
            leaving?.let { main.removeCallbacks(it) }
            leaving = null
            stayUntil = 0L
            if (old in ENDINGS) startTask(now) // a new task while he was saying bye
        }
        when (newPhase) {
            Phase.Starting, Phase.Working -> {
                val a = newAction.trim().trimEnd('…', '.').trim()
                if (a.isNotEmpty() && a != action) {
                    if (heat >= 2) phewUntil = now + MomoTuning.PHEW_MS
                    action = a
                    stepSince = now
                    heatSaid = 0
                    pendingProgress = shorten(a)
                    pendingProgressAt = now
                }
            }
            Phase.Asking -> if (old != Phase.Asking) { say(line(R.array.momo_ov_ask), P_TOP); MomoSounds.playOver(MomoSound.Ask) }
            Phase.Paying -> if (old != Phase.Paying) { say(line(R.array.momo_ov_pay), P_TOP); MomoSounds.playOver(MomoSound.Guard) }
            Phase.Listening -> if (old != Phase.Listening) { say(line(R.array.momo_ov_listening), P_TOP, LISTEN_BUBBLE_MS); MomoSounds.playOver(MomoSound.ListenOn) }
            Phase.Done, Phase.Error, Phase.Stopped -> if (old != newPhase) end(newPhase, now)
            Phase.Notice, Phase.Off -> Unit
        }
        if (old == Phase.Listening && newPhase != Phase.Listening) {
            momo?.let { it.scaleX = 1f; it.scaleY = 1f }
            if (bubblePriority == P_TOP && newPhase !in ENDINGS) hideBubble(now)
        }
        momo?.mood = moodAt(now)
        carriesStatus = momo != null && bubblesOn() && newPhase == Phase.Working
    }

    private fun startTask(now: Long) {
        // Three tasks close together give him the hiccups (see [habit]).
        tasksInRow = if (lastTaskEndedAt > 0 && now - lastTaskEndedAt < 3 * 60_000L) tasksInRow + 1 else 1
        nextHabitAt = now + 20_000L
        taskStart = now
        stepSince = now
        action = ""
        heat = 0
        heatSaid = 0
        funSaid = 0
        pendingProgress = null
    }

    private fun end(p: Phase, now: Long) {
        lastTaskEndedAt = now
        // A long task ends with a tiny burp (1 in 3), then an embarrassed blush.
        if (p == Phase.Done && now - taskStart > 60_000L && quirksOn() && Random.nextInt(3) == 0) {
            main.postDelayed({ if (momo != null && !resting) { feel(MomoReact.Burp, 900); say(line(R.array.momo_q_burp), P_TOUCH, MomoTuning.TOUCH_BUBBLE_MS); MomoSounds.playOver(MomoSound.Burp) } }, 900)
        }
        pendingProgress = null
        heat = 0
        setNext(null)
        val lines = when (p) {
            Phase.Done -> R.array.momo_ov_done
            Phase.Error -> R.array.momo_ov_error
            else -> R.array.momo_ov_stopped
        }
        if (cardModel == null) say(line(lines), P_TOP)
        momo?.let { v ->
            if (p == Phase.Done) v.hopAt = now
            if (p == Phase.Error) v.shakeAt = now
        }
        when (p) {
            Phase.Done -> MomoSounds.playOver(MomoSound.Done)
            Phase.Error -> MomoSounds.playOver(MomoSound.Error)
            else -> Unit
        }
        leaving?.let { main.removeCallbacks(it) }
        leaving = null
        // Q122/Q134: a confirmation shrinks after ~1 s, something to read after 2.5 s (touching him keeps him);
        // then he tucks into the edge.
        stayUntil = now + endStayMs()
        XLog.d(TAG, "end: $p, resting in ${stayUntil - now} ms (card=${cardModel?.kind})")
    }

    private fun endStayMs(): Long {
        val c = cardModel ?: return MomoTuning.OVERLAY_END_MS
        val text = c.text.toString()
        val short = c.chips.isEmpty() && text.length <= SHORT_RESULT_CHARS && !text.trimEnd().endsWith("?")
        return if (short) CONFIRM_STAY_MS else ANSWER_STAY_MS
    }

    /** The brain: the card has been read (chat opened) — tuck in now. */
    fun tuck() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { tuck() }; return }
        if (momo == null || resting || phase !in ENDINGS || fingerDown) return
        stayUntil = 1L
    }

    private fun moodAt(now: Long): MomoMood = when {
        now < waveUntil -> MomoMood.Waving
        resting -> if (isNight()) MomoMood.Sleeping else MomoMood.Idle
        phase == Phase.Starting -> MomoMood.Thinking
        phase == Phase.Working -> if (action.isEmpty()) MomoMood.Thinking else MomoMood.Working
        phase == Phase.Paying -> MomoMood.Guarding
        phase == Phase.Asking -> MomoMood.Asking
        phase == Phase.Notice -> MomoMood.Idle
        phase == Phase.Listening -> MomoMood.Listening
        phase == Phase.Done -> MomoMood.Done
        phase == Phase.Error -> MomoMood.Error
        else -> MomoMood.Idle
    }

    private fun isNight(): Boolean {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return h >= 23 || h < 6
    }

    /** What the drawing needs this frame. */
    internal fun fxAt(now: Long): MomoFx {
        val r = when {
            gesture == 3 -> MomoReact.Held
            now < reactUntil -> react
            gesture == 1 && fingerDown -> MomoReact.Pet
            else -> MomoReact.None
        }
        return MomoFx(
            react = r,
            heat = if (phase == Phase.Working) heat else 0,
            phew = now < phewUntil,
            lookX = lookX,
            lookY = lookY,
        )
    }

    /** What the glass behind him needs this frame (only while he is held or about to pour). */
    internal fun glassAt(): Triple<Boolean, Float, Float> {
        slosh *= 0.94f
        return Triple(gesture == 3 || throwing || parting, tiltDeg, slosh)
    }

    /** Saying the parting line in his glass, just before the pour. */
    private var parting = false

    // ==================== Windows ====================

    private fun show(context: Context) {
        MomoSounds.init(context)
        val app = MomoLocale.wrap(context.applicationContext)
        val manager = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        ctx = app
        wm = manager
        resting = false
        val (w, h) = winSize(rest = false)
        val (x, y0) = homeSpot(w, h)
        val y = minOf(y0, lowestY(h, frame(w, h)))
        val v = MomoView(app)
        val lp = params(w, h, touchable = true).apply { this.x = x; this.y = y }
        try {
            manager.addView(v, lp)
        } catch (e: Exception) {
            XLog.w(TAG, "can't add Momo: ${e.message}")
            return
        }
        momo = v
        momoLp = lp
        updateRect()
        v.alpha = 0f
        v.scaleX = 0.35f
        v.scaleY = 0.35f
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(340)
            .setInterpolator(OvershootInterpolator(1.8f)).start()

        val b = BubbleView(app)
        val blp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = false)
        b.alpha = 0f
        try {
            manager.addView(b, blp)
            bubble = b
            bubbleLp = blp
        } catch (e: Exception) {
            XLog.w(TAG, "can't add bubble: ${e.message}")
        }
        ducked = false
        bubbleDucked = false
        if (duckDepth.get() > 0) applyDuck(on = true, screenshot = true)

        shownAt = SystemClock.uptimeMillis()
        hintPending = !MomoPrefs.trickDone(HINT_TRICK)
        bubbleUntil = 0L
        bubblePriority = 0
        react = MomoReact.None
        main.removeCallbacks(pulse)
        main.post(pulse)
        cardModel?.let { pending -> main.post { if (momo != null && card == null) showCard(app, pending) } }
        XLog.d(TAG, "on screen")
    }

    private fun leave() {
        val v = momo ?: return
        val b = bubble
        removeCard()
        cardModel = null
        closeMenu()
        hideZone()
        setNext(null)
        stopTilt()
        stayUntil = 0L
        momo = null
        momoLp = null
        bubble = null
        bubbleLp = null
        rect = null
        resting = false
        carriesStatus = false
        lookX = 0f
        lookY = 0f
        ducked = false
        bubbleDucked = false
        fingerDown = false
        userBusy = false
        gesture = 0
        windowAnim?.cancel()
        windowAnim = null
        yBeforeKeyboard = -1
        leaving?.let { main.removeCallbacks(it) }
        leaving = null
        main.removeCallbacks(pulse)
        main.removeCallbacks(holdCheck)
        main.removeCallbacks(purr)
        b?.animate()?.alpha(0f)?.setDuration(140)?.start()
        v.animate().alpha(0f).scaleX(0.35f).scaleY(0.35f).setDuration(200)
            .setInterpolator(DecelerateInterpolator()).start()
        val manager = wm
        main.postDelayed({
            runCatching { manager?.removeView(v) }
            b?.let { runCatching { manager?.removeView(it) } }
        }, 230)
        XLog.d(TAG, "off screen")
    }

    private fun params(w: Int, h: Int, touchable: Boolean) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        // Touches pass through a not-touchable overlay only at ≤ 80% opacity (Android 12+).
        if (!touchable) alpha = PASS_ALPHA
        title = if (touchable) "Momo" else "Momo bubble"
    }

    private fun update(v: View?, lp: WindowManager.LayoutParams?) {
        if (v == null || lp == null) return
        runCatching { wm?.updateViewLayout(v, lp) }
    }

    private fun updateRect() {
        val lp = momoLp ?: run { rect = null; return }
        val pad = dp(6f)
        rect = RectF(lp.x - pad, lp.y - pad, lp.x + lp.width + pad, lp.y + lp.height + pad)
    }

    // ==================== Rest ⇄ awake ====================

    /**
     * Tuck into the nearest side (Q120/Q138): small, dim and half off the screen like Android's
     * accessibility button — out of the way, one tap from full size.
     */
    private fun goRest(instant: Boolean = false) {
        val v = momo ?: return
        val lp = momoLp ?: return
        if (resting && !instant) return
        resting = true
        restSince = SystemClock.uptimeMillis()
        phase = Phase.Off
        listening = false
        hideBubble()
        removeCard()
        cardModel = null
        closeMenu()
        setNext(null)
        val (w, h) = winSize(rest = true)
        val right = isOnRight(lp)
        val (x, y) = tuckSpot(right, lp.y + lp.height / 2, w, h)
        if (instant) {
            lp.x = x; lp.y = y; lp.width = w; lp.height = h
            update(v, lp)
            updateRect()
        } else {
            animateWindow(x, y, w, h, overshoot = false)
        }
        v.animate().cancel()
        v.animate().alpha(TUCK_ALPHA).scaleX(1f).scaleY(1f).setDuration(if (instant) 0 else 320).start()
        v.mood = moodAt(SystemClock.uptimeMillis())
        MomoPrefs.setCustomSpot(if (right) 1f else 0f, yFraction(y + h / 2))
        XLog.d(TAG, "tucked (${if (right) "right" else "left"})")
        site.bhavishya.agent.utils.SessionTrace.event("momo_tucked", "side" to if (right) "right" else "left", "y" to y)
    }

    /** Back to full size, out from the same side at the same height. */
    private fun wake() {
        val v = momo ?: return
        val lp = momoLp ?: return
        if (!resting) return
        resting = false
        val (w, h) = winSize(rest = false)
        val (x, y) = sideSpot(isOnRight(lp), lp.y + lp.height / 2, w, h)
        animateWindow(x, y, w, h, overshoot = true)
        v.animate().cancel()
        v.animate().alpha(1f).setDuration(200).start()
        waveUntil = SystemClock.uptimeMillis() + 700L
        XLog.d(TAG, "awake")
    }

    private fun isOnRight(lp: WindowManager.LayoutParams): Boolean = lp.x + lp.width / 2 > screen().first / 2

    /** Highest a window of height [h] may sit: above the keyboard when one is open. */
    private fun lowestY(h: Int, f: Frame): Int {
        val kb = keyboardTop
        val floor = if (kb > 0) kb - h - dp(KEYBOARD_GAP_DP).roundToInt() else f.bottom
        return minOf(f.bottom, floor).coerceAtLeast(f.top)
    }

    /** Half off the screen on [right] / left, centred on [centerY]. */
    private fun tuckSpot(right: Boolean, centerY: Int, w: Int, h: Int): Pair<Int, Int> {
        val (sw, _) = screen()
        val f = frame(w, h)
        val hidden = (w * (1f - TUCK_SHOW)).roundToInt()
        val x = if (right) sw - w + hidden else -hidden
        val y = (centerY - h / 2).coerceIn(f.top, lowestY(h, f))
        return x to y
    }

    /** Fully on screen against the [right] / left side, centred on [centerY]. */
    private fun sideSpot(right: Boolean, centerY: Int, w: Int, h: Int): Pair<Int, Int> {
        val f = frame(w, h)
        val y = (centerY - h / 2).coerceIn(f.top, lowestY(h, f))
        return (if (right) f.right else f.left) to y
    }

    private fun yFraction(centerY: Int): Float {
        val (_, sh) = screen()
        return (centerY.toFloat() / sh.coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    // ==================== The keyboard (v4 bug: he sat on top of it) ====================

    /**
     * From the accessibility service: the keyboard's top edge on screen, or -1 when it closed.
     * Momo moves above it and comes back down when it goes; cards stay clear of it.
     */
    fun setKeyboardTop(top: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { setKeyboardTop(top) }; return }
        if (top == keyboardTop) return
        // Q165: the suggestion strip makes the top flip (958 ↔ 994 px every few seconds in the session log);
        // while the keyboard stays open, a change smaller than 48dp is not worth moving Momo for.
        val c0 = ctx
        // Keep the higher of the two tops, so Momo settles once above the strip and then stays still.
        if (top > 0 && keyboardTop > 0 && c0 != null &&
            kotlin.math.abs(top - keyboardTop) < KEYBOARD_STEP_DP * c0.resources.displayMetrics.density) {
            if (top >= keyboardTop) return
        }
        keyboardTop = top
        val v = momo ?: return
        val lp = momoLp ?: return
        if (gesture == 3 || throwing) return
        val f = frame(lp.width, lp.height)
        if (top > 0) {
            val limit = lowestY(lp.height, f)
            if (lp.y > limit) {
                if (yBeforeKeyboard < 0) yBeforeKeyboard = lp.y
                animateWindow(lp.x, limit, lp.width, lp.height, overshoot = false)
            }
        } else if (yBeforeKeyboard >= 0) {
            val back = yBeforeKeyboard.coerceIn(f.top, f.bottom)
            yBeforeKeyboard = -1
            animateWindow(lp.x, back, lp.width, lp.height, overshoot = false)
        }
        if (card != null) main.postDelayed({ placeCard() }, MomoTuning.OVERLAY_MOVE_MS + 20)
        XLog.d(TAG, "keyboard ${if (top > 0) "open at $top" else "closed"}; momo at ${v.isAttachedToWindow}")
        site.bhavishya.agent.utils.SessionTrace.event("keyboard", "top" to top, "momo_y" to lp.y)
    }

    // ==================== Size and place ====================

    private fun momoPx(rest: Boolean): Float {
        val base = if (MomoPrefs.level == MomoLevel.Calm) MomoTuning.OVERLAY_CALM_DP else MomoTuning.OVERLAY_DP
        // Landscape (videos, games): a small Momo out of the way.
        val (sw, sh) = screen()
        val small = if (sw > sh) 0.62f else 1f
        return dp(MomoTuning.OVERLAY_DP.toFloat()).let { full -> if (rest) full * MomoTuning.OVERLAY_TUCK_SCALE else dp(base.toFloat()) * small }
    }

    /** The window is a little bigger than Momo: room for steam, stars, a hop and the glass. */
    private fun winSize(rest: Boolean): Pair<Int, Int> {
        val m = momoPx(rest)
        return (m * MomoView.W_RATIO).roundToInt() to (m * MomoView.H_RATIO).roundToInt()
    }

    private fun screen(): Pair<Int, Int> {
        val manager = wm ?: return 1080 to 2340
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = manager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION") manager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun landscape(context: Context): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun sysDimen(name: String): Int {
        val res = ctx?.resources ?: return 0
        val id = res.getIdentifier(name, "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else 0
    }

    private class Frame(val left: Int, val right: Int, val top: Int, val bottom: Int)

    /**
     * Where Momo may sit: clear of the status bar above. The bottom is his "shelf" at ~72% of
     * the screen (he used to sit too low), which is where he lands when you let go of him.
     */
    private fun frame(w: Int, h: Int): Frame {
        val (sw, sh) = screen()
        val edge = dp(MomoTuning.OVERLAY_EDGE_DP.toFloat()).toInt()
        val top = sysDimen("status_bar_height") + dp(64f).toInt()
        val shelf = (sh * MomoTuning.OVERLAY_SHELF_FRAC).roundToInt() - h
        val nav = sh - sysDimen("navigation_bar_height") - h - dp(24f).toInt()
        val bottom = minOf(shelf, nav).coerceAtLeast(top)
        return Frame(edge, (sw - w - edge).coerceAtLeast(edge), top, bottom)
    }

    private fun homeSpot(w: Int, h: Int): Pair<Int, Int> {
        val f = frame(w, h)
        val mid = (f.top + f.bottom) / 2
        return when (MomoPrefs.zone) {
            MomoZone.BottomRight -> f.right to f.bottom
            MomoZone.BottomLeft -> f.left to f.bottom
            MomoZone.MiddleRight -> f.right to mid
            MomoZone.MiddleLeft -> f.left to mid
            MomoZone.Custom -> {
                val (fx, fy) = MomoPrefs.customSpot()
                sideSpot(fx >= 0.5f, (fy * screen().second).roundToInt(), w, h)
            }
        }
    }

    /** Remember his side and height (Custom spot: x 0 = left, 1 = right; y = centre as a fraction of the screen). */
    private fun rememberSpot() {
        val lp = momoLp ?: return
        MomoPrefs.setCustomSpot(if (isOnRight(lp)) 1f else 0f, yFraction(lp.y + lp.height / 2))
    }

    private fun animateWindow(toX: Int, toY: Int, toW: Int, toH: Int, overshoot: Boolean,
                              ms: Long = MomoTuning.OVERLAY_MOVE_MS, interp: android.animation.TimeInterpolator? = null,
                              onEnd: (() -> Unit)? = null) {
        val lp = momoLp ?: return
        val v = momo ?: return
        windowAnim?.cancel()
        val fx = lp.x; val fy = lp.y; val fw = lp.width; val fh = lp.height
        windowAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = interp ?: if (overshoot) OvershootInterpolator(1.1f) else DecelerateInterpolator()
            addUpdateListener {
                if (momo !== v) return@addUpdateListener
                val t = it.animatedValue as Float
                lp.x = (fx + (toX - fx) * t).roundToInt()
                lp.y = (fy + (toY - fy) * t).roundToInt()
                lp.width = (fw + (toW - fw) * t).roundToInt().coerceAtLeast(1)
                lp.height = (fh + (toH - fh) * t).roundToInt().coerceAtLeast(1)
                update(v, lp)
                updateRect()
                if (SystemClock.uptimeMillis() < bubbleUntil) placeBubble()
                if (card != null) placeCard()
                placeNext()
            }
            if (onEnd != null) addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) onEnd() }
            })
            start()
        }
    }

    /** Rotation or display change: settle back home with the new screen. */
    internal fun onScreenChanged() {
        val v = momo ?: return
        if (gesture == 3 || throwing) return
        if (resting && landscape(v.context)) { leave(); return }
        val lp = momoLp ?: return
        val (w, h) = winSize(rest = resting)
        val right = isOnRight(lp)
        val cy = lp.y + lp.height / 2
        val (x, y) = if (resting) tuckSpot(right, cy, w, h) else sideSpot(right, cy, w, h)
        animateWindow(x, y, w, h, overshoot = false)
    }

    // ==================== Life (4 times a second) ====================

    private val pulse = object : Runnable {
        override fun run() {
            val v = momo ?: return
            val now = SystemClock.uptimeMillis()
            if (phase == Phase.Working && action.isNotEmpty()) {
                val waited = now - stepSince
                heat = MomoTuning.workingHeat.count { waited >= it * 1000L }
                if (heat >= 2 && heatSaid < heat) {
                    if (say(line(if (heat >= 3) R.array.momo_ov_hot else R.array.momo_ov_warm), P_HEAT)) heatSaid = heat
                }
            } else {
                heat = 0
            }
            pendingProgress?.let { p ->
                when {
                    phase != Phase.Working && phase != Phase.Starting -> pendingProgress = null
                    now - pendingProgressAt > MomoTuning.PROGRESS_FRESH_MS -> pendingProgress = null
                    say(p, P_PROGRESS) -> pendingProgress = null
                }
            }
            if (phase == Phase.Working && MomoPrefs.on(MomoPrefs.Switch.Fun)) {
                val ran = now - taskStart
                if (funSaid == 0 && ran > MomoTuning.OVERLAY_FUN_AFTER_MS) {
                    if (say(line(R.array.momo_ov_fun), P_FUN)) funSaid = 1
                } else if (funSaid == 1 && MomoPrefs.level == MomoLevel.Playful && ran > MomoTuning.OVERLAY_FUN2_AFTER_MS) {
                    if (say(line(R.array.momo_ov_fun_more), P_FUN)) funSaid = 2
                }
            }
            if (hintPending && phase in SHOWS && now - shownAt > MomoTuning.OVERLAY_HINT_AFTER_MS) {
                if (say(line(R.array.momo_ov_hint), P_HEAT)) {
                    hintPending = false
                    MomoPrefs.markTrick(HINT_TRICK)
                }
            }
            if (bubbleUntil in 1 until now && !(listening && bubblePriority == P_TOP)) hideBubble(now)
            habit(now)
            if (phase in ENDINGS && stayUntil in 1 until now && !fingerDown && menu == null) {
                stayUntil = 0L
                if (restWanted && !landscape(v.context)) goRest() else { leave(); return }
            }
            v.mood = moodAt(now)
            main.postDelayed(this, 250)
        }
    }

    // ==================== Habits ====================

    private fun quirksOn(): Boolean = MomoPrefs.level != MomoLevel.Calm && MomoPrefs.on(MomoPrefs.Switch.Fun)

    /** One small habit now and then while he works: look around, yawn, sneeze, hiccup. */
    private fun habit(now: Long) {
        if (phase != Phase.Working || fingerDown || menu != null || card != null) return
        if (habitUntil in 1 until now) { habitUntil = 0L; lookX = 0f; lookY = 0f }
        if (!quirksOn() || now < nextHabitAt) return
        nextHabitAt = now + 30_000L + Random.nextLong(30_000L)
        val choices = buildList {
            add("look")
            if (now - taskStart > 20_000L) add("yawn")
            if (heat >= 2) add("sneeze")
            if (tasksInRow >= 3) add("hiccup")
        }
        when (choices.random()) {
            "look" -> { lookX = if (Random.nextBoolean()) -1f else 1f; lookY = -0.4f; habitUntil = now + 1_200L }
            "yawn" -> { feel(MomoReact.Yawn, 1_400); say(line(R.array.momo_q_yawn), P_FUN); MomoSounds.playOver(MomoSound.Yawn) }
            "sneeze" -> { feel(MomoReact.Sneeze, 700); phewUntil = now + MomoTuning.PHEW_MS; say(line(R.array.momo_q_achoo), P_FUN); MomoSounds.playOver(MomoSound.Sneeze) }
            "hiccup" -> { feel(MomoReact.Hiccup, 500); momo?.hopAt = now; say(line(R.array.momo_q_hic), P_FUN); MomoSounds.playOver(MomoSound.Hiccup) }
        }
        XLog.d(TAG, "habit at ${(now - taskStart) / 1000}s into the task")
    }

    // Walking, climbing and tips over other apps were removed in v4 (Q119): they live in the app only.

    /** A line from [arrayId] that hasn't been used yet (all used → start over). */
    private fun nextLine(@ArrayRes arrayId: Int, key: String): String {
        val all = runCatching { ctx?.resources?.getStringArray(arrayId)?.toList() }.getOrNull().orEmpty()
        if (all.isEmpty()) return ""
        var used = KVUtils.getString(key, "").split(',').mapNotNull { it.toIntOrNull() }.toSet()
        if (used.size >= all.size) used = emptySet()
        val i = all.indices.filter { it !in used }.random()
        KVUtils.putString(key, (used + i).joinToString(","))
        return all[i]
    }

    // ==================== Bubbles ====================

    private fun bubblesOn(): Boolean = MomoPrefs.on(MomoPrefs.Switch.Bubbles)

    private fun line(@ArrayRes id: Int): String =
        runCatching { ctx?.resources?.getStringArray(id)?.random() }.getOrNull().orEmpty()

    /** Agent progress, cut to the first few words. */
    private fun shorten(text: String): String {
        val words = text.replace(Regex("\\s+"), " ").trim().split(' ')
        return if (words.size <= MomoTuning.BUBBLE_MAX_WORDS) words.joinToString(" ")
        else words.take(MomoTuning.BUBBLE_MAX_WORDS).joinToString(" ") + "…"
    }

    /** A line from the brain ("Ye khatam karke karta hoon"). Any thread. */
    fun say(text: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { say(text) }; return }
        say(text, P_TOP, MomoTuning.BUBBLE_MS + 800L)
    }

    /** End of a conversation: a wave and a short bye, then he rests. Any thread. */
    fun sayBye(text: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { sayBye(text) }; return }
        waveUntil = SystemClock.uptimeMillis() + 1_200L
        say(text, P_TOP, MomoTuning.BUBBLE_MS)
    }

    private fun say(text: String, priority: Int, ms: Long = MomoTuning.BUBBLE_MS, wide: Boolean = false): Boolean {
        if (text.isBlank()) return false
        // Progress and fun lines follow the Bubbles switch; things he must say always show.
        if (!bubblesOn() && priority != P_TOP && priority != P_TOUCH) return false
        val b = bubble ?: return false
        if (gesture == 3 || menu != null) return false
        if (card != null && !listening) return false // the card is talking
        val now = SystemClock.uptimeMillis()
        val showing = now < bubbleUntil
        if (showing && priority <= bubblePriority && priority != P_TOP) return false
        val waits = priority == P_PROGRESS || priority == P_HEAT || priority == P_FUN
        if (!showing && waits && now - lastBubbleEnd < MomoTuning.BUBBLE_GAP_MS) return false
        b.setText(text, wide)
        placeBubble()
        b.animate().cancel()
        if (!showing) {
            b.alpha = 0f
            b.scaleX = 0.88f
            b.scaleY = 0.88f
        }
        b.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180)
            .setInterpolator(OvershootInterpolator(1.4f)).start()
        bubblePriority = priority
        bubbleUntil = now + ms
        return true
    }

    private fun hideBubble(now: Long = SystemClock.uptimeMillis()) {
        if (bubbleUntil == 0L) return
        bubbleUntil = 0L
        bubblePriority = 0
        lastBubbleEnd = now
        bubble?.animate()?.alpha(0f)?.setDuration(160)?.start()
    }

    /** Above Momo's head, tail pointing at him; below him if there is no room on top. */
    private fun placeBubble() {
        val b = bubble ?: return
        val blp = bubbleLp ?: return
        val lp = momoLp ?: return
        b.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val bw = b.measuredWidth
        val bh = b.measuredHeight
        val (sw, _) = screen()
        val edge = dp(6f).toInt()
        val cx = lp.x + lp.width / 2f
        val headTop = lp.y + MomoView.headTop(lp.width, lp.height)
        val aboveY = (headTop - bh + dp(2f)).roundToInt()
        val below = aboveY < sysDimen("status_bar_height") + dp(8f)
        val x = if (cx > sw / 2f) (lp.x + lp.width * 0.9f - bw).roundToInt() else (lp.x + lp.width * 0.1f).roundToInt()
        blp.x = x.coerceIn(edge, (sw - bw - edge).coerceAtLeast(edge))
        blp.y = if (below) (lp.y + lp.height - dp(4f)).roundToInt() else aboveY
        blp.width = bw
        blp.height = bh
        b.tailDown = !below
        b.tailX = cx - blp.x
        b.pivotX = b.tailX.coerceIn(0f, bw.toFloat())
        b.pivotY = if (below) 0f else bh.toFloat()
        b.invalidate()
        update(b, blp)
    }

    // ==================== "Next: …" pill (Q90) ====================

    /** A task waiting its turn, shown as a small pill under Momo; null removes it. Any thread. */
    fun setNext(text: String?) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { setNext(text) }; return }
        nextText = text
        val manager = wm
        if (text.isNullOrBlank() || momo == null || manager == null) {
            nextPill?.let { v -> runCatching { manager?.removeView(v) } }
            nextPill = null; nextLp = null
            return
        }
        val pill = nextPill ?: PillView(momo!!.context).also { v ->
            val lp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = false).apply { title = "Momo next" }
            try { manager.addView(v, lp); nextPill = v; nextLp = lp } catch (e: Exception) { XLog.w(TAG, "next pill: ${e.message}"); return }
        }
        pill.setText(text)
        placeNext()
    }

    private fun placeNext() {
        val v = nextPill ?: return
        val nlp = nextLp ?: return
        val lp = momoLp ?: return
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val (sw, sh) = screen()
        val w = v.measuredWidth
        nlp.x = (lp.x + lp.width / 2 - w / 2).coerceIn(dp(6f).toInt(), (sw - w - dp(6f).toInt()).coerceAtLeast(0))
        nlp.y = (lp.y + lp.height).coerceAtMost(sh - v.measuredHeight)
        nlp.width = w
        nlp.height = v.measuredHeight
        update(v, nlp)
    }

    // ==================== Touch ====================

    /** Held still: the menu and the × come out, and he purrs while your finger stays. */
    private val holdCheck = Runnable {
        if (fingerDown && gesture == 0) {
            gesture = 1
            momo?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            XLog.i(TAG, "long-press: menu + ×")
            openMenu()
            MomoSounds.playOver(MomoSound.Purr)
            main.postDelayed(purr, 520)
        }
    }

    /** A soft tick while he's petted. */
    private val purr = object : Runnable {
        override fun run() {
            if (gesture != 1 || !fingerDown) return
            momo?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            main.postDelayed(this, 520)
        }
    }

    private fun feel(r: MomoReact, ms: Long) {
        react = r
        reactUntil = SystemClock.uptimeMillis() + ms
    }

    /**
     * Q208: the in-app reactions (Q204) outside the app too, but only while Momo is big (a task running or
     * listening) — nothing while he is tucked, and nothing on a payment app.
     */
    fun reactTo(e: MomoEvent) {
        main.post {
            if (!isAwake || phase == Phase.Paying || e.react == MomoReact.None) return@post
            feel(e.react, if (MomoEvents.calm) 700L else 1500L)
            momo?.invalidate()
        }
    }

    private fun refreshBusy() {
        userBusy = fingerDown || menu != null
    }

    internal fun onTouch(v: View, e: MotionEvent): Boolean {
        val lp = momoLp ?: return false
        if (throwing) return true
        val now = SystemClock.uptimeMillis()
        // His eyes follow your finger while you touch him.
        val half = (lp.width / 2f).coerceAtLeast(1f)
        lookX = ((e.rawX - (lp.x + half)) / half).coerceIn(-1f, 1f)
        lookY = ((e.rawY - (lp.y + lp.height / 2f)) / half).coerceIn(-1f, 1f)
        if (phase in ENDINGS && stayUntil > 0L) stayUntil = now + ANSWER_STAY_MS // touching keeps him
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fingerDown = true
                refreshBusy()
                gesture = 0
                downX = e.rawX; downY = e.rawY; lastX = e.rawX
                lastMoveX = e.rawX; lastMoveAt = now
                downLpX = lp.x; downLpY = lp.y
                lastSign = 0; reversals = 0
                windowAnim?.cancel()
                main.removeCallbacks(dimAgain)
                if (resting) momo?.animate()?.alpha(1f)?.setDuration(120)?.start()
                main.postDelayed(holdCheck, MomoTuning.HOLD_FOR_MENU_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                val moved = hypot(dx, dy)
                val slop = dp(MomoTuning.MOVE_SLOP_DP)
                if (gesture == 0 && moved > slop) {
                    main.removeCallbacks(holdCheck)
                    gesture = 3
                    startDrag(v)
                } else if (gesture == 1 && moved > slop * 3) {
                    // Held, then pulled away: it's a drag after all.
                    main.removeCallbacks(purr)
                    closeMenu()
                    gesture = 3
                    startDrag(v)
                }
                when (gesture) {
                    3 -> {
                        val (sw, sh) = screen()
                        lp.x = (downLpX + dx).roundToInt().coerceIn(0, (sw - lp.width).coerceAtLeast(0))
                        lp.y = (downLpY + dy).roundToInt().coerceIn(sysDimen("status_bar_height"), (sh - lp.height).coerceAtLeast(0))
                        update(v, lp)
                        updateRect()
                        // Dragging sideways pushes the chutney about.
                        val dt = (now - lastMoveAt).coerceAtLeast(1L)
                        val vx = (e.rawX - lastMoveX) / dt * 1000f
                        slosh = (slosh + (vx / dp(1400f)).coerceIn(-1f, 1f) * 0.35f).coerceIn(-1f, 1f)
                        lastMoveX = e.rawX; lastMoveAt = now
                        zone?.hot = overZone()
                        if (card != null) placeCard()
                        placeNext()
                    }
                    1 -> {
                        val step = e.rawX - lastX
                        if (abs(step) > dp(4f)) {
                            val sign = if (step > 0) 1 else -1
                            if (lastSign != 0 && sign != lastSign) reversals++
                            lastSign = sign
                            lastX = e.rawX
                        }
                        // One giggle per rub, with a rest between (it used to never stop).
                        if (reversals >= MomoTuning.GIGGLE_REVERSALS && now - lastGiggleAt > MomoTuning.GIGGLE_COOLDOWN_MS) {
                            lastGiggleAt = now
                            reversals = 0
                            feel(MomoReact.Giggle, MomoTuning.GIGGLE_MS)
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            MomoSounds.playOver(MomoSound.Giggle)
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val cancelled = e.actionMasked == MotionEvent.ACTION_CANCEL
                fingerDown = false
                lookX = 0f
                lookY = 0f
                main.removeCallbacks(holdCheck)
                main.removeCallbacks(purr)
                val g = gesture
                gesture = 0
                val dropped = g == 3 && !cancelled && overZone()
                hideZone()
                when (g) {
                    0 -> if (!cancelled) tap(v, now)
                    1 -> feel(MomoReact.Happy, 900) // menu stays open
                    3 -> if (dropped) dragAway() else { stopTilt(); drop(v) }
                }
                refreshBusy()
                if (resting && !throwing && menu == null) main.postDelayed(dimAgain, 600)
            }
        }
        return true
    }

    /** A rested Momo brightens while touched and dims again after. */
    private val dimAgain = Runnable {
        if (resting && !fingerDown && menu == null) momo?.animate()?.alpha(TUCK_ALPHA)?.setDuration(300)?.start()
    }

    private fun startDrag(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        hideBubble()
        closeMenu()
        showZone()
        startTilt()
    }

    private fun startTilt() {
        val c = ctx ?: return
        val sm = sensors ?: (c.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.also { sensors = it } ?: return
        val s = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        runCatching { sm.registerListener(tiltListener, s, SensorManager.SENSOR_DELAY_GAME) }
    }

    private fun stopTilt() {
        runCatching { sensors?.unregisterListener(tiltListener) }
    }

    private fun tap(v: View, now: Long) {
        if (menu != null) { closeMenu(); return }
        if (now - menuClosedAt < 400) return // this tap only closed the menu
        if (now - lastTapAt < 450) return // a double tap is one tap
        lastTapAt = now
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        feel(MomoReact.Happy, 700)
        MomoSounds.playOver(MomoSound.Pop)
        XLog.i(TAG, "tap (phase=$phase, resting=$resting)")
        site.bhavishya.agent.utils.SessionTrace.event("overlay_tap", "phase" to phase.name, "tucked" to resting)
        onTap?.invoke()
    }

    /**
     * End of a drag: like Android's accessibility button he slides to the nearest side at that height
     * (tucked in again when he was tucked) and remembers the spot.
     */
    private fun drop(v: View) {
        MomoPrefs.markTrick("move")
        feel(MomoReact.Happy, 900)
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val lp = momoLp ?: return
        val right = isOnRight(lp)
        val cy = lp.y + lp.height / 2
        val (x, y) = if (resting) tuckSpot(right, cy, lp.width, lp.height) else sideSpot(right, cy, lp.width, lp.height)
        yBeforeKeyboard = -1
        animateWindow(x, y, lp.width, lp.height, overshoot = true) {
            rememberSpot()
            if (card != null) placeCard()
        }
        if (resting) main.postDelayed(dimAgain, 600)
    }

    // ==================== Menu and × badge ====================

    private fun openMenu() {
        val context = ctx ?: return
        val manager = wm ?: return
        val lp = momoLp ?: return
        closeMenu()
        hideBubble()
        val items = buildList {
            if (phase in TASK_PHASES) add(MomoChip(MomoLocale.text(context, R.string.momo_menu_stop), primary = true) { pick(MomoAction.Stop) })
            add(MomoChip(MomoLocale.text(context, R.string.notch_open_chat)) { pick(MomoAction.OpenChat) })
            runCatching { extraMenu?.invoke() }.getOrNull()?.forEach { c ->
                add(MomoChip(c.label, c.primary) { closeMenu(); c.onTap() })
            }
            add(MomoChip(MomoLocale.text(context, R.string.momo_menu_hide)) { pick(MomoAction.Hide) })
        }
        val m = MomoMenuView(context, items)
        m.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val (sw, sh) = screen()
        val onRight = lp.x + lp.width / 2 > sw / 2
        val mlp = params(m.measuredWidth, m.measuredHeight, touchable = true).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            x = (if (onRight) lp.x - m.measuredWidth else lp.x + lp.width).coerceIn(0, (sw - m.measuredWidth).coerceAtLeast(0))
            y = (lp.y + lp.height / 2 - m.measuredHeight / 2).coerceIn(sysDimen("status_bar_height"), (sh - m.measuredHeight).coerceAtLeast(0))
            title = "Momo menu"
        }
        m.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) { closeMenu(); true } else false
        }
        val size = dp(30f).roundToInt()
        val b = MomoCrossView(context, big = false).apply {
            setOnClickListener { pick(MomoAction.Hide) }
        }
        val blp = params(size, size, touchable = true).apply {
            x = if (onRight) lp.x + dp(2f).roundToInt() else lp.x + lp.width - size - dp(2f).roundToInt()
            y = lp.y + dp(2f).roundToInt()
            title = "Momo close"
        }
        try {
            manager.addView(m, mlp)
            menu = m; menuLp = mlp
            manager.addView(b, blp)
            badge = b; badgeLp = blp
        } catch (e: Exception) {
            XLog.w(TAG, "menu not shown: ${e.message}")
            closeMenu()
            return
        }
        refreshBusy()
        listOf<View>(m, b).forEach { w ->
            w.alpha = 0f; w.scaleX = 0.7f; w.scaleY = 0.7f
            w.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(OvershootInterpolator(1.6f)).start()
        }
        main.removeCallbacks(menuTimeout)
        main.postDelayed(menuTimeout, MENU_MS)
    }

    private val menuTimeout = Runnable { if (!fingerDown) closeMenu() }

    private fun closeMenu() {
        main.removeCallbacks(menuTimeout)
        if (menu != null) menuClosedAt = SystemClock.uptimeMillis()
        val manager = wm
        menu?.let { runCatching { manager?.removeView(it) } }
        badge?.let { runCatching { manager?.removeView(it) } }
        menu = null; menuLp = null; badge = null; badgeLp = null
        refreshBusy()
    }

    private fun pick(a: MomoAction) {
        XLog.i(TAG, "menu: $a")
        closeMenu()
        if (a == MomoAction.Hide) throwAway()
        onAction?.invoke(a)
    }

    // ==================== The drop strip and the pour ====================

    private fun showZone() {
        val context = ctx ?: return
        val manager = wm ?: return
        if (zone != null) return
        val (sw, sh) = screen()
        val h = (sh * MomoTuning.DROP_ZONE_FRAC).roundToInt()
        val z = DropZoneView(context)
        val zlp = params(sw, h, touchable = false).apply {
            x = 0
            y = sh - h
            title = "Momo drop strip"
        }
        try { manager.addView(z, zlp) } catch (e: Exception) { XLog.w(TAG, "drop strip not shown: ${e.message}"); return }
        zone = z; zoneLp = zlp
        z.alpha = 0f
        z.animate().alpha(1f).setDuration(160).start()
    }

    private fun hideZone() {
        val z = zone ?: return
        zone = null; zoneLp = null
        val manager = wm
        z.animate().alpha(0f).setDuration(140).withEndAction { runCatching { manager?.removeView(z) } }.start()
    }

    /** Momo's middle is over the bottom strip. */
    private fun overZone(): Boolean {
        val lp = momoLp ?: return false
        val zlp = zoneLp ?: return false
        return lp.y + lp.height * 0.6f > zlp.y
    }

    /**
     * Dropped on the bottom strip: a parting line (Q95, not counted in the 3 a day), then the
     * glass tips and he leaves with the chutney (Q96, Q97). The brain stops the task and keeps
     * him away for a while.
     */
    private fun dragAway() {
        val v = momo ?: return
        val lp = momoLp ?: return
        XLog.i(TAG, "dropped on the bottom strip")
        site.bhavishya.agent.utils.SessionTrace.event("you_threw_momo_away")
        throwing = true
        userBusy = false
        removeCard()
        closeMenu()
        setNext(null)
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        v.alpha = 1f
        onAction?.invoke(MomoAction.DragAway)
        // He sits in his glass for a moment and says goodbye.
        val parting = nextLine(R.array.momo_parting, K_PART_USED)
        this.parting = true
        if (parting.isNotBlank()) {
            bubbleUntil = 0L
            say(parting, P_TOP, PARTING_MS, wide = true)
            feel(MomoReact.Happy, PARTING_MS)
            waveUntil = SystemClock.uptimeMillis() + PARTING_MS
        }
        val m = lp.width / MomoView.W_RATIO
        val left = lp.x + (lp.width - m) / 2f
        val top = lp.y + MomoView.boxTop(lp.width, lp.height)
        main.postDelayed({ startPour(left, top, m) }, if (parting.isNotBlank()) PARTING_MS else 0L)
    }

    private fun startPour(left: Float, top: Float, m: Float) {
        val context = ctx ?: run { finishThrow(); return }
        val manager = wm ?: run { finishThrow(); return }
        val surprise = Surprise.pick()
        XLog.i(TAG, "pour: $surprise")
        val (sw, sh) = screen()
        val p = PourView(context, left, top, m, surprise, onSound = { MomoSounds.playOver(it) }) {
            val pv = pour
            pour = null
            pv?.let { runCatching { manager.removeView(it) } }
            finishThrow()
        }
        val plp = params(sw, sh, touchable = false).apply { x = 0; y = 0; title = "Momo pour" }
        try {
            manager.addView(p, plp)
            pour = p
        } catch (e: Exception) {
            XLog.w(TAG, "pour not shown: ${e.message}")
            finishThrow()
            return
        }
        // Momo himself is now drawn by the pour: take his own windows off at once.
        parting = false
        removeMomoWindows()
    }

    private fun removeMomoWindows() {
        val manager = wm
        momo?.let { v -> runCatching { manager?.removeView(v) } }
        bubble?.let { b -> runCatching { manager?.removeView(b) } }
        momo = null; momoLp = null; bubble = null; bubbleLp = null; rect = null
        main.removeCallbacks(pulse)
    }

    private fun finishThrow() {
        throwing = false
        parting = false
        stopTilt()
        if (momo != null) {
            val manager = wm
            momo?.let { v -> runCatching { manager?.removeView(v) } }
            bubble?.let { b -> runCatching { manager?.removeView(b) } }
            momo = null; momoLp = null; bubble = null; bubbleLp = null; rect = null
        }
        resting = false
        phase = Phase.Off
        cardModel = null
        main.removeCallbacks(pulse)
        XLog.d(TAG, "gone with the chutney")
    }

    /** The × on his corner: he's flung off the nearest side of the screen. */
    fun throwAway() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { throwAway() }; return }
        val lp = momoLp ?: return
        if (throwing) return
        throwing = true
        removeCard()
        hideBubble()
        setNext(null)
        val (sw, _) = screen()
        val toRight = lp.x + lp.width / 2 >= sw / 2
        feel(MomoReact.Flying, 600)
        MomoSounds.playOver(MomoSound.Whoosh)
        XLog.i(TAG, "thrown away (${if (toRight) "right" else "left"})")
        animateWindow(if (toRight) sw + lp.width else -lp.width * 2, lp.y - dp(60f).roundToInt(), lp.width, lp.height, overshoot = false)
        main.postDelayed({ throwing = false; leave() }, MomoTuning.OVERLAY_MOVE_MS + 40)
    }

    // ==================== Card ====================

    /** Show [c] beside Momo, or remove the card when null. Any thread. */
    fun showCard(context: Context, c: MomoCard?) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { showCard(context, c) }; return }
        if (c == null) { removeCard(); cardModel = null; return }
        cardModel = c
        if (momo == null || throwing) return // shown when he comes out (see [sync])
        if (resting) wake()
        val app = ctx ?: MomoLocale.wrap(context.applicationContext)
        val manager = wm ?: return
        removeCard()
        cardModel = c
        hideBubble()
        val v = MomoCardView(app, c) { onAction?.invoke(MomoAction.OpenChat) }
        val lp = params(cardWidth(c), WindowManager.LayoutParams.WRAP_CONTENT, touchable = true).apply { title = "Momo card" }
        try { manager.addView(v, lp) } catch (e: Exception) { XLog.w(TAG, "card not shown: ${e.message}"); return }
        card = v; cardLp = lp
        cardDucked = false
        placeCard()
        v.alpha = 0f; v.scaleX = 0.9f; v.scaleY = 0.9f
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(OvershootInterpolator(1.2f)).start()
        XLog.i(TAG, "card: ${c.kind} chips=${c.chips.size} openChat=${c.openChat}")
    }

    private fun cardWidth(c: MomoCard? = cardModel): Int {
        val (sw, _) = screen()
        val max = if (c?.kind == MomoCard.Kind.Sent) 260f else 300f
        return minOf(sw - dp(24f).roundToInt(), dp(max).roundToInt())
    }

    private fun removeCard() {
        val v = card ?: return
        card = null; cardLp = null; cardRect = null
        val manager = wm
        v.animate().alpha(0f).setDuration(120).withEndAction { runCatching { manager?.removeView(v) } }.start()
    }

    /** Toward the screen centre: above him when he sits low, below him when he sits high. */
    private fun placeCard() {
        val v = card ?: return
        val clp = cardLp ?: return
        val lp = momoLp ?: return
        val (sw, sh) = screen()
        val w = cardWidth()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val h = v.measuredHeight
        val gap = dp(6f).roundToInt()
        val edge = dp(12f).roundToInt()
        val onRight = lp.x + lp.width / 2 > sw / 2
        val x = if (onRight) lp.x + lp.width - w else lp.x
        val kb = keyboardTop
        // With the keyboard open the card always goes above him, never over the keys.
        val low = kb > 0 || lp.y + lp.height / 2 > sh / 2
        val headTop = lp.y + MomoView.headTop(lp.width, lp.height).roundToInt()
        val y = if (low) headTop - h - gap else lp.y + lp.height + gap
        val floor = if (kb > 0) minOf(kb, sh - sysDimen("navigation_bar_height")) else sh - sysDimen("navigation_bar_height")
        clp.x = x.coerceIn(edge, (sw - w - edge).coerceAtLeast(edge))
        clp.y = y.coerceIn(sysDimen("status_bar_height") + gap, (floor - h - gap).coerceAtLeast(sysDimen("status_bar_height")))
        clp.width = w
        update(v, clp)
        cardRect = RectF(clp.x.toFloat(), clp.y.toFloat(), (clp.x + w).toFloat(), (clp.y + h).toFloat())
    }

    // ==================== Listening ====================

    /** Live words while you speak (shown even with bubbles off: you need to see you're heard). */
    fun liveText(text: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { liveText(text) }; return }
        val b = bubble ?: return
        if (!listening || text.isBlank()) return
        b.setText(text, wide = true)
        placeBubble()
        b.animate().cancel()
        b.alpha = 1f; b.scaleX = 1f; b.scaleY = 1f
        bubblePriority = P_TOP
        bubbleUntil = SystemClock.uptimeMillis() + LISTEN_BUBBLE_MS
    }

    /** Mic loudness 0..1: he swells a little with your voice. */
    fun voiceLevel(level: Float) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { voiceLevel(level) }; return }
        val v = momo ?: return
        if (!listening) return
        val s = 1f + level.coerceIn(0f, 1f) * 0.12f
        v.scaleX = s
        v.scaleY = s
    }

    // ==================== Out of the agent's way (agent thread) ====================

    /**
     * Before a screenshot ([screenshot] = true) or a gesture over [bounds] (null = unknown):
     * Momo (and for screenshots his bubble) turns invisible and lets touches through.
     * Returns true when he stepped aside; then call [unduck] afterwards. [settle] waits a frame
     * so the change is on screen before the agent acts.
     */
    fun duck(bounds: RectF?, screenshot: Boolean, settle: Boolean): Boolean {
        val r = rect
        val c = cardRect
        if (r == null && c == null) return false
        if (!screenshot && bounds != null) {
            val onMomo = r != null && RectF.intersects(r, bounds)
            val onCard = c != null && RectF.intersects(c, bounds)
            if (!onMomo && !onCard) return false
            // Q136: the agent is about to tap where he sits — he visibly hops aside and stays there.
            if (onMomo) {
                onMain { hopAside(bounds) }
                try { Thread.sleep(HOP_MS + 50) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
                val now = rect
                if (!onCard && (now == null || !RectF.intersects(now, bounds))) return false
            }
        }
        if (duckDepth.getAndIncrement() == 0) onMain { applyDuck(on = true, screenshot = screenshot) }
        if (settle) {
            try { Thread.sleep(if (screenshot) 60 else 34) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        return true
    }

    /** About his own height up or down (staying on his side), away from [bounds]; sideways if there is no room. */
    private fun hopAside(bounds: RectF) {
        val v = momo ?: return
        val lp = momoLp ?: return
        if (gesture == 3 || throwing || fingerDown) return
        val f = frame(lp.width, lp.height)
        val jump = (lp.height * 1.1f).roundToInt()
        val gap = dp(8f).roundToInt()
        val up = lp.y - jump
        val down = lp.y + jump
        fun clear(y: Int, x: Int = lp.x) = !RectF.intersects(RectF(x.toFloat(), y.toFloat(), (x + lp.width).toFloat(), (y + lp.height).toFloat()), bounds)
        val preferUp = bounds.centerY() >= lp.y + lp.height / 2f
        val lowest = lowestY(lp.height, f)
        val ys = (if (preferUp) listOf(up, down, (bounds.top - lp.height - gap).roundToInt(), (bounds.bottom + gap).roundToInt())
                  else listOf(down, up, (bounds.bottom + gap).roundToInt(), (bounds.top - lp.height - gap).roundToInt()))
        val y = ys.firstOrNull { it in f.top..lowest && clear(it) }
        val (sw, _) = screen()
        val (tx, ty) = if (y != null) lp.x to y else {
            // No room above or below: a hop of his width toward the middle.
            val x = if (isOnRight(lp)) lp.x - lp.width - gap else lp.x + lp.width + gap
            x.coerceIn(-lp.width / 2, sw - lp.width / 2) to lp.y
        }
        XLog.i(TAG, "hop aside: (${lp.x},${lp.y}) → ($tx,$ty)")
        site.bhavishya.agent.utils.SessionTrace.event("momo_hop_aside", "tap_at" to bounds.toShortString(), "from_y" to lp.y, "to" to "$tx,$ty")
        feel(MomoReact.Flying, HOP_MS)
        v.hopAt = SystemClock.uptimeMillis()
        yBeforeKeyboard = -1
        animateWindow(tx, ty, lp.width, lp.height, overshoot = true, ms = HOP_MS) { rememberSpot(); if (card != null) placeCard() }
    }

    fun unduck() {
        if (duckDepth.decrementAndGet() <= 0) {
            duckDepth.set(0)
            main.post { applyDuck(on = false, screenshot = false) }
        }
    }

    /** Step aside: invisible and touch-through. The menu is hidden too — not closed — so it is still there after. */
    private fun applyDuck(on: Boolean, screenshot: Boolean) {
        listOf(card to cardLp, menu to menuLp, badge to badgeLp, nextPill to nextLp).forEach { (v, l) ->
            if (v != null && l != null) {
                if (on) {
                    l.flags = l.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    l.alpha = 0f
                } else {
                    val touchable = v !== nextPill
                    if (touchable) l.flags = l.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    l.alpha = if (touchable) 1f else PASS_ALPHA
                }
                update(v, l)
            }
        }
        cardDucked = on
        val v = momo
        val lp = momoLp
        if (v != null && lp != null && ducked != on) {
            ducked = on
            if (on) {
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                lp.alpha = 0f
            } else {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                lp.alpha = 1f
            }
            update(v, lp)
        }
        val b = bubble
        val blp = bubbleLp
        if (b != null && blp != null && (on && screenshot) != bubbleDucked) {
            bubbleDucked = on && screenshot
            blp.alpha = if (bubbleDucked) 0f else PASS_ALPHA
            update(b, blp)
        }
        if (!on) {
            ducked = false
            bubbleDucked = false
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        main.post {
            try { block() } finally { latch.countDown() }
        }
        try { latch.await(200, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    private fun dp(v: Float): Float =
        v * (ctx?.resources?.displayMetrics?.density ?: android.content.res.Resources.getSystem().displayMetrics.density)

    internal val isResting: Boolean get() = resting

    private const val PASS_ALPHA = 0.8f
    /** Tucked at the edge: this see-through (Android's own accessibility button fades the same way). */
    private const val TUCK_ALPHA = 0.6f
    /** Part of the tucked Momo that is on screen. */
    private const val TUCK_SHOW = 0.55f
    private const val KEYBOARD_GAP_DP = 10f
    private const val KEYBOARD_STEP_DP = 48f
    /** A result this short with nothing to choose is a confirmation ("Alarm 7 baje laga diya"). */
    private const val SHORT_RESULT_CHARS = 60
    private const val CONFIRM_STAY_MS = 1_200L
    private const val HOP_MS = 180L
    private const val HINT_TRICK = "overlay_tap"
    // Q166: a list or a longer answer stays 12 s (user: 10–15 s) or until tapped / swiped away.
    private const val ANSWER_STAY_MS = 12_000L
    private const val LISTEN_BUBBLE_MS = 60_000L
    private const val MENU_MS = 5_000L
    private const val PARTING_MS = 2_000L
    private const val K_PART_USED = "momo_part_used"
}

/** Momo drawn with the same code as in the app ([drawMomo]), in a plain View for the overlay. */
@SuppressLint("ViewConstructor")
private class MomoView(context: Context) : View(context) {
    companion object {
        const val W_RATIO = 1.16f
        const val H_RATIO = 1.22f

        private fun box(w: Int, h: Int): Float = min(w / W_RATIO, h / H_RATIO)
        private fun top(w: Int, h: Int): Float = (h - box(w, h)) * 0.75f

        /** Where the top of Momo's head is, from the window's top (px). */
        fun headTop(w: Int, h: Int): Float = top(w, h) + box(w, h) * (26f / 120f)

        /** Where his 120-unit box starts, from the window's top (px). */
        fun boxTop(w: Int, h: Int): Float = top(w, h)
    }

    private val paths = MomoPaths()
    private val glass = GlassPainter()
    private val scope = CanvasDrawScope()
    private val density = Density(context)
    private val born = SystemClock.uptimeMillis()
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    var mood = MomoMood.Working
    var hopAt = 0L
    var shakeAt = 0L
    /** Walking along an edge while resting: a little step bob. */
    var walking = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isHapticFeedbackEnabled = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        pivotX = w / 2f
        pivotY = h * 0.85f
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        MomoOverlay.onScreenChanged()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = MomoOverlay.onTouch(this, event)

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val now = SystemClock.uptimeMillis()
        val t = (now - born).toFloat()
        val tau = 2f * PI.toFloat()
        val fx = MomoOverlay.fxAt(now)
        // Calm = still (only the blink); the other levels breathe and bob.
        val calm = MomoPrefs.level == MomoLevel.Calm
        val cycle = if (calm) 0.3f else (t % 1800f) / 1800f
        val blinking = (t % 4200f) in 3900f..4080f
        val breathe = if (calm) 1f else 1f + 0.0175f * (1f - cos(tau * t / 3200f))
        val busy = mood == MomoMood.Working || mood == MomoMood.Listening
        val bob = when {
            calm -> 0f
            walking -> -2.5f * abs(sin(tau * t / 520f))
            busy -> -1.5f * (1f - cos(tau * t / 840f))
            else -> 0f
        }
        val hopT = (now - hopAt).toFloat()
        val hop = when {
            hopAt == 0L || calm -> 0f
            hopT < 260f -> -9f * sin(PI.toFloat() * hopT / 260f)
            hopT < 480f -> -3f * sin(PI.toFloat() * (hopT - 260f) / 220f)
            else -> 0f
        }
        val shakeT = (now - shakeAt).toFloat()
        val shake = if (shakeAt != 0L && shakeT < 380f) 3.5f * sin(tau * shakeT / 95f) * (1f - shakeT / 380f) else 0f
        val wiggle = if (calm) 0f else when (fx.react) {
            MomoReact.Giggle -> sin(cycle * tau * 9f) * 7f
            MomoReact.Dizzy -> sin(cycle * tau * 2.5f) * 10f
            MomoReact.Pet -> sin(cycle * tau) * 3f
            MomoReact.Held -> sin(cycle * tau * 3f) * 6f
            else -> 0f
        }
        val wave = if (calm) 0f else sin(tau * t / 680f) * 18f
        val m = box(w, h)
        val k = m / 120f
        val left = (w - m) / 2f
        val top = top(w, h)
        // The glass of chutney behind him while he's held (Q96).
        val (glassOn, tilt, slosh) = MomoOverlay.glassAt()
        if (glassOn) glass.draw(canvas, left, top, m, tilt, slosh, level = 0.42f, t = t)
        scope.draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(canvas), Size(w.toFloat(), h.toFloat())) {
            translate(left + shake * k, top + (bob + hop) * k) {
                val pivot = Offset(m / 2f, m * 0.9f)
                rotate(wiggle, pivot) {
                    scale(2f - breathe, breathe, pivot) {
                        scale(k, k, pivot = Offset.Zero) {
                            drawMomo(mood, paths, blinking = blinking, waveDeg = wave, fx = fx, cycle = cycle)
                        }
                    }
                }
            }
        }
        if (MomoOverlay.autoReplyOn) {
            dot.color = 0xFF34C46E.toInt()
            val r = m * 0.07f
            canvas.drawCircle(left + m * 0.82f, top + m * 0.36f, r + m * 0.022f, ring)
            canvas.drawCircle(left + m * 0.82f, top + m * 0.36f, r, dot)
        }
        // ~30 fps while he does something; resting he only needs a slow heartbeat (battery).
        val frame = when {
            glassOn || walking || fx.react != MomoReact.None || busy -> MomoTuning.OVERLAY_FRAME_MS
            MomoOverlay.isResting -> if (calm) 250L else 120L
            else -> MomoTuning.OVERLAY_FRAME_MS
        }
        if (isAttachedToWindow) postInvalidateDelayed(frame)
    }
}

/** Momo's speech bubble: dark card, white text (Q106), small tail toward him. */
@SuppressLint("ViewConstructor")
private class BubbleView(context: Context) : View(context) {
    private val dm = context.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MomoInk.TEXT
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13.5f, dm)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MomoInk.CARD
        setShadowLayer(dp(6f), 0f, dp(2f), 0x59000000)
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = MomoInk.EDGE
    }
    private val padH = dp(12f)
    private val padV = dp(8f)
    private val tail = dp(7f)
    private val shadow = dp(8f)
    private val radius = dp(15f)
    private val path = Path()
    private val body = RectF()
    private var layout: StaticLayout? = null
    var tailX = 0f
    var tailDown = true

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun setText(s: String, wide: Boolean = false) {
        val maxW = dp(if (wide) 250f else 210f).toInt()
        val width = min(ceil(text.measureText(s)).toInt(), maxW).coerceAtLeast(1)
        layout = StaticLayout.Builder.obtain(s, 0, s.length, text, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(if (wide) 4 else 2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val l = layout
        val w = (l?.width ?: 0) + 2 * (padH + shadow)
        val h = (l?.height ?: 0) + 2 * (padV + shadow) + tail
        setMeasuredDimension(ceil(w).toInt(), ceil(h).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout ?: return
        val top = shadow + if (tailDown) 0f else tail
        body.set(shadow, top, width - shadow, top + l.height + 2 * padV)
        val tx = tailX.coerceIn(body.left + radius, body.right - radius)
        path.reset()
        path.addRoundRect(body, radius, radius, Path.Direction.CW)
        if (tailDown) {
            path.moveTo(tx - tail, body.bottom - 1f)
            path.lineTo(tx, body.bottom + tail)
            path.lineTo(tx + tail * 0.4f, body.bottom - 1f)
        } else {
            path.moveTo(tx - tail * 0.4f, body.top + 1f)
            path.lineTo(tx, body.top - tail)
            path.lineTo(tx + tail, body.top + 1f)
        }
        path.close()
        canvas.drawPath(path, fill)
        canvas.drawRoundRect(body, radius, radius, edge)
        canvas.save()
        canvas.translate(body.left + padH, body.top + padV)
        l.draw(canvas)
        canvas.restore()
    }
}

/** The small dark "Next: …" pill under Momo. */
@SuppressLint("ViewConstructor")
private class PillView(context: Context) : View(context) {
    private val dm = context.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MomoInk.TEXT
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, dm)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MomoInk.CARD }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MomoInk.ORANGE }
    private var s = ""

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun setText(t: String) {
        s = TextUtils.ellipsize(t, text, dp(200f), TextUtils.TruncateAt.END).toString()
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(ceil(text.measureText(s) + dp(30f)).toInt(), ceil(dp(26f)).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2f, h / 2f, fill)
        canvas.drawCircle(dp(11f), h / 2f, dp(3f), dot)
        canvas.drawText(s, dp(20f), h / 2f - (text.descent() + text.ascent()) / 2f, text)
    }
}
