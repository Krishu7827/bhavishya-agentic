// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.TimeUnit

/**
 * Q239: Piper voices on the phone (replaces DhVaani). Piper is ~3.5× faster than speech on the HMD Vibe2 (Q238).
 * - The voice list is Piper's own catalogue (voices.json, ~40 languages), cached for a week.
 * - A voice is two files (model + config), downloaded once into no_backup/piper.
 * - Speech: Indian-script text → IPA by [IndicG2p] → the voice's phoneme ids → the model on the onnxruntime the
 *   app already has. No extra library, so only languages written in an Indian script can be read on the phone;
 *   for the others the phone's (Google) voice speaks, in the same language.
 */
object PiperTts {
    private const val TAG = "PiperTts"
    private const val BASE = "https://huggingface.co/rhasspy/piper-voices/resolve/main/"
    private const val KEY_VOICE = "piper_voice"
    private const val CATALOG_MAX_AGE_MS = 7L * 24 * 3600_000

    data class Voice(
        val key: String,          // e.g. hi_IN-rohan-medium
        val family: String,       // hi
        val code: String,         // hi_IN
        val english: String,      // Hindi
        val native: String,       // हिन्दी
        val name: String,         // rohan
        val quality: String,      // medium
        val speakers: Int,
        val modelPath: String,    // hi/hi_IN/rohan/medium/hi_IN-rohan-medium.onnx
        val configPath: String,
        val bytes: Long,
    )

    private val dir by lazy { File(BhavishyaApplication.instance.noBackupFilesDir, "piper").apply { mkdirs() } }
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    // ------------------------------------------------------------------ catalogue

    @Volatile private var catalogCache: List<Voice>? = null

    /** Blocking (network on first use). Every Piper voice, all languages. */
    fun catalog(refresh: Boolean = false, allowNetwork: Boolean = true): List<Voice> {
        catalogCache?.takeIf { !refresh }?.let { return it }
        val file = File(dir, "voices.json")
        val stale = file.length() == 0L || System.currentTimeMillis() - file.lastModified() > CATALOG_MAX_AGE_MS
        if (allowNetwork && (refresh || stale)) {
            runCatching { fetch("voices.json", file) {} }.onFailure { XLog.w(TAG, "catalogue download failed: ${it.message}") }
        }
        if (file.length() == 0L) return emptyList()
        val root = JSONObject(file.readText())
        val list = mutableListOf<Voice>()
        for (key in root.keys()) {
            val v = root.optJSONObject(key) ?: continue
            val lang = v.optJSONObject("language") ?: continue
            val files = v.optJSONObject("files") ?: continue
            var model = ""; var config = ""; var bytes = 0L
            for (path in files.keys()) {
                when {
                    path.endsWith(".onnx") -> { model = path; bytes = files.optJSONObject(path)?.optLong("size_bytes") ?: 0L }
                    path.endsWith(".onnx.json") -> config = path
                }
            }
            if (model.isEmpty() || config.isEmpty()) continue
            list += Voice(key, lang.optString("family"), lang.optString("code"), lang.optString("name_english"),
                lang.optString("name_native"), v.optString("name"), v.optString("quality"), v.optInt("num_speakers", 1),
                model, config, bytes)
        }
        return list.sortedWith(compareBy({ it.english }, { it.name }, { it.quality })).also { catalogCache = it }
    }

    /** Languages Piper has, with how many voices, and whether this phone can read them with Piper (Indian scripts). */
    data class Language(val family: String, val english: String, val native: String, val voices: Int, val onPhone: Boolean)

    fun languages(): List<Language> = catalog().groupBy { it.family }.map { (family, vs) ->
        Language(family, vs.first().english, vs.first().native, vs.size, canRead(family))
    }.sortedWith(compareBy({ !it.onPhone }, { it.english }))

    /** Piper voices of this language family that can be read here. */
    fun voicesFor(family: String): List<Voice> = catalog().filter { it.family == family }

    /** Indian-script languages: [IndicG2p] makes their phonemes. */
    fun canRead(family: String) = VoiceLang.ALL.any { it.piper == family && it.isIndicScript }

    // ------------------------------------------------------------------ install / choose

    fun installed(v: Voice) = File(dir, file(v.modelPath)).length() > 0 && File(dir, file(v.configPath)).length() > 0
    private fun file(path: String) = path.substringAfterLast('/')

    fun selectedKey(): String = runCatching { KVUtils.getString(KEY_VOICE, "") }.getOrDefault("")
    fun select(v: Voice?) {
        KVUtils.putString(KEY_VOICE, v?.key ?: "")
        release()
        if (v != null) {
            DhVaani.select(false)
            ChirpTts.clear()
        }
    }

    fun selected(): Voice? {
        val key = selectedKey().ifEmpty { return null }
        // Never the network here: this runs on the main thread before every reply.
        return catalogCache?.firstOrNull { it.key == key }
            ?: runCatching { catalog(allowNetwork = false) }.getOrDefault(emptyList()).firstOrNull { it.key == key }
    }

    /** Speaks only when the chosen voice is installed and matches the chosen voice language. */
    fun isActive(): Boolean {
        val v = selected() ?: return false
        val lang = VoiceLang.current()
        // Auto = Hinglish as before: a Hindi voice fits it (Q240).
        val fits = v.family == lang.piper || (lang == VoiceLang.AUTO && v.family == "hi")
        return installed(v) && fits && canRead(v.family)
    }

    /** Blocking. Returns null on success, else a message. */
    fun download(v: Voice, onProgress: (String) -> Unit): String? = try {
        fetch(v.configPath, File(dir, file(v.configPath))) {}
        fetch(v.modelPath, File(dir, file(v.modelPath))) { mb -> onProgress("${v.name} · $mb / ${v.bytes / 1_000_000} MB") }
        null
    } catch (e: Exception) {
        XLog.e(TAG, "download ${v.key} failed", e)
        "Download failed. Check internet and free space."
    }

    fun delete(v: Voice) {
        if (selectedKey() == v.key) select(null)
        File(dir, file(v.modelPath)).delete(); File(dir, file(v.configPath)).delete()
    }

    private fun fetch(path: String, target: File, onMb: (Long) -> Unit) {
        val part = File(target.parentFile, target.name + ".part")
        client.newCall(Request.Builder().url(BASE + path).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} for $path")
            val body = r.body ?: throw IOException("empty $path")
            var done = 0L; var shown = -1L
            body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (done / 1_000_000 != shown) { shown = done / 1_000_000; onMb(shown) }
                    }
                }
            }
        }
        if (!part.renameTo(target)) { target.delete(); if (!part.renameTo(target)) throw IOException("couldn't save $path") }
    }

    // ------------------------------------------------------------------ speech

    class Pcm(val bytes: ByteArray, val sampleRate: Int)

    private class Engine(val key: String, val session: OrtSession, val ids: Map<String, List<Long>>, val sampleRate: Int,
                         val noise: Float, val length: Float, val noiseW: Float)
    private var engine: Engine? = null
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    @Synchronized
    private fun load(v: Voice): Engine {
        engine?.takeIf { it.key == v.key }?.let { return it }
        release()
        val t0 = System.currentTimeMillis()
        val config = JSONObject(File(dir, file(v.configPath)).readText())
        val map = config.getJSONObject("phoneme_id_map")
        val ids = HashMap<String, List<Long>>()
        for (k in map.keys()) { val a = map.getJSONArray(k); ids[k] = (0 until a.length()).map { a.getLong(it) } }
        val inference = config.optJSONObject("inference")
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4)) }
        val session = env.createSession(File(dir, file(v.modelPath)).absolutePath, options)
        return Engine(v.key, session, ids, config.optJSONObject("audio")?.optInt("sample_rate", 22050) ?: 22050,
            inference?.optDouble("noise_scale", 0.667)?.toFloat() ?: 0.667f,
            inference?.optDouble("length_scale", 1.0)?.toFloat() ?: 1.0f,
            inference?.optDouble("noise_w", 0.8)?.toFloat() ?: 0.8f,
        ).also { engine = it; XLog.i(TAG, "load ${v.key}: ${System.currentTimeMillis() - t0} ms") }
    }

    @Synchronized
    fun release() { engine?.session?.close(); engine = null }

    /** Can the chosen voice read [text]? Indian script and Roman (Hinglish) alike — one voice everywhere (Q240). */
    fun canSpeak(text: String) = isActive() && IndicG2p.readable(text)

    /** Blocking: 16-bit mono PCM. Null when nothing speakable. Throws on model errors. */
    @Synchronized
    fun synthesize(text: String): Pcm? {
        val v = selected() ?: return null
        val e = load(v)
        val ipa = IndicG2p.toIpa(text, digitsAsHindi = v.family in setOf("hi", "mr", "ne"))
        val pad = e.ids["_"]?.firstOrNull() ?: 0L
        val seq = ArrayList<Long>()
        seq += e.ids["^"] ?: listOf(1L); seq += pad
        var unknown = 0
        for (cp in ipa.codePoints().toArray()) {
            val id = e.ids[String(Character.toChars(cp))]
            if (id == null) { unknown++; continue }
            seq += id; seq += pad
        }
        seq += e.ids["$"] ?: listOf(2L)
        if (seq.size <= 4) return null
        val names = e.session.inputNames
        val start = System.currentTimeMillis()
        val inputs = HashMap<String, OnnxTensor>()
        try {
            inputs["input"] = OnnxTensor.createTensor(env, LongBuffer.wrap(seq.toLongArray()), longArrayOf(1, seq.size.toLong()))
            if ("input_lengths" in names) inputs["input_lengths"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(seq.size.toLong())), longArrayOf(1))
            if ("scales" in names) inputs["scales"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(e.noise, e.length, e.noiseW)), longArrayOf(3))
            if ("sid" in names) inputs["sid"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1))
            val wave = e.session.run(inputs).use { r ->
                val fb = (r[0] as OnnxTensor).floatBuffer
                FloatArray(fb.remaining()).also { fb.get(it) }
            }
            var peak = 0.01f
            for (x in wave) peak = maxOf(peak, kotlin.math.abs(x))
            val gain = minOf(1f, 0.95f / peak) * (if (peak < 0.3f) 0.95f / peak else 1f).coerceAtMost(3f)
            val out = ByteBuffer.allocate(wave.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (x in wave) out.putShort(((x * gain).coerceIn(-1f, 1f) * 32767).toInt().toShort())
            XLog.i(TAG, "synthesize: chars=${text.length} audioMs=${wave.size * 1000L / e.sampleRate} " +
                "tookMs=${System.currentTimeMillis() - start} unknownPhonemes=$unknown")
            return Pcm(out.array(), e.sampleRate)
        } finally {
            inputs.values.forEach { it.close() }
        }
    }
}
