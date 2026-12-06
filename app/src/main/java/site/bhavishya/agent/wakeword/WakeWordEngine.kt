// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.wakeword

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Process
import android.os.SystemClock
import site.bhavishya.agent.utils.XLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Fully offline "Hey Bhavishya" detector — no SDK, no key, no network.
 *
 * Pipeline (identical to openWakeWord, Apache-2.0, and to the Python training/eval code):
 *   16 kHz mono PCM → every 80 ms (1280 samples):
 *     melspectrogram.onnx on the last 1760 samples → 8 mel frames (x/10 + 2)
 *     embedding_model.onnx on the last 76 mel frames → one 96-d embedding
 *     hey_bhavishya.onnx on the last 20 embeddings (1.6 s) → score 0..1
 *   Fires when the score passes [threshold] on [consecutive] hops in a row.
 *
 * All three models run on the onnxruntime already in the app (single thread).
 * [stop] releases the microphone completely so the normal speech input can take it.
 */
class WakeWordEngine(
    private val context: Context,
    private val threshold: () -> Float = { DEFAULT_THRESHOLD },
    private val consecutive: () -> Int = { DEFAULT_CONSECUTIVE },
    private val onDetected: (score: Float) -> Unit,
    private val onScore: ((Float) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "WakeWordEngine"
        const val SAMPLE_RATE = 16_000
        private const val HOP = 1280
        private const val MEL_INPUT = HOP + 480
        private const val MEL_WINDOW = 76
        private const val N_FRAMES = 20
        // "Balanced" preset, chosen on held-out voices (see assets/wakeword/README.md):
        // recall 96 % clean / 87 % at 10 dB SNR, 1.3 false wakes per hour of look-alike-heavy speech.
        const val DEFAULT_THRESHOLD = 0.975f
        const val DEFAULT_CONSECUTIVE = 3
        private const val ASSET_DIR = "wakeword"

        fun hasMicPermission(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    @Volatile private var running = false
    private var worker: Thread? = null

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var mel: OrtSession? = null
    private var emb: OrtSession? = null
    private var head: OrtSession? = null

    val isRunning: Boolean get() = running

    /** Loads the models once (≈4 MB from assets). */
    @Synchronized
    private fun ensureModels() {
        if (head != null) return
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(1)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        fun load(name: String) = env.createSession(context.assets.open("$ASSET_DIR/$name").use { it.readBytes() }, opts)
        mel = load("melspectrogram.onnx")
        emb = load("embedding_model.onnx")
        head = load("hey_bhavishya.onnx")
        computeSilence()
        XLog.i(TAG, "models loaded")
    }

    /** True when the mic was opened with echo cancellation (phone is playing audio, e.g. our TTS). */
    @Volatile var echoCancel = false
        private set
    private var aec: AcousticEchoCanceler? = null

    /**
     * Opens the mic and starts listening. False if the mic can't be used right now.
     * [echoCancel]: open it as a voice-call input with the platform echo canceller, so the phone's own
     * speaker (Bhavishya's TTS, music) is removed and "Hey Bhavishya" can be heard over it.
     */
    @Synchronized
    fun start(echoCancel: Boolean = false): Boolean {
        if (running) return true
        if (!hasMicPermission(context)) { XLog.w(TAG, "start: no RECORD_AUDIO"); return false }
        try { ensureModels() } catch (e: Exception) { XLog.e(TAG, "model load failed", e); return false }
        val record = openMic(echoCancel) ?: return false
        this.echoCancel = echoCancel
        running = true
        worker = Thread({ loop(record) }, "HeyBhavishya").apply { start() }
        XLog.i(TAG, "listening (threshold=${threshold()}, echoCancel=$echoCancel, aec=${aec?.enabled})")
        return true
    }

    /** Stops listening and releases the microphone (blocks ≤ ~200 ms). */
    fun stop() {
        val w: Thread? = synchronized(this) {
            if (!running && worker == null) return
            running = false
            worker.also { worker = null }
        }
        if (w != null && w != Thread.currentThread()) runCatching { w.join(400) }
        XLog.i(TAG, "stopped, mic released")
    }

    @SuppressLint("MissingPermission")
    private fun openMic(echoCancel: Boolean): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) { XLog.e(TAG, "getMinBufferSize=$min"); return null }
        val size = maxOf(min, HOP * 2 * 4)
        val sources = if (echoCancel) intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION)
                      else intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        for (source in sources) {
            try {
                val r = AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
                if (r.state == AudioRecord.STATE_INITIALIZED) {
                    if (echoCancel && AcousticEchoCanceler.isAvailable()) {
                        aec = runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull()
                    }
                    r.startRecording()
                    if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) return r
                }
                r.release()
            } catch (e: Exception) {
                XLog.w(TAG, "AudioRecord source=$source failed: ${e.message}")
            }
        }
        XLog.e(TAG, "mic unavailable")
        return null
    }

    // Mel frame + embedding of silence: the rings start pre-filled with them (as openWakeWord does), so
    // the detector is live from the first 80 ms after the mic opens instead of after ~2.4 s of warm-up.
    private var silenceMel = FloatArray(32) { 1f }
    private var silenceEmb = FloatArray(96)

    private fun computeSilence() {
        val zeros = FloatBuffer.wrap(FloatArray(MEL_INPUT))
        OnnxTensor.createTensor(env, zeros, longArrayOf(1, MEL_INPUT.toLong())).use { t ->
            mel!!.run(mapOf("input" to t)).use { out ->
                val fb = (out[0] as OnnxTensor).floatBuffer
                silenceMel = FloatArray(32) { fb.get(it) / 10f + 2f }
            }
        }
        val win = FloatBuffer.allocate(MEL_WINDOW * 32)
        repeat(MEL_WINDOW) { win.put(silenceMel) }; win.flip()
        OnnxTensor.createTensor(env, win, longArrayOf(1, MEL_WINDOW.toLong(), 32, 1)).use { t ->
            emb!!.run(mapOf("input_1" to t)).use { out ->
                val fb = (out[0] as OnnxTensor).floatBuffer
                silenceEmb = FloatArray(96) { fb.get(it) }
            }
        }
    }

    private fun loop(record: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val pcm = ShortArray(HOP)
        val raw = FloatArray(MEL_INPUT)                 // last 1760 samples (int16 scale, as openWakeWord)
        var filled = 0
        val melRing = ArrayDeque<FloatArray>()          // mel frames, 32 each
        val featRing = ArrayDeque<FloatArray>()         // embeddings, 96 each
        repeat(MEL_WINDOW) { melRing.addLast(silenceMel) }
        repeat(N_FRAMES) { featRing.addLast(silenceEmb) }

        val melBuf = ByteBuffer.allocateDirect(MEL_INPUT * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val embBuf = ByteBuffer.allocateDirect(MEL_WINDOW * 32 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val headBuf = ByteBuffer.allocateDirect(N_FRAMES * 96 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        var above = 0
        try {
            while (running) {
                var got = 0
                while (got < HOP && running) {
                    val n = record.read(pcm, got, HOP - got)
                    if (n < 0) { XLog.e(TAG, "read error $n"); running = false; break }
                    got += n
                }
                if (!running) break

                // slide the 1760-sample window
                System.arraycopy(raw, HOP, raw, 0, MEL_INPUT - HOP)
                for (i in 0 until HOP) raw[MEL_INPUT - HOP + i] = pcm[i].toFloat()
                filled = minOf(MEL_INPUT, filled + HOP)
                if (filled < MEL_INPUT) continue

                // 1) mel frames
                melBuf.clear(); melBuf.put(raw); melBuf.flip()
                OnnxTensor.createTensor(env, melBuf, longArrayOf(1, MEL_INPUT.toLong())).use { t ->
                    mel!!.run(mapOf("input" to t)).use { out ->
                        val fb = (out[0] as OnnxTensor).floatBuffer   // shape (1, 1, 8, 32)
                        val n = fb.remaining() / 32
                        for (f in 0 until n) melRing.addLast(FloatArray(32) { fb.get(f * 32 + it) / 10f + 2f })
                    }
                }
                while (melRing.size > MEL_WINDOW) melRing.removeFirst()
                if (melRing.size < MEL_WINDOW) continue

                // 2) one embedding from the last 76 frames
                embBuf.clear(); for (row in melRing) embBuf.put(row); embBuf.flip()
                OnnxTensor.createTensor(env, embBuf, longArrayOf(1, MEL_WINDOW.toLong(), 32, 1)).use { t ->
                    emb!!.run(mapOf("input_1" to t)).use { out ->
                        val fb = (out[0] as OnnxTensor).floatBuffer
                        featRing.addLast(FloatArray(96) { fb.get(it) })
                    }
                }
                while (featRing.size > N_FRAMES) featRing.removeFirst()
                if (featRing.size < N_FRAMES) continue

                // 3) wake-word score
                headBuf.clear(); for (f in featRing) headBuf.put(f); headBuf.flip()
                val score = OnnxTensor.createTensor(env, headBuf, longArrayOf(1, N_FRAMES.toLong(), 96)).use { t ->
                    head!!.run(mapOf("input" to t)).use { out -> (out[0] as OnnxTensor).floatBuffer.get(0) }
                }
                onScore?.invoke(score)
                above = if (score >= threshold()) above + 1 else 0
                if (above >= consecutive()) {
                    XLog.i(TAG, "detected score=$score at ${SystemClock.elapsedRealtime()}")
                    running = false                        // hand the mic over right away
                    releaseMic(record)
                    onDetected(score)
                    return
                }
            }
        } catch (e: Exception) {
            XLog.e(TAG, "loop failed", e)
            running = false
        } finally {
            releaseMic(record)
        }
    }

    private fun releaseMic(record: AudioRecord) {
        runCatching { aec?.release() }; aec = null
        runCatching { if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop() }
        runCatching { record.release() }
    }

    fun close() {
        stop()
        runCatching { mel?.close(); emb?.close(); head?.close() }
        mel = null; emb = null; head = null
    }
}
