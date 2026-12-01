// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.floating

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.blankj.utilcode.util.ThreadUtils
import com.lzf.easyfloat.EasyFloat
import com.lzf.easyfloat.enums.ShowPattern
import com.lzf.easyfloat.enums.SidePattern
import com.lzf.easyfloat.interfaces.OnFloatCallbacks
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.ServiceBindingState
import site.bhavishya.agent.agent.TokenMonitor
import site.bhavishya.agent.channel.Channel
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ceil

/** An action button shown in the notch panel. */
data class NotchChip(val label: String, val primary: Boolean = false, val onTap: () -> Unit)

/**
 * Bhavishya notch island — an iPhone-style "dynamic island" in liquid glass (logo gold on warm
 * black) that lives over the front camera and is the user's whole control surface:
 *
 *  Idle      : [B] • Ask Bhavishya                          [🎤] [✕]   (tap anywhere → speak)
 *  Running   : [B] • Step 3 · Tapping Search…   (marquee)        [■] [✕]
 *  Question  : [B] • Which Rahul?                          [🎤] [■] [✕]  + option buttons
 *  Needs     : [B] • Turn on screen access                          [✕]  + "Turn on" button
 *  Finished  : [B] • Done · <answer>                            [🎤] [✕]  + answer panel
 *  Listening : [B] ● live words…                                 [🎤] [✕]
 *
 * Rules:
 *  - It never goes away on its own. Only ✕ removes it; it comes back with the next task
 *    (or immediately when Bhavishya needs to ask something).
 *  - Everything happens here: answers, questions from the agent (ask_user), permission asks,
 *    payment-safety notices. The user is never sent back into the app unless they tap "Open chat".
 *  - All work is tiny UI updates on the main thread; nothing here slows the agent down.
 */
object FloatingCircleManager {

    private const val TAG = "NotchIsland"
    private const val FLOAT_TAG = "circle_float"
    private const val KEY_FLOAT_X = "notch_island_x"
    private const val KEY_FLOAT_Y = "notch_island_y"
    private const val KEY_USER_HIDDEN = "notch_island_user_hidden"

    private const val TASK_NOTIFY_DURATION_MS = 2000L
    private const val PANEL_AUTO_COLLAPSE_MS = 15_000L
    private const val MARQUEE_DP_PER_SEC = 55f
    private const val SNAP_DISTANCE_DP = 72
    private const val COMPACT_WIDTH_DP = 212
    private const val MAX_WIDTH_DP = 384
    private const val VOICE_SUBMIT_DELAY_MS = 250L
    private const val ACCESSIBILITY_WAIT_MS = 5 * 60_000L

    // Bhavishya logo palette: champagne gold on warm black (not yellow).
    private const val GOLD = 0xFFD4B254.toInt()
    private const val GOLD_SOFT = 0xFFDCC17A.toInt()
    private const val BRONZE = 0xFFC08A3E.toInt()
    private const val GARNET = 0xFFE0675F.toInt()
    private const val PEARL = 0xFFF3EEE2.toInt()
    private const val INK = 0xFF15110A.toInt()
    private const val GREY = 0xFF8C877C.toInt()

    enum class State {
        IDLE,           // compact capsule, ready for a spoken task
        TASK_NOTIFY,    // task just received
        RUNNING,        // agent working
        STARTING,       // spoken task submitted, waiting for the agent
        QUESTION,       // agent is waiting for the user's answer
        NOTICE,         // something needs the user (permission, safety notice)
        SUCCESS,        // finished, answer shown
        ERROR,          // failed
        CANCELLED,      // stopped by user
        LISTENING       // mic open
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var isShowing = false
    private var appRef: Application? = null
    private var currentState: State = State.IDLE
    private var currentRound = 0
    private var currentAction: String = ""
    private var currentTokenState: TokenMonitor.State = TokenMonitor.State.NORMAL
    private var pendingTaskText: String = ""
    private var resultText: String = ""
    private var listeningText: String = ""
    private var panelExpanded = false
    private var stateBeforeListening: State = State.IDLE

    // Notice (permission ask / safety info)
    private var noticeTitle: String = ""
    private var noticeBody: String = ""
    private var noticeChips: List<NotchChip> = emptyList()

    // Question from the agent (ask_user)
    @Volatile private var questionLatch: CountDownLatch? = null
    @Volatile private var questionAnswer: String? = null
    private var questionText: String = ""
    private var questionOptions: List<String> = emptyList()

    // Spoken task waiting for Accessibility to come on
    private var pendingVoiceTask: String? = null

    private var marqueeAnimator: ValueAnimator? = null
    private var marqueeText: String? = null
    private var dotAnimator: ObjectAnimator? = null
    private var widthAnimator: ValueAnimator? = null
    private var notifyCollapseRunnable: Runnable? = null
    private var panelCollapseRunnable: Runnable? = null

    /** Legacy hooks (kept for API compatibility). */
    var onFloatClick: () -> Unit = {}
    var onStopTask: () -> Unit = {}

    /**
     * How a spoken task gets started. ComposeChatActivity sets this so voice tasks land in the
     * current chat thread like typed ones. When null, the task is started directly.
     */
    @Volatile
    var onVoiceTask: ((String) -> Unit)? = null

    /**
     * Like [onVoiceTask], but the spoken task must start in a fresh chat (launcher shortcut).
     * ComposeChatActivity sets it; when the chat screen isn't alive the task opens it instead.
     */
    @Volatile
    var onVoiceTaskNewChat: ((String) -> Unit)? = null

    /** The current listening session came from the app-icon shortcut: its task goes to a new chat. */
    @Volatile private var voiceIntoNewChat = false

    /**
     * The task the user just spoke. Its answer (or question) is read aloud with Gemini voice when
     * the user has added a key (Settings → Gemini voice). Typed tasks are never spoken.
     */
    @Volatile private var spokenTaskText: String? = null
    @Volatile private var spokenTaskAt = 0L
    private const val SPOKEN_TASK_TTL_MS = 15 * 60_000L

    private fun markSpokenTask(task: String) {
        spokenTaskText = task.trim()
        spokenTaskAt = SystemClock.elapsedRealtime()
    }

    /** Speaks [text] if the running task came from the mic and Gemini voice is set up. */
    private fun speakIfVoiceTask(text: String, endOfTask: Boolean) {
        val task = spokenTaskText ?: return
        if (SystemClock.elapsedRealtime() - spokenTaskAt > SPOKEN_TASK_TTL_MS) { spokenTaskText = null; return }
        if (endOfTask) spokenTaskText = null
        if (task.isNotEmpty() && text.isNotBlank()) site.bhavishya.agent.voice.GeminiTts.speak(text)
    }

    // ==================== Visibility ====================

    fun canDrawOverlays(context: Context = BhavishyaApplication.instance): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    private var userHidden: Boolean
        get() = KVUtils.getBoolean(KEY_USER_HIDDEN, false)
        set(value) { KVUtils.putBoolean(KEY_USER_HIDDEN, value) }

    /** Show the resting capsule (app start, back from Settings). Respects the user's ✕. */
    fun showIdleIfAllowed() {
        ThreadUtils.runOnUiThread {
            suspendedForSecureApp = false
            if (userHidden || !canDrawOverlays()) return@runOnUiThread
            if (!isShowing && EasyFloat.getFloatView(FLOAT_TAG) == null) show(appRef ?: BhavishyaApplication.instance)
            if (pendingSafetyNotice) {
                pendingSafetyNotice = false
                val app = BhavishyaApplication.instance
                if (AppCapabilityCoordinator.accessibilityState(app) != ServiceBindingState.READY) {
                    showNotice(
                        "Screen access is off",
                        "I switched it off while a payment app was open. Turn it on to use me again.",
                        listOf(NotchChip("Turn on", primary = true) {
                            AppCapabilityCoordinator.openSystemSettings(app, AppRequirement.ACCESSIBILITY)
                        })
                    )
                }
            }
        }
    }

    // ==================== Payment / banking apps ====================

    /**
     * True while a payment app is in front. UPI apps (Google Pay, PhonePe…) treat any
     * floating window from a non-Play app as a risk, so the island steps out completely —
     * this is a temporary safety pause, not the user's ✕.
     */
    @Volatile private var suspendedForSecureApp = false
    @Volatile private var pendingSafetyNotice = false

    fun suspendForSecureApp() {
        ThreadUtils.runOnUiThread {
            if (suspendedForSecureApp && !isShowing) return@runOnUiThread
            suspendedForSecureApp = true
            XLog.i(TAG, "suspended: payment app in front")
            cancelTimers()
            stopAnimators()
            if (EasyFloat.getFloatView(FLOAT_TAG) != null) EasyFloat.dismiss(FLOAT_TAG)
            isShowing = false
        }
    }

    /** Remember to explain the pause the next time the island comes back. */
    fun queueSafetyNotice() {
        pendingSafetyNotice = true
    }

    /** Accessibility came back on (user left the payment app): bring the island back. */
    fun resumeAfterSecureApp() {
        if (suspendedForSecureApp) showIdleIfAllowed()
    }

    // ==================== Agent pass-through ====================

    private val passThroughDepth = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Screenshots: hide the island for that instant so the model never sees (or aims at) it.
     * Every other tool runs untouched — the island stays tappable, so ■ always works.
     */
    fun <T> passThroughFor(toolName: String, block: () -> T): T {
        if (toolName != "take_screenshot" || !isShowing) return block()
        return withPassThrough(invisible = true, block)
    }

    /**
     * Called around every gesture the agent dispatches. Only when the gesture's path actually
     * crosses the island does the island briefly stop taking touches (for the gesture's few
     * hundred ms), so the tap lands on the element underneath. Gestures anywhere else leave the
     * island fully tappable — the user can stop the task at any moment.
     */
    fun <T> duringGesture(gestureBounds: android.graphics.RectF?, block: () -> T): T {
        if (!isShowing) return block()
        val island = islandRectOnScreen() ?: return block()
        val hits = gestureBounds == null || android.graphics.RectF.intersects(island, gestureBounds)
        return if (hits) withPassThrough(invisible = false, block) else block()
    }

    private fun <T> withPassThrough(invisible: Boolean, block: () -> T): T {
        if (passThroughDepth.getAndIncrement() == 0) setPassThrough(true, invisible)
        try {
            return block()
        } finally {
            if (passThroughDepth.decrementAndGet() == 0) setPassThrough(false, invisible = false)
        }
    }

    /**
     * The island's real position on screen (asked from the view itself on the UI thread, so it is
     * right whatever gravity/offset the window uses), padded so near-misses also pass through.
     */
    private fun islandRectOnScreen(): android.graphics.RectF? {
        val read = {
            val view = EasyFloat.getFloatView(FLOAT_TAG)
            val island = view?.findViewById<View>(R.id.island)
            if (island == null || island.width <= 0 || island.height <= 0) {
                null
            } else {
                val loc = IntArray(2)
                island.getLocationOnScreen(loc)
                val pad = dp(8).toFloat()
                android.graphics.RectF(
                    loc[0] - pad, loc[1] - pad,
                    loc[0] + island.width + pad, loc[1] + island.height + pad
                )
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) return read()
        var rect: android.graphics.RectF? = null
        val latch = CountDownLatch(1)
        mainHandler.post { rect = read(); latch.countDown() }
        // If the UI thread is busy, assume the worst and let the gesture pass through.
        return if (latch.await(80, TimeUnit.MILLISECONDS)) rect else android.graphics.RectF(0f, 0f, 1e5f, 1e5f)
    }

    private fun setPassThrough(on: Boolean, invisible: Boolean) {
        val apply = Runnable {
            try {
                val view = EasyFloat.getFloatView(FLOAT_TAG) ?: return@Runnable
                val (root, lp) = windowParams(view) ?: return@Runnable
                if (on) {
                    lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    // <= 0.8 so Android lets touches pass through to the app below.
                    lp.alpha = if (invisible) 0f else 0.8f
                } else {
                    lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    lp.alpha = 1f
                }
                val wm = view.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.updateViewLayout(root, lp)
            } catch (e: Exception) {
                XLog.w(TAG, "pass-through update failed: ${e.message}")
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run()
            return
        }
        if (!on) {
            mainHandler.post(apply)
            return
        }
        val latch = CountDownLatch(1)
        mainHandler.post { apply.run(); latch.countDown() }
        latch.await(200, TimeUnit.MILLISECONDS)
        // Give the window manager a frame to hand the new touch region to the input system.
        try { Thread.sleep(if (invisible) 60 else 34) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    fun show(application: Application, x: Int? = null, y: Int? = null) {
        if (isShowing || EasyFloat.getFloatView(FLOAT_TAG) != null) {
            isShowing = true
            return
        }
        if (!canDrawOverlays(application)) {
            XLog.w(TAG, "show: overlay permission missing")
            return
        }
        appRef = application
        val savedX = getSaved(KEY_FLOAT_X) ?: x
        val savedY = getSaved(KEY_FLOAT_Y) ?: y
        val builder = EasyFloat.with(application)
            .setLayout(R.layout.layout_floating_circle)
            .setShowPattern(ShowPattern.ALL_TIME)
            .setSidePattern(SidePattern.DEFAULT)
            .setImmersionStatusBar(true)
            .setAnimator(null)
            .setDragEnable(true)
            .hasEditText(false)
            .setTag(FLOAT_TAG)
        if (savedX != null && savedY != null) {
            builder.setGravity(Gravity.START or Gravity.TOP, savedX, savedY)
        } else {
            builder.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, homeY())
        }
        builder.registerCallbacks(object : OnFloatCallbacks {
            override fun createdResult(isCreated: Boolean, msg: String?, view: View?) {
                XLog.i(TAG, "createdResult: $isCreated $msg")
                if (!isCreated || view == null) {
                    isShowing = false
                    return
                }
                isShowing = true
                setupView(view)
                allowDrawingOverCutout(view)
                setIslandWidth(view, targetWidth(), animate = false)
                render(view)
                enterAnimation(view)
                if (savedX == null || savedY == null) view.post { snapHome(view) }
            }

            override fun dismiss() {
                isShowing = false
                stopAnimators()
            }

            override fun drag(view: View, event: MotionEvent) {}

            override fun dragEnd(view: View) {
                if (nearHome(view)) snapHome(view)
                else windowParams(view)?.second?.let { savePosition(it.x, it.y) }
            }

            override fun hide(view: View) { isShowing = false }

            override fun show(view: View) {
                isShowing = true
                render(view)
            }

            override fun touchEvent(view: View, event: MotionEvent) {}
        })
        builder.show()
    }

    /**
     * Kept for callers; the island no longer hides itself automatically.
     * Use [dismissByUser] for the ✕ button.
     */
    fun hide() {
        XLog.d(TAG, "hide() ignored — the island is only removed by the user (✕)")
    }

    fun isShowing(): Boolean = isShowing

    fun ensureShowing() {
        ThreadUtils.runOnUiThread {
            if (userHidden || suspendedForSecureApp) return@runOnUiThread
            if (!isShowing && EasyFloat.getFloatView(FLOAT_TAG) == null) {
                show(appRef ?: BhavishyaApplication.instance)
            }
        }
    }

    /** Forces the island back even after ✕ — for things the user must see (questions). */
    private fun forceShow() {
        if (suspendedForSecureApp) return // never over a payment app
        userHidden = false
        ensureShowing()
    }

    /** True when the island will show the result of the task that is ending. */
    fun willShowResult(): Boolean = canDrawOverlays() && !userHidden && !suspendedForSecureApp

    // ==================== Task lifecycle (TaskOrchestrator) ====================

    fun setIdleState() {
        ThreadUtils.runOnUiThread { setState(State.IDLE) }
    }

    fun showTaskNotify(taskText: String, channel: Channel) {
        ThreadUtils.runOnUiThread {
            spokenTaskText?.let { if (it != taskText.trim() && !taskText.contains(it)) spokenTaskText = null }
            val newTask = taskText != pendingTaskText || currentState !in RUNNING_STATES
            pendingTaskText = taskText
            if (newTask) {
                // A new task brings the island back even if it was closed earlier.
                userHidden = false
                currentAction = ""
                currentRound = 0
                resultText = ""
                panelExpanded = false
                currentTokenState = TokenMonitor.State.NORMAL
            }
            setState(State.TASK_NOTIFY)
            ensureShowing()
            notifyCollapseRunnable?.let { mainHandler.removeCallbacks(it) }
            notifyCollapseRunnable = Runnable {
                if (currentState == State.TASK_NOTIFY) setState(State.RUNNING)
            }.also { mainHandler.postDelayed(it, TASK_NOTIFY_DURATION_MS) }
        }
    }

    fun setRunningState(round: Int, channel: Channel) {
        ThreadUtils.runOnUiThread {
            currentRound = round
            if (currentState == State.TASK_NOTIFY || currentState == State.QUESTION) return@runOnUiThread
            setState(State.RUNNING)
        }
    }

    fun updateRunningStatus(action: String, tokensUsed: Int, tokenState: TokenMonitor.State) {
        ThreadUtils.runOnUiThread {
            currentAction = action
            currentTokenState = tokenState
            refresh()
        }
    }

    fun updateRunningAction(action: String) {
        ThreadUtils.runOnUiThread {
            currentAction = action
            when (currentState) {
                State.STARTING, State.IDLE -> setState(State.RUNNING)
                State.RUNNING, State.TASK_NOTIFY -> refresh()
                else -> Unit
            }
        }
    }

    fun updateTokenCount(tokensUsed: Int, tokenState: TokenMonitor.State) {
        ThreadUtils.runOnUiThread {
            if (tokenState != currentTokenState) {
                currentTokenState = tokenState
                refresh()
            }
        }
    }

    fun setSuccessState(answer: String = "") {
        ThreadUtils.runOnUiThread {
            resultText = answer.trim().ifEmpty { "Done." }
            speakIfVoiceTask(resultText, endOfTask = true)
            // A reply that asks something always opens, so the question is never missed.
            finish(State.SUCCESS, expand = resultText.length > 22 || resultIsQuestion())
        }
    }

    fun setErrorState(message: String = "") {
        ThreadUtils.runOnUiThread {
            resultText = message.trim().ifEmpty { "Something went wrong." }
            speakIfVoiceTask(resultText, endOfTask = true)
            finish(State.ERROR, expand = resultText.length > 22)
        }
    }

    fun setCancelledState() {
        ThreadUtils.runOnUiThread {
            resultText = "Stopped."
            spokenTaskText = null
            site.bhavishya.agent.voice.GeminiTts.stop()
            finish(State.CANCELLED, expand = false)
        }
    }

    private fun finish(state: State, expand: Boolean) {
        cancelTimers()
        releaseQuestion(null)
        panelExpanded = expand
        setState(state)
        ensureShowing()
        if (expand) schedulePanelCollapse()
    }

    // ==================== Questions from the agent (ask_user tool) ====================

    /**
     * Shows [question] with [options] in the island and blocks the calling (agent) thread
     * until the user taps an option, speaks an answer, stops the task or [timeoutMs] passes.
     * Returns the answer, or null when nobody answered. Throws InterruptedException when the
     * task is cancelled.
     */
    fun askBlocking(question: String, options: List<String>, timeoutMs: Long): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        if (!canDrawOverlays()) return null
        val latch = CountDownLatch(1)
        questionLatch?.countDown()
        questionAnswer = null
        questionLatch = latch
        ThreadUtils.runOnUiThread {
            questionText = question.trim()
            questionOptions = options.map { it.trim() }.filter { it.isNotEmpty() }.take(4)
            speakIfVoiceTask(questionText, endOfTask = false)
            panelExpanded = true
            setState(State.QUESTION)
            forceShow()
            EasyFloat.getFloatView(FLOAT_TAG)?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        try {
            while (!latch.await(250, TimeUnit.MILLISECONDS)) {
                site.bhavishya.agent.agent.PermissionConsentSession.checkCancellation()
                if (SystemClock.elapsedRealtime() > deadline) break
            }
        } finally {
            if (questionLatch === latch) questionLatch = null
            ThreadUtils.runOnUiThread {
                if (currentState == State.QUESTION) {
                    panelExpanded = false
                    currentAction = questionAnswer?.let { "Got it · $it" } ?: "Continuing"
                    setState(State.RUNNING)
                }
            }
        }
        return questionAnswer
    }

    private fun answerQuestion(answer: String) {
        val latch = questionLatch ?: return
        questionAnswer = answer
        currentAction = "Got it · $answer"
        panelExpanded = false
        setState(State.RUNNING)
        latch.countDown()
    }

    private fun releaseQuestion(answer: String?) {
        val latch = questionLatch ?: return
        questionAnswer = answer
        latch.countDown()
    }

    // ==================== Notices (permissions, safety) ====================

    /**
     * Shows something the user must know or act on, with action buttons, right in the island.
     * Used for permission asks and safety notices instead of sending the user to the app.
     */
    fun showNotice(title: String, body: String = "", chips: List<NotchChip> = emptyList()) {
        ThreadUtils.runOnUiThread {
            noticeTitle = title
            noticeBody = body
            noticeChips = chips
            panelExpanded = true
            setState(State.NOTICE)
            forceShow()
        }
    }

    // ==================== Voice ====================

    /**
     * App-icon long-press → "Speak a task": open the island, turn the mic on, and run what the
     * user says in a new chat. Returns false when the island can't be drawn (overlay permission).
     */
    fun startVoiceInNewChat(): Boolean {
        if (!canDrawOverlays() || suspendedForSecureApp) return false
        ThreadUtils.runOnUiThread {
            if (BhavishyaApplication.appViewModelInstance.isTaskRunning()) {
                forceShow()
                showNotice("A task is running", "Stop it first, then long-press the app icon again to speak a new one.")
                return@runOnUiThread
            }
            if (currentState == State.LISTENING) return@runOnUiThread // already listening
            questionLatch?.let { return@runOnUiThread } // the agent is waiting for an answer; don't hijack it
            voiceIntoNewChat = true
            forceShow()
            startVoice()
        }
        return true
    }

    private fun startVoice() {
        site.bhavishya.agent.voice.GeminiTts.stop()
        val app = appRef ?: BhavishyaApplication.instance
        if (currentState != State.LISTENING) stateBeforeListening = currentState
        listeningText = ""
        panelExpanded = false
        setState(State.LISTENING)
        try {
            app.startActivity(Intent(app, VoiceInputActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            })
        } catch (e: Exception) {
            XLog.e(TAG, "startVoice failed", e)
            onVoiceError("Couldn't open the mic.")
        }
    }

    fun onVoiceReady() = ThreadUtils.runOnUiThread {
        listeningText = ""
        if (currentState == State.LISTENING) refresh()
    }

    fun onVoicePartial(text: String) = ThreadUtils.runOnUiThread {
        listeningText = text
        if (currentState == State.LISTENING) refresh()
    }

    /** Mic loudness 0..1 — the dot grows with the voice so the user sees they're heard. */
    fun onVoiceLevel(level: Float) = ThreadUtils.runOnUiThread {
        if (currentState != State.LISTENING) return@runOnUiThread
        val dot = EasyFloat.getFloatView(FLOAT_TAG)?.findViewById<View>(R.id.vDot) ?: return@runOnUiThread
        val s = 1f + level.coerceIn(0f, 1f) * 1.1f
        dot.scaleX = s
        dot.scaleY = s
    }

    fun onVoiceResult(text: String) = ThreadUtils.runOnUiThread {
        val spoken = text.trim()
        if (spoken.isEmpty()) {
            onVoiceError("Didn't catch that. Tap the mic to try again.")
            return@runOnUiThread
        }
        // Answering a question from the agent?
        if (questionLatch != null && stateBeforeListening == State.QUESTION) {
            answerQuestion(spoken)
            return@runOnUiThread
        }
        pendingTaskText = spoken
        currentAction = ""
        currentRound = 0
        resultText = ""
        panelExpanded = false
        setState(State.STARTING)
        // Let the transparent mic screen close before the agent looks at the display.
        mainHandler.postDelayed({ submitVoiceTask(spoken) }, VOICE_SUBMIT_DELAY_MS)
    }

    fun onVoiceError(message: String) = ThreadUtils.runOnUiThread {
        voiceIntoNewChat = false
        if (questionLatch != null && stateBeforeListening == State.QUESTION) {
            panelExpanded = true
            setState(State.QUESTION)
            return@runOnUiThread
        }
        if (message.contains("microphone", ignoreCase = true)) {
            showNotice("Microphone is off", "Allow the mic once and you can speak every task from here.",
                listOf(NotchChip("Allow microphone", primary = true) {
                    AppCapabilityCoordinator.openSystemSettings(BhavishyaApplication.instance, AppRequirement.MICROPHONE)
                }))
            return@runOnUiThread
        }
        resultText = message
        panelExpanded = false
        setState(State.ERROR)
    }

    fun onVoiceCancelled() = ThreadUtils.runOnUiThread {
        voiceIntoNewChat = false
        if (currentState != State.LISTENING) return@runOnUiThread
        val back = stateBeforeListening.takeIf { it != State.LISTENING } ?: State.IDLE
        panelExpanded = back == State.QUESTION || back == State.NOTICE
        setState(back)
    }

    private fun submitVoiceTask(task: String) {
        val app = BhavishyaApplication.instance
        val vm = BhavishyaApplication.appViewModelInstance
        if (vm.isTaskRunning()) {
            voiceIntoNewChat = false
            onVoiceError("A task is already running. Stop it first.")
            return
        }
        if (AppCapabilityCoordinator.accessibilityState(app) != ServiceBindingState.READY) {
            waitForAccessibilityThen(task)
            return
        }
        dispatchVoiceTask(task)
    }

    private fun dispatchVoiceTask(task: String) {
        XLog.i(TAG, "voice task: $task")
        setState(State.STARTING)
        markSpokenTask(task)
        if (voiceIntoNewChat) {
            voiceIntoNewChat = false
            dispatchToNewChat(task)
            return
        }
        try {
            val handler = onVoiceTask
            if (handler != null) {
                handler(task)
            } else {
                BhavishyaApplication.appViewModelInstance.startTask(task, "voice_${System.currentTimeMillis()}") { event ->
                    if (event is site.bhavishya.agent.TaskEvent.Failed) setErrorState(event.error)
                }
            }
        } catch (e: Exception) {
            XLog.e(TAG, "dispatchVoiceTask failed", e)
            setErrorState(e.message ?: "Couldn't start the task.")
        }
    }

    /** Shortcut tasks: a fresh chat thread in the open chat screen, or open the chat screen with it. */
    private fun dispatchToNewChat(task: String) {
        try {
            val handler = onVoiceTaskNewChat
            if (handler != null) {
                handler(task)
            } else {
                val app = BhavishyaApplication.instance
                app.startActivity(
                    Intent(app, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java)
                        .putExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_TASK, task)
                        .putExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_NEW_CHAT, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
        } catch (e: Exception) {
            XLog.e(TAG, "dispatchToNewChat failed", e)
            setErrorState(e.message ?: "Couldn't start the task.")
        }
    }

    /** Asks for Accessibility in the island and starts the spoken task the moment it's on. */
    private fun waitForAccessibilityThen(task: String) {
        val app = BhavishyaApplication.instance
        pendingVoiceTask = task
        showNotice(
            "Turn on screen access",
            "So I can tap for you. I'll start “$task” as soon as it's on.",
            listOf(
                NotchChip("Turn on", primary = true) {
                    AppCapabilityCoordinator.openSystemSettings(app, AppRequirement.ACCESSIBILITY)
                },
                NotchChip("Cancel") {
                    pendingVoiceTask = null
                    voiceIntoNewChat = false
                    setState(State.IDLE)
                }
            )
        )
        val deadline = SystemClock.elapsedRealtime() + ACCESSIBILITY_WAIT_MS
        val poll = object : Runnable {
            override fun run() {
                if (pendingVoiceTask != task) return
                if (AppCapabilityCoordinator.accessibilityState(app) == ServiceBindingState.READY) {
                    pendingVoiceTask = null
                    pendingTaskText = task
                    dispatchVoiceTask(task)
                } else if (SystemClock.elapsedRealtime() < deadline) {
                    mainHandler.postDelayed(this, 700)
                } else {
                    pendingVoiceTask = null
                    voiceIntoNewChat = false
                    setErrorState("Screen access is still off, so I couldn't start.")
                }
            }
        }
        mainHandler.postDelayed(poll, 700)
    }

    // ==================== Rendering ====================

    private val RUNNING_STATES = setOf(State.TASK_NOTIFY, State.RUNNING, State.STARTING, State.QUESTION)
    private val DONE_STATES = setOf(State.SUCCESS, State.ERROR, State.CANCELLED)

    private fun setState(state: State) {
        currentState = state
        refresh()
    }

    private fun refresh() {
        EasyFloat.getFloatView(FLOAT_TAG)?.let { view ->
            setIslandWidth(view, targetWidth(), animate = true)
            render(view)
        }
    }

    private fun targetWidth(): Int {
        val screenW = Resources.getSystem().displayMetrics.widthPixels
        val full = (screenW - dp(24)).coerceAtMost(dp(MAX_WIDTH_DP))
        return if (currentState == State.IDLE) dp(COMPACT_WIDTH_DP).coerceAtMost(full) else full
    }

    private fun setupView(view: View) {
        view.findViewById<View>(R.id.pillRow)?.setOnClickListener { onPillTap() }
        view.findViewById<View>(R.id.btnStop)?.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stopTask()
        }
        view.findViewById<View>(R.id.btnMic)?.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (currentState == State.LISTENING) VoiceInputActivity.finishSpeaking() else startVoice()
        }
        view.findViewById<View>(R.id.btnClose)?.setOnClickListener {
            if (currentState == State.LISTENING) VoiceInputActivity.cancelListening() else dismissByUser()
        }
        view.findViewById<View>(R.id.tvOpenChat)?.setOnClickListener { openChat() }
    }

    private fun render(view: View) {
        val dot = view.findViewById<View>(R.id.vDot) ?: return
        val btnMic = view.findViewById<ImageView>(R.id.btnMic)
        val btnStop = view.findViewById<ImageView>(R.id.btnStop)
        val panel = view.findViewById<View>(R.id.panel)
        val tvAnswer = view.findViewById<TextView>(R.id.tvAnswer)
        val tvHint = view.findViewById<TextView>(R.id.tvHint)
        val tvOpenChat = view.findViewById<View>(R.id.tvOpenChat)
        val chipBox = view.findViewById<LinearLayout>(R.id.chipBox)

        val s = currentState
        val working = s == State.TASK_NOTIFY || s == State.RUNNING || s == State.STARTING
        val listening = s == State.LISTENING

        btnStop?.visibility = if (working || s == State.QUESTION) View.VISIBLE else View.GONE
        btnMic?.visibility = if (s == State.IDLE || s in DONE_STATES || listening || s == State.QUESTION) View.VISIBLE else View.GONE
        // Mic is the main action: gold when listening or when it's the obvious next step.
        val micGold = listening || s == State.IDLE
        btnMic?.setBackgroundResource(if (micGold) R.drawable.bg_notch_btn_gold else R.drawable.bg_notch_btn_glass)
        btnMic?.imageTintList = ColorStateList.valueOf(if (micGold) INK else PEARL)
        btnStop?.imageTintList = ColorStateList.valueOf(PEARL)
        view.findViewById<ImageView>(R.id.btnClose)?.imageTintList = ColorStateList.valueOf(PEARL)

        val dotColor = when (s) {
            State.TASK_NOTIFY, State.RUNNING, State.STARTING -> when (currentTokenState) {
                TokenMonitor.State.NORMAL -> GOLD
                TokenMonitor.State.CAUTION, TokenMonitor.State.WARNING -> BRONZE
                TokenMonitor.State.CRITICAL -> GARNET
            }
            State.QUESTION, State.NOTICE -> GOLD
            State.SUCCESS, State.IDLE -> GOLD
            State.ERROR -> GARNET
            State.CANCELLED -> GREY
            State.LISTENING -> GARNET
        }
        dot.backgroundTintList = ColorStateList.valueOf(dotColor)
        if (working || listening || s == State.QUESTION || s == State.NOTICE) startDotPulse(dot) else stopDotPulse(dot)

        val text = when (s) {
            State.IDLE -> "Ask Bhavishya"
            State.TASK_NOTIFY -> "Got it · ${pendingTaskText.oneLine()}"
            State.RUNNING -> {
                val step = if (currentRound > 1) "Step $currentRound · " else ""
                "$step${currentAction.ifBlank { "Working on it" }}…"
            }
            State.STARTING -> "On it · ${pendingTaskText.oneLine()}"
            State.QUESTION -> questionText.oneLine()
            State.NOTICE -> noticeTitle.oneLine()
            State.SUCCESS -> (if (resultIsQuestion()) "Asks · " else "Done · ") + resultText.oneLine()
            State.ERROR -> resultText.oneLine()
            State.CANCELLED -> "Stopped · tap mic for a new task"
            State.LISTENING -> listeningText.oneLine().ifBlank {
                if (stateBeforeListening == State.QUESTION) "Listening… say your answer" else "Listening… say a task"
            }
        }
        setMarquee(view, text)

        // ---- Drop-down panel ----
        val showPanel = panelExpanded && (s in DONE_STATES || s == State.QUESTION || s == State.NOTICE)
        panel?.visibility = if (showPanel) View.VISIBLE else View.GONE
        if (!showPanel) return
        when (s) {
            State.QUESTION -> {
                tvAnswer?.text = questionText
                fillChips(chipBox, questionOptions.mapIndexed { i, option ->
                    NotchChip(option, primary = i == 0) { answerQuestion(option) }
                })
                tvOpenChat?.visibility = View.GONE
                tvHint?.text = if (questionOptions.isEmpty()) "Tap mic to answer" else "or tap mic to answer"
            }
            State.NOTICE -> {
                tvAnswer?.text = listOf(noticeTitle, noticeBody).filter { it.isNotBlank() }.joinToString("\n")
                fillChips(chipBox, noticeChips)
                tvOpenChat?.visibility = View.GONE
                tvHint?.text = ""
            }
            else -> {
                tvAnswer?.text = resultText
                fillChips(chipBox, emptyList())
                tvOpenChat?.visibility = View.VISIBLE
                tvHint?.text = if (resultIsQuestion()) "Tap mic to reply" else view.context.getString(R.string.notch_hint_mic)
            }
        }
        capPanelHeight(view)
    }

    private fun fillChips(box: LinearLayout?, chips: List<NotchChip>) {
        box ?: return
        box.removeAllViews()
        box.visibility = if (chips.isEmpty()) View.GONE else View.VISIBLE
        chips.forEachIndexed { i, chip ->
            val tv = TextView(box.context).apply {
                text = chip.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(if (chip.primary) INK else GOLD_SOFT)
                paint.isFakeBoldText = chip.primary
                setBackgroundResource(if (chip.primary) R.drawable.bg_notch_chip_primary else R.drawable.bg_notch_chip)
                minHeight = dp(40)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                isClickable = true
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    chip.onTap()
                }
            }
            box.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = if (i == 0) dp(10) else dp(6)
            })
        }
    }

    private fun setMarquee(view: View, text: String) {
        val tv = view.findViewById<TextView>(R.id.tvMarquee) ?: return
        val box = view.findViewById<View>(R.id.marqueeBox) ?: return
        if (text == marqueeText) return
        marqueeText = text
        marqueeAnimator?.cancel()
        marqueeAnimator = null
        tv.translationX = 0f
        tv.text = text
        tv.layoutParams = tv.layoutParams.apply { width = ViewGroup.LayoutParams.WRAP_CONTENT }
        box.post { startMarqueeIfNeeded(tv, box, text) }
    }

    private fun startMarqueeIfNeeded(tv: TextView, box: View, text: String) {
        if (marqueeText != text) return
        val avail = box.width
        val textW = tv.paint.measureText(text)
        if (avail <= 0 || textW <= avail) return
        // Scroll a doubled copy so the loop is seamless.
        val gap = "      "
        val loop = text + gap + text
        val shift = tv.paint.measureText(text + gap)
        tv.text = loop
        tv.layoutParams = tv.layoutParams.apply { width = ceil(tv.paint.measureText(loop)).toInt() + dp(2) }
        val density = Resources.getSystem().displayMetrics.density
        marqueeAnimator = ValueAnimator.ofFloat(0f, -shift).apply {
            duration = ((shift / (MARQUEE_DP_PER_SEC * density)) * 1000).toLong().coerceAtLeast(1500)
            startDelay = 800
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { tv.translationX = it.animatedValue as Float }
            start()
        }
    }

    /** Dynamic-island morph: resize the capsule while keeping it centred where it sits. */
    private fun setIslandWidth(view: View, target: Int, animate: Boolean) {
        val island = view.findViewById<View>(R.id.island) ?: return
        val current = island.layoutParams?.width ?: return
        if (current == target) return
        widthAnimator?.cancel()
        val wp = windowParams(view)
        if (!animate || wp == null || wp.first.width <= 0) {
            island.layoutParams = island.layoutParams.apply { width = target }
            return
        }
        val (root, lp) = wp
        val centerX = lp.x + root.width / 2
        val screenW = Resources.getSystem().displayMetrics.widthPixels
        val pad = root.width - current
        widthAnimator = ValueAnimator.ofInt(current, target).apply {
            duration = 320
            interpolator = OvershootInterpolator(0.7f)
            addUpdateListener {
                val w = it.animatedValue as Int
                island.layoutParams = island.layoutParams.apply { width = w }
                val rootW = w + pad
                val x = (centerX - rootW / 2).coerceIn(0, (screenW - rootW).coerceAtLeast(0))
                if (x != lp.x) EasyFloat.updateFloat(FLOAT_TAG, x, lp.y)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    // Marquee depends on the final width.
                    val t = marqueeText ?: return
                    marqueeText = null
                    setMarquee(view, t)
                }
            })
            start()
        }
    }

    private fun capPanelHeight(view: View) {
        val sv = view.findViewById<ScrollView>(R.id.svAnswer) ?: return
        sv.layoutParams = sv.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        sv.post {
            val max = (Resources.getSystem().displayMetrics.heightPixels * 0.3f).toInt()
            if (sv.height > max) sv.layoutParams = sv.layoutParams.apply { height = max }
        }
    }

    private fun startDotPulse(dot: View) {
        if (dotAnimator?.isRunning == true) return
        dotAnimator = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.3f).apply {
            duration = 750
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopDotPulse(dot: View) {
        dotAnimator?.cancel()
        dotAnimator = null
        dot.alpha = 1f
        dot.scaleX = 1f
        dot.scaleY = 1f
    }

    private fun enterAnimation(view: View) {
        val island = view.findViewById<View>(R.id.island) ?: return
        island.alpha = 0f
        island.scaleX = 0.55f
        island.scaleY = 0.55f
        island.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setInterpolator(OvershootInterpolator(0.9f)).setDuration(300).start()
    }

    private fun stopAnimators() {
        marqueeAnimator?.cancel()
        marqueeAnimator = null
        marqueeText = null
        dotAnimator?.cancel()
        dotAnimator = null
        widthAnimator?.cancel()
        widthAnimator = null
    }

    // ==================== Interaction ====================

    private fun onPillTap() {
        when (currentState) {
            State.IDLE -> startVoice()                         // one tap → speak
            State.LISTENING -> VoiceInputActivity.finishSpeaking()
            State.SUCCESS, State.ERROR, State.CANCELLED, State.QUESTION, State.NOTICE -> {
                panelExpanded = !panelExpanded
                refresh()
                if (panelExpanded && currentState in DONE_STATES) schedulePanelCollapse()
            }
            else -> Unit // running: only the stop button acts, so no accidental stops
        }
    }

    private fun stopTask() {
        try {
            pendingVoiceTask = null
            onStopTask.invoke()
            BhavishyaApplication.appViewModelInstance.stopTask()
            releaseQuestion(null)
        } catch (e: Exception) {
            XLog.e(TAG, "stopTask failed", e)
        }
        currentAction = "Stopping"
        if (currentState == State.QUESTION || currentState == State.STARTING) {
            panelExpanded = false
            setState(State.RUNNING)
        } else {
            refresh()
        }
    }

    /** ✕ — the only way the island goes away. It returns with the next task or question. */
    fun dismissByUser() {
        ThreadUtils.runOnUiThread {
            if (currentState == State.QUESTION) releaseQuestion(null)
            pendingVoiceTask = null
            userHidden = true
            cancelTimers()
            stopAnimators()
            val view = EasyFloat.getFloatView(FLOAT_TAG)
            val island = view?.findViewById<View>(R.id.island)
            if (island != null) {
                island.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(160).withEndAction {
                    EasyFloat.dismiss(FLOAT_TAG)
                    isShowing = false
                }.start()
            } else {
                EasyFloat.dismiss(FLOAT_TAG)
                isShowing = false
            }
            if (currentState !in RUNNING_STATES) currentState = State.IDLE
        }
    }

    private fun openChat() {
        try {
            onFloatClick.invoke()
            val ctx = BhavishyaApplication.instance
            ctx.startActivity(Intent(ctx, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            })
        } catch (e: Exception) {
            XLog.e(TAG, "openChat failed", e)
        }
    }

    private fun schedulePanelCollapse() {
        panelCollapseRunnable?.let { mainHandler.removeCallbacks(it) }
        panelCollapseRunnable = Runnable {
            if (panelExpanded && currentState in DONE_STATES) {
                panelExpanded = false
                refresh()
            }
        }.also { mainHandler.postDelayed(it, PANEL_AUTO_COLLAPSE_MS) }
    }

    private fun cancelTimers() {
        notifyCollapseRunnable?.let { mainHandler.removeCallbacks(it) }
        panelCollapseRunnable?.let { mainHandler.removeCallbacks(it) }
        notifyCollapseRunnable = null
        panelCollapseRunnable = null
    }

    // ==================== Position ====================

    /** Just below the top edge so the capsule covers a punch-hole camera. */
    private fun homeY(): Int = dp(2)

    private fun homeX(viewWidth: Int): Int {
        val screenW = Resources.getSystem().displayMetrics.widthPixels
        var centerX = screenW / 2
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val wm = BhavishyaApplication.instance.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                @Suppress("DEPRECATION")
                val rect = wm.defaultDisplay.cutout?.boundingRectTop
                if (rect != null && !rect.isEmpty) centerX = rect.centerX()
            } catch (_: Exception) {}
        }
        return (centerX - viewWidth / 2).coerceIn(0, (screenW - viewWidth).coerceAtLeast(0))
    }

    private fun snapHome(view: View) {
        val (root, _) = windowParams(view) ?: return
        val w = root.width.takeIf { it > 0 } ?: return
        EasyFloat.updateFloat(FLOAT_TAG, homeX(w), homeY())
        clearSavedPosition()
    }

    private fun nearHome(view: View): Boolean {
        val (root, lp) = windowParams(view) ?: return false
        val limit = dp(SNAP_DISTANCE_DP)
        return lp.y < limit && abs(lp.x - homeX(root.width)) < limit * 2
    }

    /** Let the capsule draw over the camera cut-out (status bar region). */
    private fun allowDrawingOverCutout(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val (root, lp) = windowParams(view) ?: return
        try {
            if (lp.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                val wm = view.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.updateViewLayout(root, lp)
            }
        } catch (e: Exception) {
            XLog.w(TAG, "cutout mode not applied: ${e.message}")
        }
    }

    private fun windowParams(view: View): Pair<View, WindowManager.LayoutParams>? {
        var v: View? = view
        while (v != null) {
            val lp = v.layoutParams
            if (lp is WindowManager.LayoutParams) return v to lp
            v = v.parent as? View
        }
        return null
    }

    private fun savePosition(x: Int, y: Int) {
        KVUtils.putInt(KEY_FLOAT_X, x)
        KVUtils.putInt(KEY_FLOAT_Y, y)
    }

    private fun clearSavedPosition() {
        KVUtils.putInt(KEY_FLOAT_X, -1)
        KVUtils.putInt(KEY_FLOAT_Y, -1)
    }

    private fun getSaved(key: String): Int? = KVUtils.getInt(key, -1).takeIf { it >= 0 }

    // ==================== Utils ====================

    /** The agent ended its turn with a question (e.g. a permission choice) instead of a result. */
    private fun resultIsQuestion(): Boolean = resultText.trimEnd().endsWith("?")

    private fun String.oneLine(): String = replace(Regex("\\s+"), " ").trim()

    private fun dp(v: Int): Int = (v * Resources.getSystem().displayMetrics.density).toInt()
}
