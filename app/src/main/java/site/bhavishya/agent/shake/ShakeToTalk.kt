// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.shake

import android.app.Activity
import android.app.Application
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.app.KeyguardManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.PowerManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.floating.VoiceInputActivity
import site.bhavishya.agent.ui.chat.ComposeChatActivity
import site.bhavishya.agent.ui.settings.SettingsActivity
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog

/** What a shake can do with the microphone. Backed by the notch island's mic; nothing records here. */
interface ShakeMicController {
    fun startListening(): MicResult
    fun stopListening(): MicResult
    fun isListening(): Boolean
}

enum class MicResult { STARTED, STOPPED, BUSY, NO_OVERLAY, BLOCKED, FAILED }

private object NotchMicController : ShakeMicController {
    override fun startListening() = FloatingCircleManager.startVoiceByShake()
    override fun stopListening() = FloatingCircleManager.stopVoiceByShake()
    override fun isListening() = FloatingCircleManager.isListening()
}

/**
 * Optional "shake to talk". The accelerometer is read while the feature is on and either one of
 * Bhavishya's own screens is in front or, with background use on, the phone is awake and
 * unlocked. Never with the screen off. Main thread only.
 */
object ShakeToTalk : SensorEventListener, Application.ActivityLifecycleCallbacks {

    private const val TAG = "ShakeToTalk"
    private const val KEY_ENABLED = "shake_to_talk_enabled"
    private const val KEY_VIBRATE = "shake_to_talk_vibrate"
    private const val KEY_THRESHOLD = "shake_to_talk_force"
    private const val KEY_BACKGROUND = "shake_to_talk_background"
    private const val SAMPLE_US = 20_000
    private const val SCREEN_SWITCH_MS = 500L

    private val mic: ShakeMicController = NotchMicController
    private val detector = ShakeDetector()
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = Runnable { sync() }
    private var sensors: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var registered = false
    /** Bhavishya's own screen in front, if any. */
    private var front: Activity? = null

    /** While set, shakes are only reported here and the microphone is left alone. */
    var testListener: (() -> Unit)? = null
        set(value) { field = value; sync() }

    val isAvailable: Boolean get() = accelerometer != null

    var isEnabled: Boolean
        get() = KVUtils.getBoolean(KEY_ENABLED, false)
        set(value) { KVUtils.putBoolean(KEY_ENABLED, value); syncService(); sync() }

    /** Also listen on the home screen and over other apps. */
    var inBackground: Boolean
        get() = KVUtils.getBoolean(KEY_BACKGROUND, true)
        set(value) { KVUtils.putBoolean(KEY_BACKGROUND, value); syncService(); sync() }

    var vibrate: Boolean
        get() = KVUtils.getBoolean(KEY_VIBRATE, true)
        set(value) { KVUtils.putBoolean(KEY_VIBRATE, value) }

    var threshold: Float
        get() = KVUtils.getInt(KEY_THRESHOLD, ShakeDetector.DEFAULT_THRESHOLD.toInt()).toFloat()
            .coerceIn(ShakeDetector.MIN_THRESHOLD, ShakeDetector.MAX_THRESHOLD)
        set(value) {
            KVUtils.putInt(KEY_THRESHOLD, value.toInt())
            detector.threshold = threshold
        }

    fun isListening() = mic.isListening()

    fun init(app: Application) {
        sensors = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accelerometer == null) return
        detector.threshold = threshold
        app.registerActivityLifecycleCallbacks(this)
        handler.post { syncService() }
    }

    private fun syncService() {
        if (accelerometer == null) return
        val app = BhavishyaApplication.instance
        if (isEnabled && inBackground) ShakeService.start(app) else ShakeService.stop(app)
    }

    private fun awakeAndUnlocked(): Boolean {
        val app = BhavishyaApplication.instance
        return (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == true &&
            (app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == false
    }


    fun sync() {
        val manager = sensors ?: return
        val sensor = accelerometer ?: return
        val screen = front
        val place = if (screen != null) allows(screen) else ShakeService.isRunning && awakeAndUnlocked()
        val wanted = place && (isEnabled || testListener != null)
        if (wanted == registered) return
        if (wanted) {
            detector.reset()
            registered = manager.registerListener(this, sensor, SAMPLE_US)
            if (!registered) XLog.w(TAG, "accelerometer listener refused")
        } else {
            manager.unregisterListener(this)
            registered = false
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        if (values.size < 3 || !registered) return
        if (!detector.onSample(values[0], values[1], values[2], event.timestamp / 1_000_000)) return
        // A broken mic or overlay must never take the app down from a sensor callback.
        try {
            onShake()
        } catch (e: Exception) {
            XLog.e(TAG, "shake handling failed", e)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun onShake() {
        testListener?.let {
            buzz(false)
            it()
            return
        }
        if (!isEnabled) return
        val audio = BhavishyaApplication.instance.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (!mic.isListening() && audio != null && audio.mode != AudioManager.MODE_NORMAL) return // on a call
        val result = if (mic.isListening()) mic.stopListening() else mic.startListening()
        XLog.i(TAG, "shake: $result")
        when (result) {
            MicResult.STARTED -> buzz(false)
            MicResult.STOPPED -> buzz(true)
            MicResult.BUSY -> tell("A task is running. Stop it first.")
            MicResult.NO_OVERLAY -> tell("Allow \"Display over other apps\" to use shake to talk.")
            MicResult.BLOCKED -> tell("Voice is paused while a payment app is in use.")
            MicResult.FAILED -> tell("Couldn't use the mic. Try the mic button.")
        }
    }

    private fun tell(message: String) =
        Toast.makeText(BhavishyaApplication.instance, message, Toast.LENGTH_SHORT).show()

    /** One tick for "on", two for "off". */
    private fun buzz(double: Boolean) {
        if (!vibrate) return
        runCatching {
            @Suppress("DEPRECATION")
            val vibrator = BhavishyaApplication.instance.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vibrator?.hasVibrator() != true) return
            val effect = if (double) VibrationEffect.createWaveform(longArrayOf(0, 30, 70, 30), -1)
                else VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE)
            // Marked as a notification buzz, or Android drops it when the app is not on screen.
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        }
    }

    /** Sign-in, payment and voice-recording screens are deliberately left out. */
    private fun allows(activity: Activity) = activity is ComposeChatActivity || activity is SettingsActivity ||
        activity is ShakeSettingsActivity || activity is VoiceInputActivity

    override fun onActivityResumed(activity: Activity) {
        handler.removeCallbacks(refresh)
        front = activity
        // Brings the background service back if the system had stopped it.
        if (isEnabled && inBackground && !ShakeService.isRunning) ShakeService.start(activity)
        sync()
    }

    override fun onActivityPaused(activity: Activity) {
        if (front !== activity) return
        front = null
        // The next screen resumes right away; don't drop and re-add the sensor in between.
        handler.postDelayed(refresh, SCREEN_SWITCH_MS)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
