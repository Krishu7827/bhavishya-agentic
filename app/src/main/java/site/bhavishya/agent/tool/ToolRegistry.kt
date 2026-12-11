// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.tool

import site.bhavishya.agent.agent.knowledge.*
import site.bhavishya.agent.tool.impl.*
import site.bhavishya.agent.tool.impl.mobile.*
import site.bhavishya.agent.tool.impl.tv.*

object ToolRegistry {

    enum class DeviceType { TV, MOBILE }

    private val tools = LinkedHashMap<String, BaseTool>()
    var deviceType: DeviceType = DeviceType.TV
        private set

    @JvmStatic
    fun getInstance(): ToolRegistry = this

    fun registerAllTools(type: DeviceType = DeviceType.TV) {
        deviceType = type
        tools.clear()
        registerCommonTools()
        when (type) {
            DeviceType.TV -> registerTvTools()
            DeviceType.MOBILE -> registerMobileTools()
        }
    }

    private fun registerCommonTools() {
        register(GetScreenInfoTool())
        register(FindNodeInfoTool())
        register(InputTextTool())
        register(SystemKeyTool())
        register(OpenAppTool())
        register(GetInstalledAppsTool())
        register(TakeScreenshotTool())
        register(WaitTool())
        register(RepeatActionsTool())
        register(ClipboardTool())
        register(SendFileTool())
        register(GetDeviceInfoTool())
        register(GetNotificationsTool())
        register(MakeCallTool())
        register(FinishTool())
        register(site.bhavishya.agent.tool.impl.AskUserTool())
        register(ScheduleTaskTool())
        register(ListScheduledTasksTool())
        register(CancelScheduledTaskTool())
        // Knowledge Base tools — shared vault available in all modes
        register(KbWriteTool())
        register(KbReadTool())
        register(KbSearchTool())
        register(KbAppendTool())
        register(KbAddTodoTool())
    }

    private fun registerTvTools() {
        register(DpadUpTool())
        register(DpadDownTool())
        register(DpadLeftTool())
        register(DpadRightTool())
        register(DpadCenterTool())
        register(VolumeUpTool())
        register(VolumeDownTool())
        register(PressMenuTool())
        register(PressPowerTool())
    }

    private fun registerMobileTools() {
        register(TapTool())
        register(TapNodeTool())
        register(LongPressTool())
        register(SwipeTool())
        register(ScrollToFindTool())
        register(FindAndTapTool())
        register(SendMessageTool())
        register(AutoReplyTool())
        register(site.bhavishya.agent.tool.impl.AppSettingTool())
        register(MetaAiImageTool())
        register(PhoneActionTool())
        register(site.bhavishya.agent.tool.impl.MapsTool())
        register(site.bhavishya.agent.tool.impl.WebSearchTool())
        register(PlayMediaTool())
        register(SpeakTool())
        register(WhatsAppShareTool())
        // v4 files (Q146, Q161)
        register(site.bhavishya.agent.tool.impl.OpenFileTool())
        register(site.bhavishya.agent.tool.impl.ShareFileTool())
        // Q168: photos someone sent on WhatsApp, read by code and shown to the AI
        register(site.bhavishya.agent.tool.impl.WhatsAppImagesTool())
        // Q177 / Q188 / Q190: standing rules, the user's own details, one-time codes
        register(site.bhavishya.agent.tool.impl.RememberRuleTool())
        register(site.bhavishya.agent.tool.impl.SaveMyDetailTool())
        register(site.bhavishya.agent.tool.impl.ReadOtpTool())
    }

    fun register(tool: BaseTool) {
        tools[tool.getName()] = tool
    }

    fun getTool(name: String): BaseTool? = tools[name]

    fun getDisplayName(name: String): String = tools[name]?.getDisplayName() ?: name

    fun getAllTools(): List<BaseTool> = tools.values.toList()

    fun executeTool(name: String, params: Map<String, Any>): ToolResult {
        val tool = tools[name] ?: return ToolResult.error("Unknown tool: $name")
        // Labs (off by default): optional approval card before sending/calling.
        site.bhavishya.agent.labs.Labs.gate(name, params)?.let { return it }
        // Q210: anything the tool needs (contacts, notification access, accessibility) is asked for first.
        ToolAccess.ensure(name, params)?.let { return it }
        return site.bhavishya.agent.agent.PermissionConsentSession.executeGuarded {
            try {
                tool.executeWithWaitAfter(params)
            } catch (e: site.bhavishya.agent.service.PermissionDialogUnavailable) {
                throw e
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                site.bhavishya.agent.utils.XLog.e("ToolRegistry", "Tool '$name' execution failed with params=$params", e)
                ToolResult.error("Tool execution failed: ${e.message}")
            }
        }
    }
}
