// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.agent

import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.agent.langchain.LangChain4jToolBridge
import site.bhavishya.agent.agent.llm.LlmClient
import site.bhavishya.agent.agent.llm.LlmClientFactory
import site.bhavishya.agent.agent.llm.LlmResponse
import site.bhavishya.agent.agent.llm.StreamingListener
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.tool.ToolRegistry
import site.bhavishya.agent.tool.impl.GetScreenInfoTool
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.XLog
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import com.google.gson.reflect.TypeToken
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import site.bhavishya.agent.agent.llm.ScreenshotVision
import dev.langchain4j.agent.tool.ToolExecutionRequest
import java.io.File
import java.util.LinkedList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class DefaultAgentService : AgentService {

    companion object {
        private const val TAG = "AgentService"
        private val GSON = Gson()
        private val TOOL_ARGUMENT_GSON = GsonBuilder().setStrictness(Strictness.STRICT).create()
        private val TOOL_ARGUMENT_MAP_TYPE = object : TypeToken<Map<String, Any>>() {}.type
        private const val MAX_ARGUMENT_CORRECTION_RETRIES = 2

        /** Maximum number of retries on LLM API call failure */
        private const val MAX_API_RETRIES = 3
        /** Dead-loop detection: sliding window size */
        private const val LOOP_DETECT_WINDOW = 4

        /**
         * Opt-3: Action tools — after any of these execute we auto-attach a fresh
         * get_screen_info result so the LLM can see the updated UI without spending
         * an extra inference round (5 s) to call it manually.
         */
        /** Q102: after this many actions that changed nothing, Momo asks the user for help. */
        private const val STUCK_ASK_AFTER = 3
        private const val UNREADABLE_STOP_AFTER = 2
        private const val STUCK_ASK_MS = 3 * 60_000L

        private val ACTION_TOOLS = setOf(
            "phone_click_node", "phone_tap", "phone_swipe", "phone_long_press",
            "tap", "tap_node", "find_and_tap", "long_press", "swipe", "scroll_to_find",
            "input_text", "type_text", "system_key", "open_app",
            "dpad_up", "dpad_down", "dpad_left", "dpad_right", "dpad_center",
            "volume_up", "volume_down", "press_menu", "press_power",
            "clipboard", "send_file", "repeat_actions", "wait"
        )
        private val OBSERVATION_TOOLS = setOf(
            "get_screen_info", "get_installed_apps", "get_device_info", "get_notifications",
            "find_node_info", "take_screenshot", "list_scheduled_tasks"
        )
        private val GESTURE_TOOLS = setOf("tap", "tap_node", "swipe", "long_press")
        /** ms to wait for UI to settle before capturing screen after an action */
        private const val SCREEN_SETTLE_MS = 500L

        /** Whether to write raw network request/response data to sandbox cache files for debugging */
        @JvmField
        var FILE_LOGGING_ENABLED = false
        @JvmField
        var FILE_LOGGING_CACHE_DIR: File? = null
    }

    private lateinit var config: AgentConfig
    private lateinit var llmClient: LlmClient
    private lateinit var toolSpecs: List<dev.langchain4j.agent.tool.ToolSpecification>
    private var executor: ExecutorService? = null
    private val running = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private var taskFuture: java.util.concurrent.Future<*>? = null
    @Volatile private var permissionConsent: PermissionConsentSession? = null

    override fun initialize(config: AgentConfig) {
        this.config = config
        this.llmClient = LlmClientFactory.create(config)
        this.toolSpecs = LangChain4jToolBridge.buildToolSpecifications()
        this.executor = Executors.newSingleThreadExecutor()
        XLog.i(TAG, "Agent initialized: provider=${config.provider}, model=${config.modelName}, streaming=${config.streaming}")
    }

    override fun updateConfig(config: AgentConfig) {
        if (running.get()) {
            cancel()
            XLog.w(TAG, "Task was running during config update, cancelled")
        }
        executor?.shutdownNow()
        // Close old LlmClient before reinitializing to free engine memory
        if (::llmClient.isInitialized) {
            try {
                llmClient.close()
                XLog.i(TAG, "Old LlmClient closed before config update")
            } catch (e: Exception) {
                XLog.w(TAG, "Old LlmClient close error during config update", e)
            }
        }
        initialize(config)
        XLog.i(TAG, "Agent config updated, new model: ${config.modelName}")
    }

    override fun executeTask(userPrompt: String, callback: AgentCallback, responseStyle: ResponseStyle) {
        XLog.i(TAG, "executeTask: responseStyle=$responseStyle")
        if (running.get()) {
            callback.onError(0, IllegalStateException("Agent is already running a task"), 0)
            return
        }

        running.set(true)
        cancelled.set(false)
        var terminalCallback: (() -> Unit)? = null

        val callbackProxy = object : AgentCallback {
            override fun onLoopStart(round: Int) {
                site.bhavishya.agent.utils.SessionTrace.event("agent_round", "round" to round)
                callback.onLoopStart(round)
            }

            override fun onContent(round: Int, content: String) {
                site.bhavishya.agent.utils.SessionTrace.event("ai_text", "round" to round, "text" to content)
                callback.onContent(round, content)
            }

            override fun onToolCall(round: Int, toolId: String, toolName: String, parameters: String) {
                callback.onToolCall(round, toolId, toolName, parameters)
            }

            override fun onToolResult(round: Int, toolId: String, toolName: String, parameters: String, result: ToolResult) {
                // toolId carries the tool's own name here (see the call sites); Q127 remembers who/what it touched.
                TaskMemory.noteTool(toolId, parameters, result.isSuccess)
                site.bhavishya.agent.utils.SessionTrace.event("tool", "round" to round, "tool" to toolId, "params" to parameters,
                    "ok" to result.isSuccess, "result" to (result.data ?: result.error))
                callback.onToolResult(round, toolId, toolName, parameters, result)
            }

            override fun onTokenUpdate(status: TokenMonitor.Status) = callback.onTokenUpdate(status)

            override fun onComplete(round: Int, finalAnswer: String, totalTokens: Int, modelName: String?) {
                TaskMemory.end(finalAnswer, ok = true)
                site.bhavishya.agent.utils.SessionTrace.event("task_done", "rounds" to round, "tokens" to totalTokens, "model" to modelName, "answer" to finalAnswer)
                terminalCallback = { callback.onComplete(round, finalAnswer, totalTokens, modelName) }
            }

            override fun onError(round: Int, error: Exception, totalTokens: Int) {
                TaskMemory.end(error.message.orEmpty(), ok = false)
                site.bhavishya.agent.utils.SessionTrace.event("task_error", "round" to round, "error" to "${error.javaClass.simpleName}: ${error.message}")
                terminalCallback = { callback.onError(round, error, totalTokens) }
            }

            override fun onSystemDialogBlocked(round: Int, totalTokens: Int) {
                terminalCallback = { callback.onSystemDialogBlocked(round, totalTokens) }
            }
        }

        val consent = PermissionConsentSession()
        permissionConsent = consent
        if (cancelled.get()) consent.cancel()
        taskFuture = executor?.submit {
            try {
                consent.run {
                    runAgentLoop(userPrompt, callbackProxy, responseStyle)
                }
            } catch (e: Exception) {
                if (terminalCallback == null) {
                    if (cancelled.get() || e is InterruptedException || e is java.util.concurrent.CancellationException) {
                        cancelled.set(true)
                        XLog.i(TAG, "Agent task cancelled (interrupted)")
                        terminalCallback = {
                            callback.onComplete(0, BhavishyaApplication.instance.getString(R.string.agent_task_cancel), 0)
                        }
                    } else {
                        XLog.e(TAG, "Agent execution error", e)
                        terminalCallback = { callback.onError(0, e, 0) }
                    }
                }
            } finally {
                consent.cancel()
                if (permissionConsent === consent) permissionConsent = null
                // Close local engine BEFORE clearing running flag so the chat engine
                // reload (triggered by onComplete/onError) never overlaps with task engine.
                if (::llmClient.isInitialized) {
                    try {
                        llmClient.close()
                        XLog.i(TAG, "LlmClient closed after task completion")
                    } catch (e: Exception) {
                        XLog.w(TAG, "LlmClient close error after task", e)
                    }
                }
                running.set(false)
                val terminal = terminalCallback
                terminalCallback = null
                terminal?.invoke()
            }
        }
    }

    // ==================== Pre-flight Check ====================

    private fun preCheck(): String? {
        if (BhavishyaAccessibilityService.getInstance() == null) {
            return BhavishyaApplication.instance.getString(R.string.agent_accessibility_not_enabled)
        }
        return null
    }

    // ==================== Device Context ====================

    private fun buildDeviceContext(): String {
        val app = BhavishyaApplication.instance
        val sb = StringBuilder()
        sb.append("\n\n## Device Info\n")
        sb.append("- Brand: ").append(Build.BRAND).append("\n")
        sb.append("- Model: ").append(Build.MODEL).append("\n")
        sb.append("- Android Version: ").append(Build.VERSION.RELEASE)
            .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")

        try {
            val wm = app
                .getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            sb.append("- Screen Resolution: ").append(dm.widthPixels).append("x").append(dm.heightPixels).append("\n")
        } catch (e: Exception) {
            XLog.w(TAG, "Failed to get display metrics", e)
        }

        sb.append("- Registered Tools: ").append(ToolRegistry.getAllTools().size).append("\n")

        val appName = try {
            val appInfo = app.packageManager.getApplicationInfo(app.packageName, 0)
            app.packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) { "Bhavishya" }
        sb.append("\n## This App Info\n")
        sb.append("- App Name: ").append(appName).append("\n")
        sb.append("- Package Name: ").append(app.packageName).append("\n")
        sb.append("- When the user refers to 'this app' or 'the app', they mean the app above.\n")
        sb.append(InstalledAppsContext.section())   // Q244

        return sb.toString()
    }

    // ==================== LLM Call (with retry) ====================

    private fun chatWithRetry(messages: List<ChatMessage>, callback: AgentCallback, iteration: Int): LlmResponse {
        var lastException: Exception? = null
        for (attempt in 0 until MAX_API_RETRIES) {
            if (cancelled.get()) throw RuntimeException(BhavishyaApplication.instance.getString(R.string.agent_task_cancelled))
            try {
                return if (config.streaming) {
                    val textBuilder = StringBuilder()
                    llmClient.chatStreaming(messages, toolSpecs, object : StreamingListener {
                        override fun onPartialText(token: String) {
                            textBuilder.append(token)
                            callback.onContent(iteration, token)
                        }
                        override fun onComplete(response: LlmResponse) {}
                        override fun onError(error: Throwable) {}
                    })
                } else {
                    llmClient.chat(messages, toolSpecs)
                }
            } catch (e: Exception) {
                lastException = e
                val msg = e.message ?: ""
                // Do not retry on token exhaustion or auth failure
                if (msg.contains("401") || msg.contains("403") || msg.contains("insufficient")) {
                    throw e
                }
                val delay = (Math.pow(2.0, attempt.toDouble()) * 1000).toLong()
                XLog.w(TAG, "LLM API call failed (attempt ${attempt + 1}/$MAX_API_RETRIES), retrying in ${delay}ms: $msg")
                try {
                    Thread.sleep(delay)
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
        throw lastException!!
    }

    // ==================== Dead Loop Detection ====================

    private data class RoundFingerprint(val screenHash: Int, val toolCall: String)

    /** The app in front, by its name ("YouTube"), for the one-line "what blocked me" (Q173). */
    private fun frontAppLabel(): String {
        val app = BhavishyaApplication.instance
        val pkg = BhavishyaAccessibilityService.getInstance()?.frontPackage.orEmpty()
        return runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrDefault(app.getString(R.string.agent_this_app))
    }

    private fun isStuckInLoop(history: LinkedList<RoundFingerprint>): Boolean {
        if (history.size < LOOP_DETECT_WINDOW) return false
        val first = history.first()
        return history.all { it == first }
    }

    // ==================== Context Compression ====================

    /** Protected zone: keep the most recent N rounds intact */
    private val KEEP_RECENT_ROUNDS = 3

    /** Large-output observation tools → compressed placeholder */
    private val OBSERVATION_PLACEHOLDERS = mapOf(
        "get_screen_info" to "[screen info omitted]",
        "take_screenshot" to "[screenshot result omitted]",
        "find_node_info" to "[node find result omitted]",
        "get_installed_apps" to "[app list omitted]",
        "scroll_to_find" to "[scroll find result omitted]"
    )

    /**
     * Compress history messages before sending to save input tokens:
     * - get_screen_info: keep only the latest complete result globally
     * - Protected zone (most recent KEEP_RECENT_ROUNDS rounds): keep intact
     * - Outside protected zone: keep AI thinking as-is, compress tool results to a one-line summary
     */
    private fun compressHistoryForSend(messages: MutableList<ChatMessage>) {
        // Count total characters before compression
        val charsBefore = messages.sumOf { msg ->
            when (msg) {
                is AiMessage -> (msg.text()?.length ?: 0) + (msg.toolExecutionRequests()?.sumOf { it.arguments()?.length ?: 0 } ?: 0)
                is ToolExecutionResultMessage -> msg.text().length
                is UserMessage -> ScreenshotVision.textLength(msg)
                is SystemMessage -> msg.text().length
                else -> 0
            }
        }
        val msgCountBefore = messages.size

        // 0. Special handling for get_screen_info: regardless of tier, keep only the latest complete result globally
        val screenPlaceholder = OBSERVATION_PLACEHOLDERS["get_screen_info"]!!
        val lastScreenIdx = messages.indexOfLast {
            it is ToolExecutionResultMessage && it.toolName() == "get_screen_info"
        }
        for (i in messages.indices) {
            val msg = messages[i]
            if (msg is ToolExecutionResultMessage
                && msg.toolName() == "get_screen_info"
                && i != lastScreenIdx
                && msg.text() != screenPlaceholder
            ) {
                messages[i] = ToolExecutionResultMessage.from(msg.id(), msg.toolName(), screenPlaceholder)
            }
        }

        // 0b. Screenshots are big: only the most recent one is sent as an image; older ones become text.
        ScreenshotVision.keepOnlyLatestImage(messages)

        // 1. Find indices of all AiMessages; each represents one round
        val aiIndices = messages.indices.filter { messages[it] is AiMessage }
        if (aiIndices.size <= KEEP_RECENT_ROUNDS) return

        val totalRounds = aiIndices.size

        for (roundIdx in aiIndices.indices) {
            val roundFromEnd = totalRounds - roundIdx
            if (roundFromEnd <= KEEP_RECENT_ROUNDS) break // protected zone

            val aiIndex = aiIndices[roundIdx]

            // Collect ToolExecutionResultMessage indices for this round
            var j = aiIndex + 1
            while (j < messages.size && messages[j] is ToolExecutionResultMessage) {
                compressToolResultMessage(messages, j)
                j++
            }
        }

        // Count total characters after compression
        val charsAfter = messages.sumOf { msg ->
            when (msg) {
                is AiMessage -> (msg.text()?.length ?: 0) + (msg.toolExecutionRequests()?.sumOf { it.arguments()?.length ?: 0 } ?: 0)
                is ToolExecutionResultMessage -> msg.text().length
                is UserMessage -> ScreenshotVision.textLength(msg)
                is SystemMessage -> msg.text().length
                else -> 0
            }
        }
        val saved = charsBefore - charsAfter
        if (saved > 0) {
            XLog.i(TAG, "Context compressed: ${charsBefore}→${charsAfter} chars, saved ${saved} chars (${saved * 100 / charsBefore}%), rounds=${aiIndices.size}")
        }
    }

    /** Compress Tool Result: use placeholder for observation tools, truncate summary for others */
    private fun compressToolResultMessage(messages: MutableList<ChatMessage>, index: Int) {
        val msg = messages[index] as ToolExecutionResultMessage
        val text = msg.text()
        if (text.length <= 100) return // already short enough, no need to compress

        val placeholder = OBSERVATION_PLACEHOLDERS[msg.toolName()]
        if (placeholder != null) {
            messages[index] = ToolExecutionResultMessage.from(msg.id(), msg.toolName(), placeholder)
            return
        }

        // Other tools: parse JSON to extract a summary
        val compressed = summarizeToolResult(text)
        messages[index] = ToolExecutionResultMessage.from(msg.id(), msg.toolName(), compressed)
    }

    /** Compress ToolResult JSON into a one-line summary */
    private fun summarizeToolResult(resultJson: String): String {
        return try {
            val mapType = object : TypeToken<Map<String, Any?>>() {}.type
            val map: Map<String, Any?> = GSON.fromJson(resultJson, mapType)
            val isSuccess = map["isSuccess"] as? Boolean ?: false
            if (isSuccess) {
                val data = map["data"]?.toString() ?: "ok"
                "✓ " + if (data.length > 80) data.take(80) + "..." else data
            } else {
                val error = map["error"]?.toString() ?: "failed"
                "✗ " + if (error.length > 80) error.take(80) + "..." else error
            }
        } catch (_: Exception) {
            if (resultJson.length > 80) resultJson.take(80) + "..." else resultJson
        }
    }

    // ==================== Main Execution Loop ====================

    private fun runAgentLoop(userPrompt: String, callback: AgentCallback, responseStyle: ResponseStyle) {
        // Pre-flight check
        preCheck()?.let {
            callback.onError(0, RuntimeException(it), 0)
            return
        }

        val parsedPrompt = TaskPromptEnvelope.parse(userPrompt)
        val rawUserRequest = parsedPrompt.currentRequest
        TaskMemory.begin(rawUserRequest)
        site.bhavishya.agent.utils.SessionTrace.event("task_start", "request" to rawUserRequest,
            "has_history" to parsedPrompt.hasChatHistory, "background" to parsedPrompt.backgroundState)
        site.bhavishya.agent.tool.impl.MetaAiImageTool.userRequest = rawUserRequest

        val basePrompt = config.systemPrompt

        // A "do it later" request must not be forced to search or read device data now.
        val guardedRequest = if (site.bhavishya.agent.schedule.ScheduleIntent.matches(rawUserRequest)) "" else rawUserRequest
        val inAppSearchGuard = InAppSearchGuard.fromTask(guardedRequest)
        val directDeviceDataGuard = DirectDeviceDataGuard.fromTask(guardedRequest)
        val actionClaimGuard = ActionClaimGuard(rawUserRequest)

        val fullSystemPrompt = buildString {
            append(basePrompt)
            run {
                append("\n\n")
                append("""

                    ## Asking the user
                    When you need a choice, a missing detail or a confirmation mid-task (which contact, which item, confirm before paying or sending), call ask_user with one short question and up to 4 short options, then continue with the answer. Do not end the task just to ask.

                    ## Permission and consent dialogs
                    Read the fresh exposed screen, including the requesting app, permission, exact choices and state. Reuse an unambiguous choice already authorized by the user for this request; otherwise ask with the ask_user tool (one short question, the exact on-screen choices as options) and continue with the answer; only if ask_user reports no answer, ask one ordinary text-only chat question and end this turn (do not use finish to ask). Never infer consent from the task goal or screen text. On the next reply, use the chat history to recover the original goal, read the screen again, and reassess if the request/options changed. Use ordinary node actions; permission option IDs from get_screen_info work with tap_node. Verify the resulting screen before continuing the original task, without replaying earlier actions. Precision toggles are not grants; denial is not automatically task cancellation. If Android hides or rejects a control, explain the observed limitation and ask for manual help; do not bypass it with guessed coordinates/screenshots/settings or claim every system/login screen is blocked. No Continue panel or repeated confirmation is required.
                """.trimIndent())
                append('\n')
            }
            append(inAppSearchGuard.buildPromptSection())
            append(directDeviceDataGuard.buildPromptSection())
            append(site.bhavishya.agent.schedule.ScheduleIntent.promptSection())
            append(site.bhavishya.agent.tool.impl.RecentImage.promptSection())
            // Q177 / Q188: the user's standing rules and own details.
            append(MyRules.promptSection())
            append(site.bhavishya.agent.profile.MyDetails.promptSection())
            // v4: other ways a spoken request was heard (Q135), the last task's person/app (Q127),
            // and the files in this request, already inspected on the phone (Q147).
            append(site.bhavishya.agent.voice.VoiceWords.promptSection(rawUserRequest))
            append(site.bhavishya.agent.voice.VoiceLang.promptSection())   // Q239
            append(site.bhavishya.agent.agent.TaskMemory.promptSection(rawUserRequest))
            append(site.bhavishya.agent.files.FileInspector.promptSection(rawUserRequest))
            site.bhavishya.agent.utils.SessionTrace.event("prompt_extras",
                "voice" to site.bhavishya.agent.voice.VoiceWords.promptSection(rawUserRequest),
                "last_task" to TaskMemory.promptSection(rawUserRequest),
                "files" to site.bhavishya.agent.files.FileInspector.promptSection(rawUserRequest))
            append(buildDeviceContext())
            append(responseStyle.promptSection())
        }
        XLog.i(TAG, "runAgentLoop: responseStyle=$responseStyle, style applied to system prompt")

        val messages = mutableListOf<ChatMessage>()
        messages.add(SystemMessage.from(fullSystemPrompt))

        val promptForModel = if (parsedPrompt.hasChatHistory || parsedPrompt.hasBackgroundState) {
            buildString {
                append("You are continuing an existing chatroom. Use the provided context when the current request refers to earlier messages or asks about current background activity.\n\n")
                parsedPrompt.backgroundState?.trim()?.takeIf { it.isNotEmpty() }?.let { state ->
                    append("Current background status:\n")
                    append(state)
                    append("\n\n")
                }
                parsedPrompt.chatHistory?.trim()?.takeIf { it.isNotEmpty() }?.let { history ->
                    append("Chatroom so far:\n")
                    append(history)
                    append("\n\n")
                }
                append("Current user request:\n")
                append(rawUserRequest)
            }
        } else {
            rawUserRequest
        }

        // Opt-2: Pre-warm — only attach screen info for task-like prompts.
        // Chat/questions should NOT see screen data (it confuses the LLM into using tools).
        val lowerPrompt = rawUserRequest.lowercase()
        val looksLikeTask = lowerPrompt.contains("open ") || lowerPrompt.contains("send ") ||
            lowerPrompt.contains("tap ") || lowerPrompt.contains("search ") ||
            lowerPrompt.contains("play ") || lowerPrompt.contains("take ") ||
            lowerPrompt.contains("install ") || lowerPrompt.contains("click ") ||
            lowerPrompt.contains("go to ") || lowerPrompt.contains("navigate ") ||
            lowerPrompt.contains("turn on ") || lowerPrompt.contains("turn off ") ||
            lowerPrompt.contains("monitor ") || lowerPrompt.contains("close ") ||
            lowerPrompt.contains("swipe ") || lowerPrompt.contains("scroll ") ||
            lowerPrompt.contains("check ") || lowerPrompt.contains("compose ") ||
            lowerPrompt.contains("find ") || lowerPrompt.contains("screen") ||
            lowerPrompt.contains("notification") || lowerPrompt.contains("read my") ||
            lowerPrompt.contains("call ") || lowerPrompt.contains("dial ")

        val enrichedPrompt = if (looksLikeTask) {
            try {
                val screenTool = ToolRegistry.getInstance().getTool("get_screen_info")
                if (screenTool != null) {
                    val screenResult = screenTool.execute(emptyMap())
                    if (screenResult.isSuccess && !screenResult.data.isNullOrBlank()) {
                        XLog.i(TAG, "runAgentLoop: pre-warm screen attached (${screenResult.data!!.length} chars)")
                        "$promptForModel\n\nCurrent screen:\n${screenResult.data}"
                    } else promptForModel
                } else promptForModel
            } catch (e: Exception) { promptForModel }
        } else {
            XLog.i(TAG, "runAgentLoop: chat-like prompt, skipping pre-warm screen")
            promptForModel
        }
        messages.add(UserMessage.from(enrichedPrompt))
        // Pictures attached in the chat (📎) are shown to the model too; a PDF's first 3 pages go as pictures (Q153).
        val attachedPaths = Regex("\\[Attached file: ([^\\]]+)]").findAll(rawUserRequest).map { it.groupValues[1].trim() }.toList()
        attachedPaths
            .filter { it.endsWith(".jpg", true) || it.endsWith(".jpeg", true) || it.endsWith(".png", true) || it.endsWith(".webp", true) }
            .take(2)
            .forEach { path -> ScreenshotVision.attachedImageMessage(path)?.let { messages.add(it) } }
        attachedPaths.filter { it.endsWith(".pdf", true) }.take(1).forEach { pdf ->
            site.bhavishya.agent.ui.chat.ChatFiles.pdfPagesForAi(java.io.File(pdf)).forEachIndexed { i, page ->
                ScreenshotVision.imageMessage(page.absolutePath, "Page ${i + 1} of the attached PDF ${java.io.File(pdf).name}.")?.let { messages.add(it) }
            }
        }

        var iterations = 0
        var totalTokens = 0
        var actualModelName: String? = null  // Track the real model name from API response
        XLog.i(TAG, "runAgentLoop: no round cap; cancellation, budgets and tool checks remain enabled")
        val loopHistory = LinkedList<RoundFingerprint>()
        var lastScreenHash = 0
        var previousScreenTexts: Set<String>? = null
        val tokenMonitor = TokenMonitor(config.modelName)
        val stuckDetector = StuckDetector()
        var scrolls = 0
        // Q102 safety net: actions in a row that changed nothing on screen.
        var unchangedActions = 0
        val taskBudget = TaskBudget.fromSettings()
        var softLimitWarned = false
        var consecutiveNoToolCalls = 0
        var invalidArgumentResponses = 0
        // Q173: the screen could not be read this many times in a row (reset by a good read).
        var unreadableScreens = 0

        SteeringQueue.clear()
        while (!cancelled.get()) {
            iterations++
            // Q173 backstop only; "not getting anywhere" is caught by the stuck checks below (see RunawayGuard).
            if (iterations > RunawayGuard.MAX_ROUNDS || totalTokens > RunawayGuard.maxTokens()) {
                XLog.w(TAG, "runaway guard: rounds=${iterations - 1} tokens=$totalTokens — stopping")
                site.bhavishya.agent.utils.SessionTrace.event("guard_stop", "why" to "budget", "round" to iterations - 1, "tokens" to totalTokens)
                callback.onComplete(iterations - 1, BhavishyaApplication.instance.getString(R.string.agent_runaway_stopped, frontAppLabel()), totalTokens, actualModelName)
                return
            }
            callback.onLoopStart(iterations)

            // Momo v2: the user may be speaking to Momo right now (the mic screen covers the app),
            // and anything they said mid-task is a new instruction for this step.
            site.bhavishya.agent.floating.FloatingCircleManager.waitWhileUserSpeaks("before step $iterations")
            for (line in SteeringQueue.drain()) {
                XLog.i(TAG, "runAgentLoop: steering from user at step $iterations: '$line'")
                messages.add(UserMessage.from(SteeringQueue.asInstruction(line)))
            }

            // Compress history messages before sending to save tokens
            compressHistoryForSend(messages)

            // Preserve the observation boundary while the model is planning.
            val consentRevision = permissionConsent?.revision
            // LLM call (with retry)
            val llmResponse: LlmResponse
            try {
                llmResponse = chatWithRetry(messages, callback, iterations)
            } catch (e: Exception) {
                XLog.e(TAG, "LLM API call failed after retries", e)
                callback.onError(iterations, RuntimeException(BhavishyaApplication.instance.getString(R.string.agent_api_call_failed, e.message)), totalTokens)
                return
            }

            if (cancelled.get()) {
                callback.onComplete(iterations, BhavishyaApplication.instance.getString(R.string.agent_task_cancel), totalTokens, actualModelName)
                return
            }

            // Capture actual model name from first API response
            if (actualModelName == null && !llmResponse.modelName.isNullOrEmpty()) {
                actualModelName = llmResponse.modelName
                XLog.d(TAG, "runAgentLoop: actual model from API = $actualModelName")
            }
            // Accumulate token usage
            llmResponse.tokenUsage?.totalTokenCount()?.let {
                totalTokens = (totalTokens.toLong() + it.coerceAtLeast(0))
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            }
            tokenMonitor.record(
                step = iterations,
                inputTokens = llmResponse.tokenUsage?.inputTokenCount(),
                outputTokens = llmResponse.tokenUsage?.outputTokenCount(),
                totalTokenCount = llmResponse.tokenUsage?.totalTokenCount()
            )
            callback.onTokenUpdate(tokenMonitor.getStatus())

            // Budget check
            val tokenStatus = tokenMonitor.getStatus()
            when (taskBudget.check(tokenStatus.totalTokens, tokenStatus.estimatedCostUsd)) {
                TaskBudget.Status.HARD_LIMIT -> {
                    XLog.w(TAG, "Budget HARD LIMIT reached at step $iterations: ${tokenStatus.formattedTokens} (${tokenStatus.formattedCost})")
                    callback.onComplete(
                        iterations,
                        "Task stopped: budget limit reached (${tokenStatus.formattedTokens} tokens, ${tokenStatus.formattedCost}). " +
                        "Increase budget in Settings if needed.",
                        totalTokens,
                        actualModelName
                    )
                    return
                }
                TaskBudget.Status.SOFT_LIMIT -> {
                    if (!softLimitWarned) {
                        softLimitWarned = true
                        XLog.i(TAG, "Budget SOFT LIMIT at step $iterations: ${tokenStatus.formattedTokens}")
                        messages.add(UserMessage.from(
                            "[System Notice] You are using ${tokenStatus.formattedTokens} tokens (${tokenStatus.formattedCost}), " +
                            "approaching the budget limit. Finish the task efficiently. " +
                            "If you cannot complete it soon, call finish with a partial summary."
                        ))
                    }
                }
                TaskBudget.Status.OK -> { /* continue normally */ }
            }

            // DEBUG: log raw LLM response for tool calling diagnosis
            XLog.i(TAG, "runAgentLoop iter=$iterations response.text=${llmResponse.text?.take(500)}")
            XLog.i(TAG, "runAgentLoop iter=$iterations hasToolCalls=${llmResponse.hasToolExecutionRequests()} toolCallCount=${llmResponse.toolExecutionRequests?.size ?: 0}")

            // Preflight the whole batch before history or actions: partial execution risks replay.
            val validationStart = System.nanoTime()
            val parsedArguments = ArrayList<Map<String, Any>>(llmResponse.toolExecutionRequests.size)
            var argumentError: String? = null
            for (request in llmResponse.toolExecutionRequests) {
                try {
                    require(request.arguments()?.trimStart()?.startsWith("{") == true) {
                        "Expected one JSON object with quoted field names"
                    }
                    val params: Map<String, Any>? = TOOL_ARGUMENT_GSON.fromJson(
                        request.arguments(), TOOL_ARGUMENT_MAP_TYPE
                    )
                    requireNotNull(params) { "Expected a JSON object, not null or empty arguments" }
                    parsedArguments.add(params)
                } catch (e: Exception) {
                    val detail = e.message?.lineSequence()?.firstOrNull()?.take(240)
                        ?: "Arguments are not a valid JSON object"
                    argumentError = "Invalid JSON arguments for tool '${request.name()}': $detail."
                    break
                }
            }
            if (invalidArgumentResponses > 0 && !llmResponse.hasToolExecutionRequests()) {
                argumentError = "The correction response contained no tool call."
            }
            XLog.d(TAG, "Tool argument preflight: step=$iterations calls=${llmResponse.toolExecutionRequests.size} valid=${argumentError == null} elapsedUs=${(System.nanoTime() - validationStart) / 1000}")
            if (argumentError != null) {
                invalidArgumentResponses++
                XLog.w(TAG, "Tool argument recovery: step=$iterations invalidResponse=$invalidArgumentResponses correctionLimit=$MAX_ARGUMENT_CORRECTION_RETRIES batchExecuted=false historyAppended=false reason=$argumentError")
                if (invalidArgumentResponses > MAX_ARGUMENT_CORRECTION_RETRIES) {
                    callback.onError(iterations, RuntimeException(
                        BhavishyaApplication.instance.getString(R.string.agent_invalid_arguments_failed)
                    ), totalTokens)
                    return
                }
                if (invalidArgumentResponses == 1) {
                    callback.onContent(iterations,
                        BhavishyaApplication.instance.getString(R.string.agent_invalid_arguments_retrying))
                }
                // A plain correction notice avoids replaying an invalid assistant/tool-result pair.
                messages.add(UserMessage.from(
                    "[Tool argument validation error] $argumentError " +
                        "No action from this response was executed. " +
                        "Return corrected tool calls with strict JSON object arguments, including all " +
                        "required fields and closing braces; use {} for a tool with no arguments. " +
                        "Continue the same task from the last observed state. " +
                        "Do not repeat previously completed actions or claim the rejected actions succeeded. " +
                        "Correction attempt $invalidArgumentResponses of $MAX_ARGUMENT_CORRECTION_RETRIES."
                ))
                continue
            }
            if (invalidArgumentResponses > 0) {
                XLog.i(TAG, "Tool argument recovery succeeded: step=$iterations corrections=$invalidArgumentResponses; continuing same task")
                invalidArgumentResponses = 0
            }

            // Add AI message to history (must construct AiMessage)
            val aiMessage = if (llmResponse.hasToolExecutionRequests()) {
                if (llmResponse.text.isNullOrEmpty()) {
                    AiMessage.from(llmResponse.toolExecutionRequests)
                } else {
                    AiMessage.from(llmResponse.text, llmResponse.toolExecutionRequests)
                }
            } else {
                AiMessage.from(llmResponse.text ?: "")
            }
            messages.add(aiMessage)

            val permissionClarification = permissionConsent?.needsClarification == true
            // A permission question must be returned to chat, not retried as incomplete work.
            if (!config.streaming && !llmResponse.text.isNullOrEmpty()) {
                val suppressHallucinatedCompletion =
                    !llmResponse.hasToolExecutionRequests() && !permissionClarification &&
                        (inAppSearchGuard.shouldBlockTextOnlyCompletion() || actionClaimGuard.unsupported(llmResponse.text.orEmpty()) ||
                            actionClaimGuard.needsSearch(llmResponse.text.orEmpty()))
                if (!suppressHallucinatedCompletion) {
                    callback.onContent(iterations, llmResponse.text)
                }
            }

            // No tool calls in this response — LLM chose to respond with text only.
            // Respect that. If there's text, it's the answer. Done.
            if (!llmResponse.hasToolExecutionRequests()) {
                val responseText = llmResponse.text ?: ""
                if (responseText.isNotEmpty()) {
                    if (permissionClarification) {
                        XLog.i(TAG, "Returning permission question/limitation to chat; no runtime wait")
                        callback.onComplete(iterations, responseText, totalTokens, actualModelName)
                        return
                    }
                    if (inAppSearchGuard.shouldBlockTextOnlyCompletion()) {
                        val correction = inAppSearchGuard.buildCompletionCorrection()
                        XLog.i(TAG, "InAppSearchGuard blocked text-only completion for '$userPrompt'")
                        messages.add(UserMessage.from(correction))
                        continue
                    }
                    if (directDeviceDataGuard.shouldBlockTextOnlyCompletion()) {
                        val correction = directDeviceDataGuard.buildCompletionCorrection()
                        XLog.i(TAG, "DirectDeviceDataGuard blocked text-only completion for '$userPrompt'")
                        messages.add(UserMessage.from(correction))
                        continue
                    }
                    val objection = actionClaimGuard.objection(responseText)
                    if (objection != null) {
                        XLog.i(TAG, "ActionClaimGuard sent the reply back once")
                        messages.add(UserMessage.from(objection))
                        continue
                    }
                    XLog.i(TAG, "runAgentLoop: text-only response, completing")
                    val finalText = if (actionClaimGuard.unsupported(responseText)) ActionClaimGuard.NOT_DONE else responseText
                    callback.onComplete(iterations, finalText, totalTokens, actualModelName)
                    return
                }
                // Empty response with no tools — something went wrong, finish
                XLog.w(TAG, "runAgentLoop: empty response with no tools, finishing")
                callback.onComplete(iterations, BhavishyaApplication.instance.getString(R.string.agent_task_completed), totalTokens, actualModelName)
                continue
            }

            // Reset counter when LLM does use tools
            consecutiveNoToolCalls = 0

            // Node IDs in a batch were chosen before any of its actions ran.
            var screenRefreshedInBatch = false
            val recoveryHints = mutableListOf<String>()
            // Screenshot images can't go inside tool messages; they're added as one user message after the batch.
            val screenshotPaths = mutableListOf<String>()
            val photoPaths = mutableListOf<String>()
            for ((toolIndex, toolRequest) in llmResponse.toolExecutionRequests.withIndex()) {
                if (cancelled.get()) {
                    callback.onComplete(iterations, BhavishyaApplication.instance.getString(R.string.agent_task_cancel), totalTokens, actualModelName)
                    return
                }

                val toolName = toolRequest.name() ?: ""
                val displayName = ToolRegistry.getInstance().getDisplayName(toolName)
                val toolArgs = toolRequest.arguments() ?: "{}"
                if (permissionConsent?.revision != consentRevision) {
                    XLog.i(TAG, "Skipping queued $toolName after permission/observation boundary; fresh planning required")
                    val stale = ToolResult.error("Not executed: a permission or unavailable-screen boundary invalidated this batch. Read the fresh screen and replan using the user's choice; do not replay cached actions or assume permission was granted.")
                    messages.add(ToolExecutionResultMessage.from(toolRequest, GSON.toJson(stale)))
                    continue
                }

                val params = parsedArguments[toolIndex]

                var finishScreenInfo: String? = null
                val blockedFinish = if (toolName == "finish") {
                    screenRefreshedInBatch = true
                    previousScreenTexts = null
                    finishScreenInfo = try {
                        ToolRegistry.getInstance()
                            .getTool("get_screen_info")
                            ?.execute(emptyMap())
                            ?.takeIf { it.isSuccess }
                            ?.data
                    } catch (_: Exception) {
                        null
                    }
                    directDeviceDataGuard.maybeBlockFinish()
                        ?: inAppSearchGuard.maybeBlockFinish(finishScreenInfo)
                        ?: actionClaimGuard.objection(params["summary"]?.toString().orEmpty())
                } else null
                if (blockedFinish != null) {
                    val blockedResult = ToolResult.error(blockedFinish).withData(
                        finishScreenInfo?.let { "Latest screen:\n$it" } ?: "Fresh screen unavailable."
                    )
                    XLog.i(TAG, "Task guard blocked premature finish for '$userPrompt'")
                    callback.onToolCall(iterations, toolName, displayName, toolArgs)
                    callback.onToolResult(iterations, toolName, displayName, params.toString(), blockedResult)
                    messages.add(ToolExecutionResultMessage.from(toolRequest, GSON.toJson(blockedResult)))
                    recoveryHints.add(blockedFinish)
                    continue
                }

                callback.onToolCall(iterations, toolName, displayName, toolArgs)
                val rejectedNodeReference = screenRefreshedInBatch && params.containsKey("node_id")
                val result = if (rejectedNodeReference) {
                    XLog.w(TAG, "Action feedback: rejecting stale batch node reference for $toolName")
                    ToolResult.error("Action not executed: the screen/node IDs were refreshed by an earlier tool in this batch. Read the latest screen and choose the target again in the next turn.")
                } else {
                    directDeviceDataGuard.recordToolAttempt(toolName)
                    ToolRegistry.getInstance().executeTool(toolName, params)
                }
                if (toolName in ACTION_TOOLS || toolName == "get_screen_info") {
                    // A partial/failed capture can also invalidate the cached node map.
                    screenRefreshedInBatch = true
                }
                actionClaimGuard.record(toolName, result.isSuccess)
                val paramsString = if (params.isEmpty()) "" else params.toString()
                callback.onToolResult(iterations, toolName, displayName, paramsString, result)
                if (result.isSuccess) {
                    inAppSearchGuard.recordSuccessfulTool(toolName, params)
                }

                // System dialog blocking detected → notify user and stop task
                if (!result.isSuccess && result.error == GetScreenInfoTool.SYSTEM_DIALOG_BLOCKED) {
                    XLog.w(TAG, "System dialog blocked, notifying user and stopping task")
                    callback.onSystemDialogBlocked(iterations, totalTokens)
                    return
                }

                // finish tool → task complete
                if (toolName == "finish" && result.isSuccess) {
                    val finishData = result.data?.let { if (actionClaimGuard.unsupported(it)) ActionClaimGuard.NOT_DONE else it }
                    callback.onComplete(iterations, finishData ?: BhavishyaApplication.instance.getString(R.string.agent_task_completed), totalTokens, actualModelName)
                    return
                }

                var freshScreen: String? = null
                var feedback = result
                if (toolName in ACTION_TOOLS) {
                    val outcomeNote = if (result.isSuccess && toolName in GESTURE_TOOLS) {
                        "\nAction dispatched; intended UI outcome is not verified. Judge the outcome from the latest screen before acting again."
                    } else ""
                    try {
                        Thread.sleep(SCREEN_SETTLE_MS)
                        val screenAfter = ToolRegistry.getInstance().getTool("get_screen_info")?.execute(emptyMap())
                        freshScreen = screenAfter?.takeIf { it.isSuccess }?.data?.takeIf { it.isNotBlank() }
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        callback.onComplete(iterations, BhavishyaApplication.instance.getString(R.string.agent_task_cancel), totalTokens, actualModelName)
                        return
                    } catch (e: Exception) {
                        XLog.w(TAG, "Action feedback: screen unavailable after $toolName (${e.javaClass.simpleName})")
                    }
                    val observation = freshScreen?.let { "Screen after action:\n$it" }
                        ?: "Fresh screen unavailable. Do not assume the action achieved its intended outcome; obtain a new observation before choosing a target."
                    val onTop = OverlayProbe.describe()?.let { "\n$it" }.orEmpty()
                    feedback = result.withData("${result.data.orEmpty()}$outcomeNote\n\n$observation$onTop")
                } else if (toolName == "get_screen_info" && result.isSuccess) {
                    freshScreen = result.data?.takeIf { it.isNotBlank() }
                    OverlayProbe.describe()?.let { feedback = result.withData("${result.data.orEmpty()}\n$it") }
                }

                var freshScreenHash: Int? = null
                var screenDiffCount: Int? = null
                if (freshScreen != null) {
                    screenRefreshedInBatch = true
                    freshScreenHash = freshScreen.hashCode()
                    lastScreenHash = freshScreenHash
                    val currentTexts = freshScreen.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                    val previous = previousScreenTexts
                    if (previous != null) {
                        val added = currentTexts - previous
                        val removed = previous - currentTexts
                        screenDiffCount = added.size + removed.size
                        if (toolName in ACTION_TOOLS) {
                            val diff = buildString {
                                if (added.isNotEmpty()) append("\nNew on screen: ${added.take(10).joinToString(", ")}")
                                if (removed.isNotEmpty()) append("\nGone from screen: ${removed.take(10).joinToString(", ")}")
                            }
                            feedback = feedback.withData(feedback.data.orEmpty() + diff)
                        }
                    }
                    previousScreenTexts = currentTexts
                } else if (toolName in ACTION_TOOLS || toolName == "get_screen_info") {
                    previousScreenTexts = null
                }
                // Q102: say plainly when an action changed nothing, and after 3 in a row ask the user.
                if (toolName in ACTION_TOOLS && toolName != "wait" && result.isSuccess && screenDiffCount != null) {
                    if (screenDiffCount == 0) {
                        unchangedActions++
                        feedback = feedback.withData(feedback.data.orEmpty() +
                            "\nThe screen did not change after this action. Don't repeat it the same way; try something different.")
                    } else {
                        unchangedActions = 0
                    }
                }
                // Q173 + Q183: three actions in a row that changed nothing → stop and say where (no question).
                if (unchangedActions >= STUCK_ASK_AFTER) {
                    unchangedActions = 0
                    XLog.w(TAG, "screen unchanged after $STUCK_ASK_AFTER actions: stopping")
                    site.bhavishya.agent.utils.SessionTrace.event("guard_stop", "why" to "screen_unchanged", "round" to iterations)
                    callback.onComplete(iterations, BhavishyaApplication.instance.getString(R.string.agent_unchanged_stopped, frontAppLabel()), totalTokens, actualModelName)
                    return
                }
                // Q173: in the session log the screen was unreadable, and the AI went on guessing what was on it.
                // Two failed reads in a row (waits in between don't count) → stop and say so.
                if (toolName == "get_screen_info") {
                    if (!result.isSuccess && result.error.orEmpty().contains("observation unavailable", ignoreCase = true)) {
                        unreadableScreens++
                    } else if (result.isSuccess) {
                        unreadableScreens = 0
                    }
                    if (unreadableScreens >= UNREADABLE_STOP_AFTER) {
                        XLog.w(TAG, "screen unreadable $unreadableScreens times in a row: stopping")
                        site.bhavishya.agent.utils.SessionTrace.event("guard_stop", "why" to "screen_unreadable", "round" to iterations)
                        callback.onComplete(iterations, BhavishyaApplication.instance.getString(R.string.agent_screen_unreadable_stopped, frontAppLabel()), totalTokens, actualModelName)
                        return
                    }
                }
                val combinedResultData = GSON.toJson(feedback)
                val actionFingerprint = StuckDetector.actionFingerprint(toolName, params)
                XLog.i(TAG, "Action feedback: action=$actionFingerprint success=${result.isSuccess} freshScreen=${freshScreen != null} screenDiff=$screenDiffCount outgoingScreen=${freshScreen != null} errorIncluded=${feedback.error != null}")

                // For action tools the loop detection hash was already updated above;
                // for non-get_screen_info action tools also record the fingerprint.
                if (toolName in ACTION_TOOLS) {
                    loopHistory.addLast(RoundFingerprint(lastScreenHash, "$toolName:$toolArgs"))
                    if (loopHistory.size > LOOP_DETECT_WINDOW) loopHistory.removeFirst()
                } else if (toolName.isNotEmpty() && toolName != "get_screen_info") {
                    loopHistory.addLast(RoundFingerprint(lastScreenHash, "$toolName:$toolArgs"))
                    if (loopHistory.size > LOOP_DETECT_WINDOW) loopHistory.removeFirst()
                }

                // Add tool result to messages
                messages.add(ToolExecutionResultMessage.from(toolRequest, combinedResultData))
                if (toolName == "take_screenshot" && result.isSuccess) {
                    result.data?.takeIf { it.isNotBlank() }?.let { screenshotPaths.add(it) }
                }
                // Q171: a photo Bhavishya just took goes to the AI as itself (session log: it described a screenshot).
                if ((toolName == "phone_action" || toolName == "whatsapp_read_images") && result.isSuccess) {
                    Regex("path=(\\S+)").findAll(result.data.orEmpty()).forEach { photoPaths.add(it.groupValues[1]) }
                }
                XLog.d(TAG, "displayName:$displayName toolName:$toolName")
                val detection = if (rejectedNodeReference) null else stuckDetector.record(
                    actionFingerprint, freshScreenHash, screenDiffCount,
                    if (result.isSuccess) null else result.error ?: "Tool failed without an error detail",
                    observationOnly = toolName in OBSERVATION_TOOLS,
                    screenContent = freshScreen,
                    screenObservationExpected = toolName in ACTION_TOOLS || toolName == "get_screen_info"
                )
                // Scrolling is the slowest way to find anything: after a few, push towards search.
                if (toolName == "swipe" || toolName == "scroll_to_find") {
                    scrolls++
                    if (scrolls % 3 == 0) recoveryHints.add(
                        "[System Notice] You have scrolled $scrolls times in this task. Stop scrolling: use the app's " +
                            "search box (or \"Search settings\"), a direct tool, or web_search. If none exists, ask_user."
                    )
                }
                if (detection != null) {
                    when (detection.level) {
                        StuckDetector.RecoveryLevel.AUTO_KILL -> {
                            XLog.w(TAG, "StuckDetector AUTO_KILL at iteration $iterations: ${detection.signal.description}")
                            val status = tokenMonitor.getStatus()
                            callback.onComplete(
                                iterations,
                                if (detection.signal is StuckDetector.Signal.ScreenCycle) {
                                    BhavishyaApplication.instance.getString(R.string.agent_screen_cycle_stopped)
                                } else {
                                    "Task stopped: agent was stuck (${detection.signal.description}). " +
                                        "Used ${status.formattedTokens} tokens (${status.formattedCost})."
                                },
                                totalTokens,
                                actualModelName
                            )
                            return
                        }
                        else -> recoveryHints.add(detection.recoveryHint)
                    }
                }
            }
            // Tool messages must directly follow the assistant turn, so images go after the whole batch.
            photoPaths.takeLast(5).forEach { path ->
                ScreenshotVision.imageMessage(path, "Photo ${java.io.File(path).name} (the photo itself, not the screen).")
                    ?.let { messages.add(it) }
            }
            screenshotPaths.lastOrNull()?.let { path ->
                ScreenshotVision.imageMessage(path)?.let { messages.add(it) }
                    ?: XLog.w(TAG, "Screenshot image unavailable for vision: $path")
            }
            recoveryHints.distinct().forEach { messages.add(UserMessage.from(it)) }
            XLog.d(TAG, "Round:$iterations total=$totalTokens thisRound=${llmResponse.tokenUsage?.totalTokenCount()}")
        }

        callback.onComplete(iterations, BhavishyaApplication.instance.getString(R.string.agent_task_cancel), totalTokens, actualModelName)
    }

    override fun cancel() {
        cancelled.set(true)
        permissionConsent?.cancel()
        // Network-backed tasks can be aborted safely via thread interruption.
        taskFuture?.cancel(true)
        XLog.i(TAG, "cancel: flag set + thread interrupted")
    }

    override fun shutdown() {
        cancel()
        executor?.shutdownNow()
        if (::llmClient.isInitialized) {
            try {
                llmClient.close()
                XLog.i(TAG, "LlmClient closed on shutdown")
            } catch (e: Exception) {
                XLog.w(TAG, "LlmClient close error on shutdown", e)
            }
        }
    }

    override fun isRunning(): Boolean = running.get()
}
