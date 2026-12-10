// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.wakeword

import android.content.Context
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.SessionTrace
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Q219 (debug builds only): records exactly what the "Hey Bhavishya" mic hears — 16 kHz mono, after the phone's echo
 * canceller — to train the wake-word model on real voices, real songs and this phone's speaker/mic. The user turns it
 * on in Settings → Voice, says "Hey Bhavishya", plays songs, talks normally, and turns it off. Files stay in the app
 * (files/wake_samples, never uploaded) until tools/qa/test_session.sh stop copies them to the Mac.
 *
 * Each minute is one WAV plus a .jsonl with one line per 80 ms hop: the KWS score, music on/off, echo canceller on/off,
 * so clips can be cut and labelled. Turns itself off after 30 minutes.
 */
object WakeSampleRecorder {
    /**
     * Q220 mic mode test: with a song playing, 1 minute in each way of opening the wake mic, to find the one that
     * keeps the user's voice and drops the song. The file name carries the mode.
     */
    enum class MicTest(val label: String) {
        CallAecNs("call-aec-ns"),
        CallAecNoNs("call-aec-nons"),
        PlainMic("plain-mic"),
    }

    private const val TEST_STEP_MS = 60_000L
    @Volatile private var testStartedAt = 0L

    /** The mode the mic must be opened in now, or null outside the test (the normal wake-word behaviour). */
    fun micTest(): MicTest? {
        if (testStartedAt == 0L) return null
        val step = ((System.currentTimeMillis() - testStartedAt) / TEST_STEP_MS).toInt()
        if (step >= MicTest.entries.size) { stopMicTest(); return null }
        return MicTest.entries[step]
    }

    /** Seconds left in the current mode (for the screen). */
    fun testSecondsLeft(): Int =
        if (testStartedAt == 0L) 0 else (TEST_STEP_MS - (System.currentTimeMillis() - testStartedAt) % TEST_STEP_MS).toInt() / 1000

    @Synchronized
    fun startMicTest() {
        if (!site.bhavishya.agent.BuildConfig.DEBUG) return
        testStartedAt = System.currentTimeMillis()
        start()
        SessionTrace.event("wake_mic_test", "on" to true)
    }

    @Synchronized
    fun stopMicTest() {
        if (testStartedAt == 0L) return
        testStartedAt = 0L
        stop()
        SessionTrace.event("wake_mic_test", "on" to false)
    }

    private const val TAG = "WakeSampleRecorder"
    private const val DIR = "wake_samples"
    private const val CHUNK_SAMPLES = 16_000 * 60
    private const val MAX_MS = 30 * 60_000L

    @Volatile var on = false
        private set
    @Volatile private var startedAt = 0L
    private var wav: RandomAccessFile? = null
    private var meta: java.io.BufferedWriter? = null
    private var samples = 0
    private var hop = 0
    private val bytes = ByteArray(1280 * 2)

    fun folder(context: Context = BhavishyaApplication.instance) = File(context.filesDir, DIR)

    /** Minutes recorded so far (all files). */
    fun minutes(): Int = (folder().listFiles { f -> f.name.endsWith(".wav") }.orEmpty()
        .sumOf { ((it.length() - 44).coerceAtLeast(0) / 2) } / 16_000 / 60).toInt()

    @Synchronized
    fun start() {
        if (!site.bhavishya.agent.BuildConfig.DEBUG) return
        on = true
        startedAt = System.currentTimeMillis()
        XLog.i(TAG, "recording wake samples on")
        SessionTrace.event("wake_rec", "on" to true)
    }

    @Synchronized
    fun stop() {
        on = false
        testStartedAt = 0L
        close()
        XLog.i(TAG, "recording wake samples off")
        SessionTrace.event("wake_rec", "on" to false)
    }

    /** Delete every recorded sample. */
    @Synchronized
    fun clear() {
        stop()
        folder().listFiles()?.forEach { it.delete() }
    }

    /** From the wake-word thread: one 80 ms hop of mic audio and its score (null until the model has enough audio). */
    @Synchronized
    fun write(pcm: ShortArray, n: Int, score: Float?, music: Boolean, aec: Boolean) {
        if (!on) return
        if (System.currentTimeMillis() - startedAt > MAX_MS) { stop(); return }
        try {
            if (wav == null || samples >= CHUNK_SAMPLES) open(music, aec)
            val w = wav ?: return
            for (i in 0 until n) {
                val v = pcm[i].toInt()
                bytes[2 * i] = (v and 0xFF).toByte()
                bytes[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
            }
            w.write(bytes, 0, 2 * n)
            samples += n
            meta?.apply {
                write("{\"hop\":$hop,\"t\":${String.format(Locale.US, "%.2f", hop * 0.08)},\"score\":${score ?: -1f},\"music\":$music,\"aec\":$aec}")
                newLine()
            }
            hop++
        } catch (e: Exception) {
            XLog.w(TAG, "write failed: ${e.message}")
            stop()
        }
    }

    /** The mic closed (a wake, a task, the screen off): finish the current file so a new one starts next time. */
    @Synchronized
    fun pause() = close()

    private fun open(music: Boolean, aec: Boolean) {
        close()
        val dir = folder().apply { mkdirs() }
        val name = "wake_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + (if (music) "_music" else "") +
            (micTest()?.let { "_test-${it.label}" } ?: "")
        wav = RandomAccessFile(File(dir, "$name.wav"), "rw").apply { setLength(0); write(header(0)) }
        meta = File(dir, "$name.jsonl").bufferedWriter()
        samples = 0
        hop = 0
        SessionTrace.event("wake_rec_file", "name" to name, "music" to music, "aec" to aec)
    }

    private fun close() {
        runCatching {
            wav?.let { w -> w.seek(0); w.write(header(samples)); w.close() }
            meta?.close()
        }.onFailure { XLog.w(TAG, "close failed: ${it.message}") }
        wav = null; meta = null; samples = 0
    }

    /** Standard 44-byte PCM WAV header: 16 kHz, mono, 16-bit. */
    private fun header(n: Int): ByteArray {
        val data = n * 2
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + data); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1); b.putInt(16_000); b.putInt(32_000)
        b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(data)
        return b.array()
    }
}
