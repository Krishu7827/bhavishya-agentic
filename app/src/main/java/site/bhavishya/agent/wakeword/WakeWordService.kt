// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.wakeword

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.floating.VoiceInputActivity
import site.bhavishya.agent.shake.MicResult
import site.bhavishya.agent.utils.XLog

/**
 * Foreground "microphone" service that listens for "Hey Bhavishya" while the phone is awake and
 * unlocked. On detection it releases its mic, shows the edge glow and calls the SAME function the
 * shake gesture uses — [FloatingCircleManager.startVoiceByShake] — so the command goes through the
 * existing speech input and task pipeline. Wake listening resumes only after that session is over.
 *
 * Keeps listening during tasks and while Bhavishya (or any app) is speaking — then with the platform echo
 * canceller — so "Hey Bhavishya" interrupts the speech (barge-in). Never listens: screen off / locked,
 * during a call, while the speech input owns the mic, or without RECORD_AUDIO.
 * Started only from a visible Bhavishya screen (Android 14+ rule).
 */
class WakeWordService : Service() {

    companion object {
        private const val TAG = "WakeWordService"
        private const val CHANNEL = "hey_bhavishya"
        private const val NOTIFICATION_ID = 7341
        private const val POLL_MS = 300L
        private const val RESUME_DELAY_MS = 700L
        @Volatile var isRunning = false
            private set

        fun start(context: Context) {
            if (isRunning) return
            try {
                context.startForegroundService(Intent(context, WakeWordService::class.java))
            } catch (e: Exception) {
                // Android 12+: not allowed from the background. It starts next time a Bhavishya screen opens.
                XLog.w(TAG, "start refused: ${e.message}")
            }
        }

        fun stop(context: Context) = context.stopService(Intent(context, WakeWordService::class.java))
    }

    private val main = Handler(Looper.getMainLooper())
    private var engine: WakeWordEngine? = null
    private var resumeAt = 0L

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { main.post { evaluate("screen ${i?.action}") } }
    }

    private val tick = object : Runnable {
        override fun run() {
            evaluate("tick")
            main.postDelayed(this, POLL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        if (!goForeground()) { stopSelf(); return }
        engine = WakeWordEngine(this, threshold = { HeyBhavishya.threshold }, consecutive = { HeyBhavishya.consecutive }, onDetected = { score -> main.post { onWake(score) } })
        ContextCompat.registerReceiver(this, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        main.post(tick)
        XLog.i(TAG, "created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun goForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hey Bhavishya", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Listening for \"Hey Bhavishya\" on this phone (nothing is recorded or sent)"
            setShowBadge(false)
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, HeyBhavishyaActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_momo_mask)
            .setContentTitle("Say \"Hey Bhavishya\"")
            .setContentText("Listening on this phone only. Tap to turn off.")
            .setOngoing(true).setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else startForeground(NOTIFICATION_ID, n)
            true
        } catch (e: Exception) {
            XLog.e(TAG, "startForeground(microphone) refused", e)
            false
        }
    }

    /** Should the wake mic be open right now? (Also while a task runs or Bhavishya is speaking.) */
    private fun canListen(): Boolean {
        if (!HeyBhavishya.isEnabled || HeyBhavishya.testing || !WakeWordEngine.hasMicPermission(this)) return false
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (power?.isInteractive != true || keyguard?.isKeyguardLocked == true) return false
        val audio = getSystemService(AudioManager::class.java)
        if (audio != null && audio.mode != AudioManager.MODE_NORMAL) return false     // call / VoIP
        // Payment/banking app in front: mic off (UPI PIN screens), nothing over their UI.
        if (FloatingCircleManager.isSuspendedForSecureApp) return false
        // The speech input owns the mic while it listens — never open a second one.
        if (FloatingCircleManager.isListening() || VoiceInputActivity.isOpen()) return false
        return true
    }

    /** Something is coming out of the phone (Bhavishya's TTS, music, video) → listen with echo cancellation. */
    private fun phoneIsPlaying(): Boolean {
        val audio = getSystemService(AudioManager::class.java) ?: return false
        return runCatching { audio.activePlaybackConfigurations.isNotEmpty() }.getOrDefault(false) || audio.isMusicActive
    }

    private fun taskRunning() = runCatching { BhavishyaApplication.appViewModelInstance.isTaskRunning() }.getOrDefault(false)

    private fun evaluate(why: String) {
        // The edge glow itself follows the notch mic state (FloatingCircleManager); here only the wake mic.
        val engine = engine ?: return
        if (!canListen()) {
            if (engine.isRunning) { engine.stop(); XLog.d(TAG, "pause ($why)") }
            return
        }
        if (now() < resumeAt) return
        val wantEcho = phoneIsPlaying()
        if (engine.isRunning && engine.echoCancel != wantEcho) {
            engine.stop(); XLog.d(TAG, "switch echoCancel=$wantEcho")      // reopened just below
        }
        if (!engine.isRunning && engine.start(echoCancel = wantEcho)) XLog.d(TAG, "listen ($why, echoCancel=$wantEcho)")
    }

    private fun now() = System.currentTimeMillis()

    private fun onWake(score: Float) {
        if (FloatingCircleManager.isListening() || VoiceInputActivity.isOpen()) return   // one voice session at a time
        XLog.i(TAG, "Hey Bhavishya (score=$score, task=${taskRunning()}, speaking=${
            runCatching { site.bhavishya.agent.voice.VoiceTts.isSpeaking() }.getOrDefault(false)})")
        engine?.stop()                                   // mic already released by the engine; make sure
        resumeAt = now() + RESUME_DELAY_MS
        EdgeGlow.show(this, EdgeGlow.Mode.DETECTED)      // instant feedback; the notch state takes over
        // Stops Bhavishya's speech; a running/stuck task is stopped too, then the mic opens for the next command.
        val result = try { FloatingCircleManager.startVoiceByWakeWord() } catch (e: Exception) {
            XLog.e(TAG, "startVoiceByWakeWord failed", e); MicResult.FAILED
        }
        XLog.i(TAG, "voice: $result")
        if (result == MicResult.STARTED) return
        EdgeGlow.hide()
        val msg = when (result) {
            MicResult.NO_OVERLAY -> "Allow \"Display over other apps\" to use Hey Bhavishya."
            MicResult.BLOCKED -> "Voice is paused while a payment app is in use."
            else -> "Couldn't use the mic. Try the mic button."
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screen) }
        engine?.close(); engine = null
        EdgeGlow.hide()
        isRunning = false
        XLog.i(TAG, "destroyed")
        super.onDestroy()
    }
}
