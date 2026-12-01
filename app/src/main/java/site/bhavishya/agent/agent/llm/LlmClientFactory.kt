// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.agent.llm

import site.bhavishya.agent.agent.AgentConfig
import site.bhavishya.agent.agent.DefaultAgentService
import site.bhavishya.agent.agent.langchain.http.OkHttpClientBuilderAdapter

/** One gateway: every client is an OpenAI-compatible client for the Bhavishya backend. */
object LlmClientFactory {

    fun create(config: AgentConfig): LlmClient {
        val httpClientBuilder = OkHttpClientBuilderAdapter().apply {
            if (DefaultAgentService.FILE_LOGGING_ENABLED && DefaultAgentService.FILE_LOGGING_CACHE_DIR != null) {
                setFileLoggingEnabled(true, DefaultAgentService.FILE_LOGGING_CACHE_DIR)
            }
        }
        return OpenAiLlmClient(config, httpClientBuilder)
    }
}
