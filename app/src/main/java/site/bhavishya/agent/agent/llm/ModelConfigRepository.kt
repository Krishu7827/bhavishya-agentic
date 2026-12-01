// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.agent.llm

import site.bhavishya.agent.agent.AgentConfig
import site.bhavishya.agent.agent.LlmProvider

/** The one AI gateway the app talks to (the Bhavishya backend, OpenAI-compatible). */
data class CloudModelConfig(
    val modelName: String,
    val baseUrl: String,
    val apiKey: String
) {
    val resolvedBaseUrl: String get() = baseUrl
    val isConfigured: Boolean get() = true
}

data class ResolvedModelConfig(val activeCloud: CloudModelConfig) {

    fun toAgentConfig(temperature: Double, streaming: Boolean = false): AgentConfig {
        // Persistent global instructions (#45) are injected here, the runtime construction path
        // used by AppViewModel/AgentService.
        val systemPrompt = site.bhavishya.agent.agent.PromptUtils.applyGlobalPrompt(AgentConfig.DEFAULT_SYSTEM_PROMPT)
        return AgentConfig(
            apiKey = activeCloud.apiKey,
            baseUrl = activeCloud.resolvedBaseUrl,
            modelName = activeCloud.modelName,
            systemPrompt = systemPrompt,
            temperature = temperature,
            provider = LlmProvider.OPENAI,
            streaming = streaming
        )
    }
}

/**
 * Single source of truth for model selection. There is exactly one: the Bhavishya backend
 * gateway. Session token, plan and daily quota are applied by [BackendAuthInterceptor] and the
 * server; the user configures nothing.
 */
object ModelConfigRepository {
    fun snapshot(): ResolvedModelConfig = ResolvedModelConfig(
        CloudModelConfig(
            modelName = BackendLlm.MODEL,
            baseUrl = BackendLlm.baseUrl,
            apiKey = BackendLlm.API_KEY_PLACEHOLDER
        )
    )
}
