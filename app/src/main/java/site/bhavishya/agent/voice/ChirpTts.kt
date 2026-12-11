package site.bhavishya.agent.voice

import com.google.cloud.texttospeech.v1.AudioEncoding
import com.google.cloud.texttospeech.v1.StreamingAudioConfig
import com.google.cloud.texttospeech.v1.StreamingSynthesisInput
import com.google.cloud.texttospeech.v1.StreamingSynthesizeConfig
import com.google.cloud.texttospeech.v1.StreamingSynthesizeRequest
import com.google.cloud.texttospeech.v1.StreamingSynthesizeResponse
import com.google.cloud.texttospeech.v1.TextToSpeechGrpc
import com.google.cloud.texttospeech.v1.VoiceSelectionParams
import io.grpc.Metadata
import io.grpc.Status
import io.grpc.okhttp.OkHttpChannelBuilder
import io.grpc.stub.ClientCallStreamObserver
import io.grpc.stub.ClientResponseObserver
import io.grpc.stub.MetadataUtils
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Direct Google Cloud catalog and bidirectional Chirp streaming; no backend session. */
object ChirpTts {
    private const val TAG = "ChirpTts"
    private const val KEY_SELECTION = "chirp_selection"
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS).followRedirects(false).build()
    private val channel by lazy { OkHttpChannelBuilder.forAddress("texttospeech.googleapis.com", 443)
        .useTransportSecurity().maxInboundMessageSize(1_000_000).build() }

    data class Voice(val name: String, val languageCodes: List<String>, val gender: String)
    data class Selection(val name: String, val languageCode: String)

    private val configuredKey: String by lazy {
        check(BuildConfig.CHIRP_TTS_KEY_PAYLOAD.isNotBlank() && BuildConfig.CHIRP_TTS_KEY_WRAP.isNotBlank()) {
            "Chirp key is missing from this build. Ask the developer to configure CHIRP_TTS_API_KEY."
        }
        try {
            val payload = Base64.getDecoder().decode(BuildConfig.CHIRP_TTS_KEY_PAYLOAD)
            val wrap = Base64.getDecoder().decode(BuildConfig.CHIRP_TTS_KEY_WRAP)
            require(payload.size > 28 && wrap.size == 32) { "Invalid encrypted Chirp key size" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(wrap, "AES"), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
            }
            cipher.doFinal(payload.copyOfRange(12, payload.size)).toString(Charsets.UTF_8).also { key ->
                require(key.isNotBlank() && key.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
                    "Invalid decrypted Chirp key format"
                }
                XLog.i(TAG, "Embedded Chirp key decrypted for direct Google requests")
            }
        } catch (e: IllegalArgumentException) {
            XLog.e(TAG, "Invalid embedded Chirp key envelope", e)
            throw IllegalStateException("Chirp key configuration is invalid. Ask the developer to rebuild the app.", e)
        } catch (e: java.security.GeneralSecurityException) {
            XLog.e(TAG, "Embedded Chirp key decryption failed", e)
            throw IllegalStateException("Chirp key could not be decrypted. Ask the developer to rebuild the app.", e)
        }
    }

    private fun apiKey(): String = configuredKey

    fun selected(): Selection? {
        val saved = KVUtils.getString(KEY_SELECTION, "")
        if (saved.isBlank()) return null
        return runCatching {
            val json = JSONObject(saved)
            Selection(json.getString("name"), json.getString("languageCode"))
        }.onFailure { XLog.e(TAG, "Invalid saved voice selection", it) }.getOrNull()
    }

    fun select(voice: Voice, language: String) {
        require(language in voice.languageCodes) { "Voice does not support $language" }
        apiKey()
        XLog.i(TAG, "select: ${voice.name} ($language)")
        check(KVUtils.putString(KEY_SELECTION, JSONObject().put("name", voice.name)
            .put("languageCode", language).toString())) { "Could not save Chirp voice" }
    }

    fun clear() {
        XLog.i(TAG, "clear selection")
        check(KVUtils.putString(KEY_SELECTION, "")) { "Could not clear Chirp voice" }
    }

    fun voices(): List<Voice> {
        XLog.i(TAG, "loading direct Google Chirp catalog")
        val request = Request.Builder().url("https://texttospeech.googleapis.com/v1/voices")
            .header("x-goog-api-key", apiKey()).build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Chirp catalog failed (HTTP ${response.code}). Check the build key, restrictions and Cloud TTS API access." }
            val source = checkNotNull(response.body).source()
            check(!source.request(2_000_001)) { "Chirp catalog is too large." }
            val list = JSONObject(source.readUtf8()).getJSONArray("voices")
            (0 until list.length()).map { i ->
                val item = list.getJSONObject(i)
                val codes = item.getJSONArray("languageCodes")
                Voice(item.getString("name"), (0 until codes.length()).map(codes::getString), item.optString("ssmlGender"))
            }.filter { it.name.contains("-Chirp3-HD-") }.also { XLog.i(TAG, "direct catalog loaded: ${it.size} voices") }
        }
    }

    private sealed interface Event {
        class Audio(val bytes: ByteArray) : Event
        class Failed(val code: Status.Code) : Event
        data object Done : Event
    }

    internal fun stream(text: String, selection: Selection, sink: SpeechStream, tone: String? = null) {
        sink.checkActive()
        val headers = Metadata().apply { put(Metadata.Key.of("x-goog-api-key", Metadata.ASCII_STRING_MARSHALLER), apiKey()) }
        val queue = ArrayBlockingQueue<Event>(2)
        var audioBytes = 0L
        var control: ClientCallStreamObserver<StreamingSynthesizeRequest>? = null
        var cancellation: java.io.Closeable? = null
        val observer = object : ClientResponseObserver<StreamingSynthesizeRequest, StreamingSynthesizeResponse> {
            override fun beforeStart(requestStream: ClientCallStreamObserver<StreamingSynthesizeRequest>) {
                control = requestStream
                requestStream.disableAutoRequestWithInitial(1)
                cancellation = sink.onCancel { requestStream.cancel("Speech cancelled", null) }
            }
            override fun onNext(value: StreamingSynthesizeResponse) {
                check(queue.offer(Event.Audio(value.audioContent.toByteArray()))) { "Chirp flow-control overflow" }
            }
            override fun onError(t: Throwable) { queue.offer(Event.Failed(Status.fromThrowable(t).code)) }
            override fun onCompleted() { queue.offer(Event.Done) }
        }
        XLog.i(TAG, "stream start voice=${selection.name} chars=${text.length} tone=${tone ?: "neutral"}")
        val requests = TextToSpeechGrpc.newStub(channel).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
            .withDeadlineAfter(60, TimeUnit.SECONDS).streamingSynthesize(observer)
        try {
            sink.checkActive()
            val audio = StreamingAudioConfig.newBuilder().setAudioEncoding(AudioEncoding.PCM).setSampleRateHertz(24000)
                .setSpeakingRate(when (tone) { "gentle" -> 0.92; "cheerful" -> 1.08; else -> 1.0 })
            val config = StreamingSynthesizeConfig.newBuilder().setVoice(VoiceSelectionParams.newBuilder()
                .setLanguageCode(selection.languageCode).setName(selection.name)).setStreamingAudioConfig(audio)
            requests.onNext(StreamingSynthesizeRequest.newBuilder().setStreamingConfig(config).build())
            requests.onNext(StreamingSynthesizeRequest.newBuilder().setInput(StreamingSynthesisInput.newBuilder().setText(text)).build())
            requests.onCompleted()
            while (true) {
                sink.checkActive()
                when (val event = queue.poll(100, TimeUnit.MILLISECONDS)) {
                    null -> Unit
                    is Event.Audio -> { audioBytes += event.bytes.size; sink.write(event.bytes); control?.request(1) }
                    is Event.Failed -> error("Chirp streaming failed (${event.code}). Check connectivity, API key restrictions, Cloud TTS access and quota.")
                    Event.Done -> {
                        check(audioBytes > 0 && audioBytes % 2 == 0L) { "Chirp returned empty or incomplete PCM audio." }
                        XLog.i(TAG, "stream upstream complete voice=${selection.name} bytes=$audioBytes")
                        return
                    }
                }
            }
        } finally {
            control?.cancel("Speech stream closed", null)
            cancellation?.close()
        }
    }
}
