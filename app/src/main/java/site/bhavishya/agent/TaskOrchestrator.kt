// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent

import site.bhavishya.agent.agent.AgentCallback
import site.bhavishya.agent.agent.AgentConfig
import site.bhavishya.agent.agent.AgentService
import site.bhavishya.agent.agent.AgentServiceFactory
import site.bhavishya.agent.agent.PipelineRouter
import site.bhavishya.agent.agent.ResponseStyle
import site.bhavishya.agent.agent.skill.SkillExecutor
import site.bhavishya.agent.agent.skill.SkillRegistry
import site.bhavishya.agent.channel.Channel
import site.bhavishya.agent.channel.ChannelManager
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.service.ForegroundService
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.XLog

/**
 * Task orchestrator — manages agent lifecycle, task locking, pipeline routing, and execution.
 */
class TaskOrchestrator(
    private val agentConfigProvider: () -> AgentConfig,
    private val onTaskFinished: () -> Unit
) {
    /**
     * Typed event callback for in-app Task mode UI.
     * Called on the agent executor thread — UI must post to main thread.
     */
    var taskEventCallback: ((TaskEvent) -> Unit)? = null

    companion object {
        private const val TAG = "TaskOrchestrator"
    }

    private lateinit var agentService: AgentService
    private val pipelineRouter = PipelineRouter(BhavishyaApplication.instance)
    private val skillExecutor = SkillExecutor()
    val taskSessionStore = TaskSessionStore()

    val inProgressTaskMessageId: String
        get() = taskSessionStore.snapshot().messageId
    val inProgressTaskChannel: Channel?
        get() = taskSessionStore.snapshot().channel

    // ==================== Agent Lifecycle ====================

    fun initAgent() {
        agentService = AgentServiceFactory.create()
        try {
            agentService.initialize(agentConfigProvider())
        } catch (e: Exception) {
            XLog.e(TAG, "Failed to initialize AgentService", e)
        }
    }

    fun updateAgentConfig(): Boolean {
        return try {
            val config = agentConfigProvider()
            if (::agentService.isInitialized) {
                agentService.updateConfig(config)
                XLog.d(TAG, "Agent config updated: model=${config.modelName}, temp=${config.temperature}")
                true
            } else {
                XLog.w(TAG, "AgentService not initialized, initializing with new config")
                agentService = AgentServiceFactory.create()
                agentService.initialize(config)
                true
            }
        } catch (e: Exception) {
            XLog.e(TAG, "Failed to update agent config", e)
            false
        }
    }

    // ==================== Task Lock ====================

    fun tryAcquireTask(messageId: String, channel: Channel, taskText: String = ""): Boolean {
        return taskSessionStore.tryAcquire(
            messageId = messageId,
            channel = channel,
            taskText = taskText,
        ).also { acquired ->
            if (acquired) {
                site.bhavishya.agent.voice.TaskSpeech.endTask()
                FloatingCircleManager.resetTaskNarration()
            }
        }
    }

    private fun releaseTask(): TaskSessionState {
        site.bhavishya.agent.voice.TaskSpeech.endTask()
        return taskSessionStore.release()
    }

    fun isTaskRunning(): Boolean = taskSessionStore.isTaskRunning()

    // ==================== Task Execution ====================

    fun cancelCurrentTask() {
        site.bhavishya.agent.autoskill.SkillRunner.cancel()
        if (!taskSessionStore.markStopping()) return
        site.bhavishya.agent.voice.TaskSpeech.endTask()
        if (::agentService.isInitialized) {
            agentService.cancel()
        }
        if (ForegroundService.isRunning()) {
            ForegroundService.updateTaskStatus(BhavishyaApplication.instance, "Stopping task...")
        }
        XLog.d(TAG, "Current task cancellation requested")
    }

    /**
     * Start a new task. Routes through the 3-tier pipeline.
     */
    fun startNewTask(
        channel: Channel,
        task: String,
        messageID: String,
        agentPromptOverride: String? = null,
        isFallback: Boolean = false,
        responseStyle: ResponseStyle = ResponseStyle.TEXT,
    ) {
        XLog.i(TAG, "startNewTask: messageID=$messageID, responseStyle=$responseStyle, isFallback=$isFallback")
        // A taught skill is driving the phone: don't let a second automation fight it.
        if (site.bhavishya.agent.autoskill.SkillRunner.isRunning) {
            val busy = site.bhavishya.agent.autoskill.SkillNotices.t(R.string.sk_err_skill_running)
            XLog.w(TAG, "Rejecting task: a skill is running (${site.bhavishya.agent.autoskill.SkillRunner.runningSkillId})")
            taskEventCallback?.invoke(TaskEvent.Failed(busy))
            ChannelManager.sendMessage(channel, busy, messageID)
            return
        }
        // Acquire task lock if not already held
        if (!isTaskRunning()) {
            if (!tryAcquireTask(messageID, channel, task)) {
                XLog.w(TAG, "Failed to acquire task lock for: $task")
                taskEventCallback?.invoke(TaskEvent.Failed("Another task is running"))
                return
            }
        } else {
            val current = taskSessionStore.snapshot()
            if (current.messageId == messageID && current.channel == channel) {
                taskSessionStore.updateTaskText(task)
            } else {
                XLog.w(
                    TAG,
                    "Rejecting new task while another task is still active: current=${current.messageId}/${current.channel} new=$messageID/$channel"
                )
                taskEventCallback?.invoke(TaskEvent.Failed("Another task is still running. Stop it first."))
                ChannelManager.sendMessage(channel, "Another task is still running. Stop it first.", messageID)
                return
            }
        }

        // A skill the user taught ("punch in chalao"): runs on the phone, no AI. Checked before the
        // built-in quick commands, because the user's own phrase is the more specific meaning.
        if (!isFallback) {
            val taught = site.bhavishya.agent.autoskill.SkillVoice.match(task)
            if (taught != null) {
                runTaughtSkill(taught, channel, messageID)
                return
            }
        }

        // Simple phone commands run directly, without the model. They finish in moments, so no
        // task notification is started for them.
        val quick = if (isFallback) null else site.bhavishya.agent.agent.QuickCommand.parse(task)
        if (quick != null) {
            runQuickCommand(quick, channel, messageID)
            return
        }

        ForegroundService.updateTaskStatus(BhavishyaApplication.instance, "Preparing task...")

        // Tier 1: Deterministic routing
        val route = pipelineRouter.route(task)
        when (route) {
            is PipelineRouter.Route.DirectIntent -> {
                XLog.i(TAG, "Pipeline Tier 1: DirectIntent — ${route.description}")
                pipelineRouter.executeIntent(route.intent)
                XLog.i(TAG, "onComplete: rounds=0, totalTokens=0, model=direct, answer=${route.description}")
                taskEventCallback?.invoke(TaskEvent.Completed(route.description))
                ChannelManager.sendMessage(channel, "✓ ${route.description}", messageID)
                releaseTask()
                ForegroundService.resetToIdle(BhavishyaApplication.instance)
                FloatingCircleManager.setSuccessState(route.description)
                onTaskFinished()
                return
            }
            is PipelineRouter.Route.DirectTool -> {
                XLog.i(TAG, "Pipeline Tier 1: DirectTool — ${route.toolName}")
                Thread({
                    var success = false
                    val answer = try {
                        val toolResult = pipelineRouter.executeTool(route.toolName, route.params)
                        if (!toolResult.isSuccess) {
                            val error = toolResult.error ?: "Unknown error"
                            XLog.w(TAG, "Tier 1 tool failed: $error")
                            taskEventCallback?.invoke(TaskEvent.Completed("Failed: ${route.description}"))
                            ChannelManager.sendMessage(channel, "✗ ${route.description}: $error", messageID)
                            "Failed: ${route.description}: $error"
                        } else {
                            success = true
                            taskEventCallback?.invoke(TaskEvent.Completed(route.description))
                            ChannelManager.sendMessage(channel, "✓ ${route.description}", messageID)
                            route.description
                        }
                    } catch (e: Exception) {
                        val message = e.message ?: "Unknown error"
                        XLog.e(TAG, "Tier 1 tool crashed: ${route.toolName}", e)
                        taskEventCallback?.invoke(TaskEvent.Failed(message))
                        ChannelManager.sendMessage(channel, "✗ ${route.description}: $message", messageID)
                        "Failed: ${route.description}: $message"
                    } finally {
                        releaseTask()
                        ForegroundService.resetToIdle(BhavishyaApplication.instance)
                        if (success) {
                            FloatingCircleManager.setSuccessState(route.description)
                        } else {
                            FloatingCircleManager.setErrorState("Couldn't: ${route.description}")
                        }
                        onTaskFinished()
                    }
                    XLog.i(TAG, "onComplete: rounds=0, totalTokens=0, model=direct, answer=$answer")
                }, "direct-tool-${route.toolName}").start()
                return
            }
            is PipelineRouter.Route.Skill -> {
                if (isFallback) {
                    XLog.i(TAG, "Skipping skill route on fallback, going to agent loop: ${route.skillId}")
                } else {
                    XLog.i(TAG, "Pipeline Tier 2: Skill — ${route.skillId}")
                    val skill = SkillRegistry.findById(route.skillId)
                    if (skill != null) {
                        FloatingCircleManager.ensureShowing()
                        FloatingCircleManager.showTaskNotify(task, channel)
                        Thread({
                            val skillResult = skillExecutor.execute(skill, route.params) { step, total, desc ->
                                taskEventCallback?.invoke(TaskEvent.Progress(step, "Step $step/$total: $desc"))
                                ForegroundService.updateTaskStatus(BhavishyaApplication.instance, desc)
                            }
                            if (skillResult.success) {
                                ChannelManager.sendMessage(channel, skillResult.message, messageID)
                                taskEventCallback?.invoke(TaskEvent.Completed(skillResult.message))
                                releaseTask()
                                FloatingCircleManager.setSuccessState(skillResult.message)
                                ForegroundService.resetToIdle(BhavishyaApplication.instance)
                                onTaskFinished()
                            } else {
                                val fallbackGoal = skill.fallbackGoal
                                    .let { g -> route.params.entries.fold(g) { acc, (k, v) -> acc.replace("{$k}", v) } }
                                XLog.i(TAG, "Skill ${skill.id} failed, falling back to agent loop: $fallbackGoal")
                                taskEventCallback?.invoke(TaskEvent.ToolAction("Retrying with AI agent"))
                                startNewTask(channel, fallbackGoal, messageID, isFallback = true, responseStyle = responseStyle)
                            }
                        }, "skill-executor").start()
                        return
                    }
                    XLog.w(TAG, "Skill ${route.skillId} not found, falling through to agent loop")
                }
            }
            is PipelineRouter.Route.Chat, is PipelineRouter.Route.AgentLoop -> {
                // Fall through to agent loop
            }
        }

        if (!::agentService.isInitialized) {
            XLog.e(TAG, "AgentService not initialized, attempting to initialize")
            try {
                agentService = AgentServiceFactory.create()
                agentService.initialize(agentConfigProvider())
            } catch (e: Exception) {
                XLog.e(TAG, "Failed to initialize AgentService", e)
                releaseTask()
                ForegroundService.resetToIdle(BhavishyaApplication.instance)
                taskEventCallback?.invoke(TaskEvent.Failed("AI service not ready"))
                ChannelManager.sendMessage(channel, BhavishyaApplication.instance.getString(R.string.channel_msg_service_not_ready), messageID)
                return
            }
        }

        // Per-round message buffer for channel messaging
        val roundBuffer = StringBuilder()
        fun flushRoundBuffer() {
            if (roundBuffer.isNotEmpty()) {
                ChannelManager.sendMessage(channel, roundBuffer.toString().trim(), messageID)
                roundBuffer.clear()
            }
        }

        var floatingShown = false
        site.bhavishya.agent.voice.TaskNarrator.reset(task) { FloatingCircleManager.showStatus(it, aloud = true) }

        val agentPrompt = agentPromptOverride?.takeIf { it.isNotBlank() } ?: task
        agentService.executeTask(agentPrompt, object : AgentCallback {
            /** Model text waiting for its tool call; becomes the short status line. */
            private var pendingThought: String? = null

            override fun onLoopStart(round: Int) {
                flushRoundBuffer()
                XLog.d(TAG, "onLoopStart: round=$round")
                if (round > 1) {
                    FloatingCircleManager.ensureShowing()
                    FloatingCircleManager.setRunningState(round, channel)
                    taskEventCallback?.invoke(TaskEvent.LoopStart(round))
                    if (ForegroundService.isRunning()) {
                        ForegroundService.updateTaskStatus(BhavishyaApplication.instance, "Step $round")
                    }
                }
            }

            override fun onTokenUpdate(status: site.bhavishya.agent.agent.TokenMonitor.Status) {
                FloatingCircleManager.updateTokenCount(
                    tokensUsed = status.totalTokens,
                    tokenState = status.state
                )
                taskEventCallback?.invoke(TaskEvent.TokenUpdate(
                    step = status.step,
                    formattedTokens = status.formattedTokens,
                    formattedCost = status.formattedCost,
                    tokenState = status.state
                ))
            }

            override fun onContent(round: Int, content: String) {
                if (content.isNotEmpty()) {
                    roundBuffer.append(content)
                    pendingThought = content
                    taskEventCallback?.invoke(TaskEvent.Thinking(content))
                }
            }

            override fun onToolCall(round: Int, toolId: String, toolName: String, parameters: String) {
                XLog.d(TAG, "onToolCall: $toolId($toolName), $parameters")
                if (toolId == "speak") {
                    FloatingCircleManager.silenceTaskNarration()
                }
                // Don't show floating circle for finish tool (it's just completion, not a real action)
                val isFinish = toolName == "finish" || toolId == "finish"
                if (!floatingShown && !isFinish) {
                    floatingShown = true
                    FloatingCircleManager.ensureShowing()
                    FloatingCircleManager.showTaskNotify(task, channel)
                    ForegroundService.updateTaskStatus(BhavishyaApplication.instance, "Running task...")
                }
                if (toolName.isNotEmpty()) {
                    val displayName = site.bhavishya.agent.tool.ToolRegistry.getInstance().getDisplayName(toolName)
                    taskEventCallback?.invoke(TaskEvent.ToolAction(displayName))
                    val status = if (isFinish) null else pendingThought?.let { site.bhavishya.agent.utils.StatusSummary.from(it) }
                    XLog.i(TAG, "status line: round=$round tool=$toolId modelTextChars=${pendingThought?.length ?: 0} status=$status")
                    // The narrator picks what is spoken; other steps only show the model's short line.
                    val milestone = site.bhavishya.agent.voice.TaskNarrator.lineFor(toolId, parameters, pendingThought)
                    pendingThought = null
                    val shown = milestone ?: status
                    if (shown != null) {
                        // Same text, same moment: chat, notification, notch and (milestones) voice.
                        taskEventCallback?.invoke(TaskEvent.Progress(round, shown))
                        ForegroundService.updateTaskStatus(BhavishyaApplication.instance, shown)
                        FloatingCircleManager.showStatus(shown, aloud = milestone != null)
                    }
                }
            }

            override fun onToolResult(round: Int, toolId: String, toolName: String, parameters: String, result: ToolResult) {
                val app = BhavishyaApplication.instance
                val success = result.isSuccess
                var data = if (success) result.data else result.error
                if (data != null && data.length > 300) data = data.substring(0, 300) + "..."
                if (!success) {
                    XLog.e(TAG, "Tool failed: $toolName $data")
                    site.bhavishya.agent.voice.TaskNarrator.failureLine(toolId, result.error)?.let {
                        taskEventCallback?.invoke(TaskEvent.Progress(round, it))
                        FloatingCircleManager.showStatus(it, aloud = true)
                    }
                }

                val displayName = site.bhavishya.agent.tool.ToolRegistry.getInstance().getDisplayName(toolName)
                taskEventCallback?.invoke(TaskEvent.ToolResult(displayName, success, data ?: ""))

                // Research stays visible: what was read, while the model writes the answer.
                if (success && toolId == "web_search") {
                    val seen = result.data.orEmpty().lineSequence().drop(1)
                        .firstOrNull { it.length in 35..140 && !it.startsWith("http") }
                    val line = (if (seen == null) "Page padh liya" else "Padha: $seen") + " — jawab bana raha hoon"
                    taskEventCallback?.invoke(TaskEvent.Progress(round, line))
                    FloatingCircleManager.showStatus(line, aloud = false)
                }

                if (toolId == "finish" && result.data?.isNotEmpty() == true) {
                    flushRoundBuffer()
                    ChannelManager.sendMessage(channel, result.data, messageID)
                } else {
                    if (roundBuffer.isNotEmpty()) roundBuffer.append("\n")
                    roundBuffer.append(app.getString(R.string.channel_msg_tool_execution, toolName + parameters,
                        if (success) app.getString(R.string.channel_msg_tool_success) else app.getString(R.string.channel_msg_tool_failure)))
                }
            }

            override fun onComplete(round: Int, finalAnswer: String, totalTokens: Int, modelName: String?) {
                XLog.i(TAG, "onComplete: rounds=$round, totalTokens=$totalTokens, model=$modelName, answer=$finalAnswer")
                val cancelAnswers = setOf(
                    BhavishyaApplication.instance.getString(R.string.agent_task_cancel),
                    BhavishyaApplication.instance.getString(R.string.agent_task_cancelled),
                    BhavishyaApplication.instance.getString(R.string.channel_msg_task_cancelled)
                )
                if (finalAnswer.trim() in cancelAnswers) {
                    taskEventCallback?.invoke(TaskEvent.Cancelled)
                    ForegroundService.resetToIdle(BhavishyaApplication.instance)
                    flushRoundBuffer()
                    val cancelledSession = releaseTask()
                    if (cancelledSession.channel != null && cancelledSession.messageId.isNotEmpty()) {
                        ChannelManager.sendMessage(
                            cancelledSession.channel,
                            BhavishyaApplication.instance.getString(R.string.channel_msg_task_cancelled),
                            cancelledSession.messageId
                        )
                        ChannelManager.flushMessages(cancelledSession.channel)
                    }
                    FloatingCircleManager.setCancelledState()
                    onTaskFinished()
                    XLog.d(TAG, "Current task cancelled by user")
                    return
                }
                // Strip common LLM-added prefixes from the answer
                var answer = finalAnswer.ifEmpty { "Done." }
                answer = answer.removePrefix("Task completed:").removePrefix("Task completed").trim()
                if (answer.isEmpty()) answer = "Done."
                taskEventCallback?.invoke(TaskEvent.Completed(answer, modelName))
                ForegroundService.resetToIdle(BhavishyaApplication.instance)
                flushRoundBuffer()
                val completedSession = releaseTask()
                ChannelManager.flushMessages(completedSession.channel ?: channel)
                // The answer is shown in the notch island over the current app, so the user
                // isn't yanked back to Bhavishya. Only fall back to opening the chat when the
                // island can't show it (no overlay permission / hidden by the user).
                val islandShowsResult = FloatingCircleManager.willShowResult()
                FloatingCircleManager.setSuccessState(answer)
                if (completedSession.autoReturnToChat && !islandShowsResult) {
                    XLog.i(TAG, "onComplete: auto-returning to Bhavishya chatroom")
                    try {
                        val context = BhavishyaApplication.instance
                        val intent = android.content.Intent(context, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java).apply {
                            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                    android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        XLog.w(TAG, "onComplete: auto-return failed", e)
                    }
                }
                onTaskFinished()
            }

            override fun onError(round: Int, error: Exception, totalTokens: Int) {
                XLog.e(TAG, "onError: ${error.message}, totalTokens=$totalTokens", error)
                taskEventCallback?.invoke(TaskEvent.Failed(site.bhavishya.agent.agent.llm.BackendLlm.friendlyError(error)))
                ForegroundService.resetToIdle(BhavishyaApplication.instance)
                flushRoundBuffer()
                val failedSession = releaseTask()
                val failedChannel = failedSession.channel ?: channel
                val failedMessageId = failedSession.messageId.ifEmpty { messageID }
                ChannelManager.sendMessage(
                    failedChannel,
                    BhavishyaApplication.instance.getString(R.string.channel_msg_task_error, error.message),
                    failedMessageId
                )
                ChannelManager.flushMessages(failedChannel)
                FloatingCircleManager.setErrorState(site.bhavishya.agent.agent.llm.BackendLlm.friendlyError(error))
                onTaskFinished()
            }

            override fun onSystemDialogBlocked(round: Int, totalTokens: Int) {
                XLog.w(TAG, "onSystemDialogBlocked: round=$round, totalTokens=$totalTokens")
                taskEventCallback?.invoke(TaskEvent.Blocked)
                flushRoundBuffer()
                val blockedSession = releaseTask()
                val blockedChannel = blockedSession.channel ?: channel
                val blockedMessageId = blockedSession.messageId.ifEmpty { messageID }
                ChannelManager.sendMessage(
                    blockedChannel,
                    BhavishyaApplication.instance.getString(R.string.channel_msg_system_dialog_blocked),
                    blockedMessageId
                )
                try {
                    val service = BhavishyaAccessibilityService.getInstance()
                    val bitmap = service?.takeScreenshot(5000)
                    if (bitmap != null) {
                        val stream = java.io.ByteArrayOutputStream()
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 80, stream)
                        bitmap.recycle()
                        ChannelManager.sendImage(blockedChannel, stream.toByteArray(), blockedMessageId)
                    }
                } catch (e: Exception) {
                    XLog.e(TAG, "Failed to send screenshot for system dialog", e)
                }
                FloatingCircleManager.setErrorState("Blocked by a system dialog.")
                onTaskFinished()
            }
        }, responseStyle = responseStyle)
    }

    /** Runs a taught skill for chat/voice while holding the task lock; reports like any task. */
    private fun runTaughtSkill(match: site.bhavishya.agent.autoskill.SkillVoice.Match, channel: Channel, messageID: String) {
        val app = BhavishyaApplication.instance
        val skill = match.skill
        XLog.i(TAG, "Taught skill route: ${skill.id} '${skill.name}' rest='${match.rest.take(80)}'")
        fun finishWith(message: String, ok: Boolean) {
            ChannelManager.sendMessage(channel, message, messageID)
            taskEventCallback?.invoke(if (ok) TaskEvent.Completed(message) else TaskEvent.Failed(message))
            releaseTask()
            ForegroundService.resetToIdle(app)
            if (ok) FloatingCircleManager.setSuccessState(message) else FloatingCircleManager.setErrorState(message)
            onTaskFinished()
        }
        if (skill.vars.isNotEmpty()) {
            // Rows are always looked at before anything is submitted: open the run page with what was said.
            try {
                app.startActivity(site.bhavishya.agent.autoskill.ui.SkillsActivity.runIntent(app, skill.id, match.rest))
            } catch (e: Exception) {
                XLog.e(TAG, "Could not open the skill run page", e)
            }
            finishWith(site.bhavishya.agent.autoskill.SkillNotices.t(R.string.sk_voice_preview, skill.name), true)
            return
        }
        val reason = site.bhavishya.agent.autoskill.SkillRunner.start(
            app, skill, emptyList(), site.bhavishya.agent.autoskill.SkillRunner.Source.VOICE, ownsTaskLock = true,
            listener = object : site.bhavishya.agent.autoskill.SkillRunner.Listener {
                override fun onProgress(line: String) {
                    taskEventCallback?.invoke(TaskEvent.Progress(0, line))
                    ForegroundService.updateTaskStatus(app, line)
                }

                override fun onDone(outcome: site.bhavishya.agent.autoskill.SkillRunner.Outcome) {
                    finishWith(outcome.message(), outcome.allOk)
                }
            },
        )
        if (reason != null) finishWith(reason, false)
    }

    private fun runQuickCommand(
        command: site.bhavishya.agent.agent.QuickCommand.Command, channel: Channel, messageID: String
    ) {
        XLog.i(TAG, "Quick command: ${command.toolName} ${command.params["action"]}")
        Thread({
            // Nothing here may escape: an uncaught error on this thread would close the app.
            try {
                val result = try {
                    pipelineRouter.executeTool(command.toolName, command.params)
                } catch (e: Exception) {
                    XLog.e(TAG, "Quick command crashed: ${command.toolName}", e)
                    site.bhavishya.agent.tool.ToolResult.error(e.message ?: "Unknown error")
                }
                val ok = result.isSuccess
                val answer = if (ok) command.done(result.data.orEmpty()) else "Nahi ho paya: ${result.error ?: "unknown error"}"
                taskEventCallback?.invoke(if (ok) TaskEvent.Completed(answer) else TaskEvent.Failed(answer))
                ChannelManager.sendMessage(channel, answer, messageID)
                if (ok) FloatingCircleManager.setSuccessState(answer) else FloatingCircleManager.setErrorState(answer)
            } catch (e: Exception) {
                XLog.e(TAG, "Quick command reply failed", e)
            } finally {
                releaseTask()
                onTaskFinished()
            }
        }, "quick-command").start()
    }
}
