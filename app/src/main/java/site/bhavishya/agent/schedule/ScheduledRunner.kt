// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.schedule

import site.bhavishya.agent.R
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.ServiceBindingState
import site.bhavishya.agent.TaskEvent
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog

/**
 * Starts due tasks through the normal task pipeline, one at a time. A secure lock screen is
 * never bypassed: the run waits for the user to unlock.
 */
object ScheduledRunner {
    private const val TAG = "ScheduledRunner"
    private const val LATE_LIMIT_MS = 2 * 60 * 60_000L
    private const val BUSY_RETRY_MS = 60_000L
    private const val READY_RETRY_MS = 3_000L
    private const val READY_TRIES = 10
    private const val SCREEN_MS = 10 * 60_000L

    private val main = Handler(Looper.getMainLooper())
    private var readyTries = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var listening = false
    private var waking = false
    private var startedAt = 0L
    private const val STARTUP_MS = 8_000L

    /** The task id being run, or null. */
    @Volatile var runningId: Int? = null
        private set

    private val retry = Runnable { drain() }

    fun init(context: Context) {
        if (listening) return
        listening = true
        startedAt = SystemClock.elapsedRealtime()
        ContextCompat.registerReceiver(
            context.applicationContext,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) = later(1_000)
            },
            IntentFilter(Intent.ACTION_USER_PRESENT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        Schedules.rearmAll()
        later(READY_RETRY_MS)
    }

    fun enqueue(run: PendingRun) {
        Schedules.putPending(run)
        later(0)
    }

    /** The user tapped "Run now". */
    fun runByUser(id: Int) {
        val now = System.currentTimeMillis()
        val run = Schedules.pending().firstOrNull { it.id == id }
            ?: Schedules.list().firstOrNull { it.id == id }?.let { PendingRun(it.id, it.prompt, now) }
            ?: return
        readyTries = 0
        enqueue(run.copy(dueAt = now, needsTap = false))
    }

    private fun later(delayMs: Long) {
        main.removeCallbacks(retry)
        // A cold start (the alarm woke the app) needs a moment to restore sign-in and the agent.
        main.postDelayed(retry, maxOf(delayMs, startedAt + STARTUP_MS - SystemClock.elapsedRealtime()))
    }

    private fun drain() {
        val app = BhavishyaApplication.instance
        val vm = BhavishyaApplication.appViewModelInstance
        if (waking) return
        runningId?.let {
            // Safety net if a run ended without telling us.
            if (vm.isTaskRunning() || site.bhavishya.agent.autoskill.SkillRunner.isRunning) { later(BUSY_RETRY_MS); return }
            finish()
        }
        val run = Schedules.pending().filterNot { it.needsTap }.minByOrNull { it.dueAt } ?: return
        if (System.currentTimeMillis() - run.dueAt > LATE_LIMIT_MS) {
            hold(run, t(R.string.sn_missed))
            later(0)
            return
        }
        if (vm.isTaskRunning() || site.bhavishya.agent.autoskill.SkillRunner.isRunning) { later(BUSY_RETRY_MS); return }

        val keyguard = app.getSystemService(KeyguardManager::class.java)
        if (keyguard.isDeviceLocked) {
            // USER_PRESENT brings us back; the notification works if the process is gone by then.
            ScheduleNotices.waiting(run, t(R.string.sn_unlock))
            return
        }

        val ready = AppCapabilityCoordinator.accessibilityState(app) == ServiceBindingState.READY &&
            KVUtils.hasLlmConfig()
        if (!ready) {
            if (++readyTries < READY_TRIES) { later(READY_RETRY_MS); return }
            readyTries = 0
            hold(run, t(R.string.sn_not_started))
            return
        }
        readyTries = 0
        keepScreenOn(app)
        val screenOn = app.getSystemService(PowerManager::class.java).isInteractive
        if (keyguard.isKeyguardLocked || !screenOn) {
            // No PIN: a swipe is enough. It sleeps, so not on the main thread.
            runningId = run.id
            waking = true
            Thread({
                BhavishyaAccessibilityService.getInstance()?.unlockScreen()
                Thread.sleep(1_500)
                main.post { start(run) }
            }, "schedule-wake").start()
            return
        }
        start(run)
    }

    private fun start(run: PendingRun) {
        waking = false
        // Cancelled while we were waking the screen.
        if (Schedules.pending().none { it.id == run.id }) { finish(); return }
        runningId = run.id
        Schedules.removePending(run.id)
        ScheduleNotices.running(run)
        XLog.i(TAG, "starting scheduled #${run.id}")
        val instruction = "This is a task the user scheduled earlier for this time. Do it now. " +
            "Do not schedule it again.\n\nTask: ${run.prompt}"
        try {
            BhavishyaApplication.appViewModelInstance.startTask(
                run.prompt, "scheduled_${run.id}_${System.currentTimeMillis()}", agentPromptOverride = instruction,
            ) { event ->
                main.post {
                    when (event) {
                        is TaskEvent.Completed -> done(run, t(R.string.sn_done), event.answer)
                        is TaskEvent.Failed -> done(run, t(R.string.sn_failed), event.error)
                        is TaskEvent.Cancelled -> done(run, t(R.string.sn_stopped), run.prompt)
                        is TaskEvent.Blocked -> done(run, t(R.string.sn_stuck), t(R.string.task_blocked))
                        else -> Unit
                    }
                }
            }
        } catch (e: Exception) {
            XLog.e(TAG, "scheduled #${run.id} didn't start", e)
            done(run, t(R.string.sn_failed), t(R.string.notch_start_fail))
        }
    }

    private fun done(run: PendingRun, title: String, detail: String) {
        if (runningId != run.id) return
        ScheduleNotices.result(run, title, detail)
        finish()
        later(READY_RETRY_MS)
    }

    private fun hold(run: PendingRun, title: String) {
        Schedules.putPending(run.copy(needsTap = true))
        ScheduleNotices.waiting(run, title)
    }

    private fun keepScreenOn(context: Context) {
        if (wakeLock?.isHeld == true) return
        @Suppress("DEPRECATION")
        wakeLock = context.getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "Bhavishya::Scheduled",
        ).apply { acquire(SCREEN_MS) }
    }

    private fun finish() {
        runningId = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun t(id: Int): String = site.bhavishya.agent.ui.momo.MomoLocale.text(site.bhavishya.agent.BhavishyaApplication.instance, id)
}
