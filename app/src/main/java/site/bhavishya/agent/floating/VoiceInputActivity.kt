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
        private const val TTS_TAIL_MS = 300L
        private const val FOCUS_SETTLE_MS = 120L
        private const val ERROR_SERVER_DISCONNECTED = 11
        /** Q242: a pause this long (not a breath) ends listening; Google's default cut people off mid-sentence. */
        private const val END_SILENCE_MS = 2_000L
        /** Never listen longer than this in one go. */
        private const val MAX_LISTEN_MS = 45_000L
        /** Set when this phone's recogniser can't do segmented sessions: the plain mode is used from then on. */
        @Volatile private var segmentedBroken = false
        private var current: WeakReference<VoiceInputActivity>? = null

        fun isOpen(): Boolean = current?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

        /** User tapped the mic again: stop listening and use what was heard so far. */
        fun finishSpeaking() {
            current?.get()?.stopAndDeliver("tap")
        }

        fun cancelListening() {
            current?.get()?.cancel()
        }
    }

    private var recognizer: SpeechRecognizer? = null
    private var retried = false
    private var focus: android.media.AudioFocusRequest? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var delivered = false
    private var lastPartial = ""
    /** Q242: finished pieces of one long utterance (segmented session, Android 13+). */
    private val segments = mutableListOf<String>()
    private var segmented = false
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

    /**
     * Q170: better input for Google's recogniser. Other audio is paused (transient exclusive focus — music apps pause
     * and resume by themselves), and the mic opens ~300 ms after Momo's own voice stops, so it doesn't hear his tail.
     */
    private fun startListening() {
        val wasSpeaking = runCatching { site.bhavishya.agent.voice.VoiceTts.isSpeaking() }.getOrDefault(false)
        if (wasSpeaking) site.bhavishya.agent.voice.VoiceTts.stop()
        takeAudioFocus()
        handler.postDelayed({ if (!isFinishing && !isDestroyed) listenNow() }, if (wasSpeaking) TTS_TAIL_MS else FOCUS_SETTLE_MS)
    }

    private fun takeAudioFocus() {
        if (focus != null) return
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val req = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { }
            .build()
        val got = runCatching { am.requestAudioFocus(req) }.getOrDefault(android.media.AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (got == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = req
        XLog.d(TAG, "audio focus while listening: $got")
    }

    private fun releaseAudioFocus() {
        val req = focus ?: return
        focus = null
        runCatching { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).abandonAudioFocusRequest(req) }
    }

    private fun listenNow() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            deliverError(t(R.string.notch_voice_na))
            finish()
            return
        }
        site.bhavishya.agent.voice.VoiceWords.warm()
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = FloatingCircleManager.onVoiceReady()
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                FloatingCircleManager.onVoiceLevel((rmsdB + 2f) / 12f)
                quietWatch(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    lastPartial = text
                    FloatingCircleManager.onVoicePartial((segments + text).joinToString(" "))
                }
            }

            // Q242: segmented session — the mic stays open through short pauses; each piece arrives here.
            override fun onSegmentResults(segmentResults: Bundle) {
                val guesses = segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val text = site.bhavishya.agent.voice.VoiceWords.pick(guesses).ifBlank { lastPartial }
                if (text.isNotBlank()) segments += text
                lastPartial = ""
            }

            override fun onEndOfSegmentedSession() = deliverSegments("end")

            override fun onResults(results: Bundle?) {
                if (segmented && segments.isNotEmpty()) {
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        ?.takeIf { it.isNotBlank() }?.let { segments += site.bhavishya.agent.voice.VoiceWords.correct(it) }
                    deliverSegments("results")
                    return
                }
                // Q135/Q139: 5 guesses → the one with names this phone knows, mishearings fixed (~1 ms, on the phone).
                val guesses = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val text = site.bhavishya.agent.voice.VoiceWords.pick(guesses).takeIf { it.isNotBlank() }
                    ?: site.bhavishya.agent.voice.VoiceWords.correct(lastPartial)
                site.bhavishya.agent.utils.SessionTrace.event("voice", "where" to "momo", "guesses" to guesses, "used" to text, "partial" to lastPartial)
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
                if (segmented && segments.isNotEmpty()) { deliverSegments("error $error"); return }
                if (segmented && lastPartial.isBlank() && !segmentedBroken &&
                    error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT &&
                    error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    // This recogniser doesn't take segmented sessions: plain mode from now on, start again at once.
                    XLog.w(TAG, "segmented session not supported (error $error); plain mode")
                    segmentedBroken = true
                    runCatching { recognizer?.destroy() }
                    recognizer = null
                    handler.postDelayed({ if (!isFinishing && !isDestroyed) listenNow() }, 150)
                    return
                }
                site.bhavishya.agent.utils.SessionTrace.event("voice_error", "code" to error, "partial" to lastPartial, "retried" to retried)
                // Q170: once, quietly, start again after "nothing matched" (7) or a dropped recogniser (11) — the
                // session log had several of these right after the mic opened.
                if (!retried && lastPartial.isBlank() && (error == SpeechRecognizer.ERROR_NO_MATCH || error == ERROR_SERVER_DISCONNECTED)) {
                    retried = true
                    runCatching { recognizer?.destroy() }
                    recognizer = null
                    handler.postDelayed({ if (!isFinishing && !isDestroyed) listenNow() }, 150)
                    return
                }
                // Speaking stopped early but we already heard something: use it.
                if (lastPartial.isNotBlank() &&
                    (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    delivered = true
                    FloatingCircleManager.onVoiceResult(site.bhavishya.agent.voice.VoiceWords.pick(listOf(lastPartial)))
                } else {
                    deliverError(messageFor(error))
                }
                finish()
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Hindi speakers get the Hindi recogniser; English and Hinglish work best with en-IN.
            // Q239: the voice language chosen in Settings → Voice (same as the spoken replies).
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, site.bhavishya.agent.voice.VoiceLang.sttTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            // Q242: don't stop at a breath. Plain mode: ask Google to wait for a real pause (it may ignore it).
            // Android 13+: a segmented session keeps the mic open and ends only after END_SILENCE_MS of quiet.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, END_SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, END_SILENCE_MS - 500)
            segmented = android.os.Build.VERSION.SDK_INT >= 33 && !segmentedBroken
            if (segmented) putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
            site.bhavishya.agent.voice.VoiceWords.addHints(this)
        }
        segments.clear()
        floorDb = Float.MAX_VALUE; heardVoice = false; lastLoudAt = 0L; quietArmed = false
        handler.postDelayed({ if (!isFinishing && !isDestroyed && !delivered) stopAndDeliver("max") }, MAX_LISTEN_MS)
        try {
            sr.startListening(intent)
        } catch (e: Exception) {
            XLog.e(TAG, "startListening failed", e)
            deliverError(t(R.string.notch_mic_fail))
            finish()
        }
    }

    // Q243: our own small "VAD" on Google's level meter. It can't keep Google's mic open (Q242 does that), but in a
    // segmented session it makes sure the mic CLOSES ~2 s after the user really stops, even on a recogniser that
    // would otherwise keep the session open until the 45 s limit.
    private var floorDb = Float.MAX_VALUE
    private var heardVoice = false
    private var lastLoudAt = 0L
    private var quietArmed = false

    private fun quietWatch(rmsdB: Float) {
        val now = android.os.SystemClock.elapsedRealtime()
        floorDb = minOf(floorDb + 0.02f, rmsdB)              // slowly rising floor follows the room
        if (rmsdB > maxOf(2f, floorDb + 4f)) { heardVoice = true; lastLoudAt = now }
        if (!segmented || !heardVoice || quietArmed) return
        if (now - lastLoudAt > END_SILENCE_MS + 300 && (segments.isNotEmpty() || lastPartial.isNotBlank())) {
            quietArmed = true
            XLog.i(TAG, "quiet for ${now - lastLoudAt} ms after speech: closing the mic")
            stopAndDeliver("quiet")
        }
    }

    /** Q242: one text from all pieces (+ what was still being heard). */
    private fun deliverSegments(why: String) {
        if (delivered) { finish(); return }
        val pieces = segments + listOfNotNull(lastPartial.takeIf { it.isNotBlank() }?.let { site.bhavishya.agent.voice.VoiceWords.correct(it) })
        val text = pieces.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        site.bhavishya.agent.utils.SessionTrace.event("voice", "where" to "momo", "segments" to segments.size, "used" to text, "why" to why)
        if (text.isBlank()) deliverError(t(R.string.notch_not_heard))
        else { delivered = true; FloatingCircleManager.onVoiceResult(text) }
        finish()
    }

    /** Tap-to-finish or the time limit: stop the mic; a segmented session then ends with its pieces. */
    private fun stopAndDeliver(why: String) {
        runCatching { recognizer?.stopListening() }
        if (segmented) handler.postDelayed({ if (!delivered && !isFinishing) deliverSegments(why) }, 1_500)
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
        handler.removeCallbacksAndMessages(null)
        releaseAudioFocus()
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        if (current?.get() === this) current = null
        if (!delivered) FloatingCircleManager.onVoiceCancelled()
        super.onDestroy()
    }
}
