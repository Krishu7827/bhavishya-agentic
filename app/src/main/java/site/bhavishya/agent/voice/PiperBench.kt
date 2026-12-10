// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import java.util.concurrent.TimeUnit

/**
 * Debug only (Q238): "is Piper fast on THIS phone?" before building a voice on it. Downloads the Hindi male voice
 * hi_IN-rohan-medium (~60 MB) and runs it with the onnxruntime already in the app, on phoneme sequences of
 * realistic length. Speed does not depend on WHICH sounds are fed, so no phonemizer is needed for this test
 * (the audio itself is not meaningful and is not played). Reports seconds of audio vs seconds taken.
 */
object PiperBench {
    private const val TAG = "PiperBench"
    private const val BASE = "https://huggingface.co/rhasspy/piper-voices/resolve/main/hi/hi_IN/rohan/medium/"
    private val FILES = listOf("hi_IN-rohan-medium.onnx.json", "hi_IN-rohan-medium.onnx")
    private val dir by lazy { File(BhavishyaApplication.instance.noBackupFilesDir, "piper").apply { mkdirs() } }
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    /** Blocking. Returns a short report for the screen (also logged under PiperBench). */
    fun run(onProgress: (String) -> Unit): String {
        try {
            download(onProgress)
        } catch (e: Exception) {
            XLog.e(TAG, "download failed", e)
            return "Download failed: ${e.message.orEmpty().take(120)}"
        }
        return try {
            onProgress("Loading the model…")
            bench(onProgress)
        } catch (e: Throwable) {
            XLog.e(TAG, "bench failed", e)
            "Test failed: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(160)}"
        }
    }

    private fun download(onProgress: (String) -> Unit) {
        for (name in FILES) {
            val target = File(dir, name)
            if (target.length() > 0) continue
            val part = File(dir, "$name.part")
            client.newCall(Request.Builder().url(BASE + name).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code} for $name")
                val body = r.body ?: throw IOException("empty $name")
                var done = 0L
                var shown = -1L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done / 1_000_000 != shown) { shown = done / 1_000_000; onProgress("Downloading $name · $shown MB") }
                        }
                    }
                }
            }
            if (!part.renameTo(target)) throw IOException("couldn't save $name")
        }
    }

    private fun bench(onProgress: (String) -> Unit): String {
        val config = JSONObject(File(dir, FILES[0]).readText())
        val sampleRate = config.optJSONObject("audio")?.optInt("sample_rate", 22050) ?: 22050
        val idMap = config.optJSONObject("phoneme_id_map")
        val ids = mutableListOf<Long>()
        idMap?.keys()?.forEach { k -> idMap.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) ids += a.getLong(i) } }
        val usable = ids.filter { it > 3 }.distinct().ifEmpty { (4L..60L).toList() }

        val env = OrtEnvironment.getEnvironment()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val t0 = System.currentTimeMillis()
        val session = env.createSession(File(dir, FILES[1]).absolutePath,
            OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) })
        val loadMs = System.currentTimeMillis() - t0
        val names = session.inputNames
        val random = Random(1)
        val lines = mutableListOf("Piper hi_IN-rohan-medium · load ${loadMs} ms · $threads threads")
        session.use { s ->
            // A short warm-up, then three lengths: ~a short reply, a normal sentence, a long sentence.
            for ((i, phonemes) in listOf(10, 30, 70, 150).withIndex()) {
                onProgress("Speaking test ${i}/3…")
                // Piper layout: BOS(1) pad(0) id pad id pad … EOS(2)
                val seq = LongArray(phonemes * 2 + 2)
                seq[0] = 1
                for (p in 0 until phonemes) { seq[1 + p * 2] = usable[random.nextInt(usable.size)]; seq[2 + p * 2] = 0 }
                seq[seq.size - 1] = 2
                val inputs = HashMap<String, OnnxTensor>()
                try {
                    inputs["input"] = OnnxTensor.createTensor(env, LongBuffer.wrap(seq), longArrayOf(1, seq.size.toLong()))
                    if ("input_lengths" in names) inputs["input_lengths"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(seq.size.toLong())), longArrayOf(1))
                    if ("scales" in names) inputs["scales"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(0.667f, 1.0f, 0.8f)), longArrayOf(3))
                    if ("sid" in names) inputs["sid"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1))
                    val start = System.currentTimeMillis()
                    val samples = s.run(inputs).use { r -> (r[0] as OnnxTensor).floatBuffer.remaining() }
                    val took = System.currentTimeMillis() - start
                    if (i == 0) continue   // warm-up
                    val audioMs = samples * 1000L / sampleRate
                    val factor = took.toFloat() / audioMs.coerceAtLeast(1)
                    val line = "$phonemes sounds → ${"%.1f".format(audioMs / 1000f)} s audio in ${"%.2f".format(took / 1000f)} s " +
                        "(${"%.2f".format(factor)}× ${if (factor < 1f) "— faster than speech" else "— slower than speech"})"
                    XLog.i(TAG, line)
                    lines += line
                } finally {
                    inputs.values.forEach { it.close() }
                }
            }
        }
        return lines.joinToString("\n").also { XLog.i(TAG, it) }
    }

    /** Frees the ~60 MB. */
    fun delete() { dir.listFiles()?.forEach { it.delete() } }
}
