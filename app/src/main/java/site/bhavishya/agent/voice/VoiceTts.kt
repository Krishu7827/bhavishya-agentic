// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.security.KeyStore
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Spoken replies. Default: Android's built-in text-to-speech. Optional "bring your own key" voice. The user adds their own key for one provider —
 * Google AI Studio (Gemini TTS) or ElevenLabs — and Bhavishya speaks its replies with it.
 * The key never goes to our backend: the phone calls the provider directly, so usage is billed
 * to the user's own account.
 *
 * A key is saved only after it has produced real audio ([testKey]); a key that fails is never
 * stored. With no key, the Android voice is used.
 */
object VoiceTts {
    private const val TAG = "VoiceTts"

    enum class Provider(val id: String, val label: String, val keyHint: String, val keyPage: String, val keyPageLabel: String) {
        GEMINI("gemini", "Gemini", "Paste key (AQ.… or AIza…)",
            "https://aistudio.google.com/apikey", "Get a free key from Google AI Studio"),
        ELEVENLABS("elevenlabs", "ElevenLabs", "Paste key (usually starts with sk_…)",
            "https://elevenlabs.io/app/settings/api-keys", "Get a key from ElevenLabs");

        companion object {
            fun from(id: String?): Provider = values().firstOrNull { it.id == id } ?: GEMINI
        }
    }

    // ---- Gemini: raw PCM 24 kHz mono 16-bit inside JSON
    private const val GEMINI_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent"
    /** Newest first. Preview model names change; the test remembers the first one that works. */
    private val GEMINI_MODELS = listOf("gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")
    private const val GEMINI_VOICE = "Kore"
    private const val PCM_SAMPLE_RATE = 24_000

    // ---- ElevenLabs: MP3 (raw PCM output needs a paid tier; MP3 works on every plan)
    private const val ELEVEN_ENDPOINT = "https://api.elevenlabs.io/v1/text-to-speech/%s?output_format=mp3_44100_128"
    /** Multilingual (Hindi + English), low latency. */
    private const val ELEVEN_MODEL = "eleven_flash_v2_5"
    /** "George", a premade voice available on every plan. */
    private const val ELEVEN_VOICE = "JBFqnCBsd6RMkjVDRZzb"

    /** Per-request and per-utterance bound; never a limit on the whole reply. */
    private const val MAX_CHARS = 600
    const val TEST_PHRASE = "Namaste! Main Bhavishya hoon. Meri awaaz ab taiyaar hai."

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
    /** While speaking, give up quickly and use the phone voice. */
    private val speakClient by lazy { client.newBuilder().callTimeout(9, TimeUnit.SECONDS).build() }
    private val worker = Executors.newSingleThreadExecutor()
    /** Bumped on every new speak/stop so an older, slower request never plays over a newer one. */
    private val generation = AtomicInteger(0)
    @Volatile private var track: AudioTrack? = null
    @Volatile private var player: MediaPlayer? = null

    data class Settings(val provider: Provider, val apiKey: String, val model: String, val voice: String)

    /** Audio as returned by a provider. */
    class Audio(val bytes: ByteArray, val isMp3: Boolean)

    sealed class TestResult {
        class Ok(val model: String, val audio: Audio) : TestResult()
        class Failed(val message: String) : TestResult()
    }

    // ------------------------------------------------------------------ settings

    private val store by lazy { KeyFile(BhavishyaApplication.instance) }
    @Volatile private var cached: Settings? = null
    @Volatile private var loaded = false

    fun settings(): Settings? {
        if (!loaded) {
            cached = runCatching { store.read() }
                .onFailure { XLog.w(TAG, "key store unreadable: ${it.javaClass.simpleName}") }
                .getOrNull()
            loaded = true
        }
        return cached
    }

    fun isEnabled(): Boolean = settings() != null || ChirpTts.selected() != null

    /** "Gemini" / "ElevenLabs" for the Settings row, or null when off. */
    fun activeLabel(): String? = when (val chirp = ChirpTts.selected()) {
        null -> localActiveLabel()
        else -> if (runCatching { PiperTts.isActive() }.getOrDefault(false) || DhVaani.isSelected())
            localActiveLabel() else "Chirp 3 HD · ${chirp.languageCode}"
    }

    private fun localActiveLabel(): String? = when {
        runCatching { PiperTts.isActive() }.getOrDefault(false) -> "Piper · " + (PiperTts.selected()?.name ?: "")
        DhVaani.isSelected() -> "DhVaani"
        else -> settings()?.provider?.label
    }

    /** Shows the key as AIza…wxyz so the user can recognise it without exposing it. */
    fun maskedKey(): String? = settings()?.apiKey?.let { k -> if (k.length > 10) k.take(4) + "…" + k.takeLast(4) else "••••" }

    fun voiceLabel(s: Settings): String = when {
        s.provider == Provider.GEMINI -> s.voice
        s.voice == ELEVEN_VOICE -> "George"
        else -> "ID " + s.voice.take(6) + "…"
    }

    /** The saved ElevenLabs voice ID ("" when the default George is used). */
    fun elevenVoiceId(): String = settings()?.takeIf { it.provider == Provider.ELEVENLABS && it.voice != ELEVEN_VOICE }?.voice.orEmpty()

    /**
     * Q235: ElevenLabs only. Speaks the test line with [voiceId] (any voice in the user's ElevenLabs library, their own
     * cloned voice too) using the saved key, and keeps it only if that worked. Blank = back to the default voice.
     * Blocking; call off the main thread.
     */
    fun setElevenVoice(voiceId: String): TestResult {
        val s = settings() ?: return TestResult.Failed("Save an ElevenLabs key first.")
        if (s.provider != Provider.ELEVENLABS) return TestResult.Failed("Voice IDs are for ElevenLabs only.")
        val id = voiceId.trim().ifEmpty { ELEVEN_VOICE }
        if (id.length !in 10..40 || !id.all { it.isLetterOrDigit() })
            return TestResult.Failed("A voice ID is about 20 letters and digits (ElevenLabs → Voices → ⋯ → Copy voice ID).")
        return when (val r = elevenLabs(s.apiKey, s.model, id, TEST_PHRASE)) {
            is Synth.Ok -> {
                val updated = s.copy(voice = id)
                store.write(updated)
                cached = updated
                loaded = true
                clearProviderBlock()
                XLog.i(TAG, "elevenlabs voice set (${if (id == ELEVEN_VOICE) "default" else "custom"})")
                TestResult.Ok(s.model, r.audio)
            }
            is Synth.Fail -> TestResult.Failed(r.message)
        }
    }

    /** Only call with a key that just passed [testKey]. Replaces any saved key (one provider at a time). */
    fun save(provider: Provider, apiKey: String, model: String) {
        // A new ElevenLabs key keeps the voice ID chosen before (Q235).
        val keepVoice = settings()?.takeIf { it.provider == Provider.ELEVENLABS && provider == Provider.ELEVENLABS }?.voice
        val s = Settings(provider, apiKey.trim(), model, if (provider == Provider.GEMINI) GEMINI_VOICE else keepVoice ?: ELEVEN_VOICE)
        store.write(s)
        clearProviderBlock()
        DhVaani.select(false) // the newest choice wins
        runCatching { PiperTts.select(null) }
        ChirpTts.clear()
        cached = s
        loaded = true
    }

    fun remove() {
        stop()
        store.clear()
        cached = null
        loaded = true
    }

    /** Cheap local check before spending a network call. */
    fun looksLikeKey(provider: Provider, raw: String): Boolean {
        val k = raw.trim()
        if (k.any(Char::isWhitespace)) return false
        return when (provider) {
            // No prefix check: Google has changed the format (AIza… → AQ.…). The test call decides.
            Provider.GEMINI -> k.length in 20..200
            Provider.ELEVENLABS -> k.length in 24..120 && k.all { it.isLetterOrDigit() || it == '_' || it == '-' }
        }
    }

    // ------------------------------------------------------------------ test + speak

    /** Blocking (call off the main thread). */
    fun testKey(provider: Provider, apiKey: String): TestResult {
        val key = apiKey.trim()
        if (!looksLikeKey(provider, key)) {
            return TestResult.Failed(
                if (provider == Provider.GEMINI) "This doesn't look like a Google AI Studio key. Paste the whole key without spaces."
                else "This doesn't look like an ElevenLabs API key."
            )
        }
        return when (provider) {
            Provider.ELEVENLABS -> when (val r = elevenLabs(key, ELEVEN_MODEL, ELEVEN_VOICE, TEST_PHRASE)) {
                is Synth.Ok -> TestResult.Ok(ELEVEN_MODEL, r.audio)
                is Synth.Fail -> TestResult.Failed(r.message)
            }
            Provider.GEMINI -> {
                var last = TestResult.Failed("Couldn't reach Google. Check your internet and try again.")
                for (model in GEMINI_MODELS) {
                    when (val r = gemini(key, model, GEMINI_VOICE, TEST_PHRASE)) {
                        is Synth.Ok -> return TestResult.Ok(model, r.audio)
                        is Synth.Fail -> {
                            last = TestResult.Failed(r.message)
                            if (!r.tryNextModel) return last // a bad key fails on every model
                        }
                    }
                }
                last
            }
        }
    }

    // ---- step lines wait their turn; only the newest waiting one is kept
    private const val STEP_STALE_MS = 6_000L
    private val turn = Any()
    private var busyGen = -1
    private var nextStep: Pair<String, Long>? = null

    /** Bhavishya's own voice is speaking right now (it plays as media audio). */
    fun isSpeaking(): Boolean = synchronized(turn) {
        busyGen == generation.get()
    }

    /** A progress line: never cuts off the line being spoken. */
    fun speakStep(text: String) {
        synchronized(turn) {
            val now = SystemClock.elapsedRealtime()
            if (busyGen == generation.get()) {
                nextStep = text to now
                return
            }
        }
        start(text)
    }

    /** Speaks [text], replacing anything still playing. No key → Android's built-in voice. */
    fun speak(text: String) {
        synchronized(turn) { nextStep = null }
        start(text)
    }

    private fun finished(gen: Int) {
        val next = synchronized(turn) {
            if (busyGen != gen || gen != generation.get()) return
            busyGen = -1
            nextStep.also { nextStep = null }
        } ?: return
        if (SystemClock.elapsedRealtime() - next.second < STEP_STALE_MS) start(next.first)
    }

    private fun inCall(): Boolean {
        val mode = BhavishyaApplication.instance.getSystemService(AudioManager::class.java).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun start(text: String) {
        val clean = cleanForSpeech(text)
        if (clean.isBlank()) return
        if (inCall()) {
            XLog.i(TAG, "speak skipped: a call is active")
            return
        }
        val gen = generation.incrementAndGet()
        synchronized(turn) { busyGen = gen }
        stopPlayback()
        // Q239: the on-phone Piper voice of the chosen language, when the text is in its script.
        if (runCatching { PiperTts.canSpeak(clean) }.getOrDefault(false)) {
            speakWithPiper(clean, gen)
            return
        }
        if (DhVaani.isSelected()) {
            speakWithDhVaani(clean, gen)
            return
        }
        val chirp = ChirpTts.selected()
        if (chirp != null) {
            val cues = Regex("😊|🙂|😄|😁|😀|😃|🥰|😍|❤(?:️)?|🎉|😢|😭|😔|😞|💔|(?i::smile:|:blush:)")
            val moods = cues.findAll(clean).map { match ->
                when (match.value) {
                    "😢", "😭", "😔", "😞", "💔" -> "gentle"
                    else -> "cheerful"
                }
            }.toSet()
            val tone = moods.singleOrNull()
            val spoken = clean.replace(cues, " ").replace(Regex("\\s+"), " ").trim()
            if (spoken.isBlank()) {
                XLog.i(TAG, "Chirp: no spoken words after removing emoji cues")
                finished(gen)
                return
            }
            XLog.i(TAG, "Chirp: locale=${chirp.languageCode}, tone=${tone ?: "neutral"}, cues=${moods.size}")
            if (blockedKey == chirp.name && SystemClock.elapsedRealtime() < blockedUntil) {
                XLog.i(TAG, "Chirp cooling down; using phone voice")
                speakWithAndroid(spoken, gen)
                return
            }
            worker.execute {
                if (gen != generation.get()) return@execute
                val chunks = cloudChunks(spoken)
                for ((index, chunk) in chunks.withIndex()) {
                    if (gen != generation.get()) return@execute
                    XLog.i(TAG, "Chirp chunk ${index + 1}/${chunks.size}, chars=${chunk.length}")
                    val result = runCatching { ChirpTts.synthesize(chunk, chirp, tone) }
                    val error = result.exceptionOrNull()
                    val played = result.getOrNull()?.let { gen == generation.get() && playNow(it, gen) } == true
                    if (gen != generation.get()) return@execute
                    if (played) {
                        clearProviderBlock()
                        continue
                    }
                    if (error != null) XLog.e(TAG, "Chirp failed at chunk ${index + 1}/${chunks.size} for ${chirp.name}", error)
                    else XLog.e(TAG, "Chirp playback failed at chunk ${index + 1}/${chunks.size} for ${chirp.name}")
                    blockedKey = chirp.name
                    blockedUntil = SystemClock.elapsedRealtime() + 60_000L
                    val message = when (error) {
                        is site.bhavishya.agent.auth.AuthApiException -> "Sign in again to use Chirp."
                        else -> error?.message?.take(180) ?: "Chirp voice is unavailable."
                    }
                    if (message != toldProblem) {
                        toldProblem = message
                        showProblem("$message Using the phone voice.")
                    }
                    speakWithAndroid(chunks.drop(index).joinToString(" "), gen)
                    return@execute
                }
                finished(gen)
            }
            return
        }
        val s = settings()
        if (s == null) {
            speakWithAndroid(clean, gen)
            return
        }
        if (s.apiKey == blockedKey && SystemClock.elapsedRealtime() < blockedUntil) {
            speakWithAndroid(clean, gen) // it failed a moment ago: don't make the user wait again
            return
        }
        worker.execute {
            if (gen != generation.get()) return@execute
            val chunks = cloudChunks(clean)
            for ((index, chunk) in chunks.withIndex()) {
                if (gen != generation.get()) return@execute
                XLog.i(TAG, "${s.provider.id} chunk ${index + 1}/${chunks.size}, chars=${chunk.length}")
                val r = runCatching {
                    when (s.provider) {
                        Provider.GEMINI -> gemini(s.apiKey, s.model, s.voice, chunk, speakClient)
                        Provider.ELEVENLABS -> elevenLabs(s.apiKey, s.model, s.voice, chunk, speakClient)
                    }
                }.getOrElse {
                    XLog.e(TAG, "speak crashed (${s.provider.id}) at chunk ${index + 1}/${chunks.size}", it)
                    Synth.Fail("${s.provider.id} voice failed: ${it.javaClass.simpleName}.")
                }
                if (gen != generation.get()) return@execute
                if (r is Synth.Ok && playNow(r.audio, gen)) {
                    clearProviderBlock()
                    continue
                }
                if (gen != generation.get()) return@execute
                val failure = r as? Synth.Fail ?: Synth.Fail("${s.provider.id} voice playback failed.")
                XLog.w(TAG, "speak failed (${s.provider.id}) at chunk ${index + 1}/${chunks.size}; using phone voice: ${failure.message}")
                blockedKey = s.apiKey
                blockedUntil = SystemClock.elapsedRealtime() + failure.cooldownMs
                if (failure.message != toldProblem) {
                    toldProblem = failure.message
                    showProblem("${failure.message} Using the phone voice.")
                }
                speakWithAndroid(chunks.drop(index).joinToString(" "), gen)
                return@execute
            }
            finished(gen)
        }
    }

    // ---- a failing online voice is skipped for a while; the phone voice speaks instead
    private const val LONG_COOLDOWN_MS = 10 * 60_000L
    @Volatile private var blockedKey: String? = null
    @Volatile private var blockedUntil = 0L
    @Volatile private var toldProblem: String? = null

    private fun clearProviderBlock() {
        blockedKey = null
        blockedUntil = 0L
        toldProblem = null
    }

    /** Plays already-generated audio (the test sample). */
    fun play(audio: Audio) {
        val gen = generation.incrementAndGet()
        stopPlayback()
        worker.execute { if (gen == generation.get()) playNow(audio, gen) }
    }

    fun stop() {
        synchronized(turn) { nextStep = null }
        generation.incrementAndGet()
        stopPlayback()
    }

    // ------------------------------------------------------------------ DhVaani (optional, on phone)

    // ------------------------------------------------------------------ Piper (on phone, Q239)

    /** Sentence by sentence; any failure hands the rest to the phone voice. */
    private fun speakWithPiper(text: String, gen: Int) {
        worker.execute {
            val parts = speechChunks(text)
            for ((index, part) in parts.withIndex()) {
                if (gen != generation.get()) return@execute
                try {
                    val pcm = PiperTts.synthesize(part) ?: error("Piper returned no audio")
                    if (gen == generation.get() && !playPcm(pcm.bytes, gen, pcm.sampleRate)) error("Piper playback failed")
                    if (index == parts.lastIndex) finished(gen)
                } catch (e: Throwable) {
                    if (gen != generation.get()) return@execute
                    XLog.e(TAG, "piper failed; using android voice", e)
                    showProblem("Phone voice (Piper) failed: ${e.javaClass.simpleName}")
                    if (gen == generation.get()) speakWithAndroid(parts.drop(index).joinToString(" "), gen)
                    return@execute
                }
            }
        }
    }

    /** If DhVaani has not produced the first sentence by then, the phone voice speaks instead (Q231). */
    private const val DHVAANI_FIRST_SOUND_MS = 12_000L

    /**
     * Sentence by sentence so the first sound comes sooner; any failure falls back to Android.
     * Q231 (9 Dec, HMD Vibe2): "Namaste!" (1.2 s of audio) took 66 s, so the sample stayed silent with no message.
     * Now: if this phone was measured too slow, the phone voice speaks right away (one toast says why); otherwise a
     * 12 s watchdog hands the text to the phone voice when DhVaani has not started speaking yet.
     */
    private fun speakWithDhVaani(text: String, gen: Int) {
        if (!DhVaani.isReady()) {
            XLog.w(TAG, "dhvaani selected but not ready; using android voice")
            showProblem("DhVaani isn't set up yet, using the phone voice.")
            speakWithAndroid(text, gen)
            return
        }
        if (DhVaani.tooSlow()) {
            XLog.w(TAG, "dhvaani too slow on this phone (${DhVaani.slowness()}x real time); using android voice")
            if (!slowToastShown) {
                slowToastShown = true
                showProblem("DhVaani is too slow on this phone (about ${DhVaani.slowness().toInt()}× slower than speech), so the phone voice speaks.")
            }
            speakWithAndroid(text, gen)
            return
        }
        val wasLoaded = DhVaani.loaded()   // the first reply after app start also loads the model (~10 s)
        val gaveUp = java.util.concurrent.atomic.AtomicBoolean(false)
        val firstSound = java.util.concurrent.atomic.AtomicBoolean(false)
        main.postDelayed({
            if (gen == generation.get() && !firstSound.get() && gaveUp.compareAndSet(false, true)) {
                XLog.w(TAG, "dhvaani: no sound after ${DHVAANI_FIRST_SOUND_MS} ms; using android voice")
                // Too slow only if the model was already loaded; a cold start just loads on (next reply tries again).
                if (wasLoaded) DhVaani.markTooSlow()
                showProblem("DhVaani is taking too long; the phone voice speaks this time.")
                speakWithAndroid(text, gen)
            }
        }, DHVAANI_FIRST_SOUND_MS)
        worker.execute {
            val parts = speechChunks(text)
            for ((index, part) in parts.withIndex()) {
                if (gen != generation.get() || gaveUp.get()) return@execute
                try {
                    val pcm = DhVaani.synthesize(part) { gen != generation.get() || gaveUp.get() }
                        ?: if (gen != generation.get() || gaveUp.get()) return@execute else error("DhVaani returned no audio")
                    if (index == 0 && !firstSound.compareAndSet(false, true)) return@execute
                    if (index == 0 && gaveUp.get()) return@execute
                    if (gen == generation.get() && !playPcm(pcm, gen)) error("DhVaani playback failed")
                    if (index == parts.lastIndex) finished(gen)
                } catch (e: Throwable) { // includes OutOfMemoryError and native load errors
                    if (gen != generation.get() || gaveUp.get()) return@execute
                    XLog.e(TAG, "dhvaani failed; using android voice", e)
                    showProblem("DhVaani failed: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(160)}")
                    if (gen == generation.get() && gaveUp.compareAndSet(false, true)) speakWithAndroid(parts.drop(index).joinToString(" "), gen)
                    return@execute
                }
            }
        }
    }

    @Volatile private var slowToastShown = false

    // ------------------------------------------------------------------ Android built-in voice

    /** How long the engine gets to produce the first sound before we try the other kind of voice. */
    private const val START_TIMEOUT_MS = 8_000L

    private class Attempt(val text: String, val gen: Int, val offlineOnly: Boolean) {
        @Volatile var started = false
        @Volatile var failed = false
        @Volatile var lastPart = ""
        val id = "reply-$gen-${if (offlineOnly) "offline" else "auto"}"
    }

    private val main = Handler(Looper.getMainLooper())
    private var androidTts: TextToSpeech? = null
    private var androidTtsReady = false
    private var waiting: Attempt? = null
    @Volatile private var speaking: Attempt? = null

    /** Speaks the sample with the phone's voice, whatever voice is selected. */
    fun testPhoneVoice() {
        val gen = generation.incrementAndGet()
        stopPlayback()
        speakWithAndroid(TEST_PHRASE, gen)
    }

    private fun showProblem(message: String) {
        main.post { Toast.makeText(BhavishyaApplication.instance, message, Toast.LENGTH_LONG).show() }
    }

    private fun speakWithAndroid(text: String, gen: Int) {
        speakWithAndroid(Attempt(text, gen, offlineOnly = false))
    }

    @Synchronized
    private fun speakWithAndroid(attempt: Attempt) {
        waiting = attempt
        if (androidTtsReady) { flushAndroid(); return }
        if (androidTts != null) return // still starting; the latest text is spoken when ready
        XLog.i(TAG, "android tts: starting engine")
        androidTts = TextToSpeech(BhavishyaApplication.instance) { status -> onAndroidTtsInit(status) }
    }

    private fun onAndroidTtsInit(status: Int) {
        // Posted so the engine field is assigned even if the callback fires inside the constructor.
        main.post {
            synchronized(this) {
                if (status == TextToSpeech.SUCCESS) {
                    androidTtsReady = true
                    androidTts?.setAudioAttributes(speechAttributes)
                    androidTts?.setOnUtteranceProgressListener(speechListener)
                    flushAndroid()
                } else {
                    XLog.e(TAG, "android tts: engine unavailable, status=$status")
                    val failedGen = waiting?.gen
                    resetAndroid()
                    waiting = null
                    if (failedGen != null) finished(failedGen)
                    showProblem("Phone voice couldn't start (status $status). Check Text-to-speech in phone settings.")
                }
            }
        }
    }

    @Synchronized
    private fun flushAndroid() {
        val attempt = waiting ?: return
        waiting = null
        val tts = androidTts ?: return
        if (attempt.gen != generation.get()) return
        var locale = VoiceLang.ttsLocale(attempt.text)   // Q239: the chosen voice language when the text is in it
        if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
            XLog.w(TAG, "android tts: language not available: $locale; using the phone's language")
            locale = Locale.getDefault()
            tts.setLanguage(locale)
        }
        chooseVoice(tts, locale.language, attempt.offlineOnly)
        warnIfMuted()
        speaking = attempt
        // One utterance per sentence, so sound starts without waiting for the whole reply.
        val parts = speechChunks(attempt.text)
        attempt.lastPart = "${attempt.id}-${parts.lastIndex}"
        var result = TextToSpeech.SUCCESS
        for ((index, part) in parts.withIndex()) {
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            result = tts.speak(part, mode, null, "${attempt.id}-$index")
            if (result != TextToSpeech.SUCCESS) break
        }
        XLog.i(TAG, "android tts: speak id=${attempt.id} parts=${parts.size} result=$result")
        if (result != TextToSpeech.SUCCESS) {
            // The engine connection can die; drop it so the next try starts a fresh one.
            resetAndroid()
            onSpeakFailed(attempt, result)
            return
        }
        main.postDelayed({
            if (!attempt.started && attempt.gen == generation.get()) {
                XLog.w(TAG, "android tts: no sound after ${START_TIMEOUT_MS}ms id=${attempt.id}")
                onSpeakFailed(attempt, TextToSpeech.ERROR_NETWORK_TIMEOUT)
            }
        }, START_TIMEOUT_MS)
    }

    private fun resetAndroid() {
        androidTts?.let { runCatching { it.shutdown() } }
        androidTts = null
        androidTtsReady = false
    }

    /** The internet voice gets one retry with an installed voice; after that the user is told why. */
    private fun onSpeakFailed(attempt: Attempt, errorCode: Int) {
        if (attempt.failed || attempt.gen != generation.get()) return
        attempt.failed = true
        if (!attempt.offlineOnly) {
            XLog.w(TAG, "android tts: error $errorCode, retrying with an installed voice")
            main.post { if (attempt.gen == generation.get()) speakWithAndroid(Attempt(attempt.text, attempt.gen, offlineOnly = true)) }
            return
        }
        XLog.e(TAG, "android tts: failed, error $errorCode")
        finished(attempt.gen)
        showProblem("Phone voice failed (error $errorCode). Open the phone's Text-to-speech settings and play the sample there.")
    }

    private val speechListener = object : UtteranceProgressListener() {
        private fun attemptFor(utteranceId: String?) =
            speaking?.takeIf { utteranceId?.startsWith("${it.id}-") == true }

        override fun onStart(utteranceId: String?) {
            attemptFor(utteranceId)?.started = true
            XLog.i(TAG, "android tts: started $utteranceId")
        }

        override fun onDone(utteranceId: String?) {
            XLog.d(TAG, "android tts: done $utteranceId")
            attemptFor(utteranceId)?.takeIf { it.lastPart == utteranceId }?.let { finished(it.gen) }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = onError(utteranceId, TextToSpeech.ERROR)

        override fun onError(utteranceId: String?, errorCode: Int) {
            XLog.e(TAG, "android tts: error $errorCode for $utteranceId")
            attemptFor(utteranceId)?.let { onSpeakFailed(it, errorCode) }
        }
    }

    /** Online: the engine's internet voice if it has one. Offline or retrying: an installed voice. */
    private fun chooseVoice(tts: TextToSpeech, language: String, offlineOnly: Boolean) {
        runCatching {
            val usable = tts.voices.orEmpty().filter {
                it.locale.language == language &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }
            val wantNetwork = !offlineOnly && isOnline()
            val preferred = usable.filter { it.isNetworkConnectionRequired == wantNetwork }
                .ifEmpty { usable.filter { !it.isNetworkConnectionRequired } }
            val voice = preferred.maxWithOrNull(
                compareBy<android.speech.tts.Voice>({ it.locale.country == "IN" }, { it.quality })
            )
            if (voice != null) tts.setVoice(voice)
            XLog.i(TAG, "android tts: engine=${tts.defaultEngine} language=$language voice=${voice?.name} " +
                "network=${voice?.isNetworkConnectionRequired} usable=${usable.size}")
        }.onFailure { XLog.w(TAG, "android tts: couldn't pick a voice: ${it.javaClass.simpleName}") }
    }

    private fun isOnline(): Boolean = runCatching {
        val manager = BhavishyaApplication.instance.getSystemService(ConnectivityManager::class.java)
        manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)

    private fun warnIfMuted() {
        val audio = BhavishyaApplication.instance.getSystemService(AudioManager::class.java)
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            XLog.w(TAG, "android tts: media volume is 0")
            showProblem("Media volume is 0. Turn it up to hear Bhavishya.")
        }
    }

    // ------------------------------------------------------------------ providers

    private sealed class Synth {
        class Ok(val audio: Audio) : Synth()
        /** [tryNextModel]: the key is fine but this model isn't (Gemini preview names change). */
        /** [cooldownMs]: how long replies skip this key and use the phone voice. */
        class Fail(val message: String, val tryNextModel: Boolean = false, val cooldownMs: Long = 60_000L) : Synth()
    }

    private fun noNetwork() =
        Synth.Fail("Couldn't reach the voice service. Check your internet and try again.", cooldownMs = 30_000L)

    private fun gemini(apiKey: String, model: String, voice: String, text: String, http: OkHttpClient = client): Synth {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                    .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
        val request = Request.Builder()
            .url(GEMINI_ENDPOINT.format(model))
            .header("x-goog-api-key", apiKey) // header, not ?key=, so the key never lands in URL logs
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            http.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!response.isSuccessful) {
                    val msg = json?.optJSONObject("error")?.optString("message").orEmpty()
                    XLog.w(TAG, "gemini HTTP ${response.code} model=$model")
                    val badKey = response.code == 401 ||
                        (response.code == 403 && !msg.contains("model", ignoreCase = true)) ||
                        (response.code == 400 && msg.contains("API key", ignoreCase = true))
                    return when {
                        badKey -> Synth.Fail("Google rejected this key (HTTP ${response.code}: ${msg.take(120)}). Check it at aistudio.google.com/apikey.",
                            cooldownMs = LONG_COOLDOWN_MS)
                        response.code == 404 -> Synth.Fail("Gemini voice isn't available for this key yet.", tryNextModel = true)
                        response.code == 429 -> Synth.Fail("This key has used up its Gemini quota. Try later or use another key.",
                            cooldownMs = LONG_COOLDOWN_MS)
                        else -> Synth.Fail(
                            msg.takeIf { it.isNotBlank() }?.take(160) ?: "Gemini voice failed (HTTP ${response.code}).",
                            tryNextModel = response.code == 400
                        )
                    }
                }
                val data = json?.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?.let { parts ->
                        (0 until parts.length()).firstNotNullOfOrNull { i ->
                            parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data")?.takeIf { it.isNotEmpty() }
                        }
                    }
                    ?: return Synth.Fail("Gemini answered without audio.", tryNextModel = true)
                Synth.Ok(Audio(Base64.decode(data, Base64.DEFAULT), isMp3 = false))
            }
        } catch (e: Exception) {
            XLog.w(TAG, "gemini failed: ${e.javaClass.simpleName}")
            noNetwork()
        }
    }

    private fun elevenLabs(apiKey: String, model: String, voice: String, text: String, http: OkHttpClient = client): Synth {
        val body = JSONObject().put("text", text).put("model_id", model)
        val request = Request.Builder()
            .url(ELEVEN_ENDPOINT.format(voice))
            .header("xi-api-key", apiKey)
            .header("Accept", "audio/mpeg")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val raw = response.body?.string().orEmpty()
                    val detail = runCatching { JSONObject(raw).optJSONObject("detail") }.getOrNull()
                    val status = detail?.optString("status").orEmpty()
                    val msg = detail?.optString("message").orEmpty()
                    XLog.w(TAG, "elevenlabs HTTP ${response.code} status=$status")
                    return when {
                        status.contains("quota", ignoreCase = true) || msg.contains("credits", ignoreCase = true) ->
                            Synth.Fail("This ElevenLabs key has no characters left this month.", cooldownMs = LONG_COOLDOWN_MS)
                        response.code == 401 || response.code == 403 ->
                            Synth.Fail("ElevenLabs rejected this key. Create one at elevenlabs.io → Settings → API keys with Text to Speech access.")
                        response.code == 429 -> Synth.Fail("ElevenLabs is busy or this key hit its limit. Try again in a moment.")
                        else -> Synth.Fail(msg.takeIf { it.isNotBlank() }?.take(160) ?: "ElevenLabs voice failed (HTTP ${response.code}).")
                    }
                }
                val bytes = response.body?.bytes() ?: ByteArray(0)
                if (bytes.size < 512) Synth.Fail("ElevenLabs answered without audio.")
                else Synth.Ok(Audio(bytes, isMp3 = true))
            }
        } catch (e: Exception) {
            XLog.w(TAG, "elevenlabs failed: ${e.javaClass.simpleName}")
            noNetwork()
        }
    }

    // ------------------------------------------------------------------ playback

    private val speechAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            // Media volume: the assistant stream has its own volume that volume keys may not reach.
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private fun playNow(audio: Audio, gen: Int): Boolean {
        if (audio.bytes.isEmpty()) return false
        return try {
            if (audio.isMp3) playMp3(audio.bytes, gen) else playPcm(audio.bytes, gen)
        } catch (e: Exception) {
            XLog.e(TAG, "voice playback could not start", e)
            false
        }
    }

    private fun playPcm(pcm: ByteArray, gen: Int, sampleRate: Int = PCM_SAMPLE_RATE): Boolean {
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(speechAttributes)
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        try {
            t.play()
            var offset = 0
            while (offset < pcm.size && gen == generation.get()) {
                val n = t.write(pcm, offset, minOf(4096, pcm.size - offset))
                if (n <= 0) return false
                offset += n
            }
            if (gen == generation.get()) {
                // Let the tail finish before releasing.
                val frames = pcm.size / 2
                val deadline = System.currentTimeMillis() + 3_000
                while (gen == generation.get() && t.playbackHeadPosition < frames && System.currentTimeMillis() < deadline) {
                    Thread.sleep(50)
                }
            }
            return gen == generation.get() && t.playbackHeadPosition >= pcm.size / 2
        } catch (e: Exception) {
            XLog.w(TAG, "pcm playback failed: ${e.javaClass.simpleName}")
            return false
        } finally {
            runCatching { t.stop() }
            t.release()
            if (track === t) track = null
        }
    }

    private fun playMp3(mp3: ByteArray, gen: Int): Boolean {
        val file = File(BhavishyaApplication.instance.cacheDir, "voice-reply.mp3")
        val done = CountDownLatch(1)
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        var mp: MediaPlayer? = null
        try {
            file.writeBytes(mp3)
            if (gen != generation.get()) return false
            val created = MediaPlayer()
            mp = created
            created.setAudioAttributes(speechAttributes)
            created.setDataSource(file.absolutePath)
            created.setOnCompletionListener { completed.set(true); done.countDown() }
            created.setOnErrorListener { _, _, _ -> done.countDown(); true }
            created.prepare()
            player = created
            created.start()
            // Wait for the end (or a newer speak/stop), so the worker plays one reply at a time.
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                if (gen != generation.get()) break
            }
            return gen == generation.get() && completed.get()
        } catch (e: Exception) {
            XLog.w(TAG, "mp3 playback failed: ${e.javaClass.simpleName}")
            return false
        } finally {
            mp?.let { runCatching { it.stop() }; it.release() }
            if (player === mp) player = null
            file.delete()
        }
    }

    private fun stopPlayback() {
        androidTts?.let { runCatching { it.stop() } }
        track?.let { runCatching { it.pause(); it.flush() } }
        player?.let { runCatching { it.pause() } }
    }

    /** Drops markdown/links/emoji noise so the voice reads only words. */
    private fun cleanForSpeech(text: String): String {
        return text
            .replace("```", " ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
            .replace(Regex("[*_#`>|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun speechChunks(text: String): List<String> = text
        .split(Regex("(?<=[.!?।॥])\\s+"))
        .filter { it.isNotBlank() }
        .flatMap { sentence ->
            val chunks = mutableListOf<String>()
            var start = 0
            while (start < sentence.length) {
                var end = (start + MAX_CHARS).coerceAtMost(sentence.length)
                if (end < sentence.length) {
                    val wordEnd = sentence.lastIndexOf(' ', end - 1)
                    if (wordEnd > start) end = wordEnd + 1
                    else if (Character.isHighSurrogate(sentence[end - 1])) end--
                }
                chunks.add(sentence.substring(start, end).trim())
                start = end
            }
            chunks.filter { it.isNotEmpty() }
        }

    private fun cloudChunks(text: String): List<String> {
        val chunks = mutableListOf<String>()
        var current = ""
        for (part in speechChunks(text)) {
            if (current.isNotEmpty() && current.length + 1 + part.length > MAX_CHARS) {
                chunks.add(current)
                current = ""
            }
            current = if (current.isEmpty()) part else "$current $part"
        }
        if (current.isNotEmpty()) chunks.add(current)
        return chunks
    }

    /** AES-GCM file with a non-exportable Android Keystore key (same scheme as the auth session). */
    private class KeyFile(context: Context) {
        private val file = AtomicFile(File(context.noBackupFilesDir, "voice-key.enc"))
        private val alias = "bhavishya.voice.key.v1"

        private fun key(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(alias, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
            }.generateKey()
        }

        fun read(): Settings? {
            if (!file.baseFile.exists()) return null
            val bytes = file.readFully()
            if (bytes.size <= 28) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
            val apiKey = json.optString("apiKey").takeIf { it.isNotBlank() } ?: return null
            val provider = Provider.from(json.optString("provider"))
            val defaultModel = if (provider == Provider.GEMINI) GEMINI_MODELS.first() else ELEVEN_MODEL
            val defaultVoice = if (provider == Provider.GEMINI) GEMINI_VOICE else ELEVEN_VOICE
            return Settings(provider, apiKey, json.optString("model", defaultModel), json.optString("voice", defaultVoice))
        }

        fun write(s: Settings) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val plain = JSONObject()
                .put("provider", s.provider.id).put("apiKey", s.apiKey).put("model", s.model).put("voice", s.voice)
                .toString()
            val stream = file.startWrite()
            try {
                stream.write(cipher.iv)
                stream.write(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }

        fun clear() = file.delete()
    }
}
