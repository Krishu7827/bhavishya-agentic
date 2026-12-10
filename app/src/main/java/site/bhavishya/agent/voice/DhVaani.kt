// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import okhttp3.OkHttpClient
import okhttp3.Request
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional on-phone DhVaani voice (community ONNX export of ARTPARK-IISc/DhVaani-0.5).
 * The official model is licensed non-commercial, so release builds keep it switched off
 * ([BuildConfig.DHVAANI_ENABLED]) until written permission exists.
 * It speaks in the voice of a reference clip the user records on this phone.
 */
object DhVaani {
    private const val TAG = "DhVaani"
    private const val BASE_URL = "https://huggingface.co/Bbkblo/DhVaani-0.5-ONNX/resolve/main/"
    private val FILES = listOf(
        "tokens.txt", "mel_fb.npz", "vocos_head.npz",
        "text_encoder_int8.onnx", "vocoder_backbone.onnx", "fm_decoder_int8.onnx",
    )
    private const val KEY_SELECTED = "voice_dhvaani_selected"
    /** How many times slower than real time the last synthesis was (x10, so 553 = 55.3×). 0 = never measured. */
    private const val KEY_SLOWNESS = "voice_dhvaani_slowness_x10"
    /** Slower than this (6× real time) and live replies can't wait for it (Q231). */
    private const val TOO_SLOW_X10 = 60
    const val REFERENCE_TEXT = "नमस्ते, मेरा नाम भविष्य है और मैं आपकी मदद के लिए हमेशा तैयार हूँ।"
    private const val STEPS = 8
    private const val FEATURE_SCALE = 0.1f
    private const val TARGET_RMS = 0.1f

    private val dir by lazy { File(BhavishyaApplication.instance.noBackupFilesDir, "dhvaani").apply { mkdirs() } }
    private val referenceFile get() = File(dir, "reference.pcm")
    private val downloading = AtomicBoolean(false)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    fun modelReady() = FILES.all { File(dir, it).length() > 0 }
    fun hasReference() = referenceFile.length() > 0
    fun isReady() = BuildConfig.DHVAANI_ENABLED && modelReady() && hasReference()
    fun isSelected() = BuildConfig.DHVAANI_ENABLED && KVUtils.getBoolean(KEY_SELECTED, false)

    fun select(on: Boolean) {
        XLog.i(TAG, "selected=$on")
        KVUtils.putBoolean(KEY_SELECTED, on)
        if (on) { ChirpTts.clear(); KVUtils.putInt(KEY_SLOWNESS, 0); warmUp() }   // measure again on this choice
    }

    /** Measured on this phone: e.g. 9 Dec, HMD Vibe2: 1.2 s of audio took 66 s (55× slower than real time). */
    fun slowness(): Float = KVUtils.getInt(KEY_SLOWNESS, 0) / 10f
    fun tooSlow(): Boolean = KVUtils.getInt(KEY_SLOWNESS, 0) > TOO_SLOW_X10

    /** The first sentence was not ready within the watchdog time: count it as too slow (re-selecting retries). */
    fun markTooSlow() {
        if (KVUtils.getInt(KEY_SLOWNESS, 0) <= TOO_SLOW_X10) KVUtils.putInt(KEY_SLOWNESS, TOO_SLOW_X10 * 10)
    }

    /** Blocking. Returns null on success, otherwise a message for the user. */
    fun download(onProgress: (String) -> Unit): String? {
        if (!downloading.compareAndSet(false, true)) return "Download is already running."
        return try {
            FILES.forEachIndexed { index, name ->
                val target = File(dir, name)
                if (target.length() > 0) return@forEachIndexed
                val part = File(dir, "$name.part")
                XLog.i(TAG, "download: $name")
                client.newCall(Request.Builder().url(BASE_URL + name).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $name")
                    val body = response.body ?: throw IOException("empty response for $name")
                    val total = body.contentLength()
                    var done = 0L
                    var shown = -1L
                    body.byteStream().use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                done += n
                                val mb = done / 1_000_000
                                if (mb != shown) { shown = mb; onProgress("File ${index + 1}/${FILES.size} · $mb MB") }
                            }
                        }
                    }
                    if (total > 0 && done != total) throw IOException("incomplete $name")
                }
                if (!part.renameTo(target)) throw IOException("couldn't save $name")
            }
            null
        } catch (e: Exception) {
            XLog.e(TAG, "download failed", e)
            "Download failed. Check internet and free space, then try again."
        } finally {
            dir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
            downloading.set(false)
        }
    }

    /** [pcm] is 16-bit mono at 24 kHz of the user reading [REFERENCE_TEXT]. Returns an error or null. */
    fun saveReference(pcm: ByteArray): String? {
        val seconds = pcm.size / 2f / DhVaaniDsp.SAMPLE_RATE
        val level = DhVaaniDsp.rms(toFloats(pcm))
        XLog.i(TAG, "reference: seconds=$seconds level=$level")
        if (seconds < 3f) return "Too short. Read the whole sentence (at least 3 seconds)."
        if (seconds > 12f) return "Too long. Keep it under 10 seconds."
        if (level < 0.005f) return "Too quiet. Hold the phone closer and try again."
        referenceFile.writeBytes(pcm)
        return null
    }

    fun delete() {
        select(false)
        release()
        dir.listFiles()?.forEach { it.delete() }
    }

    // ------------------------------------------------------------------ synthesis

    private class Engine(
        val textEncoder: OrtSession,
        val decoder: OrtSession,
        val vocoder: OrtSession,
        val tokens: Map<String, Long>,
        val melFilter: FloatArray,
        val melWindow: FloatArray,
        val headWeight: FloatArray,
        val headBias: FloatArray,
        val headWindow: FloatArray,
    )

    private var engine: Engine? = null
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    private fun load(): Engine {
        engine?.let { return it }
        val t0 = System.currentTimeMillis()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        fun options(xnn: Boolean) = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(if (xnn) 1 else threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Q233: XNNPACK runs the float layers 1.5–3× faster on ARM; nodes it can't run stay on the CPU provider.
            if (xnn) addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
        }
        fun session(name: String): OrtSession {
            val path = File(dir, name).absolutePath
            return try { env.createSession(path, options(true)) } catch (e: Throwable) {
                XLog.w(TAG, "xnnpack failed for $name (${e.javaClass.simpleName}); plain CPU")
                env.createSession(path, options(false))
            }
        }
        val mel = DhVaaniDsp.readNpz(File(dir, "mel_fb.npz"))
        val head = DhVaaniDsp.readNpz(File(dir, "vocos_head.npz"))
        require(head.getValue("n_fft").data[0].toInt() == DhVaaniDsp.N_FFT &&
            head.getValue("hop_length").data[0].toInt() == DhVaaniDsp.HOP &&
            head.getValue("win_length").data[0].toInt() == DhVaaniDsp.N_FFT) { "unexpected vocoder settings" }
        val tokens = File(dir, "tokens.txt").readText().split('\n').mapNotNull { line ->
            val tab = line.lastIndexOf('\t')
            if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1).trim().toLong()
        }.toMap()
        return Engine(
            session("text_encoder_int8.onnx"), session("fm_decoder_int8.onnx"), session("vocoder_backbone.onnx"),
            tokens, mel.getValue("fb").data, mel.getValue("window").data,
            head.getValue("linear_weight").data, head.getValue("linear_bias").data, head.getValue("window").data,
        ).also { engine = it; XLog.i(TAG, "load: ${System.currentTimeMillis() - t0} ms, threads=$threads") }
    }

    fun loaded() = engine != null

    /** Loads the model in the background (on select / app start), so the first reply doesn't pay ~10 s (Q233). */
    fun warmUp() {
        if (!isReady() || engine != null) return
        Thread({
            runCatching {
                synchronized(this) { load() }
                // Q234: one short silent test right after loading, so this phone's real speed (with the encoder /
                // decoder / vocoder split) is in the log and decides "too slow" before anyone waits for a reply.
                synthesize("नमस्ते।") { false }
                XLog.i(TAG, "benchmark done: ${slowness()}x slower than speech")
            }.onFailure { XLog.w(TAG, "warm-up failed: ${it.javaClass.simpleName}: ${it.message.orEmpty().take(120)}") }
        }, "DhVaaniWarm").start()   // normal priority: a low-priority test would measure the phone as slower than it is
    }

    @Synchronized
    fun release() {
        engine?.let { it.textEncoder.close(); it.decoder.close(); it.vocoder.close() }
        engine = null
    }

    /** Blocking. Returns 16-bit mono PCM at 24 kHz, or null when [cancelled]. Throws on failure. */
    @Synchronized
    fun synthesize(text: String, cancelled: () -> Boolean): ByteArray? {
        val e = load()
        val started = System.currentTimeMillis()   // after loading: the speed of speaking, not of the first load
        val reference = toFloats(referenceFile.readBytes())
        val level = DhVaaniDsp.rms(reference)
        if (level > 0f && level < TARGET_RMS) for (i in reference.indices) reference[i] *= TARGET_RMS / level
        val features = DhVaaniDsp.logMel(reference, e.melFilter, e.melWindow)
        for (i in features.indices) features[i] *= FEATURE_SCALE
        val promptFrames = features.size / DhVaaniDsp.MELS

        val ids = tokenIds(e, text)
        val promptIds = tokenIds(e, REFERENCE_TEXT)
        val encoded: Pair<FloatArray, LongArray> = tensor(ids).use { t ->
            tensor(promptIds).use { p ->
                scalar(promptFrames.toLong()).use { length ->
                    scalar(1f).use { speed ->
                        e.textEncoder.run(mapOf("tokens" to t, "prompt_tokens" to p, "prompt_features_len" to length, "speed" to speed)).use { result ->
                            val out = result[0] as OnnxTensor
                            floats(out) to out.info.shape
                        }
                    }
                }
            }
        }
        val encMs = System.currentTimeMillis() - started
        val (condition, shape) = encoded
        val frames = shape[1].toInt()
        val width = shape[2].toInt()
        require(width == DhVaaniDsp.MELS && frames > promptFrames) { "unexpected text encoder shape" }

        val random = Random(666)
        val x = FloatArray(frames * width) { random.nextGaussian().toFloat() }
        val speech = FloatArray(frames * width)
        features.copyInto(speech, 0, 0, promptFrames * width)
        val times = FloatArray(STEPS + 1) { val t = it.toFloat() / STEPS; 0.5f * t / (1f - 0.5f * t) }
        tensor(condition, shape).use { textCondition ->
            tensor(speech, shape).use { speechCondition ->
                scalar(1f).use { guidance ->
                    for (step in 0 until STEPS) {
                        if (cancelled()) return null
                        scalar(times[step]).use { t ->
                            tensor(x, shape).use { current ->
                                e.decoder.run(mapOf("t" to t, "x" to current, "text_condition" to textCondition,
                                    "speech_condition" to speechCondition, "guidance_scale" to guidance)).use { result ->
                                    val v = floats(result[0] as OnnxTensor)
                                    val dt = times[step + 1] - times[step]
                                    for (i in x.indices) x[i] += v[i] * dt
                                }
                            }
                        }
                    }
                }
            }
        }
        if (cancelled()) return null
        val decMs = System.currentTimeMillis() - started - encMs

        // Drop the prompt frames; the vocoder wants (1, MELS, frames).
        val outFrames = frames - promptFrames
        val mels = FloatArray(width * outFrames)
        for (t in 0 until outFrames) for (m in 0 until width) {
            mels[m * outFrames + t] = x[(promptFrames + t) * width + m] / FEATURE_SCALE
        }
        val vocoded = tensor(mels, longArrayOf(1, width.toLong(), outFrames.toLong())).use { input ->
            e.vocoder.run(mapOf(e.vocoder.inputNames.first() to input)).use { result ->
                val out = result[0] as OnnxTensor
                floats(out) to out.info.shape
            }
        }
        val (hidden, hiddenShape) = vocoded
        val steps = hiddenShape[1].toInt()
        val size = hiddenShape[2].toInt()
        val head = Array(steps) { t ->
            FloatArray(2 * DhVaaniDsp.BINS) { row ->
                var sum = e.headBias[row]
                for (k in 0 until size) sum += hidden[t * size + k] * e.headWeight[row * size + k]
                sum
            }
        }
        val wave = DhVaaniDsp.istft(head, e.headWindow)
        val gain = if (level < TARGET_RMS) level / TARGET_RMS else 1f
        val pcm = ByteBuffer.allocate(wave.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in wave) pcm.putShort(((v * gain).coerceIn(-1f, 1f) * 32767).toInt().toShort())
        val audioMs = wave.size * 1000L / DhVaaniDsp.SAMPLE_RATE
        val tookMs = System.currentTimeMillis() - started
        XLog.i(TAG, "synthesize: chars=${text.length} audioMs=$audioMs tookMs=$tookMs encoderMs=$encMs " +
            "decoderMs=$decMs (${STEPS} steps, frames=$frames of which prompt=$promptFrames) vocoderMs=${tookMs - encMs - decMs}")
        if (audioMs > 0) KVUtils.putInt(KEY_SLOWNESS, (tookMs * 10 / audioMs).toInt().coerceAtMost(100_000))
        return pcm.array()
    }

    private fun tokenIds(e: Engine, source: String): LongArray {
        var text = source.trim()
        if (text.isEmpty() || text.last() !in ";:,.!?；：，。！？") text += "."
        val ids = mutableListOf<Long>()
        text.codePoints().forEach { cp -> e.tokens[String(Character.toChars(cp))]?.let(ids::add) }
        require(ids.isNotEmpty()) { "no speakable characters" }
        return ids.toLongArray()
    }

    private fun toFloats(pcm: ByteArray): FloatArray {
        val shorts = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(shorts.remaining()) { shorts.get(it) / 32768f }
    }

    private fun tensor(ids: LongArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))
    private fun tensor(values: FloatArray, shape: LongArray) = OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape)
    private fun scalar(value: Long) = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(value)), longArrayOf())
    private fun scalar(value: Float) = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(value)), longArrayOf())
    private fun floats(t: OnnxTensor): FloatArray {
        val buffer = t.floatBuffer
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }
}
