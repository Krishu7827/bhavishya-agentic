// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.agent.llm

import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.utils.XLog
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/**
 * All AI goes through the Bhavishya backend (`POST {AUTH_BASE_URL}/v1/chat/completions`),
 * an OpenAI-compatible endpoint guarded by the user's session, plan and daily quota.
 * There is no user-facing model/API-key configuration any more.
 */
object BackendLlm {
    /** Model name is chosen server-side; this is only a label. */
    const val MODEL = "bhavishya"
    /** Placeholder "API key" — [BackendAuthInterceptor] replaces it with the session token. */
    const val API_KEY_PLACEHOLDER = "bhavishya-session"

    val baseUrl: String get() = BuildConfig.AUTH_BASE_URL.trimEnd('/') + "/v1"

    fun isBackendRequest(url: String): Boolean = url.startsWith(baseUrl)

    /**
     * Turns LLM exceptions into the sentence to show the user. The backend sends OpenAI-style
     * `{"error":{"message":…}}` (e.g. the daily-quota message); dig it out of the cause chain.
     */
    fun friendlyError(e: Throwable?): String {
        var cur: Throwable? = e
        var depth = 0
        while (cur != null && depth < 8) {
            val msg = cur.message.orEmpty()
            val start = msg.indexOf('{')
            if (start >= 0) {
                runCatching {
                    JSONObject(msg.substring(start)).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
            }
            if (cur is IOException && msg.startsWith(SIGNED_OUT_MESSAGE)) return SIGNED_OUT_MESSAGE
            cur = cur.cause
            depth++
        }
        val raw = e?.message.orEmpty()
        return when {
            raw.contains("timeout", ignoreCase = true) -> "The AI took too long to answer. Please try again."
            raw.contains("Unable to resolve host", ignoreCase = true) ||
                raw.contains("Failed to connect", ignoreCase = true) -> "Can't reach Bhavishya. Check your internet connection."
            raw.isNotBlank() -> raw.take(200)
            else -> "Something went wrong. Please try again."
        }
    }

    internal const val SIGNED_OUT_MESSAGE = "Please sign in to use AI."
}

/**
 * Puts the user's current access token on every backend LLM request (refreshing it when it's
 * about to expire) and retries once if the server says the token expired mid-flight.
 * Requests to anything other than our backend pass through untouched.
 */
class BackendAuthInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!BackendLlm.isBackendRequest(request.url.toString())) return chain.proceed(request)

        val session = AuthSession.getInstance(BhavishyaApplication.instance)
        val token = runBlocking { session.freshAccessToken() }
            ?: throw IOException(BackendLlm.SIGNED_OUT_MESSAGE)

        val response = chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
        if (response.code != 401) return response

        val code = runCatching {
            JSONObject(response.peekBody(4096).string()).optJSONObject("error")?.optString("code")
        }.getOrNull()
        if (code != "ACCESS_TOKEN_EXPIRED") return response

        XLog.i("BackendAuth", "access token expired mid-request, refreshing and retrying once")
        response.close()
        val retryToken = runBlocking { session.forceRefreshToken() }
            ?: throw IOException(BackendLlm.SIGNED_OUT_MESSAGE)
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $retryToken").build())
    }
}
