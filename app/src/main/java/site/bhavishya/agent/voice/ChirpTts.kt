package site.bhavishya.agent.voice

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.auth.AuthApiException
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Backend-mediated Google Cloud voices. No Google credentials are stored on the phone. */
object ChirpTts {
    private const val TAG = "ChirpTts"
    private const val KEY_SELECTION = "chirp_selection"
    private const val MAX_CATALOG_BYTES = 2_000_000
    private const val MAX_AUDIO_BYTES = 16_000_000
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val speakClient = client.newBuilder().callTimeout(9, TimeUnit.SECONDS).build()

    data class Voice(val name: String, val languageCodes: List<String>, val gender: String)
    data class Selection(val name: String, val languageCode: String)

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
        XLog.i(TAG, "select: ${voice.name} ($language)")
        check(KVUtils.putString(KEY_SELECTION, JSONObject().put("name", voice.name)
            .put("languageCode", language).toString())) {
            "Could not save Chirp voice"
        }
        PiperTts.select(null)
        DhVaani.select(false)
    }

    fun clear() {
        XLog.i(TAG, "clear selection")
        check(KVUtils.putString(KEY_SELECTION, "")) { "Could not clear Chirp voice" }
    }

    /** Blocking: call from a worker thread. The server returns only voices currently available. */
    fun voices(): List<Voice> {
        XLog.i(TAG, "loading Chirp catalog")
        val response = call("GET", "/v1/tts/voices", null, client)
        val list = JSONObject(response.toString(Charsets.UTF_8)).getJSONArray("voices")
        val voices = (0 until list.length()).map { i ->
            val item = list.getJSONObject(i)
            val codes = item.getJSONArray("languageCodes")
            Voice(item.getString("name"), (0 until codes.length()).map(codes::getString), item.optString("ssmlGender"))
        }
        XLog.i(TAG, "catalog loaded: ${voices.size} voices, ${voices.flatMap { it.languageCodes }.distinct().size} languages")
        return voices
    }

    /** Blocking; throws with a user-facing reason so the caller can fall back to Android TTS. */
    fun synthesize(text: String, selection: Selection, tone: String? = null): VoiceTts.Audio {
        XLog.i(TAG, "synthesize: ${selection.name} (${selection.languageCode}), chars=${text.length}, tone=${tone ?: "neutral"}")
        val payload = JSONObject().put("text", text).put("voice", selection.name)
            .put("languageCode", selection.languageCode)
        if (tone != null) payload.put("tone", tone)
        val audio = call("POST", "/v1/tts/synthesize", payload, speakClient)
        if (audio.isEmpty()) throw IOException("Chirp returned empty audio.")
        XLog.i(TAG, "synthesize succeeded: bytes=${audio.size}")
        return VoiceTts.Audio(audio, isMp3 = true)
    }

    private fun call(method: String, path: String, payload: JSONObject?, http: OkHttpClient): ByteArray {
        val session = AuthSession.getInstance(BhavishyaApplication.instance)
        if (session.state.value !is AuthSession.State.Available) throw IOException("Sign in to use Chirp.")
        return runBlocking {
            session.withAuth { token ->
                val builder = Request.Builder().url(BuildConfig.AUTH_BASE_URL.trimEnd('/') + path)
                    .header("Authorization", "Bearer $token")
                if (payload == null) builder.get() else builder.post(payload.toString().toRequestBody("application/json".toMediaType()))
                http.newCall(builder.build()).execute().use { response ->
                    val limit = if (payload == null) MAX_CATALOG_BYTES else MAX_AUDIO_BYTES
                    val bytes = response.body?.byteStream()?.use { stream ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read == -1) break
                            if (output.size() + read > limit) throw IOException("Chirp response is too large.")
                            output.write(buffer, 0, read)
                        }
                        output.toByteArray()
                    } ?: ByteArray(0)
                    XLog.i(TAG, "$method $path status=${response.code}")
                    if (!response.isSuccessful) {
                        val error = runCatching { JSONObject(bytes.toString(Charsets.UTF_8)).getJSONObject("error") }.getOrNull()
                        val code = error?.optString("code").orEmpty()
                        if (response.code == 401) throw AuthApiException(401, code)
                        if (response.code == 400 && code == "INVALID_REQUEST" && payload?.has("tone") == true) {
                            throw IOException("Chirp backend rejected the emotion request. Check backend tone support and speech length.")
                        }
                        val message = error?.optString("message")?.takeIf(String::isNotBlank)
                            ?: "Chirp is unavailable (HTTP ${response.code})."
                        throw IOException(message)
                    }
                    bytes
                }
            }
        }
    }
}
