package site.bhavishya.agent.voice

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.TimeUnit

internal object CloudSpeech {
    const val GEMINI_MODEL = "gemini-3.8-flash-tts"
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).build()

    fun stream(settings: VoiceTts.Settings, text: String, sink: SpeechStream) {
        sink.checkOutput()
        val gemini = settings.provider == VoiceTts.Provider.GEMINI
        val body = if (gemini) JSONObject()
            .put("model", settings.model)
            .put("input", JSONArray().put(JSONObject().put("type", "user_input").put("content", JSONArray()
                .put(JSONObject().put("type", "text").put("text", text)))))
            .put("response_format", JSONObject().put("type", "audio").put("mime_type", "audio/l16").put("sample_rate", 24000))
            .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", settings.voice))))
            .put("stream", true)
        else JSONObject().put("text", text).put("model_id", settings.model)
        val request = Request.Builder()
            .url(if (gemini) "https://generativelanguage.googleapis.com/v1beta/interactions"
                else "https://api.elevenlabs.io/v1/text-to-speech/${settings.voice}/stream?output_format=pcm_24000")
            .header(if (gemini) "x-goog-api-key" else "xi-api-key", settings.apiKey)
            .header("Accept", if (gemini) "text/event-stream" else "audio/pcm")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(request)
        sink.onCancel { call.cancel() }.use {
            sink.checkActive()
            XLog.i("VoiceTts", "${settings.provider.id} stream start model=${settings.model} chars=${text.length}")
            call.execute().use { response ->
                check(response.isSuccessful) { "${settings.provider.label} speech failed (HTTP ${response.code}). Check API access, model, key and quota." }
                val source = checkNotNull(response.body) { "Voice service returned no body." }.source()
                var audioBytes = 0L
                if (gemini) {
                    check(response.header("Content-Type").orEmpty().startsWith("text/event-stream")) { "Gemini did not return an event stream." }
                    var completed = false
                    val data = StringBuilder()
                    fun dispatch() {
                        if (data.isEmpty()) return
                        val event = JSONObject(data.toString())
                        data.setLength(0)
                        when (event.getString("event_type")) {
                            "step.delta" -> {
                                check(!completed) { "Gemini sent audio after completion." }
                                val delta = event.getJSONObject("delta")
                                if (delta.optString("type") == "audio") {
                                    val mime = delta.optString("mime_type", "audio/l16").substringBefore(';')
                                    check(mime == "audio/l16" && delta.optInt("sample_rate", 24000) == 24000 && delta.optInt("channels", 1) == 1) {
                                        "Gemini returned an unsupported audio format."
                                    }
                                    val encoded = delta.optString("data")
                                    check(encoded.isNotBlank()) { "Gemini returned an audio delta without inline audio." }
                                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                                    audioBytes += bytes.size
                                    sink.write(bytes)
                                }
                            }
                            "interaction.completed" -> {
                                check(event.getJSONObject("interaction").getString("status") == "completed") { "Gemini speech did not complete successfully." }
                                completed = true
                            }
                            "error", "interaction.failed", "interaction.cancelled" -> error("Gemini speech stream failed. Check model access and quota; retry explicitly.")
                        }
                    }
                    while (!source.exhausted()) {
                        sink.checkActive()
                        val line = source.readUtf8LineStrict(1_000_000)
                        when {
                            line.isEmpty() -> dispatch()
                            line.startsWith("data:") -> {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.substring(5).removePrefix(" "))
                                check(data.length <= 2_000_000) { "Gemini audio event exceeds the buffer limit." }
                            }
                        }
                    }
                    check(data.isEmpty() && completed) { "Gemini speech ended without a complete terminal event." }
                } else {
                    val mime = response.header("Content-Type").orEmpty().substringBefore(';')
                    check(mime in setOf("audio/pcm", "audio/x-pcm", "application/octet-stream")) { "ElevenLabs did not return PCM audio ($mime)." }
                    val bytes = ByteArray(4096)
                    while (true) {
                        sink.checkActive()
                        val read = source.read(bytes)
                        if (read == -1) break
                        audioBytes += read
                        sink.write(bytes.copyOf(read))
                    }
                }
                check(audioBytes > 0 && audioBytes % 2 == 0L) { "Voice service returned empty or incomplete PCM audio." }
                XLog.i("VoiceTts", "${settings.provider.id} stream upstream complete bytes=$audioBytes")
            }
        }
    }
}
