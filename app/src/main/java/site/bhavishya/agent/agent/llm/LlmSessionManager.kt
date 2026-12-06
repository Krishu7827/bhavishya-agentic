// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.agent.llm

import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.model.chat.request.ChatRequest
import dev.langchain4j.model.openai.OpenAiChatModel
import site.bhavishya.agent.agent.langchain.http.OkHttpClientBuilderAdapter
import site.bhavishya.agent.utils.XLog

/**
 * Single source of truth for LLM client creation. There is exactly one gateway: the Bhavishya
 * backend's OpenAI-compatible endpoint ([BackendLlm]); session token, plan and daily quota are
 * applied by [BackendAuthInterceptor] and the server.
 *
 * Thread-safe. All methods can be called from any thread.
 */
object LlmSessionManager {

    private const val TAG = "LlmSessionManager"

    /** OpenAI-compatible chat model pointed at the backend gateway. */
    fun createCloudChatModel(temperature: Double = 0.7): dev.langchain4j.model.chat.ChatModel {
        val cloud = ModelConfigRepository.snapshot().activeCloud
        return OpenAiChatModel.builder()
            .httpClientBuilder(OkHttpClientBuilderAdapter())
            .apiKey(cloud.apiKey)
            .modelName(cloud.modelName)
            .baseUrl(cloud.resolvedBaseUrl)
            .temperature(temperature)
            .build()
    }

    /** Agent-style client (tools, streaming) for the backend gateway. */
    fun createCloudClient(temperature: Double = 0.7): LlmClient =
        LlmClientFactory.create(ModelConfigRepository.snapshot().toAgentConfig(temperature = temperature))

    /** Single-shot call — one prompt, one answer. Null on failure. */
    fun singleShot(prompt: String, temperature: Double = 0.3): String? = singleShotCloud(prompt, temperature)

    fun singleShotCloud(prompt: String, temperature: Double = 0.7): String? = call(
        listOf(UserMessage.from(prompt)), temperature
    )

    fun singleShotCloud(systemPrompt: String, userPrompt: String, temperature: Double = 0.7): String? = call(
        listOf(SystemMessage.from(systemPrompt), UserMessage.from(userPrompt)), temperature
    )

    /** Always true: the gateway needs no user configuration (sign-in is checked per request). */
    fun isCloudConfigured(): Boolean = true

    /** Why the latest single-shot call failed, in words for the user. */
    @Volatile
    var lastError: String? = null
        private set

    private fun call(messages: List<ChatMessage>, temperature: Double): String? = try {
        lastError = null
        createCloudChatModel(temperature)
            .chat(ChatRequest.builder().messages(messages).build())
            .aiMessage().text()
    } catch (e: Exception) {
        val reason = BackendLlm.friendlyError(e)
        lastError = reason
        XLog.w(TAG, "singleShot failed: $reason")
        null
    }
}
