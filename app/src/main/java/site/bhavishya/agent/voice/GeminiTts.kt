// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Optional "Bring your own key" voice: the user's own Google AI Studio key speaks Bhavishya's
 * replies with Gemini TTS. The key never goes to our backend — the phone calls Google directly,
 * so usage is billed to the user's AI Studio quota.
 *
 * A key is saved only after it has produced real audio ([testKey]); a key that fails is never
 * stored. With no key, nothing is spoken (the app works exactly as before).
 */
object GeminiTts {
    private const val TAG = "GeminiTts"
    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent"
    /** Newest first. Preview model names change; the test remembers the first one that works. */
    private val MODELS = listOf("gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")
    const val DEFAULT_VOICE = "Kore"
    /** Gemini TTS returns raw PCM: 24 kHz, mono, 16-bit little-endian. */
    private const val SAMPLE_RATE = 24_000
    /** Long replies cost the user's quota and take long to speak; read only the start. */
    private const val MAX_CHARS = 600

    const val TEST_PHRASE = "Namaste! Main Bhavishya hoon. Meri awaaz ab taiyaar hai."

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
    private val worker = Executors.newSingleThreadExecutor()
    /** Bumped on every new speak/stop so an older, slower request never plays over a newer one. */
    private val generation = AtomicInteger(0)
    @Volatile private var track: AudioTrack? = null

    data class Settings(val apiKey: String, val model: String, val voice: String)

    /** Result of checking a key. On success the audio is already decoded so it can be played. */
    sealed class TestResult {
        data class Ok(val model: String, val pcm: ByteArray) : TestResult()
        data class Failed(val message: String) : TestResult()
    }

    // ------------------------------------------------------------------ settings

    private val store by lazy { KeyFile(BhavishyaApplication.instance) }
    @Volatile private var cached: Settings? = null
    @Volatile private var loaded = false

    fun settings(): Settings? {
        if (!loaded) {
            cached = runCatching { store.read() }.onFailure { XLog.w(TAG, "key store unreadable: ${it.javaClass.simpleName}") }.getOrNull()
            loaded = true
        }
        return cached
    }

    fun isEnabled(): Boolean = settings() != null

    /** Shows the key as AIza…wxyz so the user can recognise it without exposing it. */
    fun maskedKey(): String? = settings()?.apiKey?.let { k -> if (k.length > 10) k.take(4) + "…" + k.takeLast(4) else "••••" }

    /** Only call with a key that just passed [testKey]. */
    fun save(apiKey: String, model: String, voice: String = DEFAULT_VOICE) {
        val s = Settings(apiKey.trim(), model, voice)
        store.write(s)
        cached = s
        loaded = true
    }

    fun remove() {
        stop()
        store.clear()
        cached = null
        loaded = true
    }

    /** Cheap local check before spending a network call: AI Studio keys look like "AIza…". */
    fun looksLikeKey(raw: String): Boolean = raw.trim().let { it.length in 30..80 && it.startsWith("AIza") && !it.any(Char::isWhitespace) }

    // ------------------------------------------------------------------ test + speak

    /** Blocking (call off the main thread). Tries each model until one returns audio. */
    fun testKey(apiKey: String, voice: String = DEFAULT_VOICE): TestResult {
        val key = apiKey.trim()
        if (!looksLikeKey(key)) return TestResult.Failed("This doesn't look like a Google AI Studio key (it starts with \"AIza\").")
        var last: TestResult.Failed = TestResult.Failed("Couldn't reach Google. Check your internet and try again.")
        for (model in MODELS) {
            when (val r = synthesize(key, model, voice, TEST_PHRASE)) {
                is Synth.Audio -> return TestResult.Ok(model, r.pcm)
                is Synth.BadKey -> return TestResult.Failed(r.message) // same key fails on every model
                is Synth.ModelUnavailable -> last = TestResult.Failed(r.message) // try the next model
                is Synth.Error -> last = TestResult.Failed(r.message)
            }
        }
        return last
    }

    /** Speaks [text] with the saved key, replacing anything still playing. No key → does nothing. */
    fun speak(text: String) {
        val s = settings() ?: return
        val clean = cleanForSpeech(text)
        if (clean.isBlank()) return
        val gen = generation.incrementAndGet()
        stopPlayback()
        worker.execute {
            if (gen != generation.get()) return@execute
            when (val r = synthesize(s.apiKey, s.model, s.voice, clean)) {
                is Synth.Audio -> if (gen == generation.get()) play(r.pcm, gen)
                is Synth.BadKey -> XLog.w(TAG, "saved key rejected: ${r.message}")
                is Synth.ModelUnavailable, is Synth.Error -> XLog.w(TAG, "speak failed")
            }
        }
    }

    /** Plays already-generated audio (the test sample). */
    fun playPcm(pcm: ByteArray) {
        val gen = generation.incrementAndGet()
        stopPlayback()
        worker.execute { if (gen == generation.get()) play(pcm, gen) }
    }

    fun stop() {
        generation.incrementAndGet()
        stopPlayback()
    }

    // ------------------------------------------------------------------ internals

    private sealed class Synth {
        class Audio(val pcm: ByteArray) : Synth()
        class BadKey(val message: String) : Synth()
        class ModelUnavailable(val message: String) : Synth()
        class Error(val message: String) : Synth()
    }

    private fun synthesize(apiKey: String, model: String, voice: String, text: String): Synth {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                    .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
        val request = Request.Builder()
            .url(ENDPOINT.format(model))
            .header("x-goog-api-key", apiKey) // header, not ?key=, so the key never lands in URL logs
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!response.isSuccessful) {
                    val err = json?.optJSONObject("error")
                    val status = err?.optString("status").orEmpty()
                    val msg = err?.optString("message").orEmpty()
                    XLog.w(TAG, "HTTP ${response.code} $status model=$model")
                    val badKey = response.code == 401 ||
                        (response.code == 403 && !msg.contains("model", ignoreCase = true)) ||
                        (response.code == 400 && msg.contains("API key", ignoreCase = true))
                    return when {
                        badKey -> Synth.BadKey("Google rejected this key. Copy it again from aistudio.google.com/apikey.")
                        response.code == 404 -> Synth.ModelUnavailable("Gemini voice isn't available for this key yet.")
                        response.code == 429 -> Synth.Error("This key has used up its Gemini quota. Try later or use another key.")
                        else -> Synth.Error(msg.takeIf { it.isNotBlank() }?.take(160) ?: "Gemini voice failed (HTTP ${response.code}).")
                    }
                }
                val data = json?.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?.let { parts -> (0 until parts.length()).firstNotNullOfOrNull { i -> parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data")?.takeIf { it.isNotEmpty() } } }
                    ?: return Synth.Error("Gemini answered without audio.")
                Synth.Audio(Base64.decode(data, Base64.DEFAULT))
            }
        } catch (e: Exception) {
            XLog.w(TAG, "synthesize failed: ${e.javaClass.simpleName}")
            Synth.Error("Couldn't reach Google. Check your internet and try again.")
        }
    }

    private fun play(pcm: ByteArray, gen: Int) {
        if (pcm.isEmpty()) return
        val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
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
                if (n <= 0) break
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
        } catch (e: Exception) {
            XLog.w(TAG, "playback failed: ${e.javaClass.simpleName}")
        } finally {
            runCatching { t.stop() }
            t.release()
            if (track === t) track = null
        }
    }

    private fun stopPlayback() {
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    /** Drops markdown/links/emoji noise so the voice reads only words. */
    private fun cleanForSpeech(text: String): String {
        var t = text
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("[*_#`>|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (t.length > MAX_CHARS) {
            val cut = t.lastIndexOfAny(charArrayOf('.', '!', '?', '।'), MAX_CHARS)
            t = if (cut > MAX_CHARS / 2) t.substring(0, cut + 1) else t.take(MAX_CHARS)
        }
        return t
    }

    /** AES-GCM file with a non-exportable Android Keystore key (same scheme as the auth session). */
    private class KeyFile(context: Context) {
        private val file = AtomicFile(File(context.noBackupFilesDir, "gemini-voice.enc"))
        private val alias = "bhavishya.gemini.voice.v1"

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
            return Settings(apiKey, json.optString("model", MODELS.first()), json.optString("voice", DEFAULT_VOICE))
        }

        fun write(s: Settings) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val plain = JSONObject().put("apiKey", s.apiKey).put("model", s.model).put("voice", s.voice).toString()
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
