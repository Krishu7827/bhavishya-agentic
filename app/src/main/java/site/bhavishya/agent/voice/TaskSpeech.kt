package site.bhavishya.agent.voice

import android.os.Looper
import android.os.SystemClock
import site.bhavishya.agent.agent.PermissionConsentSession
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock

/** Reserve the shared voice worker only while the task speaks, without pre-generating a clip. */
object TaskSpeech {
    private const val TAG = "TaskSpeech"
    private const val TIMEOUT_MS = 300_000L
    private val operation = ReentrantLock()
    private val state = Any()
    private var reservation: Int? = null

    fun speak(text: String): VoiceTts.Playback = exclusively {
        require(text.isNotBlank() && text.length <= 6000) { "text must contain 1-6000 characters." }
        val gen = synchronized(state) {
            check(reservation == null) { "Another speech operation is running." }
            VoiceTts.reserveToolSpeech().also { reservation = it }
        }
        try {
            FloatingCircleManager.silenceTaskNarration()
            XLog.i(TAG, "speak: generation=$gen chars=${text.length}")
            await(VoiceTts.speakTool(text, gen), gen).also {
                XLog.i(TAG, "playback completed: provider=${it.provider} streaming=${it.streaming}; recording/delivery unverified")
            }
        } finally { clear(gen) }
    }

    /** Called while the task lock is still held, including Stop and failed tasks. */
    fun endTask() {
        synchronized(state) { reservation?.let { clear(it) } }
    }

    private fun clear(gen: Int) = synchronized(state) {
        if (reservation != gen) return@synchronized
        VoiceTts.releaseToolSpeech(gen)
        reservation = null
        XLog.i(TAG, "cleared: generation=$gen")
    }

    private fun checkOwner(gen: Int) {
        check(reservation == gen && VoiceTts.ownsToolSpeech(gen)) { "Speech was stopped or replaced." }
    }

    private fun <T> exclusively(block: () -> T): T {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Speech tools must run off the UI thread." }
        PermissionConsentSession.checkCancellation()
        check(!PermissionConsentSession.anotherSessionActive()) { "Another task is using speech." }
        check(operation.tryLock()) { "Another speech operation is still running." }
        return try { block() } finally { operation.unlock() }
    }

    private fun <T> await(future: Future<T>, gen: Int): T {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        try {
            while (true) {
                PermissionConsentSession.checkCancellation()
                synchronized(state) { checkOwner(gen) }
                check(SystemClock.elapsedRealtime() < deadline) { "Speech timed out; playback was stopped." }
                try {
                    val result = future.get(100, TimeUnit.MILLISECONDS)
                    PermissionConsentSession.checkCancellation()
                    synchronized(state) { checkOwner(gen) }
                    return result
                } catch (_: TimeoutException) {
                    // Poll cancellation while synthesis/decoder work stays on the shared voice worker.
                }
            }
        } catch (e: ExecutionException) {
            val cause = e.cause
            throw if (cause is Exception) cause else e
        } finally {
            if (!future.isDone) {
                clear(gen)
                future.cancel(true)
            }
        }
    }
}
