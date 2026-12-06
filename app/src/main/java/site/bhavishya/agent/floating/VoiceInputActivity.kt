// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.floating

import site.bhavishya.agent.R
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import site.bhavishya.agent.utils.XLog
import java.lang.ref.WeakReference

/**
 * Invisible, full-screen transparent activity that owns the microphone while the user speaks
 * a task from the notch island.
 *
 * Why an activity: Android only lets an app use the mic while it is in the foreground. Briefly
 * putting this transparent screen on top keeps the user in the app they were using, while
 * making the mic legal. All visible feedback (listening, live words) is drawn by the island.
 *
 * Tap anywhere (outside the island) or press back to cancel.
 */
class VoiceInputActivity : Activity() {

    companion object {
        private const val TAG = "VoiceInput"
        private const val REQ_MIC = 4101
        private var current: WeakReference<VoiceInputActivity>? = null

        fun isOpen(): Boolean = current?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

        /** User tapped the mic again: stop listening and use what was heard so far. */
        fun finishSpeaking() {
            current?.get()?.recognizer?.stopListening()
        }

        fun cancelListening() {
            current?.get()?.cancel()
        }
    }

    private var recognizer: SpeechRecognizer? = null
    private var delivered = false
    private var lastPartial = ""
    private var waitingForPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        current = WeakReference(this)
        setContentView(View(this).apply { setOnClickListener { cancel() } })

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            waitingForPermission = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        waitingForPermission = false
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            // The island shows an "Allow microphone" button (opens the app's permission page).
            deliverError(FloatingCircleManager.VOICE_ERROR_NO_MIC)
            finish()
        }
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            deliverError(t(R.string.notch_voice_na))
            finish()
            return
        }
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = FloatingCircleManager.onVoiceReady()
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) = FloatingCircleManager.onVoiceLevel((rmsdB + 2f) / 12f)
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    lastPartial = text
                    FloatingCircleManager.onVoicePartial(text)
                }
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.takeIf { it.isNotBlank() } ?: lastPartial
                if (text.isBlank()) {
                    deliverError(t(R.string.notch_not_heard))
                } else {
                    delivered = true
                    FloatingCircleManager.onVoiceResult(text)
                }
                finish()
            }

            override fun onError(error: Int) {
                XLog.w(TAG, "recognizer error $error")
                // Speaking stopped early but we already heard something: use it.
                if (lastPartial.isNotBlank() &&
                    (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    delivered = true
                    FloatingCircleManager.onVoiceResult(lastPartial)
                } else {
                    deliverError(messageFor(error))
                }
                finish()
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Hindi speakers get the Hindi recogniser; English and Hinglish work best with en-IN.
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (site.bhavishya.agent.ui.momo.MomoLocale.saved() == "hi") "hi-IN" else "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try {
            sr.startListening(intent)
        } catch (e: Exception) {
            XLog.e(TAG, "startListening failed", e)
            deliverError(t(R.string.notch_mic_fail))
            finish()
        }
    }

    private fun messageFor(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> t(R.string.notch_not_heard)
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> FloatingCircleManager.VOICE_ERROR_NO_MIC
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> t(R.string.notch_voice_offline)
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> t(R.string.notch_mic_busy)
        else -> t(R.string.notch_voice_failed)
    }

    private fun t(id: Int): String = site.bhavishya.agent.ui.momo.MomoLocale.text(this, id)

    private fun deliverError(message: String) {
        if (delivered) return
        delivered = true
        FloatingCircleManager.onVoiceError(message)
    }

    private fun cancel() {
        recognizer?.cancel()
        finish()
    }

    override fun onStop() {
        super.onStop()
        // User left (home, another app) while we were listening: give up quietly.
        if (!waitingForPermission && !isFinishing) cancel()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        cancel()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        if (current?.get() === this) current = null
        if (!delivered) FloatingCircleManager.onVoiceCancelled()
        super.onDestroy()
    }
}
