// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.ui.momo.MomoLevel
import site.bhavishya.agent.ui.momo.MomoPrefs
import site.bhavishya.agent.utils.KVUtils

/**
 * Change Bhavishya's own everyday settings by voice ("Momo ko shaant kar do", "sounds band",
 * "mujhe Adi bulao"). Security settings (payment guard, autopilot, permissions, account,
 * deleting data) are deliberately NOT here — those stay manual in Settings.
 */
class AppSettingTool : BaseTool() {

    override fun getName(): String = "app_setting"

    override fun getDisplayName(): String = "Changing a setting"

    override fun getDescriptionEN(): String =
        "Change one of Bhavishya's own non-security settings when the user asks. setting is one of: " +
            "momo_level (calm|normal|playful), sounds (on|off), bubbles (on|off), fun (on|off), ideas (on|off), " +
            "quiet_nights (on|off), momo_over_apps (on|off), nickname (what to call the user), momo_name. " +
            "Security settings (payments, autopilot, permissions, account) cannot be changed this way: tell the user to use Settings."

    override fun getDescriptionCN(): String = getDescriptionEN()

    override fun getParameters(): List<ToolParameter> = listOf(
        ToolParameter("setting", "string", "Which setting (see the list)", true),
        ToolParameter("value", "string", "New value: on/off, calm/normal/playful, or the name", true),
    )

    override fun execute(params: @JvmSuppressWildcards Map<String, Any>): ToolResult {
        val setting = requireString(params, "setting").trim().lowercase()
        val raw = requireString(params, "value").trim()
        val value = raw.lowercase()
        val on = value in setOf("on", "true", "yes", "haan", "chalu", "enable", "1")
        val off = value in setOf("off", "false", "no", "nahi", "band", "disable", "0")
        fun onOff(apply: (Boolean) -> Unit): ToolResult {
            if (!on && !off) return ToolResult.error("value must be on or off")
            apply(on)
            return ToolResult.success("$setting is now ${if (on) "on" else "off"}.")
        }
        return when (setting) {
            "momo_level", "level" -> {
                val level = when (value) {
                    "calm", "shaant", "quiet" -> MomoLevel.Calm
                    "normal" -> MomoLevel.Normal
                    "playful", "masti", "fun" -> MomoLevel.Playful
                    else -> return ToolResult.error("level must be calm, normal or playful")
                }
                MomoPrefs.level = level
                ToolResult.success("Momo is now ${level.id}.")
            }
            "sounds" -> onOff { MomoPrefs.set(MomoPrefs.Switch.Sounds, it) }
            "bubbles" -> onOff { MomoPrefs.set(MomoPrefs.Switch.Bubbles, it) }
            "fun" -> onOff { MomoPrefs.set(MomoPrefs.Switch.Fun, it) }
            "ideas", "tips" -> onOff { MomoPrefs.set(MomoPrefs.Switch.Ideas, it) }
            "quiet_nights" -> onOff { MomoPrefs.quietNights = it }
            "momo_over_apps", "over_apps" -> onOff { want ->
                val app = site.bhavishya.agent.BhavishyaApplication.instance
                // turnOnByUser may show a toast: main thread only.
                com.blankj.utilcode.util.ThreadUtils.runOnUiThread {
                    if (want) FloatingCircleManager.turnOnByUser(app) else FloatingCircleManager.dismissByUser()
                    FloatingCircleManager.refreshWanted()
                }
            }
            "nickname" -> {
                if (raw.isBlank() || raw.length > 24) return ToolResult.error("nickname must be 1-24 characters")
                KVUtils.putString("USER_NICKNAME", raw)
                ToolResult.success("I'll call the user \"$raw\".")
            }
            "momo_name" -> {
                if (raw.isBlank() || raw.length > 20) return ToolResult.error("name must be 1-20 characters")
                KVUtils.putString("MOMO_NAME", raw)
                ToolResult.success("Momo's name is now \"$raw\".")
            }
            else -> ToolResult.error("Unknown or protected setting '$setting'. Security settings can only be changed in Settings.")
        }
    }
}
