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
import android.view.animation.DecelerateInterpolator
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
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Momo on top of other apps while a task runs: a small, living corner companion.
 *
 * - [sync] is called by the notch (FloatingCircleManager) on every task change; Momo shows only
 *   while a task runs outside our app, and says bye for a moment when it ends.
 * - His face tells what is happening. Short bubbles (≤ 6 words) add progress, feelings and fun,
 *   one at a time, in the priority order: question > progress > touch > heat > fun.
 * - Tap: he comes closer and bigger for a few seconds, to be petted (hold) or tickled (rub).
 *   Drag: move him; the spot is remembered. The agent never pauses for any of this.
 * - Out of the agent's way: invisible for screenshots, and for agent taps that land on him ([duck]).
 * - Silent (no sounds outside the app). Numbers live in [MomoTuning], lines in strings_momo.xml.
 */
object MomoOverlay {
    enum class Phase { Off, Starting, Working, Asking, Paying, Listening, Done, Error, Stopped }

    private const val TAG = "MomoOverlay"
    private val SHOWS = setOf(Phase.Starting, Phase.Working, Phase.Asking, Phase.Paying)
    private val ENDINGS = setOf(Phase.Done, Phase.Error, Phase.Stopped)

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

    // Near mode and touch
    private var near = false
    private var nearUntil = 0L
    private var nearTalked = false
    private var windowAnim: ValueAnimator? = null
    private var fingerDown = false
    private var gesture = 0 // 0 undecided · 1 pet · 2 rub · 3 drag
    private var downX = 0f
    private var downY = 0f
    private var downLpX = 0
    private var downLpY = 0
    private var lastX = 0f
    private var lookX = 0f
    private var lookY = 0f
    private var lastSign = 0
    private var reversals = 0
    private val taps = ArrayDeque<Long>()

    // Agent thread side
    @Volatile private var rect: RectF? = null
    private val duckDepth = AtomicInteger(0)
    private var ducked = false
    private var bubbleDucked = false

    /** Momo is on screen and his bubbles carry the progress, so the notch can stay compact. */
    @Volatile var carriesStatus = false
        private set

    // ==================== Task state (from the notch) ====================

    /**
     * Follow the task. [allowed] = overlay permission, not closed with ✕, not inside our own app,
     * no payment app in front. Main thread or any thread.
     */
    fun sync(context: Context, newPhase: Phase, newAction: String, allowed: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { sync(context, newPhase, newAction, allowed) }
            return
        }
        val now = SystemClock.uptimeMillis()
        if (!allowed || newPhase == Phase.Off) {
            phase = Phase.Off
            carriesStatus = false
            if (momo != null) leave()
            return
        }
        if (momo == null) {
            // Show only for a running task; an ending or the mic alone doesn't bring him out.
            if (newPhase !in SHOWS) {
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
        }
        val old = phase
        phase = newPhase
        if (newPhase !in ENDINGS) {
            leaving?.let { main.removeCallbacks(it) }
            leaving = null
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
            Phase.Asking -> if (old != Phase.Asking) say(line(R.array.momo_ov_ask), P_TOP)
            Phase.Paying -> if (old != Phase.Paying) say(line(R.array.momo_ov_pay), P_TOP)
            Phase.Listening -> if (old != Phase.Listening) say(line(R.array.momo_ov_listening), P_TOP)
            Phase.Done, Phase.Error, Phase.Stopped -> if (old != newPhase) end(newPhase, now)
            Phase.Off -> Unit
        }
        momo?.mood = moodAt(now)
        carriesStatus = momo != null && bubblesOn() && newPhase == Phase.Working
    }

    private fun startTask(now: Long) {
        taskStart = now
        stepSince = now
        action = ""
        heat = 0
        heatSaid = 0
        funSaid = 0
        pendingProgress = null
    }

    private fun end(p: Phase, now: Long) {
        pendingProgress = null
        heat = 0
        val lines = when (p) {
            Phase.Done -> R.array.momo_ov_done
            Phase.Error -> R.array.momo_ov_error
            else -> R.array.momo_ov_stopped
        }
        say(line(lines), P_TOP)
        momo?.let { v ->
            if (p == Phase.Done) v.hopAt = now
            if (p == Phase.Error) v.shakeAt = now
        }
        leaving?.let { main.removeCallbacks(it) }
        leaving = Runnable { leaving = null; leave() }.also { main.postDelayed(it, MomoTuning.OVERLAY_END_MS) }
    }

    private fun moodAt(now: Long): MomoMood = when {
        now < waveUntil && phase in SHOWS -> MomoMood.Waving
        phase == Phase.Starting -> MomoMood.Thinking
        phase == Phase.Working -> if (action.isEmpty()) MomoMood.Thinking else MomoMood.Working
        phase == Phase.Asking || phase == Phase.Paying -> MomoMood.Asking
        phase == Phase.Listening -> MomoMood.Listening
        phase == Phase.Done -> MomoMood.Done
        phase == Phase.Error -> MomoMood.Error
        else -> MomoMood.Idle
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

    // ==================== Windows ====================

    private fun show(context: Context) {
        val app = MomoLocale.wrap(context.applicationContext)
        val manager = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        ctx = app
        wm = manager
        near = false
        val (w, h) = winSize(nearSize = false)
        val (x, y) = homeSpot(w, h)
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
        XLog.d(TAG, "on screen")
    }

    private fun leave() {
        val v = momo ?: return
        val b = bubble
        momo = null
        momoLp = null
        bubble = null
        bubbleLp = null
        rect = null
        carriesStatus = false
        lookX = 0f
        lookY = 0f
        ducked = false
        bubbleDucked = false
        near = false
        fingerDown = false
        gesture = 0
        windowAnim?.cancel()
        windowAnim = null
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
        if (!touchable) alpha = BUBBLE_ALPHA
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

    // ==================== Size and place ====================

    private fun momoPx(nearSize: Boolean): Float {
        val base = if (MomoPrefs.level == MomoLevel.Calm) MomoTuning.OVERLAY_CALM_DP else MomoTuning.OVERLAY_DP
        return dp(base.toFloat()) * (if (nearSize) MomoTuning.OVERLAY_NEAR_SCALE else 1f)
    }

    /** The window is a little bigger than Momo: room for steam, stars and a hop. */
    private fun winSize(nearSize: Boolean): Pair<Int, Int> {
        val m = momoPx(nearSize)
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

    private fun sysDimen(name: String): Int {
        val res = ctx?.resources ?: return 0
        val id = res.getIdentifier(name, "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else 0
    }

    private class Frame(val left: Int, val right: Int, val top: Int, val bottom: Int)

    /** Where Momo may sit: clear of the status bar + notch above and the navigation bar below. */
    private fun frame(w: Int, h: Int): Frame {
        val (sw, sh) = screen()
        val edge = dp(MomoTuning.OVERLAY_EDGE_DP.toFloat()).toInt()
        val top = sysDimen("status_bar_height") + dp(64f).toInt()
        val bottom = (sh - sysDimen("navigation_bar_height") - dp(MomoTuning.OVERLAY_BOTTOM_DP.toFloat()).toInt() - h)
            .coerceAtLeast(top)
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
                (f.left + fx * (f.right - f.left)).roundToInt() to (f.top + fy * (f.bottom - f.top)).roundToInt()
            }
        }
    }

    private fun animateWindow(toX: Int, toY: Int, toW: Int, toH: Int, overshoot: Boolean) {
        val lp = momoLp ?: return
        val v = momo ?: return
        windowAnim?.cancel()
        val fx = lp.x; val fy = lp.y; val fw = lp.width; val fh = lp.height
        windowAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MomoTuning.OVERLAY_MOVE_MS
            interpolator = if (overshoot) OvershootInterpolator(1.1f) else DecelerateInterpolator()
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
            }
            start()
        }
    }

    private fun goNear(now: Long) {
        val (w, h) = winSize(nearSize = true)
        val (sw, sh) = screen()
        near = true
        nearUntil = now + MomoTuning.OVERLAY_NEAR_MS
        nearTalked = false
        taps.clear()
        animateWindow((sw - w) / 2, (sh * 0.5f - h / 2f).roundToInt(), w, h, overshoot = true)
    }

    private fun goHome() {
        near = false
        val (w, h) = winSize(nearSize = false)
        val (x, y) = homeSpot(w, h)
        animateWindow(x, y, w, h, overshoot = false)
    }

    /** Rotation or display change: settle back home with the new screen. */
    internal fun onScreenChanged() {
        if (momo == null || gesture == 3) return
        if (near) {
            val (w, h) = winSize(nearSize = true)
            val (sw, sh) = screen()
            animateWindow((sw - w) / 2, (sh * 0.5f - h / 2f).roundToInt(), w, h, overshoot = false)
        } else {
            goHome()
        }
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
            if (bubbleUntil in 1 until now) hideBubble(now)
            if (near && !fingerDown && now > nearUntil) goHome()
            v.mood = moodAt(now)
            main.postDelayed(this, 250)
        }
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

    private fun say(text: String, priority: Int, ms: Long = MomoTuning.BUBBLE_MS): Boolean {
        if (text.isBlank() || !bubblesOn()) return false
        val b = bubble ?: return false
        if (gesture == 3) return false
        val now = SystemClock.uptimeMillis()
        val showing = now < bubbleUntil
        if (showing && priority <= bubblePriority && priority != P_TOP) return false
        val waits = priority == P_PROGRESS || priority == P_HEAT || priority == P_FUN
        if (!showing && waits && now - lastBubbleEnd < MomoTuning.BUBBLE_GAP_MS) return false
        b.setText(text)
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

    // ==================== Touch ====================

    private val holdCheck = Runnable {
        if (fingerDown && gesture == 0) {
            gesture = 1
            momo?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (near && !nearTalked && say(line(R.array.momo_ov_pet), P_TOUCH, MomoTuning.TOUCH_BUBBLE_MS)) nearTalked = true
            main.postDelayed(purr, 520)
        }
    }

    /** A soft tick while he's petted: the overlay is silent, so the purr is felt, not heard. */
    private val purr = object : Runnable {
        override fun run() {
            if (gesture != 1 || !fingerDown) return
            momo?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (near) nearUntil = SystemClock.uptimeMillis() + MomoTuning.OVERLAY_NEAR_MS
            main.postDelayed(this, 520)
        }
    }

    private fun feel(r: MomoReact, ms: Long) {
        react = r
        reactUntil = SystemClock.uptimeMillis() + ms
    }

    internal fun onTouch(v: View, e: MotionEvent): Boolean {
        val lp = momoLp ?: return false
        val now = SystemClock.uptimeMillis()
        // His eyes follow your finger while you touch him.
        val half = (lp.width / 2f).coerceAtLeast(1f)
        lookX = ((e.rawX - (lp.x + half)) / half).coerceIn(-1f, 1f)
        lookY = ((e.rawY - (lp.y + lp.height / 2f)) / half).coerceIn(-1f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fingerDown = true
                gesture = 0
                downX = e.rawX; downY = e.rawY; lastX = e.rawX
                downLpX = lp.x; downLpY = lp.y
                lastSign = 0; reversals = 0
                windowAnim?.cancel()
                main.postDelayed(holdCheck, MomoTuning.HOLD_FOR_PET_MS)
                if (near) nearUntil = now + MomoTuning.OVERLAY_NEAR_MS
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                val moved = hypot(dx, dy)
                val slop = dp(MomoTuning.MOVE_SLOP_DP)
                if (gesture == 0 && moved > slop) {
                    main.removeCallbacks(holdCheck)
                    gesture = if (near) 2 else 3
                    if (gesture == 3) startDrag(v)
                } else if (gesture == 1 && !near && moved > slop * 2) {
                    main.removeCallbacks(purr)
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
                    }
                    1, 2 -> {
                        val step = e.rawX - lastX
                        if (abs(step) > dp(4f)) {
                            val sign = if (step > 0) 1 else -1
                            if (lastSign != 0 && sign != lastSign) reversals++
                            lastSign = sign
                            lastX = e.rawX
                        }
                        if (reversals >= MomoTuning.GIGGLE_REVERSALS && !(react == MomoReact.Giggle && now < reactUntil)) {
                            feel(MomoReact.Giggle, 900)
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            say(line(R.array.momo_ov_tickle), P_TOUCH, MomoTuning.TOUCH_BUBBLE_MS)
                        } else if (react == MomoReact.Giggle && now < reactUntil) {
                            reactUntil = now + 600 // keeps giggling while the rubbing goes on
                        }
                    }
                }
                if (near) nearUntil = now + MomoTuning.OVERLAY_NEAR_MS
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val cancelled = e.actionMasked == MotionEvent.ACTION_CANCEL
                fingerDown = false
                lookX = 0f
                lookY = 0f
                main.removeCallbacks(holdCheck)
                main.removeCallbacks(purr)
                when (gesture) {
                    0 -> if (!cancelled) tap(v, now)
                    1, 2 -> feel(MomoReact.Happy, 900)
                    3 -> drop(v)
                }
                gesture = 0
                if (near) nearUntil = now + MomoTuning.OVERLAY_NEAR_MS
            }
        }
        return true
    }

    private fun startDrag(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        hideBubble()
    }

    private fun tap(v: View, now: Long) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (!near) {
            feel(MomoReact.Happy, 700)
            goNear(now)
            return
        }
        taps.addLast(now)
        while (taps.isNotEmpty() && now - taps.first() > MomoTuning.DIZZY_WINDOW_MS) taps.removeFirst()
        if (taps.size >= MomoTuning.DIZZY_TAPS) {
            taps.clear()
            feel(MomoReact.Dizzy, 1_600)
            say(line(R.array.momo_ov_dizzy), P_TOUCH, MomoTuning.TOUCH_BUBBLE_MS)
            return
        }
        feel(listOf(MomoReact.Wink, MomoReact.Happy, MomoReact.Blush).random(), 800)
        if (!nearTalked && say(line(R.array.momo_ov_tap), P_TOUCH, MomoTuning.TOUCH_BUBBLE_MS)) nearTalked = true
    }

    /** End of a drag: slide to the nearer side and remember the spot. */
    private fun drop(v: View) {
        val lp = momoLp ?: return
        val f = frame(lp.width, lp.height)
        val (sw, _) = screen()
        val x = if (lp.x + lp.width / 2 < sw / 2) f.left else f.right
        val y = lp.y.coerceIn(f.top, f.bottom)
        val fx = if (f.right > f.left) (x - f.left).toFloat() / (f.right - f.left) else 1f
        val fy = if (f.bottom > f.top) (y - f.top).toFloat() / (f.bottom - f.top) else 1f
        MomoPrefs.setCustomSpot(fx, fy)
        MomoPrefs.markTrick("move")
        animateWindow(x, y, lp.width, lp.height, overshoot = true)
        feel(MomoReact.Happy, 900)
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        say(line(R.array.momo_ov_moved), P_TOUCH, MomoTuning.TOUCH_BUBBLE_MS)
    }

    // ==================== Out of the agent's way (agent thread) ====================

    /**
     * Before a screenshot ([screenshot] = true) or a gesture over [bounds] (null = unknown):
     * Momo (and for screenshots his bubble) turns invisible and lets touches through.
     * Returns true when he stepped aside; then call [unduck] afterwards. [settle] waits a frame
     * so the change is on screen before the agent acts (skip it when the notch waits anyway).
     */
    fun duck(bounds: RectF?, screenshot: Boolean, settle: Boolean): Boolean {
        val r = rect ?: return false
        if (!screenshot && bounds != null && !RectF.intersects(r, bounds)) return false
        if (duckDepth.getAndIncrement() == 0) onMain { applyDuck(on = true, screenshot = screenshot) }
        if (settle) {
            try { Thread.sleep(if (screenshot) 60 else 34) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        return true
    }

    fun unduck() {
        if (duckDepth.decrementAndGet() <= 0) {
            duckDepth.set(0)
            main.post { applyDuck(on = false, screenshot = false) }
        }
    }

    private fun applyDuck(on: Boolean, screenshot: Boolean) {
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
            blp.alpha = if (bubbleDucked) 0f else BUBBLE_ALPHA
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

    private const val BUBBLE_ALPHA = 0.8f
    private const val HINT_TRICK = "overlay_tap"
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
    }

    private val paths = MomoPaths()
    private val scope = CanvasDrawScope()
    private val density = Density(context)
    private val born = SystemClock.uptimeMillis()
    var mood = MomoMood.Working
    var hopAt = 0L
    var shakeAt = 0L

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
        val cycle = (t % 1800f) / 1800f
        val blinking = (t % 4200f) in 3900f..4080f
        val breathe = 1f + 0.0175f * (1f - cos(tau * t / 3200f))
        val busy = mood == MomoMood.Working || mood == MomoMood.Listening
        val bob = if (busy) -1.5f * (1f - cos(tau * t / 840f)) else 0f
        val hopT = (now - hopAt).toFloat()
        val hop = when {
            hopAt == 0L -> 0f
            hopT < 260f -> -9f * sin(PI.toFloat() * hopT / 260f)
            hopT < 480f -> -3f * sin(PI.toFloat() * (hopT - 260f) / 220f)
            else -> 0f
        }
        val shakeT = (now - shakeAt).toFloat()
        val shake = if (shakeAt != 0L && shakeT < 380f) 3.5f * sin(tau * shakeT / 95f) * (1f - shakeT / 380f) else 0f
        val wiggle = when (fx.react) {
            MomoReact.Giggle -> sin(cycle * tau * 9f) * 7f
            MomoReact.Dizzy -> sin(cycle * tau * 2.5f) * 10f
            MomoReact.Pet -> sin(cycle * tau) * 3f
            MomoReact.Held -> sin(cycle * tau * 3f) * 6f
            else -> 0f
        }
        val wave = sin(tau * t / 680f) * 18f
        val m = box(w, h)
        val k = m / 120f
        val left = (w - m) / 2f
        val top = top(w, h)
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
        // ~30 fps is plenty for a small companion and kinder to the battery than every frame.
        if (isAttachedToWindow) postInvalidateDelayed(MomoTuning.OVERLAY_FRAME_MS)
    }
}

/** Momo's speech bubble: one short line, white card, small tail toward him. */
@SuppressLint("ViewConstructor")
private class BubbleView(context: Context) : View(context) {
    private val dm = context.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2B1B2E.toInt()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13.5f, dm)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        setShadowLayer(dp(6f), 0f, dp(2f), 0x40000000)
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

    fun setText(s: String) {
        val maxW = dp(210f).toInt()
        val width = min(ceil(text.measureText(s)).toInt(), maxW).coerceAtLeast(1)
        layout = StaticLayout.Builder.obtain(s, 0, s.length, text, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(2)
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
        canvas.save()
        canvas.translate(body.left + padH, body.top + padV)
        l.draw(canvas)
        canvas.restore()
    }
}
