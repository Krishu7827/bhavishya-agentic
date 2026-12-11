// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
package site.bhavishya.agent.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.widget.Toast
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.security.KeyStore
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One cancellable worker for replies, narration, previews and task speech. */
object VoiceTts {
    private const val TAG = "VoiceTts"
    private const val ELEVEN_MODEL = "eleven_flash_v2_5"
    private const val ELEVEN_VOICE = "JBFqnCBsd6RMkjVDRZzb"
    private const val GEMINI_VOICE = "Kore"
    private const val MAX_CHARS = 600
    private const val STEP_STALE_MS = 6_000L
    const val TEST_PHRASE = "Namaste! Main Bhavishya hoon. Meri awaaz ab taiyaar hai."

    enum class Provider(val id: String, val label: String, val keyHint: String, val keyPage: String, val keyPageLabel: String) {
        GEMINI("gemini", "Gemini", "Paste key (AQ.… or AIza…)", "https://aistudio.google.com/apikey", "Get a key from Google AI Studio"),
        ELEVENLABS("elevenlabs", "ElevenLabs", "Paste key (usually starts with sk_…)", "https://elevenlabs.io/app/settings/api-keys", "Get a key from ElevenLabs");
        companion object {
            fun from(id: String?): Provider = entries.firstOrNull { it.id == id } ?: GEMINI
        }
    }

    data class Settings(val provider: Provider, val apiKey: String, val model: String, val voice: String)
    data class Playback(val provider: String, val streaming: Boolean)
    sealed class TestResult {
        class Ok(val model: String) : TestResult()
        class Failed(val message: String) : TestResult()
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger(0)
    private val turn = Any()
    private var busyGen = -1
    private var nextStep: Pair<String, Long>? = null
    private var toolSpeechGeneration: Int? = null
    private var active: SpeechStream? = null
    private val store by lazy { KeyFile(BhavishyaApplication.instance) }
    @Volatile private var cached: Settings? = null
    @Volatile private var loaded = false
    @Volatile private var settingsFailure: String? = null

    @Synchronized
    fun settings(): Settings? {
        if (!loaded) {
            try {
                val old = store.read()
                val migrated = if (old?.provider == Provider.GEMINI && old.model in setOf("gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")) {
                    old.copy(model = CloudSpeech.GEMINI_MODEL).also {
                        store.write(it)
                        XLog.i(TAG, "Gemini model migrated: ${old.model} -> ${it.model}; key and voice preserved")
                        showProblem(BhavishyaApplication.instance.getString(R.string.vs_stream_model_migrated))
                    }
                } else old
                cached = migrated
                migrateRemovedVoices()
                loaded = true
            } catch (e: Exception) {
                XLog.e(TAG, "Voice settings could not be loaded", e)
                cached = null
                settingsFailure = BhavishyaApplication.instance.getString(R.string.vs_settings_unreadable)
                loaded = true
                showProblem(checkNotNull(settingsFailure))
            }
        }
        return cached
    }

    fun settingsProblem(): String? { settings(); return settingsFailure }

    private fun migrateRemovedVoices() {
        val selected = KVUtils.getString("piper_voice", "").isNotEmpty() || KVUtils.getBoolean("voice_dhvaani_selected", false)
        KVUtils.remove("piper_voice", "voice_dhvaani_selected", "voice_dhvaani_slowness_x10")
        if (selected) {
            XLog.i(TAG, "Removed local voice selection cleared; remaining saved cloud voice or Android is active; downloads untouched")
            showProblem(BhavishyaApplication.instance.getString(R.string.vs_removed_engine_migrated))
        }
    }

    fun isEnabled(): Boolean = settings() != null || ChirpTts.selected() != null
    fun activeLabel(): String? {
        val saved = settings()
        return ChirpTts.selected()?.let { "Bhavishya Voice · ${it.languageCode}" } ?: saved?.provider?.label
    }
    fun maskedKey(): String? = settings()?.apiKey?.let { if (it.length > 10) it.take(4) + "…" + it.takeLast(4) else "••••" }
    fun voiceLabel(s: Settings): String = when {
        s.provider == Provider.GEMINI -> s.voice
        s.voice == ELEVEN_VOICE -> "George"
        else -> "ID " + s.voice.take(6) + "…"
    }
    fun elevenVoiceId(): String = settings()?.takeIf { it.provider == Provider.ELEVENLABS && it.voice != ELEVEN_VOICE }?.voice.orEmpty()

    @Synchronized
    fun save(provider: Provider, apiKey: String, model: String, gen: Int) = synchronized(turn) {
        checkPreview(gen)
        val voice = settings()?.takeIf { it.provider == Provider.ELEVENLABS && provider == Provider.ELEVENLABS }?.voice ?: ELEVEN_VOICE
        val saved = Settings(provider, apiKey.trim(), model, if (provider == Provider.GEMINI) GEMINI_VOICE else voice)
        store.write(saved)
        cached = saved
        settingsFailure = null
        loaded = true
        ChirpTts.clear()
        XLog.i(TAG, "saved provider=${provider.id} model=$model")
    }

    @Synchronized
    fun remove() = synchronized(turn) {
        cancelPreview(interruptSpeech())
        store.clear()
        cached = null
        settingsFailure = null
        loaded = true
        XLog.i(TAG, "removed BYOK voice")
    }

    fun looksLikeKey(provider: Provider, raw: String): Boolean {
        val key = raw.trim()
        if (key.any(Char::isWhitespace)) return false
        return when (provider) {
            Provider.GEMINI -> key.length in 20..200
            Provider.ELEVENLABS -> key.length in 24..120 && key.all { it.isLetterOrDigit() || it == '_' || it == '-' }
        }
    }

    suspend fun testKey(provider: Provider, apiKey: String, gen: Int): TestResult {
        val key = apiKey.trim()
        if (!looksLikeKey(provider, key)) return TestResult.Failed("Paste the whole ${provider.label} API key without spaces.")
        val model = if (provider == Provider.GEMINI) CloudSpeech.GEMINI_MODEL else ELEVEN_MODEL
        val voice = if (provider == Provider.GEMINI) GEMINI_VOICE else settings()?.takeIf { it.provider == provider }?.voice ?: ELEVEN_VOICE
        return testPreview(Settings(provider, key, model, voice), gen)
    }

    suspend fun setElevenVoice(voiceId: String, gen: Int): TestResult {
        val saved = settings()?.takeIf { it.provider == Provider.ELEVENLABS } ?: return TestResult.Failed("Save an ElevenLabs key first.")
        val id = voiceId.trim().ifEmpty { ELEVEN_VOICE }
        if (id.length !in 10..40 || !id.all { it.isLetterOrDigit() }) return TestResult.Failed("Copy the voice ID from ElevenLabs (10-40 letters and digits).")
        val updated = saved.copy(voice = id)
        val result = testPreview(updated, gen)
        if (result is TestResult.Ok) {
            synchronized(this) { synchronized(turn) {
                checkPreview(gen)
                check(settings() == saved) { "Voice settings changed while testing. Try again." }
                store.write(updated)
                cached = updated
            } }
            XLog.i(TAG, "ElevenLabs voice saved after streamed playback")
        }
        return result
    }

    private suspend fun testPreview(settings: Settings, gen: Int): TestResult = try {
        playPreview(TEST_PHRASE, gen, saved = settings)
        TestResult.Ok(settings.model)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        XLog.e(TAG, "${settings.provider.id} streaming preview failed", e)
        TestResult.Failed(e.message ?: "Voice preview failed.")
    }

    internal fun reserveToolSpeech(): Int = synchronized(turn) {
        check(toolSpeechGeneration == null) { "Speech is already reserved by a tool." }
        nextStep = null
        generation.incrementAndGet().also {
            toolSpeechGeneration = it
            busyGen = -1
            active?.cancel()
            XLog.i(TAG, "tool speech reserved: generation=$it; automatic speech muted")
        }
    }

    internal fun ownsToolSpeech(gen: Int): Boolean = synchronized(turn) { toolSpeechGeneration == gen && generation.get() == gen }
    internal fun releaseToolSpeech(gen: Int) = synchronized(turn) {
        if (toolSpeechGeneration != gen) return@synchronized
        if (generation.compareAndSet(gen, gen + 1)) active?.cancel()
        toolSpeechGeneration = null
        busyGen = -1
        nextStep = null
        XLog.i(TAG, "tool speech released: generation=$gen")
    }

    internal fun speakTool(text: String, gen: Int) = worker.submit<Playback> {
        check(ownsToolSpeech(gen)) { "Speech cancelled or replaced." }
        perform(text, gen, speakerRequired = true)
    }

    fun isSpeaking(): Boolean = synchronized(turn) { busyGen == generation.get() }
    fun speakStep(text: String) {
        synchronized(turn) {
            if (toolSpeechGeneration != null) { XLog.d(TAG, "step suppressed: tool speech reserved"); return }
            if (busyGen == generation.get()) { nextStep = text to SystemClock.elapsedRealtime(); return }
            start(text)
        }
    }
    fun speak(text: String) { synchronized(turn) { nextStep = null; start(text) } }
    fun testPhoneVoice() { synchronized(turn) { nextStep = null; start(TEST_PHRASE, nativeOnly = true) } }

    private fun start(text: String, nativeOnly: Boolean = false) {
        val clean = cleanForSpeech(text)
        if (clean.isBlank()) return
        val gen = synchronized(turn) {
            if (toolSpeechGeneration != null) { XLog.d(TAG, "speech suppressed: tool speech reserved"); return }
            generation.incrementAndGet().also { busyGen = it; active?.cancel() }
        }
        worker.execute {
            try {
                perform(clean, gen, nativeOnly = nativeOnly)
            } catch (e: CancellationException) {
                XLog.i(TAG, "speech cancelled generation=$gen")
            } catch (e: Exception) {
                if (gen == generation.get()) {
                    XLog.e(TAG, "speech failed generation=$gen; no replay/fallback", e)
                    showProblem(e.message ?: "Speech failed. Retry explicitly.")
                }
            } finally { finished(gen) }
        }
    }

    private fun finished(gen: Int) = synchronized(turn) {
        if (gen != generation.get()) return@synchronized
        busyGen = -1
        val next = nextStep.also { nextStep = null }
        if (next != null && SystemClock.elapsedRealtime() - next.second < STEP_STALE_MS) start(next.first)
    }

    private fun perform(text: String, gen: Int, speakerRequired: Boolean = false,
                        chirp: ChirpTts.Selection? = null, saved: Settings? = null, nativeOnly: Boolean = false): Playback {
        val sink = SpeechStream(speakerRequired) { gen == generation.get() }
        synchronized(turn) { sink.checkActive(); active = sink; busyGen = gen }
        try {
            sink.checkOutput()
            val selection = if (nativeOnly || saved != null) null else chirp ?: ChirpTts.selected()
            val byok = if (nativeOnly || selection != null) null else saved ?: settings().also {
                settingsFailure?.let { message -> error(message) }
            }
            val provider = if (selection != null) "Chirp" else byok?.provider?.label ?: "Android"
            XLog.i(TAG, "speech start generation=$gen provider=$provider chars=${text.length} tool=$speakerRequired")
            var tone: String? = null
            val spoken = if (selection != null && !speakerRequired) {
                val cues = Regex("😊|🙂|😄|😁|😀|😃|🥰|😍|❤(?:️)?|🎉|😢|😭|😔|😞|💔|(?i::smile:|:blush:)")
                val moods = cues.findAll(text).map { if (it.value in setOf("😢", "😭", "😔", "😞", "💔")) "gentle" else "cheerful" }.toSet()
                tone = moods.singleOrNull()
                text.replace(cues, " ").trim()
            } else text
            check(spoken.isNotBlank()) { "No words to speak." }
            val parts = speechChunks(spoken)
            if (selection == null && byok == null) {
                AndroidSpeech.speak(parts, sink, speakerRequired)
            } else {
                for (part in parts) {
                    sink.checkActive()
                    when {
                        selection != null -> ChirpTts.stream(part, selection, sink, tone)
                        byok != null -> CloudSpeech.stream(byok, part, sink)
                    }
                }
            }
            if (selection != null || byok != null) sink.finish() else sink.checkOutput()
            return Playback(provider, selection != null || byok != null)
        } finally {
            sink.close()
            synchronized(turn) { if (active === sink) active = null }
        }
    }

    fun stop() = synchronized(turn) {
        nextStep = null
        generation.incrementAndGet()
        busyGen = -1
        active?.cancel()
        XLog.i(TAG, "speech stopped; generation=${generation.get()}")
    }

    internal fun interruptSpeech(): Int = synchronized(turn) {
        check(toolSpeechGeneration == null) { "A task owns speech. Stop that task before previewing a voice." }
        nextStep = null
        generation.incrementAndGet().also { active?.cancel(); busyGen = it }
    }

    private fun checkPreview(gen: Int) {
        if (generation.get() != gen || toolSpeechGeneration != null) throw CancellationException("Voice preview was stopped or replaced.")
    }

    internal fun selectChirp(voice: ChirpTts.Voice, language: String) = synchronized(turn) {
        cancelPreview(interruptSpeech())
        ChirpTts.select(voice, language)
    }

    internal fun clearChirp() = synchronized(turn) {
        cancelPreview(interruptSpeech())
        ChirpTts.clear()
    }

    internal suspend fun playPreview(text: String, gen: Int, chirp: ChirpTts.Selection? = null,
                                     saved: Settings? = null, nativeOnly: Boolean = false): Unit = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancelPreview(gen) }
        worker.execute {
            try {
                perform(text, gen, chirp = chirp, saved = saved, nativeOnly = nativeOnly)
                continuation.resume(Unit)
            } catch (e: Exception) { continuation.resumeWithException(e) }
            finally { finished(gen) }
        }
    }

    internal fun cancelPreview(gen: Int) = synchronized(turn) {
        if (toolSpeechGeneration == null && generation.compareAndSet(gen, gen + 1)) {
            nextStep = null
            busyGen = -1
            active?.cancel()
            XLog.i(TAG, "preview cancelled generation=$gen")
        }
    }

    private fun showProblem(message: String) { main.post { Toast.makeText(BhavishyaApplication.instance, message, Toast.LENGTH_LONG).show() } }
    private fun cleanForSpeech(text: String): String = text.replace("```", " ")
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1").replace(Regex("[*_#`>|]"), "")
        .replace(Regex("\\s+"), " ").trim()

    private fun speechChunks(text: String): List<String> {
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = (start + MAX_CHARS).coerceAtMost(text.length)
            if (end < text.length) {
                val wordEnd = text.lastIndexOf(' ', end - 1)
                if (wordEnd > start) end = wordEnd + 1
                else if (Character.isHighSurrogate(text[end - 1])) end--
            }
            chunks.add(text.substring(start, end))
            start = end
        }
        return chunks
    }

    private class KeyFile(context: Context) {
        private val file = AtomicFile(File(context.noBackupFilesDir, "voice-key.enc"))
        private val alias = "bhavishya.voice.key.v1"
        private fun key(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(alias, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
        }
        fun read(): Settings? {
            if (!file.baseFile.exists()) return null
            val bytes = file.readFully()
            check(bytes.size > 28) { "Voice key file is incomplete." }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
            val apiKey = json.getString("apiKey")
            check(apiKey.isNotBlank()) { "Voice key file is empty." }
            val provider = Provider.from(json.optString("provider"))
            val defaultModel = if (provider == Provider.GEMINI) CloudSpeech.GEMINI_MODEL else ELEVEN_MODEL
            val defaultVoice = if (provider == Provider.GEMINI) GEMINI_VOICE else ELEVEN_VOICE
            return Settings(provider, apiKey, json.optString("model", defaultModel), json.optString("voice", defaultVoice))
        }
        fun write(s: Settings) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val plain = JSONObject().put("provider", s.provider.id).put("apiKey", s.apiKey).put("model", s.model).put("voice", s.voice).toString()
            val stream = file.startWrite()
            try {
                stream.write(cipher.iv)
                stream.write(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
                file.finishWrite(stream)
            } catch (e: Exception) { file.failWrite(stream); throw e }
        }
        fun clear() {
            file.delete()
            check(!file.baseFile.exists()) { "Could not remove saved voice key." }
        }
    }
}
