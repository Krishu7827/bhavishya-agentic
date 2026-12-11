package site.bhavishya.agent.voice

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.XLog
import java.io.Closeable
import java.util.concurrent.CancellationException

/** Worker-owned PCM sink. Cancellation may come from the UI or task thread. */
internal class SpeechStream(private val speakerRequired: Boolean, private val current: () -> Boolean) : Closeable {
    private val lock = Any()
    private val cancellations = mutableSetOf<() -> Unit>()
    @Volatile private var cancelled = false
    private var track: AudioTrack? = null
    private val manager = BhavishyaApplication.instance.getSystemService(AudioManager::class.java)
    private val started = SystemClock.elapsedRealtime()
    private var frames = 0L
    private var remainder: Byte? = null
    private var firstAudio = false
    private var firstPlayback = false
    private var sampleRate = 0

    fun checkActive() {
        if (cancelled || !current() || Thread.currentThread().isInterrupted) throw CancellationException("Speech stopped or replaced.")
    }

    fun checkOutput() {
        checkActive()
        check(manager.mode != AudioManager.MODE_IN_CALL && manager.mode != AudioManager.MODE_IN_COMMUNICATION) { "Speech is unavailable during a call." }
        check(manager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0 && !manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
            "Media volume is muted. Turn it up to hear speech."
        }
    }

    fun onCancel(action: () -> Unit): Closeable {
        val callbackLock = Any()
        var registered = true
        val callback = { synchronized(callbackLock) { if (registered) action() } }
        val alreadyCancelled = synchronized(lock) {
            if (!cancelled) cancellations.add(callback)
            cancelled
        }
        if (alreadyCancelled) callback()
        return Closeable {
            synchronized(lock) { cancellations.remove(callback) }
            synchronized(callbackLock) { registered = false }
        }
    }

    fun cancel() = stop(logCancellation = true)

    private fun stop(logCancellation: Boolean) {
        val actions = synchronized(lock) {
            if (cancelled) return
            cancelled = true
            track?.let { runCatching { it.pause(); it.flush() }.onFailure { e -> XLog.w("VoiceTts", "stream stop: ${e.javaClass.simpleName}") } }
            cancellations.toList().also { cancellations.clear() }
        }
        actions.forEach { action ->
            runCatching(action).onFailure { XLog.e("VoiceTts", "Speech cancellation callback failed", it) }
        }
        if (logCancellation) XLog.i("VoiceTts", "stream cancelled elapsedMs=${SystemClock.elapsedRealtime() - started}")
    }

    fun write(bytes: ByteArray, rate: Int = 24_000) {
        checkOutput()
        if (bytes.isEmpty()) return
        check(rate in 8000..48000 && (sampleRate == 0 || sampleRate == rate)) { "Unsupported or changing speech sample rate." }
        if (!firstAudio) {
            firstAudio = true
            XLog.i("VoiceTts", "stream first audio elapsedMs=${SystemClock.elapsedRealtime() - started} sampleRate=$rate")
        }
        val data = remainder?.let { byteArrayOf(it) + bytes } ?: bytes
        val size = data.size - data.size % 2
        remainder = if (size < data.size) data.last() else null
        if (size == 0) return
        val output = synchronized(lock) {
            checkActive()
            track ?: run {
                sampleRate = rate
                val minimum = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                check(minimum > 0) { "PCM speech output is unavailable." }
                AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(maxOf(minimum, 8192)).setTransferMode(AudioTrack.MODE_STREAM).build().also { t ->
                        track = t
                        if (Build.VERSION.SDK_INT >= 31) t.setStartThresholdInFrames(1)
                        if (speakerRequired) {
                            val speaker = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                                ?: error("Phone speaker is unavailable.")
                            check(t.setPreferredDevice(speaker)) { "Cannot select phone speaker." }
                        }
                        t.play()
                    }
            }
        }
        var offset = 0
        var progressDeadline = SystemClock.elapsedRealtime() + 5000
        while (offset < size) {
            checkOutput()
            verifyRoute(output, final = false)
            val written = output.write(data, offset, minOf(4096, size - offset), AudioTrack.WRITE_NON_BLOCKING)
            check(written >= 0 && written % 2 == 0) { "PCM speech write failed ($written)." }
            if (written == 0) {
                check(SystemClock.elapsedRealtime() < progressDeadline) { "Speech output stalled." }
                Thread.sleep(5)
            } else {
                offset += written
                frames += written / 2
                check(frames * 2 <= 32L * 1024 * 1024) { "Speech exceeds 32 MiB; shorten the text." }
                progressDeadline = SystemClock.elapsedRealtime() + 5000
            }
            observePlayback(output)
        }
    }

    private fun observePlayback(output: AudioTrack) {
        if (!firstPlayback && output.playbackHeadPosition != 0) {
            firstPlayback = true
            XLog.i("VoiceTts", "stream first playback elapsedMs=${SystemClock.elapsedRealtime() - started}")
        }
    }

    private fun verifyRoute(output: AudioTrack, final: Boolean) {
        if (!speakerRequired) return
        val route = output.routedDevice
        check((route == null && !final) || route?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) { "Phone speaker routing was not confirmed." }
    }

    fun finish() {
        checkOutput()
        check(remainder == null && frames > 0) { "Speech returned empty or incomplete PCM audio." }
        val output = checkNotNull(track)
        XLog.i("VoiceTts", "stream upstream completed elapsedMs=${SystemClock.elapsedRealtime() - started} frames=$frames")
        if (Build.VERSION.SDK_INT < 31 && frames < output.bufferSizeInFrames) {
            // Older streaming tracks need a full startup buffer even for very short speech.
            write(ByteArray((output.bufferSizeInFrames - frames.toInt()) * 2), sampleRate)
        }
        val deadline = SystemClock.elapsedRealtime() + 5000
        while ((output.playbackHeadPosition.toLong() and 0xffffffffL) < frames) {
            checkOutput()
            verifyRoute(output, final = false)
            observePlayback(output)
            check(SystemClock.elapsedRealtime() < deadline) { "Speech playback did not drain." }
            Thread.sleep(10)
        }
        checkOutput()
        observePlayback(output)
        verifyRoute(output, final = true)
        XLog.i("VoiceTts", "stream playback completed elapsedMs=${SystemClock.elapsedRealtime() - started} frames=$frames speakerRequired=$speakerRequired")
    }

    override fun close() {
        stop(logCancellation = false)
        synchronized(lock) { track?.release(); track = null }
    }
}
