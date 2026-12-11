// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.floating

import site.bhavishya.agent.wakeword.EdgeGlow
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.blankj.utilcode.util.ThreadUtils
import site.bhavishya.agent.shake.MicResult
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.ServiceBindingState
import site.bhavishya.agent.agent.ResponseStyle
import site.bhavishya.agent.agent.SteeringQueue
import site.bhavishya.agent.agent.TokenMonitor
import site.bhavishya.agent.channel.Channel
import site.bhavishya.agent.ui.momo.MomoAction
import site.bhavishya.agent.ui.momo.MomoCard
import site.bhavishya.agent.ui.momo.MomoChip
import site.bhavishya.agent.ui.momo.MomoOverlay
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An action button shown on Momo's card. */
data class NotchChip(val label: String, val primary: Boolean = false, val onTap: () -> Unit)

/**
 * Momo v2 brain. The notch island is gone: this object keeps the whole state machine (tasks,
 * agent questions, notices, the payment card, voice, payment-app pauses) and shows all of it
 * through Momo on top of other apps ([MomoOverlay]) — his mood, his bubbles and his card.
 *
 *  Listening : Momo with headphones, live words in his bubble       (tap him again → done)
 *  Running   : Momo working, short progress bubbles                  (tap → talk to him mid-task)
 *  Question  : Momo asking + card with the options (max 3)           (tap → answer by voice)
 *  Notice    : card with the action button (permission, safety)
 *  Finished  : answer card (3 lines + Open chat) for 8 s, then he waves bye
 *
 * Rules:
 *  - He comes out when called (mic, task) or when he needs you, and leaves when it's done.
 *  - Hold him → Stop · Open chat · Hide, and an × on his corner to throw him away. Drop him on
 *    the bottom × to stop the task and send him away. Thrown away, he still comes back for
 *    questions, notices and the payment card.
 *  - Talking to him mid-task goes to [SteeringQueue]; the agent waits while you speak.
 *  - All work is tiny UI updates on the main thread; nothing here slows the agent down.
 */
object FloatingCircleManager {

    private const val TAG = "MomoBrain"
    const val KIND_PAYMENT = "payment"
    /** The agent gets these exact words back (see AgentConfig); the chips show them in the app's language. */
    private val PAYMENT_OPTIONS = listOf("Theek, main karta hoon", "Rehne do")
    /** Sent by the mic screen when the microphone permission is missing (shows the "Allow" notice). */
    const val VOICE_ERROR_NO_MIC = "voice_error_no_mic"
    /** Setting: Momo may appear over other apps (the old notch on/off switch). */
    private const val KEY_USER_HIDDEN = "notch_island_user_hidden"
    private const val KEY_V2_MIGRATED = "momo_v2_migrated"

    private const val TASK_NOTIFY_DURATION_MS = 2000L
    private const val VOICE_SUBMIT_DELAY_MS = 250L
    private const val WAKE_STOP_WAIT_MS = 6000L
    @Volatile private var wakeInterruptAt = 0L
    private const val ACCESSIBILITY_WAIT_MS = 5 * 60_000L
    /** The agent waits at most this long for the user to finish talking to Momo. */
    private const val STEER_WAIT_MS = 20_000L
    private val STOP_WORDS = listOf("ruko", "ruk jao", "stop", "bas", "rehne do", "cancel", "band karo", "रुको", "बस", "रहने दो")

    enum class State {
        IDLE,           // nothing going on: Momo is not on screen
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

    private val _islandOn = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** True while Momo is on screen over other apps. */
    val islandOn: kotlinx.coroutines.flow.StateFlow<Boolean> = _islandOn

    private var isShowing = false
        set(value) { field = value; _islandOn.value = value }
    private var appRef: Application? = null
    private var currentState: State = State.IDLE
    private var currentRound = 0
    private var currentAction: String = ""
    private var currentTokenState: TokenMonitor.State = TokenMonitor.State.NORMAL
    private var pendingTaskText: String = ""
    private var resultText: String = ""
    private var listeningText: String = ""
    private var stateBeforeListening: State = State.IDLE

    /** Thrown away with the × (this task only). Questions and notices still bring him back. */
    private var thrownAway = false
    /** Dropped away by the user: no resting Momo until this time (or until he is called). */
    private var awayUntil = 0L
    private const val AWAY_MS = 60 * 60_000L
    /** The mic was opened by Momo himself after a task (conversation follow-up, Q91). */
    @Volatile private var followUp = false
    /** Q122: the tucked Momo was tapped soon after a task — its result shows again while he listens. */
    @Volatile private var recallResult = false
    @Volatile private var resultAt = 0L
    private const val RECALL_MS = 10 * 60_000L
    private val BYE_WORDS = Regex("^(bye|bye bye|ok bye|bas|bas bas|bas itna|thank you|thanks|thank u|shukriya|dhanyavaad|nahi|nahi bas|no|no thanks|that's all|thats all|kuch nahi|theek hai bas|बस|धन्यवाद|शुक्रिया|बाय|नहीं)[.!। ]*$", RegexOption.IGNORE_CASE)
    /** The user is talking to Momo while a task runs. */
    @Volatile private var steering = false
    /** A task just ended and its answer card has not been shown yet. */
    private var endingPending = false
    private var lastCardKey: String? = null

    // Notice (permission ask / safety info). A peek is a short look-in that needs nothing from you.
    private var noticeIsPeek = false
    private const val PEEK_MS = 3_000L
    private var noticeTitle: String = ""
    private var noticeBody: String = ""
    private var noticeChips: List<NotchChip> = emptyList()

    // Question from the agent (ask_user)
    @Volatile private var questionLatch: CountDownLatch? = null
    @Volatile private var questionAnswer: String? = null
    private var questionText: String = ""
    private var questionOptions: List<String> = emptyList()
    /** "payment" → the question is Momo's stop-on-the-pay-page card (the user pays, never the agent). */
    private var questionKind: String = ""

    // Spoken task waiting for Accessibility to come on
    private var pendingVoiceTask: String? = null

    /** The running task was started by voice (mic, wake word, shortcut): Momo talks back and listens again. */
    @Volatile private var voiceLed = false
    private var lastVoiceTask: String? = null
    /** Tasks said while another one ran, waiting their turn (Q90 "unrelated"). */
    private val queuedTasks = ArrayDeque<String>()
    /** An urgent task that stopped the running one; then [pausedTask] is offered again. */
    private var urgentTask: String? = null
    private var pausedTask: String? = null
    /** Auto-reply peek shown as the messaging app's own bubble. */
    private var sentInfo: MomoCard.Sent? = null

    /** A question from the agent, for the chat screen to show inline (it hides Momo's card then). */
    data class PendingQuestion(val text: String, val options: List<String>, val kind: String)
    private val _question = kotlinx.coroutines.flow.MutableStateFlow<PendingQuestion?>(null)
    val question: kotlinx.coroutines.flow.StateFlow<PendingQuestion?> = _question
    /** The chat screen is in front (set by ComposeChatActivity). */
    @Volatile var chatScreenVisible = false
        set(v) { field = v; ThreadUtils.runOnUiThread { syncMomo() } }

    private val _chatMic = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** "Hey Bhavishya" inside the app: the chat screen opens its own mic once (then calls [consumeChatMic]). */
    val chatMic: kotlinx.coroutines.flow.StateFlow<Boolean> = _chatMic
    fun consumeChatMic() { _chatMic.value = false }
    /** The chat's own mic (Google's voice screen) is open: the wake word stays off so it gets the mic. */
    @Volatile var chatMicOpen = false

    private var notifyCollapseRunnable: Runnable? = null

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
     * The task being narrated: its status lines, questions and answer are read aloud with the
     * selected voice. Set for tasks run on this phone and for anything the user said to the mic.
     */
    @Volatile private var spokenTaskText: String? = null
    @Volatile private var spokenTaskAt = 0L
    @Volatile private var taskNarrationSuppressed = false
    private const val SPOKEN_TASK_TTL_MS = 15 * 60_000L

    fun resetTaskNarration() {
        taskNarrationSuppressed = false
        XLog.d(TAG, "task narration reset for new task")
    }

    fun silenceTaskNarration() {
        taskNarrationSuppressed = true
        spokenTaskText = null
        XLog.i(TAG, "task narration suppressed through task end: explicit speech requested")
        ThreadUtils.runOnUiThread { site.bhavishya.agent.voice.TaskNarrator.pause() }
    }

    private fun markSpokenTask(task: String) {
        if (taskNarrationSuppressed) return
        spokenTaskText = task.trim()
        spokenTaskAt = SystemClock.elapsedRealtime()
    }

    /** The chat screen's mic was used to compose [task]: speak its progress and answer too. */
    fun markDictatedTask(task: String) {
        if (taskNarrationSuppressed) return
        markSpokenTask(task)
        site.bhavishya.agent.voice.VoiceTts.speakStep(site.bhavishya.agent.voice.TaskNarrator.ack())
    }

    /** Speaks [text] if the running task is being narrated. */
    private fun speakIfVoiceTask(text: String, endOfTask: Boolean, step: Boolean = false) {
        if (taskNarrationSuppressed) { XLog.d(TAG, "task speech suppressed: endOfTask=$endOfTask"); return }
        val task = spokenTaskText
        XLog.i(TAG, "speak request: narrating=${task != null} endOfTask=$endOfTask chars=${text.length}")
        if (task == null) return
        if (SystemClock.elapsedRealtime() - spokenTaskAt > SPOKEN_TASK_TTL_MS) { spokenTaskText = null; return }
        if (endOfTask) spokenTaskText = null
        if (task.isEmpty() || text.isBlank()) return
        // A step line waits for the line being spoken; questions and results cut in.
        if (step) site.bhavishya.agent.voice.VoiceTts.speakStep(text)
        else site.bhavishya.agent.voice.VoiceTts.speak(text)
    }

    // ==================== Visibility ====================

    fun canDrawOverlays(context: Context = BhavishyaApplication.instance): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    private var userHidden: Boolean
        get() = KVUtils.getBoolean(KEY_USER_HIDDEN, false)
        set(value) { KVUtils.putBoolean(KEY_USER_HIDDEN, value); refreshWanted() }

    private val _wanted = kotlinx.coroutines.flow.MutableStateFlow(false)
    /**
     * The user wants Momo over other apps (setting on, overlay allowed). Ideas uses this to offer
     * "turn it on" only when it is off.
     */
    val wanted: kotlinx.coroutines.flow.StateFlow<Boolean> = _wanted

    fun refreshWanted() {
        _wanted.value = !userHidden && canDrawOverlays()
    }

    /**
     * Inside our own app Momo is already on screen (header), so the overlay Momo stays away except
     * for things that need the user (questions, notices, listening).
     */
    @Volatile private var hiddenForOwnApp = false

    fun hideForOwnApp() {
        ThreadUtils.runOnUiThread {
            hiddenForOwnApp = true
            refreshWanted()
            syncMomo()
        }
    }

    fun showAfterOwnApp() {
        ThreadUtils.runOnUiThread {
            hiddenForOwnApp = false
            refreshWanted()
            syncMomo()
        }
    }

    /**
     * The user turned "Momo over other apps" back on. Without the overlay permission it opens
     * that setting; Momo then appears with the next task.
     */
    fun turnOnByUser(context: Context) {
        userHidden = false
        if (canDrawOverlays(context)) {
            XLog.i(TAG, "turned on from the app")
            showIdleIfAllowed()
            if (hiddenForOwnApp) {
                android.widget.Toast.makeText(context, t(R.string.notch_on_toast),
                    android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        XLog.i(TAG, "turn on: overlay permission missing")
        android.widget.Toast.makeText(context, t(R.string.notch_need_overlay),
            android.widget.Toast.LENGTH_LONG).show()
        runCatching { AppCapabilityCoordinator.openSystemSettings(context, AppRequirement.OVERLAY) }
            .onFailure { XLog.e(TAG, "overlay settings unavailable", it) }
    }

    /** App start / back from Settings. Respects the user's setting. */
    fun showIdleIfAllowed() {
        ThreadUtils.runOnUiThread {
            suspendedForSecureApp = false
            refreshWanted()
            syncMomo()
            if (!canDrawOverlays()) return@runOnUiThread
            if (pendingSafetyNotice) {
                pendingSafetyNotice = false
                val app = BhavishyaApplication.instance
                if (AppCapabilityCoordinator.accessibilityState(app) != ServiceBindingState.READY) {
                    showNotice(
                        t(R.string.notch_access_off),
                        t(R.string.notch_access_off_body),
                        listOf(NotchChip(t(R.string.common_turn_on), primary = true) {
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
     * floating window from a non-Play app as a risk, so Momo steps out completely —
     * this is a temporary safety pause, not the user's choice.
     */
    @Volatile private var suspendedForSecureApp = false
    /** A payment/banking app is in front: no Momo, no edge glow, no wake-word mic. */
    val isSuspendedForSecureApp: Boolean get() = suspendedForSecureApp
    @Volatile private var pendingSafetyNotice = false

    fun suspendForSecureApp() {
        ThreadUtils.runOnUiThread {
            if (suspendedForSecureApp && !isShowing) return@runOnUiThread
            suspendedForSecureApp = true
            EdgeGlow.hide()   // UPI/bank apps refuse to work while anything draws over them
            XLog.i(TAG, "suspended: payment app in front")
            syncMomo()
        }
    }

    /** Remember to explain the pause the next time Momo comes back. */
    fun queueSafetyNotice() {
        pendingSafetyNotice = true
    }

    /** Accessibility came back on (user left the payment app): Momo may come back. */
    fun resumeAfterSecureApp() {
        if (suspendedForSecureApp) showIdleIfAllowed()
    }

    // ==================== Agent pass-through ====================

    /**
     * Every tool runs through here. While the user is talking to Momo the mic screen covers the
     * app, so the agent waits. Screenshots: Momo and his card step out of the picture.
     */
    fun <T> passThroughFor(toolName: String, block: () -> T): T {
        waitWhileUserSpeaks("tool $toolName")
        if (toolName == "take_screenshot") site.bhavishya.agent.service.TapHighlight.hideNow()
        if (toolName != "take_screenshot") return block()
        val ducked = MomoOverlay.duck(null, screenshot = true, settle = true)
        try {
            return block()
        } finally {
            if (ducked) MomoOverlay.unduck()
        }
    }

    /**
     * Called around every gesture the agent dispatches. Only when the gesture lands on Momo or
     * his card do they briefly step aside, so the tap reaches the app underneath.
     */
    fun <T> duringGesture(gestureBounds: android.graphics.RectF?, block: () -> T): T {
        val ducked = MomoOverlay.duck(gestureBounds, screenshot = false, settle = true)
        try {
            return block()
        } finally {
            if (ducked) MomoOverlay.unduck()
        }
    }

    /**
     * Agent thread: while the user is speaking to Momo mid-task (the transparent mic screen is on
     * top of the app), hold the next step. Gives up after [STEER_WAIT_MS].
     */
    fun waitWhileUserSpeaks(reason: String) {
        if (!(steering || MomoOverlay.userBusy) || Looper.myLooper() == Looper.getMainLooper()) return
        val start = SystemClock.elapsedRealtime()
        XLog.i(TAG, "agent waits: user is talking to / holding Momo ($reason)")
        // Holding Momo or his menu counts too: a screenshot used to close the menu under the
        // user's finger, so Stop and Open chat never worked while a task ran.
        while ((steering || MomoOverlay.userBusy) && SystemClock.elapsedRealtime() - start < STEER_WAIT_MS) {
            try {
                Thread.sleep(150)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        XLog.i(TAG, "agent resumes after ${SystemClock.elapsedRealtime() - start} ms (still talking=$steering)")
    }

    /** App start: remember the app; nothing is drawn until Momo is needed. */
    fun show(application: Application, x: Int? = null, y: Int? = null) {
        appRef = application
        site.bhavishya.agent.ui.momo.MomoSounds.init(application)
        if (!KVUtils.getBoolean(KEY_V2_MIGRATED, false)) {
            // The old notch ✕ also turned it off for good; Momo v2 starts fresh for everyone.
            KVUtils.putBoolean(KEY_V2_MIGRATED, true)
            KVUtils.putBoolean(KEY_USER_HIDDEN, false)
            XLog.i(TAG, "v2 migration: cleared the old notch ✕")
        }
        wireOverlay()
        refreshWanted()
    }

    /**
     * Session-test bug (Q164): the overlay's tap / menu callbacks were wired only in [show], which nothing calls, so
     * tapping Momo and his menu's "Open chat" did nothing. Wired here, every time he is drawn (cheap and idempotent).
     */
    private fun wireOverlay() {
        if (MomoOverlay.onTap == null) MomoOverlay.onTap = { ThreadUtils.runOnUiThread { onMomoTap() } }
        if (MomoOverlay.onAction == null) MomoOverlay.onAction = { a -> ThreadUtils.runOnUiThread { onMomoAction(a) } }
        if (MomoOverlay.extraMenu == null) MomoOverlay.extraMenu = { autoReplyMenu() }
    }

    /** Kept for callers; Momo leaves by himself when nothing needs him. */
    fun hide() {
        XLog.d(TAG, "hide() ignored — Momo leaves on his own")
    }

    fun isShowing(): Boolean = isShowing

    fun ensureShowing() {
        ThreadUtils.runOnUiThread { syncMomo() }
    }

    /** For things the user must see (questions, notices): undo a throw-away. */
    private fun forceShow() {
        thrownAway = false
        ThreadUtils.runOnUiThread { syncMomo() }
    }

    /** True when Momo will show the result of the task that is ending (so the app isn't opened). */
    fun willShowResult(): Boolean = canDrawOverlays() && !userHidden && !suspendedForSecureApp

    // ==================== Task lifecycle (TaskOrchestrator) ====================

    fun setIdleState() {
        ThreadUtils.runOnUiThread { setState(State.IDLE) }
    }

    fun showTaskNotify(taskText: String, channel: Channel) {
        ThreadUtils.runOnUiThread {
            if (channel == Channel.LOCAL) {
                // Every task run from this phone is narrated, typed or spoken.
                markSpokenTask(taskText)
            } else {
                // Remote (chat-app) tasks stay silent: the phone's owner didn't start them here.
                spokenTaskText = null
            }
            val newTask = taskText != pendingTaskText || currentState !in RUNNING_STATES
            pendingTaskText = taskText
            // Typed in the app → not voice-led (no listening afterwards); said to Momo → voice-led.
            if (newTask) voiceLed = lastVoiceTask != null && taskText.contains(lastVoiceTask!!.take(40))
            if (newTask) {
                // A new task brings Momo back even if he was thrown away.
                thrownAway = false
                awayUntil = 0L
                currentAction = ""
                currentRound = 0
                resultText = ""
                endingPending = false
                currentTokenState = TokenMonitor.State.NORMAL
            }
            setState(State.TASK_NOTIFY)
            notifyCollapseRunnable?.let { mainHandler.removeCallbacks(it) }
            notifyCollapseRunnable = Runnable {
                if (currentState == State.TASK_NOTIFY) setState(State.RUNNING)
            }.also { mainHandler.postDelayed(it, TASK_NOTIFY_DURATION_MS) }
        }
    }

    fun setRunningState(round: Int, channel: Channel) {
        ThreadUtils.runOnUiThread {
            currentRound = round
            if (currentState == State.TASK_NOTIFY || currentState == State.QUESTION || currentState == State.LISTENING) return@runOnUiThread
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

    /** Short progress line: shown in Momo's bubble, and spoken when [aloud]. */
    fun showStatus(status: String, aloud: Boolean) {
        updateRunningAction(status)
        if (aloud) ThreadUtils.runOnUiThread { speakIfVoiceTask(status, endOfTask = false, step = true) }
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
            resultText = answer.trim().ifEmpty { t(R.string.notch_done) }
            site.bhavishya.agent.voice.TaskNarrator.end()
            speakIfVoiceTask(resultText, endOfTask = true)
            finish(State.SUCCESS)
        }
    }

    fun setErrorState(message: String = "") {
        ThreadUtils.runOnUiThread {
            resultText = message.trim().ifEmpty { t(R.string.notch_error) }
            site.bhavishya.agent.voice.TaskNarrator.end()
            speakIfVoiceTask(resultText, endOfTask = true)
            finish(State.ERROR)
        }
    }

    fun setCancelledState() {
        ThreadUtils.runOnUiThread {
            resultText = t(R.string.notch_stopped)
            spokenTaskText = null
            site.bhavishya.agent.voice.TaskNarrator.end()
            site.bhavishya.agent.voice.VoiceTts.stop()
            finish(State.CANCELLED)
        }
    }

    private fun finish(state: State) {
        notifyCollapseRunnable?.let { mainHandler.removeCallbacks(it) }
        releaseQuestion(null)
        SteeringQueue.clear()
        // The task "Hey Bhavishya" interrupted (or the one the user is talking about) reports its
        // end while the mic is already open: keep listening, just remember where to go back.
        if (currentState == State.LISTENING && (steering || SystemClock.elapsedRealtime() - wakeInterruptAt < 15_000)) {
            stateBeforeListening = state
            XLog.i(TAG, "finish($state) while listening: kept listening")
            return
        }
        endingPending = state != State.CANCELLED
        resultAt = SystemClock.elapsedRealtime()
        setState(state)
        afterTaskEnded(state)
    }

    // ==================== After a task: what's next (Q90, Q91) ====================

    private fun afterTaskEnded(state: State) {
        val urgent = urgentTask
        if (urgent != null && state == State.CANCELLED) {
            // The running task stopped for an urgent one: start it now.
            urgentTask = null
            XLog.i(TAG, "urgent task now: $urgent (paused: ${pausedTask?.take(40)})")
            runWhenIdle(urgent, delayMs = 500)
            return
        }
        if (queuedTasks.isNotEmpty() && state != State.CANCELLED) {
            val next = queuedTasks.removeFirst()
            MomoOverlay.setNext(queuedTasks.firstOrNull()?.let { t(R.string.momo_next, it.oneLine().take(40)) })
            XLog.i(TAG, "queued task now: $next")
            runWhenIdle(next, delayMs = 1_800)
            return
        }
        if (state == State.CANCELLED) { queuedTasks.clear(); MomoOverlay.setNext(null) }
        val paused = pausedTask
        if (paused != null && state != State.CANCELLED) {
            pausedTask = null
            mainHandler.postDelayed({
                showNotice(t(R.string.momo_resume_q, paused.oneLine().take(50)), "", listOf(
                    NotchChip(t(R.string.momo_resume_yes), primary = true) {
                        runWhenIdle(t(R.string.momo_resume_task, paused), delayMs = 300)
                    },
                    NotchChip(t(R.string.momo_resume_no)) {},
                ))
            }, 1_800)
            return
        }
        // Q123: the mic stays open after a task only when the AI ended with a real question for the user.
        // Otherwise new tasks start with "Hey Bhavishya" or a tap — no stray listening.
        if (state == State.SUCCESS && voiceLed && resultIsQuestion() && canDrawOverlays() && !suspendedForSecureApp && !chatScreenVisible) {
            listenAfterSpeech(followUpMode = true) { currentState == State.SUCCESS }
        }
    }

    /** Starts [task] as soon as the previous one has fully stopped. */
    private fun runWhenIdle(task: String, delayMs: Long) {
        val vm = BhavishyaApplication.appViewModelInstance
        val started = SystemClock.elapsedRealtime()
        val go = object : Runnable {
            override fun run() {
                if (vm.isTaskRunning() && SystemClock.elapsedRealtime() - started < WAKE_STOP_WAIT_MS) {
                    mainHandler.postDelayed(this, 150); return
                }
                pendingTaskText = task
                currentAction = ""
                resultText = ""
                dispatchVoiceTask(task)
            }
        }
        mainHandler.postDelayed(go, delayMs)
    }

    /**
     * Opens the mic once Bhavishya has finished speaking (so he doesn't hear himself), while
     * [stillWanted] holds. [followUpMode]: the after-task conversation (ends on bye / silence).
     */
    private fun listenAfterSpeech(followUpMode: Boolean = false, stillWanted: () -> Boolean) {
        val begun = SystemClock.elapsedRealtime()
        val tick = object : Runnable {
            override fun run() {
                if (!stillWanted()) return
                val speaking = runCatching { site.bhavishya.agent.voice.VoiceTts.isSpeaking() }.getOrDefault(false)
                val waited = SystemClock.elapsedRealtime() - begun
                if ((speaking || waited < 700) && waited < 30_000) { mainHandler.postDelayed(this, 250); return }
                if (VoiceInputActivity.isOpen() || currentState == State.LISTENING) return
                XLog.i(TAG, "listening again (followUp=$followUpMode)")
                followUp = followUpMode
                voiceIntoNewChat = false
                startVoice()
            }
        }
        mainHandler.postDelayed(tick, 400)
    }

    // ==================== Questions from the agent (ask_user tool) ====================

    /**
     * Shows [question] with [options] on Momo's card and blocks the calling (agent) thread
     * until the user taps an option, speaks an answer, stops the task or [timeoutMs] passes.
     * Returns the answer, or null when nobody answered. Throws InterruptedException when the
     * task is cancelled.
     */
    fun askBlocking(question: String, options: List<String>, timeoutMs: Long, kind: String = ""): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        // Outside the app the question needs the overlay; inside the app the chat shows it inline (Q210).
        if (!canDrawOverlays() && !site.bhavishya.agent.AppCapabilityCoordinator.appInFront()) return null
        val latch = CountDownLatch(1)
        questionLatch?.countDown()
        questionAnswer = null
        questionLatch = latch
        ThreadUtils.runOnUiThread {
            questionText = question.trim()
            questionKind = kind.trim().lowercase()
            questionOptions = options.map { it.trim() }.filter { it.isNotEmpty() }.take(3)
                .ifEmpty { if (questionKind == KIND_PAYMENT) PAYMENT_OPTIONS else emptyList() }
            site.bhavishya.agent.voice.TaskNarrator.pause()
            speakIfVoiceTask(questionText, endOfTask = false)
            thrownAway = false
            _question.value = PendingQuestion(questionText, questionOptions, questionKind)
            setState(State.QUESTION)
            XLog.i(TAG, "askBlocking: kind='$questionKind' options=${questionOptions.size}")
            site.bhavishya.agent.utils.SessionTrace.event("momo_question", "text" to questionText, "options" to questionOptions, "kind" to questionKind)
            // Q113: a task you started by voice gets its answer by voice too — the mic opens after
            // the question is read out (tapping an option still works).
            if (voiceLed && questionKind != KIND_PAYMENT) listenAfterSpeech { currentState == State.QUESTION && questionLatch === latch }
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
                if (questionLatch == null) _question.value = null
                if (currentState == State.QUESTION) {
                    currentAction = questionAnswer?.let { t(R.string.notch_got_it, chipLabel(it)) } ?: t(R.string.notch_continuing)
                    setState(State.RUNNING)
                }
            }
        }
        return questionAnswer
    }

    /** The chat screen's inline options (Q113). */
    fun answerFromApp(answer: String) = ThreadUtils.runOnUiThread {
        if (currentState == State.LISTENING) VoiceInputActivity.cancelListening()
        answerQuestion(answer)
    }

    private fun answerQuestion(answer: String) {
        val latch = questionLatch ?: return
        _question.value = null
        questionAnswer = answer
        currentAction = t(R.string.notch_got_it, chipLabel(answer))
        XLog.i(TAG, "answerQuestion: '$answer'")
        site.bhavishya.agent.utils.SessionTrace.event("you_answered", "answer" to answer)
        setState(State.RUNNING)
        latch.countDown()
    }

    private fun releaseQuestion(answer: String?) {
        val latch = questionLatch ?: return
        _question.value = null
        questionAnswer = answer
        latch.countDown()
    }

    // ==================== Notices (permissions, safety) ====================

    /**
     * Shows something the user must know or act on, with action buttons, on Momo's card.
     * Used for permission asks and safety notices instead of sending the user to the app.
     */
    fun showNotice(title: String, body: String = "", chips: List<NotchChip> = emptyList()) {
        ThreadUtils.runOnUiThread {
            noticeTitle = title
            noticeBody = body
            noticeChips = chips
            noticeIsPeek = false
            sentInfo = null
            mainHandler.removeCallbacks(peekEnd)
            thrownAway = false
            XLog.i(TAG, "showNotice: '$title' chips=${chips.size}")
            setState(State.NOTICE)
        }
    }

    /**
     * Momo peeks out for a moment (auto-reply sent / ended). Only when nothing else is going on,
     * and only where he's allowed (not thrown away, not inside our app, setting on).
     */
    fun peek(text: String) {
        ThreadUtils.runOnUiThread {
            if (currentState != State.IDLE && currentState !in DONE_STATES) {
                XLog.d(TAG, "peek skipped (state=$currentState): $text")
                return@runOnUiThread
            }
            XLog.i(TAG, "peek: $text")
            sentInfo = null
            noticeTitle = text
            noticeBody = ""
            noticeChips = emptyList()
            noticeIsPeek = true
            setState(State.NOTICE)
            mainHandler.removeCallbacks(peekEnd)
            mainHandler.postDelayed(peekEnd, PEEK_MS)
        }
    }

    /**
     * Auto-reply sent: Momo peeks with the message as the app's own bubble ("To: Mom"), with the
     * real app icon read from the phone (Q74, Q106).
     */
    fun peekSent(packageName: String, contact: String, reply: String) {
        ThreadUtils.runOnUiThread {
            if (currentState != State.IDLE && currentState !in DONE_STATES) {
                XLog.d(TAG, "sent peek skipped (state=$currentState)")
                return@runOnUiThread
            }
            sentInfo = MomoCard.Sent(packageName, contact)
            noticeTitle = reply
            noticeBody = ""
            noticeChips = emptyList()
            noticeIsPeek = true
            setState(State.NOTICE)
            mainHandler.removeCallbacks(peekEnd)
            mainHandler.postDelayed(peekEnd, PEEK_MS + 1_000L)
        }
    }

    private val peekEnd = Runnable {
        if (currentState == State.NOTICE && noticeIsPeek) setState(State.IDLE)
    }

    /** An urgent message the auto-reply left for the user: Momo comes out with an Open button. */
    fun urgentNotice(title: String, body: String, open: Runnable) {
        showNotice(title, body, listOf(NotchChip(t(R.string.ar_open), primary = true) { open.run() }))
        site.bhavishya.agent.ui.momo.MomoSounds.playOver(site.bhavishya.agent.ui.momo.MomoSound.Alarm)
    }

    /** Opens the auto-reply people picker in the app. */
    private fun openAutoReplySetup() {
        try {
            val ctx = BhavishyaApplication.instance
            ctx.startActivity(Intent(ctx, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_OPEN_AUTO_REPLY, true)
            })
        } catch (e: Exception) {
            XLog.e(TAG, "openAutoReplySetup failed", e)
        }
    }

    /** Auto-reply items for Momo's long-press menu. */
    private fun autoReplyMenu(): List<MomoChip> {
        val arm = site.bhavishya.agent.service.AutoReplyManager.getInstance()
        val names = arm.monitoredTargets.map { it.displayName }
        val on = arm.isEnabled && names.isNotEmpty()
        return buildList {
            add(MomoChip(if (on) t(R.string.ar_menu_on, names.take(2).joinToString(", ")) else t(R.string.ar_menu_setup)) {
                openAutoReplySetup()
            })
            if (on) add(MomoChip(t(R.string.ar_menu_pause)) {
                arm.stopAll()
                peek(t(R.string.ar_paused))
            })
        }
    }

    // ==================== Tap and menu on Momo ====================

    private fun onMomoTap() {
        XLog.i(TAG, "Momo tapped in state=$currentState")
        site.bhavishya.agent.utils.SessionTrace.event("you_tapped_momo", "state" to currentState.name)
        when (currentState) {
            State.LISTENING -> VoiceInputActivity.finishSpeaking()
            State.QUESTION -> startVoice() // answer by voice
            // Q164: a tap is exactly "Hey Bhavishya" — glow, chime, big Momo, mic; mid-task it stops the task and listens.
            State.TASK_NOTIFY, State.RUNNING, State.STARTING -> wakeByTap()
            State.IDLE, State.NOTICE, State.SUCCESS, State.ERROR, State.CANCELLED -> {
                if (suspendedForSecureApp) return
                voiceIntoNewChat = false
                recallResult = resultText.isNotBlank() && SystemClock.elapsedRealtime() - resultAt < RECALL_MS &&
                    currentState != State.NOTICE
                wakeByTap()
            }
        }
    }

    /** The wake-word pipeline, started by a tap on Momo (Q164). */
    private fun wakeByTap() {
        val app = appRef ?: BhavishyaApplication.instance
        EdgeGlow.show(app, EdgeGlow.Mode.DETECTED)
        val r = runCatching { startVoiceByWakeWord() }.getOrDefault(MicResult.FAILED)
        site.bhavishya.agent.utils.SessionTrace.event("tap_wake", "result" to r.name)
        if (r != MicResult.STARTED) EdgeGlow.hide()
    }

    /** Tap while a task runs: listen, then hand the words to the agent (or stop on "ruko"). */
    private fun startSteering() {
        if (!BhavishyaApplication.appViewModelInstance.isTaskRunning()) {
            startVoice()
            return
        }
        XLog.i(TAG, "steer: listening mid-task")
        steering = true
        startVoice()
    }

    private fun steer(spoken: String) {
        val lower = spoken.lowercase().trim().trimEnd('.', '!', '।')
        val isStop = lower.split(Regex("\\s+")).size <= 3 && STOP_WORDS.any { lower == it || lower.startsWith("$it ") || lower.endsWith(" $it") }
        if (isStop) {
            XLog.i(TAG, "steer: '$spoken' → stop")
            stopTask()
            return
        }
        // Related / unrelated / urgent is decided by meaning (any language). The agent keeps
        // waiting while we decide (steering stays on, max a few seconds).
        steering = true
        currentAction = t(R.string.notch_got_it, spoken.oneLine().take(40))
        setState(State.RUNNING)
        val runningTask = pendingTaskText
        Thread({
            val kind = MidTaskRouter.classify(runningTask, spoken)
            mainHandler.post {
                steering = false
                route(kind, spoken)
            }
        }, "momo-midtask").start()
    }

    private fun route(kind: MidTaskRouter.Kind, spoken: String) {
        site.bhavishya.agent.utils.SessionTrace.event("you_said_mid_task", "words" to spoken, "understood_as" to kind.name)
        XLog.i(TAG, "mid-task '$spoken' → $kind")
        val running = BhavishyaApplication.appViewModelInstance.isTaskRunning()
        when {
            kind == MidTaskRouter.Kind.STOP -> stopTask()
            !running -> runWhenIdle(spoken, delayMs = 200) // finished while we decided: just do it
            kind == MidTaskRouter.Kind.RELATED -> SteeringQueue.offer(spoken)
            kind == MidTaskRouter.Kind.UNRELATED -> {
                queuedTasks.addLast(spoken)
                MomoOverlay.say(t(R.string.momo_queued_line))
                MomoOverlay.setNext(t(R.string.momo_next, queuedTasks.first().oneLine().take(40)))
            }
            kind == MidTaskRouter.Kind.URGENT -> {
                pausedTask = pendingTaskText
                urgentTask = spoken
                MomoOverlay.say(t(R.string.momo_urgent_line))
                stopTask()
            }
        }
    }

    private fun onMomoAction(a: MomoAction) {
        XLog.i(TAG, "Momo action $a in state=$currentState")
        site.bhavishya.agent.utils.SessionTrace.event("you_momo_action", "action" to a.name, "state" to currentState.name)
        when (a) {
            MomoAction.Stop -> stopTask()
            MomoAction.OpenChat -> openChat()
            MomoAction.Hide -> {
                if (currentState == State.QUESTION || (currentState == State.NOTICE && !noticeIsPeek)) {
                    // A question or a safety notice can't be thrown away: he bounces back.
                    XLog.i(TAG, "hide refused: $currentState needs the user")
                    mainHandler.postDelayed({ lastCardKey = null; syncMomo() }, 450)
                    return
                }
                thrownAway = true
                awayUntil = SystemClock.elapsedRealtime() + AWAY_MS
                if (currentState in DONE_STATES) currentState = State.IDLE
                syncMomo()
            }
            MomoAction.DragAway -> {
                if (currentState in RUNNING_STATES || currentState == State.LISTENING) stopTask()
                if (currentState == State.LISTENING) VoiceInputActivity.cancelListening()
                thrownAway = true
                awayUntil = SystemClock.elapsedRealtime() + AWAY_MS
                if (currentState in DONE_STATES || currentState == State.NOTICE) currentState = State.IDLE
                syncMomo()
                // Back to resting after the away time, even if nothing else happens.
                mainHandler.postDelayed({ syncMomo() }, AWAY_MS + 1_000L)
            }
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
                showNotice(t(R.string.notch_busy), t(R.string.notch_busy_body))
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

    fun isListening(): Boolean = currentState == State.LISTENING

    /**
     * The accessibility shortcut button: Momo comes out with the mic open — a new task, or
     * talking to him about the running one. Main thread or any thread.
     */
    fun startVoiceFromShortcut() {
        ThreadUtils.runOnUiThread {
            if (!canDrawOverlays() || suspendedForSecureApp) {
                XLog.i(TAG, "shortcut: Momo can't come out (overlay=${canDrawOverlays()} secure=$suspendedForSecureApp)")
                return@runOnUiThread
            }
            if (isListening()) { VoiceInputActivity.finishSpeaking(); return@runOnUiThread }
            voiceIntoNewChat = false
            followUp = false
            forceShow()
            when {
                questionLatch != null -> startVoice()
                BhavishyaApplication.appViewModelInstance.isTaskRunning() -> startSteering()
                else -> startVoice()
            }
        }
    }

    /** Shake to talk: the same mic as the island's button. Main thread. */
    fun startVoiceByShake(): MicResult {
        if (!canDrawOverlays()) return MicResult.NO_OVERLAY
        if (suspendedForSecureApp) return MicResult.BLOCKED
        if (isListening() && VoiceInputActivity.isOpen()) return MicResult.STARTED
        // Only an agent question may be answered while a task runs.
        if (questionLatch == null && (BhavishyaApplication.appViewModelInstance.isTaskRunning() ||
                currentState in RUNNING_STATES)) return MicResult.BUSY
        voiceIntoNewChat = false
        userHidden = false
        startVoice()
        return if (isListening()) MicResult.STARTED else MicResult.FAILED
    }

    /** Same as tapping the mic again: stop and use what was heard. */
    fun stopVoiceByShake(): MicResult {
        if (!isListening()) return MicResult.STOPPED
        // If the mic screen never came up, only the island's state needs clearing.
        if (VoiceInputActivity.isOpen()) VoiceInputActivity.finishSpeaking() else onVoiceCancelled()
        return MicResult.STOPPED
    }

    private fun startVoice() {
        site.bhavishya.agent.voice.VoiceTts.stop()
        val app = appRef ?: BhavishyaApplication.instance
        if (currentState != State.LISTENING) stateBeforeListening = currentState
        listeningText = ""
        thrownAway = false
        awayUntil = 0L
        setState(State.LISTENING)
        try {
            app.startActivity(Intent(app, VoiceInputActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            })
        } catch (e: Exception) {
            XLog.e(TAG, "startVoice failed", e)
            onVoiceError(t(R.string.notch_mic_fail))
            return
        }
        mainHandler.removeCallbacks(micWatchdog)
        mainHandler.postDelayed(micWatchdog, MIC_OPEN_TIMEOUT_MS)
    }

    private const val MIC_OPEN_TIMEOUT_MS = 3_000L

    /**
     * Android may refuse to open the mic screen without saying so (background start limits).
     * Then Momo stayed "listening" forever and the wake word never listened again.
     */
    private val micWatchdog = Runnable {
        if (currentState == State.LISTENING && !VoiceInputActivity.isOpen()) {
            XLog.w(TAG, "mic screen never opened: giving up listening")
            if (followUp) { followUp = false; steering = false; setState(State.IDLE); return@Runnable }
            onVoiceCancelled()
        }
    }

    fun onVoiceReady() = ThreadUtils.runOnUiThread {
        listeningText = ""
        if (currentState == State.LISTENING) refresh()
        // Q123: after a task the mic waits only 3 s for you to start talking, then closes.
        mainHandler.removeCallbacks(followUpSilence)
        if (followUp) mainHandler.postDelayed(followUpSilence, FOLLOW_UP_SILENCE_MS)
    }

    private const val FOLLOW_UP_SILENCE_MS = 3_000L
    private val followUpSilence = Runnable {
        if (followUp && currentState == State.LISTENING && listeningText.isBlank()) {
            XLog.i(TAG, "follow-up: 3 s of silence, closing the mic")
            VoiceInputActivity.cancelListening()
        }
    }

    fun onVoicePartial(text: String) = ThreadUtils.runOnUiThread {
        listeningText = text
        if (text.isNotBlank()) mainHandler.removeCallbacks(followUpSilence)
        if (currentState == State.LISTENING) site.bhavishya.agent.ui.momo.MomoOverlay.liveText(text.oneLine())
    }

    /** Mic loudness 0..1 — Momo swells a little with the voice so the user sees they're heard. */
    fun onVoiceLevel(level: Float) = ThreadUtils.runOnUiThread {
        if (currentState != State.LISTENING) return@runOnUiThread
        site.bhavishya.agent.ui.momo.MomoOverlay.voiceLevel(level)
    }

    fun onVoiceResult(text: String) = ThreadUtils.runOnUiThread {
        recallResult = false
        val spoken = text.trim()
        if (spoken.isEmpty()) {
            onVoiceError(t(R.string.notch_not_heard))
            return@runOnUiThread
        }
        site.bhavishya.agent.ui.momo.MomoSounds.playOver(site.bhavishya.agent.ui.momo.MomoSound.ListenOff)
        if (followUp) {
            followUp = false
            if (BYE_WORDS.matches(spoken.trim())) {
                XLog.i(TAG, "follow-up: '$spoken' → bye")
                voiceLed = false
                setState(State.IDLE)
                MomoOverlay.sayBye(t(R.string.momo_bye_line))
                return@runOnUiThread
            }
            XLog.i(TAG, "follow-up: next thing '$spoken'")
        }
        // Talking to Momo while a task runs: a new instruction for the agent (or "ruko").
        if (steering) {
            steering = false
            if (BhavishyaApplication.appViewModelInstance.isTaskRunning()) {
                steer(spoken)
                return@runOnUiThread
            }
            XLog.i(TAG, "steer: the task ended while listening; treating '$spoken' as a new task")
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
        setState(State.STARTING)
        // Let the transparent mic screen close before the agent looks at the display.
        mainHandler.postDelayed({ submitVoiceTask(spoken) }, VOICE_SUBMIT_DELAY_MS)
    }

    fun onVoiceError(message: String) = ThreadUtils.runOnUiThread {
        voiceIntoNewChat = false
        recallResult = false
        if (followUp) {
            // Silence after a task = the conversation is over; he just goes to rest.
            followUp = false
            XLog.i(TAG, "follow-up ended ($message)")
            if (currentState == State.LISTENING) setState(State.IDLE)
            return@runOnUiThread
        }
        if (steering) {
            steering = false
            XLog.i(TAG, "steer: mic error '$message', task keeps going")
            if (currentState == State.LISTENING) setState(State.RUNNING)
            return@runOnUiThread
        }
        if (questionLatch != null && stateBeforeListening == State.QUESTION) {
            setState(State.QUESTION)
            return@runOnUiThread
        }
        if (message == VOICE_ERROR_NO_MIC) {
            showNotice(t(R.string.notch_mic_off), t(R.string.notch_mic_off_body),
                listOf(NotchChip(t(R.string.notch_mic_allow), primary = true) {
                    AppCapabilityCoordinator.openSystemSettings(BhavishyaApplication.instance, AppRequirement.MICROPHONE)
                }))
            return@runOnUiThread
        }
        resultText = message
        endingPending = true
        setState(State.ERROR)
    }

    fun onVoiceCancelled() = ThreadUtils.runOnUiThread {
        voiceIntoNewChat = false
        recallResult = false
        if (followUp) {
            followUp = false
            if (currentState == State.LISTENING) setState(State.IDLE)
            return@runOnUiThread
        }
        val wasSteering = steering
        steering = false
        if (currentState != State.LISTENING) return@runOnUiThread
        val back = when {
            wasSteering -> State.RUNNING
            else -> stateBeforeListening.takeIf { it != State.LISTENING } ?: State.IDLE
        }
        // A finished task's answer was already shown; don't bring its card back.
        if (back in DONE_STATES) { setState(State.IDLE); return@runOnUiThread }
        setState(back)
    }

    private fun submitVoiceTask(task: String) {
        val app = BhavishyaApplication.instance
        val vm = BhavishyaApplication.appViewModelInstance
        if (vm.isTaskRunning()) {
            voiceIntoNewChat = false
            onVoiceError(t(R.string.notch_already))
            return
        }
        if (AppCapabilityCoordinator.accessibilityState(app) != ServiceBindingState.READY) {
            waitForAccessibilityThen(task)
            return
        }
        dispatchVoiceTask(task)
    }

    private fun dispatchVoiceTask(task: String) {
        XLog.i(TAG, "voice task: $task, responseStyle=${ResponseStyle.SPOKEN}")
        setState(State.STARTING)
        markSpokenTask(task)
        voiceLed = true
        lastVoiceTask = task
        site.bhavishya.agent.voice.VoiceTts.speakStep(site.bhavishya.agent.voice.TaskNarrator.ack())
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
                BhavishyaApplication.appViewModelInstance.startTask(
                    task, "voice_${System.currentTimeMillis()}", responseStyle = ResponseStyle.SPOKEN,
                ) { event ->
                    if (event is site.bhavishya.agent.TaskEvent.Failed) setErrorState(event.error)
                }
            }
        } catch (e: Exception) {
            XLog.e(TAG, "dispatchVoiceTask failed", e)
            setErrorState(t(R.string.notch_start_fail))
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
                        .putExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_SPOKEN, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
        } catch (e: Exception) {
            XLog.e(TAG, "dispatchToNewChat failed", e)
            setErrorState(t(R.string.notch_start_fail))
        }
    }

    /** Asks for Accessibility in the island and starts the spoken task the moment it's on. */
    private fun waitForAccessibilityThen(task: String) {
        val app = BhavishyaApplication.instance
        pendingVoiceTask = task
        showNotice(
            t(R.string.notch_access_needed),
            t(R.string.notch_access_needed_body, task.oneLine().take(60)),
            listOf(
                NotchChip(t(R.string.common_turn_on), primary = true) {
                    AppCapabilityCoordinator.openSystemSettings(app, AppRequirement.ACCESSIBILITY)
                },
                NotchChip(t(R.string.common_cancel)) {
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
                    setErrorState(t(R.string.notch_access_still_off))
                }
            }
        }
        mainHandler.postDelayed(poll, 700)
    }

    /**
     * "Hey Bhavishya": the user wants Bhavishya's attention NOW. Stops any speech; if a task is running
     * (or stuck) and isn't waiting for an answer, stops it first, then opens the mic for the next command.
     * An agent question still gets answered by voice. Main thread.
     */
    fun startVoiceByWakeWord(): MicResult {
        site.bhavishya.agent.voice.VoiceTts.stop()
        // Q125: inside our own app "Hey Bhavishya" opens the chat's own mic (no overlay Momo in the app).
        if (hiddenForOwnApp && questionLatch == null) {
            if (BhavishyaApplication.appViewModelInstance.isTaskRunning()) stopTask()
            EdgeGlow.hide()
            _chatMic.value = true
            if (!chatScreenVisible) openChat()
            XLog.i(TAG, "wake word inside the app → chat mic")
            return MicResult.STARTED
        }
        if (!canDrawOverlays()) return MicResult.NO_OVERLAY
        if (suspendedForSecureApp) return MicResult.BLOCKED
        if (isListening() && VoiceInputActivity.isOpen()) return MicResult.STARTED
        val vm = BhavishyaApplication.appViewModelInstance
        val busy = questionLatch == null && (vm.isTaskRunning() || currentState in RUNNING_STATES)
        if (!busy) return startVoiceByShake()
        XLog.i(TAG, "wake word during a task (state=$currentState): stopping it, then listening")
        userHidden = false
        stopTask()
        EdgeGlow.show(appRef ?: BhavishyaApplication.instance, EdgeGlow.Mode.PROCESSING)
        val started = SystemClock.elapsedRealtime()
        val waitForStop = object : Runnable {
            override fun run() {
                val stopped = !vm.isTaskRunning()
                val waited = SystemClock.elapsedRealtime() - started
                if (!stopped && waited < WAKE_STOP_WAIT_MS) { mainHandler.postDelayed(this, 120); return }
                if (!stopped) {
                    XLog.w(TAG, "wake word: task did not stop in ${waited}ms")
                    EdgeGlow.hide()
                    resultText = t(R.string.notch_stop_fail)
                    endingPending = true
                    setState(State.ERROR)
                    return
                }
                XLog.i(TAG, "wake word: task stopped after ${waited}ms, listening")
                pendingVoiceTask = null
                if (currentState in RUNNING_STATES) currentState = State.CANCELLED
                voiceIntoNewChat = false
                wakeInterruptAt = SystemClock.elapsedRealtime()
                startVoice()
            }
        }
        mainHandler.post(waitForStop)
        return MicResult.STARTED
    }

    // ==================== Showing it through Momo ====================

    private val RUNNING_STATES = setOf(State.TASK_NOTIFY, State.RUNNING, State.STARTING, State.QUESTION)
    private val DONE_STATES = setOf(State.SUCCESS, State.ERROR, State.CANCELLED)

    private fun setState(state: State) {
        if (state != currentState) {
            XLog.d(TAG, "setState: $currentState → $state")
            site.bhavishya.agent.utils.SessionTrace.event("momo_state", "from" to currentState.name, "to" to state.name,
                "action" to currentAction, "result" to if (state in DONE_STATES) resultText else null)
        }
        currentState = state
        syncEdgeGlow()
        refresh()
    }

    /**
     * Siri-style edge glow follows the mic, whatever opened it (shake, Momo, "Hey Bhavishya",
     * launcher shortcut): on while listening, softer while the spoken task runs, gone when it's done.
     */
    private fun syncEdgeGlow() {
        val app = appRef ?: BhavishyaApplication.instance
        when {
            currentState == State.LISTENING -> EdgeGlow.show(app, EdgeGlow.Mode.LISTENING)
            currentState in RUNNING_STATES && EdgeGlow.isShowing -> EdgeGlow.setMode(EdgeGlow.Mode.PROCESSING)
            else -> EdgeGlow.hide()
        }
    }

    private fun refresh() {
        syncMomo()
    }

    /** Everything the user sees: Momo's phase, progress line and card. Main thread. */
    private fun syncMomo() {
        if (Looper.myLooper() != Looper.getMainLooper()) { mainHandler.post { syncMomo() }; return }
        wireOverlay()
        val app = appRef ?: BhavishyaApplication.instance
        val s = currentState
        val needsYou = s == State.QUESTION || (s == State.NOTICE && !noticeIsPeek) || s == State.LISTENING
        MomoOverlay.autoReplyOn = runCatching {
            val arm = site.bhavishya.agent.service.AutoReplyManager.getInstance()
            arm.isEnabled && arm.monitoredTargets.isNotEmpty()
        }.getOrDefault(false)
        // In the chat screen the question shows inline (Q113), so Momo's card isn't needed there.
        val appShowsIt = chatScreenVisible && (s == State.QUESTION || (s == State.LISTENING && stateBeforeListening == State.QUESTION))
        // v4 bug: inside our own app there is never a second Momo — the app's own Momo is there. Only a question or
        // a safety notice that the current screen can't show (e.g. Settings) still comes up.
        val allowed = canDrawOverlays() && !suspendedForSecureApp && !appShowsIt && if (hiddenForOwnApp) {
            !chatScreenVisible && (s == State.QUESTION || (s == State.NOTICE && !noticeIsPeek))
        } else {
            needsYou || (!userHidden && !thrownAway)
        }
        var phase = when (s) {
            State.TASK_NOTIFY, State.STARTING -> MomoOverlay.Phase.Starting
            State.RUNNING -> MomoOverlay.Phase.Working
            State.QUESTION -> if (questionKind == KIND_PAYMENT) MomoOverlay.Phase.Paying else MomoOverlay.Phase.Asking
            State.LISTENING -> MomoOverlay.Phase.Listening
            State.NOTICE -> MomoOverlay.Phase.Notice
            State.SUCCESS -> MomoOverlay.Phase.Done
            State.ERROR -> MomoOverlay.Phase.Error
            State.CANCELLED -> MomoOverlay.Phase.Stopped
            State.IDLE -> MomoOverlay.Phase.Off
        }
        // An ending is shown once; after he has said bye, later refreshes don't bring him back.
        if (s in DONE_STATES && !endingPending && !MomoOverlay.isAwake) phase = MomoOverlay.Phase.Off
        if (s in DONE_STATES && endingPending && allowed) endingPending = false

        val card = if (allowed && phase != MomoOverlay.Phase.Off) cardFor(s) else null
        val key = card?.let { "$s|${it.kind}|${it.text}|${it.chips.joinToString { c -> c.label }}" }
        if (key != lastCardKey) {
            lastCardKey = key
            site.bhavishya.agent.utils.SessionTrace.event("momo_card", "kind" to card?.kind?.name, "text" to card?.text?.toString(),
                "chips" to card?.chips?.map { it.label }, "shown" to (card != null))
            MomoOverlay.showCard(app, card)
        }
        // Resting: when nothing is going on he stays on screen, small and dim (setting on).
        val rest = canDrawOverlays() && !suspendedForSecureApp && !userHidden && !hiddenForOwnApp &&
            SystemClock.elapsedRealtime() >= awayUntil
        MomoOverlay.sync(app, phase, if (s == State.RUNNING) currentAction else "", allowed, rest)
        isShowing = allowed && phase != MomoOverlay.Phase.Off
    }

    private fun cardFor(s: State): MomoCard? = when (s) {
        State.QUESTION -> {
            val pay = questionKind == KIND_PAYMENT
            val text: CharSequence = if (pay) {
                // Momo's payment card: stays on the pay page; the user taps Pay themselves.
                android.text.TextUtils.concat(
                    site.bhavishya.agent.utils.MarkdownLite.spanned(questionText),
                    "\n\n" + t(R.string.notch_pay_safety, site.bhavishya.agent.ui.momo.MomoType.mascotName()) +
                        " " + t(R.string.notch_pay_sub),
                )
            } else {
                site.bhavishya.agent.utils.MarkdownLite.spanned(questionText)
            }
            MomoCard(
                text = text,
                chips = questionOptions.mapIndexed { i, option ->
                    MomoChip(chipLabel(option), primary = i == 0) { answerQuestion(option) }
                },
                hint = t(R.string.notch_mic_answer),
                kind = if (pay) MomoCard.Kind.Payment else MomoCard.Kind.Question,
            )
        }
        State.NOTICE -> if (sentInfo != null) MomoCard(text = noticeTitle, kind = MomoCard.Kind.Sent, sent = sentInfo) else MomoCard(
            text = listOf(noticeTitle, noticeBody).filter { it.isNotBlank() }.joinToString("\n"),
            chips = noticeChips.map { chip ->
                MomoChip(chip.label, chip.primary) {
                    chip.onTap()
                    // The notice is handled; Momo can go (unless the tap started something new).
                    if (currentState == State.NOTICE) setState(State.IDLE)
                }
            },
            kind = MomoCard.Kind.Notice,
        )
        // Q122: one short line ("Ho gaya: alarm 7 baje"); the full answer is one tap away in the chat.
        // Q166: the line plus up to 5 list rows; "Open chat" always there.
        State.SUCCESS -> MomoCard(
            text = site.bhavishya.agent.utils.SpokenBrief.cardText(resultText),
            openChat = true,
            hint = if (resultIsQuestion()) t(R.string.notch_mic_reply) else "",
            kind = MomoCard.Kind.Answer,
        )
        State.ERROR -> MomoCard(
            text = site.bhavishya.agent.utils.SpokenBrief.cardLine(resultText),
            openChat = true,
            kind = MomoCard.Kind.Error,
        )
        State.LISTENING -> when {
            // Answering a question: keep it (and its options) on screen while he listens.
            stateBeforeListening == State.QUESTION && questionLatch != null -> cardFor(State.QUESTION)?.copy(hint = t(R.string.momo_listen_hint_q))
            // Conversation follow-up: the answer stays readable while he listens (Q91).
            // Q122: tapping the tucked Momo shows the last result again while he listens.
            (followUp || recallResult) && resultText.isNotBlank() -> MomoCard(
                text = site.bhavishya.agent.utils.SpokenBrief.cardText(resultText),
                openChat = true,
                hint = t(R.string.momo_listen_hint_more),
                kind = MomoCard.Kind.Answer,
            )
            else -> null
        }
        else -> null
    }

    // ==================== Interaction ====================

    private fun stopTask() {
        try {
            pendingVoiceTask = null
            onStopTask.invoke()
            BhavishyaApplication.appViewModelInstance.stopTask()
            releaseQuestion(null)
            SteeringQueue.clear()
        } catch (e: Exception) {
            XLog.e(TAG, "stopTask failed", e)
        }
        currentAction = t(R.string.notch_stopping)
        if (currentState == State.QUESTION || currentState == State.STARTING) {
            setState(State.RUNNING)
        } else {
            refresh()
        }
    }

    /** Settings: "Momo over other apps" off. Questions and notices still reach the user. */
    fun dismissByUser() {
        ThreadUtils.runOnUiThread {
            if (currentState == State.QUESTION) releaseQuestion(null)
            pendingVoiceTask = null
            userHidden = true
            if (currentState !in RUNNING_STATES) currentState = State.IDLE
            XLog.i(TAG, "Momo over other apps: off")
            syncMomo()
        }
    }

    /**
     * v4 bug: "Open chat" did nothing on some phones. Starting a screen from the background is blocked unless the
     * caller is privileged, so the accessibility service (allowed to) starts it; the app context is the fallback.
     */
    private fun openChat() {
        val app = BhavishyaApplication.instance
        val intent = Intent(app, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        val service = site.bhavishya.agent.service.BhavishyaAccessibilityService.getInstance()
        val opened = runCatching { (service ?: app).startActivity(intent) }.onFailure { XLog.w(TAG, "openChat via ${if (service != null) "service" else "app"} failed: ${it.message}") }.isSuccess
        if (!opened && service != null) runCatching { app.startActivity(intent) }.onFailure { XLog.e(TAG, "openChat failed", it) }
        // The card has done its job once the chat is open.
        if (currentState in DONE_STATES) mainHandler.postDelayed({ MomoOverlay.tuck() }, 300)
    }

    // ==================== Utils ====================

    /**
     * The agent ended its turn with a question the user must answer (e.g. a choice) — not a polite
     * "anything else?" (Q123: those never keep the mic open).
     */
    private fun resultIsQuestion(): Boolean {
        val last = resultText.trimEnd()
        if (!last.endsWith("?")) return false
        val tail = last.substringAfterLast('\n').split(Regex("(?<=[.!।])\\s+")).lastOrNull().orEmpty()
        return !POLITE_OFFER.containsMatchIn(tail)
    }

    private val POLITE_OFFER = Regex(
        "(anything else|something else|can i help|help you with|kuch aur|aur kuch|aur koi|koi aur|aur kya|kya aur|aur madad|aur help|कुछ और|और कुछ|और कोई|कोई और)",
        RegexOption.IGNORE_CASE,
    )

    private fun String.oneLine(): String = replace(Regex("\\s+"), " ").trim()

    /** Text in the app's language (overlay windows have no Activity to take it from). */
    private fun t(id: Int, vararg args: Any): String =
        site.bhavishya.agent.ui.momo.MomoLocale.text(appRef ?: BhavishyaApplication.instance, id, *args)

    /** Payment chips read in the app's language; the agent still gets its own words back. */
    private fun chipLabel(option: String): String = when {
        questionKind != KIND_PAYMENT -> option
        option.equals(PAYMENT_OPTIONS[0], ignoreCase = true) -> t(R.string.notch_pay_yes)
        option.equals(PAYMENT_OPTIONS[1], ignoreCase = true) -> t(R.string.common_cancel)
        else -> option
    }
}
