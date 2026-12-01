// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.channel

import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.ServiceBindingState
import site.bhavishya.agent.TaskOrchestrator
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.KVUtils

/**
 * Channel initialization and message routing.
 * Responsible for reading local config to initialize channels and dispatching received messages to [TaskOrchestrator].
 */
class ChannelSetup(
    private val taskOrchestrator: TaskOrchestrator
) {

    fun setup() {
        ChannelManager.init(
            discordBotToken = KVUtils.getDiscordBotToken().ifEmpty { null },
            telegramBotToken = KVUtils.getTelegramBotToken().ifEmpty { null },
            wechatBotToken = KVUtils.getWechatBotToken().ifEmpty { null },
            wechatApiBaseUrl = KVUtils.getWechatApiBaseUrl().ifEmpty { null }
        )
        ChannelManager.setOnMessageReceivedListener(object : ChannelManager.OnMessageReceivedListener {
            override fun onMessageReceived(channel: Channel, message: String, messageID: String) {
                val app = BhavishyaApplication.instance
                val capabilityState = AppCapabilityCoordinator.accessibilityState(app)
                if (capabilityState == ServiceBindingState.DISABLED) {
                    ChannelManager.sendMessage(channel, "Accessibility service is not enabled. Please enable Bhavishya in Settings > Accessibility.", messageID)
                    ChannelManager.flushMessages(channel)
                    return
                }
                val waitMs = if (capabilityState == ServiceBindingState.CONNECTING) 20_000L else 5_000L
                if (!BhavishyaAccessibilityService.awaitRunning(waitMs)) {
                    val error = when (AppCapabilityCoordinator.accessibilityState(app)) {
                        ServiceBindingState.DISABLED ->
                            "Accessibility service is not enabled. Please enable Bhavishya in Settings > Accessibility."
                        ServiceBindingState.CONNECTING ->
                            "Accessibility is still reconnecting. Please try again in a few seconds."
                        ServiceBindingState.DEGRADED ->
                            "Accessibility disconnected. Please re-open Bhavishya or re-enable Accessibility."
                        ServiceBindingState.READY ->
                            app.getString(R.string.channel_msg_no_accessibility)
                    }
                    ChannelManager.sendMessage(channel, error, messageID)
                    ChannelManager.flushMessages(channel)
                    return
                }
                if (!taskOrchestrator.tryAcquireTask(messageID, channel, message)) {
                    ChannelManager.sendMessage(channel, app.getString(R.string.channel_msg_task_in_progress), messageID)
                    ChannelManager.flushMessages(channel)
                    return
                }
                taskOrchestrator.startNewTask(channel, message, messageID)
            }
        })
    }
}
