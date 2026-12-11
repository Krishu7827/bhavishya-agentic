package site.bhavishya.agent.voice

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Native engines control synthesis latency; tool output is explicitly buffered, not cloud streaming. */
internal object AndroidSpeech {
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    fun speak(parts: List<String>, sink: SpeechStream, requireSpeaker: Boolean) {
        val initialized = CountDownLatch(1)
        val status = AtomicInteger(TextToSpeech.ERROR)
        val context = BhavishyaApplication.instance
        val tts = TextToSpeech(context) { status.set(it); initialized.countDown() }
        val cancellation = sink.onCancel { tts.stop() }
        var file: File? = null
        try {
            await(initialized, sink, 10_000)
            check(status.get() == TextToSpeech.SUCCESS) { "Phone voice could not start. Check Text-to-speech in phone settings." }
            tts.setAudioAttributes(attributes)
            var locale = VoiceLang.ttsLocale(parts.joinToString(""))
            if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
                if (requireSpeaker) error("Install an Android speech voice for $locale in phone settings.")
                XLog.w("VoiceTts", "Android language unavailable: $locale; trying phone locale")
                locale = Locale.getDefault()
                check(tts.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE) { "Install a phone Text-to-speech voice." }
            }
            fun chooseVoice() {
                val manager = context.getSystemService(ConnectivityManager::class.java)
                val online = manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                val usable = tts.voices.orEmpty().filter { it.locale.language == locale.language && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                val preferred = usable.filter { it.isNetworkConnectionRequired == online }.ifEmpty { usable.filter { !it.isNetworkConnectionRequired } }
                val voice = preferred.maxWithOrNull(compareBy({ it.locale.country == "IN" }, { it.quality }))
                if (voice != null) check(tts.setVoice(voice) == TextToSpeech.SUCCESS) { "Phone speech voice could not be selected." }
                else check(online || tts.voice?.isNetworkConnectionRequired == false) { "Install an offline Android voice or connect to the internet." }
                XLog.i("VoiceTts", "Android voice=${tts.voice?.name} language=$locale online=$online")
            }
            chooseVoice()
            fun utterance(text: String, buffered: Boolean): Int {
                sink.checkOutput()
                val id = UUID.randomUUID().toString()
                val started = AtomicBoolean(false)
                val done = CountDownLatch(1)
                val result = AtomicInteger(TextToSpeech.ERROR)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId != id) return
                        started.set(true)
                        XLog.i("VoiceTts", "Android started buffered=$buffered")
                    }
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != id) return
                        result.set(TextToSpeech.SUCCESS)
                        done.countDown()
                    }
                    @Deprecated("Android callback")
                    override fun onError(utteranceId: String?) { if (utteranceId == id) done.countDown() }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId != id) return
                        result.set(errorCode)
                        done.countDown()
                    }
                })
                val accepted = if (buffered) {
                    val output = File.createTempFile("native-speech-", ".wav", context.cacheDir).also { file = it }
                    tts.synthesizeToFile(text, null, output, id)
                } else tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
                if (accepted != TextToSpeech.SUCCESS) return accepted
                val deadline = SystemClock.elapsedRealtime() + 60_000
                val firstSoundDeadline = SystemClock.elapsedRealtime() + 8000
                while (!done.await(100, TimeUnit.MILLISECONDS)) {
                    sink.checkOutput()
                    if (!buffered && !started.get() && SystemClock.elapsedRealtime() > firstSoundDeadline) {
                        tts.stop()
                        return TextToSpeech.ERROR_NETWORK_TIMEOUT
                    }
                    check(SystemClock.elapsedRealtime() < deadline) { "Phone speech timed out." }
                }
                sink.checkOutput()
                return result.get()
            }
            for (part in parts) {
                val result = utterance(part, requireSpeaker)
                check(result == TextToSpeech.SUCCESS) { "Phone speech failed (status $result). Check Text-to-speech settings; retry explicitly." }
                if (requireSpeaker) {
                    playBuffered(checkNotNull(file), sink)
                    check(checkNotNull(file).delete()) { "Could not remove temporary phone speech audio." }
                    file = null
                }
            }
            XLog.i("VoiceTts", "Android playback completed; engineControlled=true buffered=$requireSpeaker")
        } finally {
            cancellation.close()
            tts.stop()
            tts.shutdown()
            file?.let { if (!it.delete()) XLog.w("VoiceTts", "Could not delete native speech temporary file") }
        }
    }

    private fun await(latch: CountDownLatch, sink: SpeechStream, timeout: Long) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!latch.await(100, TimeUnit.MILLISECONDS)) {
            sink.checkActive()
            check(SystemClock.elapsedRealtime() < deadline) { "Phone speech engine timed out." }
        }
        sink.checkActive()
    }

    private fun playBuffered(file: File, sink: SpeechStream) {
        check(file.length() in 45..(32L * 1024 * 1024)) { "Phone speech audio is empty or too large." }
        val player = MediaPlayer()
        val lock = Any()
        val registration = sink.onCancel { synchronized(lock) {
            runCatching { player.pause() }.onFailure { XLog.w("VoiceTts", "Native playback stop: ${it.javaClass.simpleName}") }
        } }
        try {
            val done = CountDownLatch(1)
            val completed = AtomicBoolean(false)
            player.setAudioAttributes(attributes)
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener { completed.set(true); done.countDown() }
            player.setOnErrorListener { _, what, extra -> XLog.e("VoiceTts", "Native decoder error $what/$extra"); done.countDown(); true }
            player.prepare()
            val manager = BhavishyaApplication.instance.getSystemService(AudioManager::class.java)
            val speaker = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?: error("Phone speaker is unavailable.")
            check(player.setPreferredDevice(speaker)) { "Cannot select phone speaker." }
            synchronized(lock) { sink.checkOutput(); player.start() }
            var speakerConfirmed = false
            val deadline = SystemClock.elapsedRealtime() + player.duration.coerceAtLeast(0) + 5000
            do {
                sink.checkOutput()
                player.routedDevice?.let {
                    check(it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) { "Audio is not routed to the phone speaker." }
                    speakerConfirmed = true
                }
                check(SystemClock.elapsedRealtime() < deadline) { "Phone speech playback timed out." }
            } while (!done.await(20, TimeUnit.MILLISECONDS))
            sink.checkOutput()
            val route = player.routedDevice
            check(route?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || (route == null && speakerConfirmed)) { "Phone speaker routing was not confirmed." }
            check(completed.get()) { "Phone speech playback failed." }
        } finally {
            registration.close()
            synchronized(lock) { player.release() }
        }
    }
}
