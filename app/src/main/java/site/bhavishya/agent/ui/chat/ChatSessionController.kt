// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import site.bhavishya.agent.agent.ResponseStyle
import site.bhavishya.agent.agent.llm.BackendLlm
import site.bhavishya.agent.agent.llm.LlmClient
import site.bhavishya.agent.agent.llm.LlmSessionManager
import site.bhavishya.agent.voice.VoiceLang
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.ExecutorService

data class ChatSessionUiState(
    val messages: SnapshotStateList<ChatMessage>,
    val modelStatus: MutableState<String>,
    val isAwaitingReply: MutableState<Boolean>,
    val inputEnabled: MutableState<Boolean>,
    val isDownloading: MutableState<Boolean>,
    val downloadProgress: MutableState<Int>,
    val sessionTokens: MutableState<Int>,
    val sessionCost: MutableState<Double>,
)

/**
 * Plain chat (not phone tasks). One gateway: every message goes to the Bhavishya backend's
 * OpenAI-compatible endpoint, which applies the user's plan and daily quota.
 */
class ChatSessionController(
    private val activity: ComponentActivity,
    private val executor: ExecutorService,
    private val uiState: ChatSessionUiState,
    private val onPersistConversation: () -> Unit,
    private val onRefreshSidebarHistory: () -> Unit,
    @Suppress("unused") private val isTaskRunning: () -> Boolean,
) {

    companion object {
        private const val TAG = "ChatSessionController"
        private const val BASE_SYSTEM_PROMPT = "You are a helpful AI assistant on an Android phone."
        private const val STATUS_READY = "● Bhavishya AI"
    }

    private var client: LlmClient? = null
    private val history = mutableListOf<dev.langchain4j.data.message.ChatMessage>()
    /** System prompt carried over when a saved conversation is reopened (digest + recent turns). */
    private var restoredSystemPrompt: String? = null

    fun isModelReady(): Boolean = client != null

    fun loadModelIfReady(
        conversationId: String? = null,
        visibleMessages: List<ChatMessage> = emptyList(),
    ) {
        if (client == null) client = LlmSessionManager.createCloudClient(temperature = 0.7)
        buildRestoredSystemPrompt(conversationId, visibleMessages)?.let { restoredSystemPrompt = it }
        if (history.isEmpty()) rebuildHistoryFromVisibleMessages()
        uiState.isDownloading.value = false
        uiState.modelStatus.value = STATUS_READY
        setButtonsEnabled(true)
        XLog.i(TAG, "Chat ready via ${BackendLlm.baseUrl}")
    }

    fun onResume(conversationId: String, visibleMessages: List<ChatMessage>) {
        if (client == null) loadModelIfReady(conversationId, visibleMessages) else syncUiToActiveModel()
    }

    /** Summarize long chats in the background so reopening them stays cheap. */
    fun onPause(conversationId: String) {
        if (!ConversationCompactor.needsCompaction(uiState.messages)) return
        val snapshot = uiState.messages.toList()
        executor.submit { ConversationCompactor.compact(snapshot, activity, conversationId) }
    }

    fun onDestroy() = Unit

    // A phone task doesn't block chat any more (no shared on-device engine), so these are no-ops.
    fun releaseForTask() = Unit
    fun prepareForTaskStart() = Unit

    fun sendChat(text: String, responseStyle: ResponseStyle = ResponseStyle.TEXT) {
        XLog.i(TAG, "sendChat: responseStyle=$responseStyle")
        val chatClient = client ?: LlmSessionManager.createCloudClient(temperature = 0.7).also { client = it }
        addUser(text)
        uiState.isAwaitingReply.value = true
        uiState.messages.add(ChatMessage(ChatMessage.Role.ASSISTANT, "..."))

        executor.submit {
            try {
                if (history.isEmpty()) rebuildHistoryFromVisibleMessages(excludeLastUser = true)
                history[0] = SystemMessage.from(systemPrompt(responseStyle))
                XLog.i(TAG, "sendChat: responseStyle=$responseStyle, style applied to system prompt")
                history.add(UserMessage.from(text))
                val response = chatClient.chat(history, emptyList())
                val responseText = response.text ?: "(no response)"
                history.add(AiMessage.from(responseText))
                val usage = response.tokenUsage
                val inputTokens = usage?.inputTokenCount() ?: (text.length / 4 + 1)
                val outputTokens = usage?.outputTokenCount() ?: (responseText.length / 4 + 1)
                postToMain {
                    replaceTypingIndicator(responseText, "Bhavishya AI")
                    uiState.isAwaitingReply.value = false
                    uiState.sessionTokens.value += inputTokens + outputTokens
                    onPersistConversation()
                }
            } catch (e: Exception) {
                XLog.e(TAG, "Chat error", e)
                // Keep history consistent: drop the user turn that got no answer.
                if (history.lastOrNull() is UserMessage) history.removeAt(history.lastIndex)
                postToMain {
                    replaceTypingIndicator(BackendLlm.friendlyError(e))
                    uiState.isAwaitingReply.value = false
                }
            }
        }
    }

    /** Model choice is server-side now; kept so older UI callbacks are harmless. */
    fun switchModel(modelId: String, displayName: String) {
        XLog.i(TAG, "switchModel ignored ($modelId / $displayName): single backend gateway")
        syncUiToActiveModel()
    }

    fun startNewConversationRuntime() {
        restoredSystemPrompt = null
        history.clear()
        history.add(SystemMessage.from(systemPrompt()))
        postToMain {
            addSystem("New conversation started.")
            onRefreshSidebarHistory()
        }
    }

    fun restoreConversationRuntime(conversationId: String, messages: List<ChatMessage>) {
        restoredSystemPrompt = buildRestoredSystemPrompt(conversationId, messages)
        rebuildHistoryFromVisibleMessages()
    }

    fun syncUiToActiveModel() {
        if (client == null) {
            loadModelIfReady()
            return
        }
        uiState.modelStatus.value = STATUS_READY
        setButtonsEnabled(true)
    }

    // ------------------------------------------------------------------ helpers

    private fun systemPrompt(responseStyle: ResponseStyle = ResponseStyle.TEXT): String =
        site.bhavishya.agent.agent.PromptUtils.applyGlobalPrompt(restoredSystemPrompt ?: BASE_SYSTEM_PROMPT) +
            VoiceLang.promptSection() + responseStyle.promptSection()

    private fun buildRestoredSystemPrompt(conversationId: String?, visibleMessages: List<ChatMessage>): String? {
        val meaningful = visibleMessages.filter { it.role == ChatMessage.Role.USER || it.role == ChatMessage.Role.ASSISTANT }
        if (conversationId.isNullOrBlank() || meaningful.isEmpty()) return null
        return ConversationCompactor.buildRestoredSystemPrompt(activity, conversationId, meaningful.takeLast(6))
    }

    /** Rebuilds the LLM history from what's on screen (skipping the "..." placeholder). */
    private fun rebuildHistoryFromVisibleMessages(excludeLastUser: Boolean = false) {
        history.clear()
        history.add(SystemMessage.from(systemPrompt()))
        val visible = uiState.messages.filter { it.content != "..." }
        val upTo = if (excludeLastUser && visible.lastOrNull()?.role == ChatMessage.Role.USER) visible.size - 1 else visible.size
        visible.take(upTo).forEach { msg ->
            when (msg.role) {
                ChatMessage.Role.USER -> history.add(UserMessage.from(msg.content))
                ChatMessage.Role.ASSISTANT -> history.add(AiMessage.from(msg.content))
                else -> Unit
            }
        }
    }

    private fun replaceTypingIndicator(text: String, modelTag: String? = null) {
        val idx = uiState.messages.indexOfLast { it.role == ChatMessage.Role.ASSISTANT && it.content == "..." }
        val message = ChatMessage(ChatMessage.Role.ASSISTANT, text, modelName = modelTag ?: "")
        if (idx >= 0) uiState.messages[idx] = message else uiState.messages.add(message)
    }

    private fun addUser(text: String) {
        uiState.messages.add(ChatMessage(ChatMessage.Role.USER, text))
    }

    private fun addSystem(text: String) {
        val last = uiState.messages.lastOrNull()
        if (last?.role == ChatMessage.Role.SYSTEM && last.content.equals(text, ignoreCase = true)) return
        uiState.messages.add(ChatMessage(ChatMessage.Role.SYSTEM, text))
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        uiState.inputEnabled.value = enabled
    }

    private fun postToMain(action: () -> Unit) {
        activity.runOnUiThread(action)
    }
}
