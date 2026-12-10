// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import site.bhavishya.agent.agent.MyRules
import site.bhavishya.agent.profile.MyDetails
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult

/** Q177: the user gave a standing instruction — save it (shown in Settings → My rules) and confirm in one line. */
class RememberRuleTool : BaseTool() {
    override fun getName() = "remember_rule"
    override fun getDisplayName() = site.bhavishya.agent.BhavishyaApplication.instance.getString(site.bhavishya.agent.R.string.tool_name_rule)
    override fun getDescriptionEN() =
        "Save a standing instruction the user just gave about how you should work from now on (e.g. 'ab se consent kam " +
            "poochho', 'YouTube pe gaana bajao by default'). Write it as a short rule in the user's language. Then " +
            "finish with ONE short line confirming it. Do not use this for a one-time task."
    override fun getDescriptionCN() = getDescriptionEN()
    override fun getParameters() = listOf(ToolParameter("rule", "string", "The rule, short, in the user's words", true))
    override fun execute(params: Map<String, Any>): ToolResult {
        val rule = requireString(params, "rule")
        return if (MyRules.add(rule)) ToolResult.success("Saved as a standing rule: \"$rule\". It applies to every task now.")
        else ToolResult.error("The rule was empty.")
    }
}

/**
 * Q188: saves the user's own detail (number, name, birth year, address) after they told it to you, so it is never
 * asked again. Stored on the phone (Settings → General → Mere details).
 */
class SaveMyDetailTool : BaseTool() {
    override fun getName() = "save_my_detail"
    override fun getDisplayName() = site.bhavishya.agent.BhavishyaApplication.instance.getString(site.bhavishya.agent.R.string.tool_name_detail)
    override fun getDescriptionEN() =
        "Save one of the user's OWN details after they told it to you: field = phone, name, birth_year or address. " +
            "Never save anyone else's details."
    override fun getDescriptionCN() = getDescriptionEN()
    override fun getParameters() = listOf(
        ToolParameter("field", "string", "phone, name, birth_year or address", true),
        ToolParameter("value", "string", "The value the user gave", true),
    )
    override fun execute(params: Map<String, Any>): ToolResult {
        val field = when (requireString(params, "field").trim().lowercase().replace(' ', '_')) {
            "phone", "number", "mobile" -> MyDetails.Field.Phone
            "name" -> MyDetails.Field.Name
            "birth_year", "year", "dob" -> MyDetails.Field.BirthYear
            "address", "pata" -> MyDetails.Field.Address
            else -> return ToolResult.error("field must be phone, name, birth_year or address")
        }
        val value = requireString(params, "value")
        if (field == MyDetails.Field.Phone && !MyDetails.validPhone(value)) return ToolResult.error("That is not a phone number.")
        if (field == MyDetails.Field.BirthYear && !MyDetails.validYear(value)) return ToolResult.error("That is not a birth year.")
        MyDetails.set(field, value)
        return ToolResult.success("Saved ${field.name} for next time.")
    }
}

/**
 * Q190: the AI asks for the newest one-time code (OTP) that arrived on the phone and types it itself. If it expired
 * or doesn't come, the AI presses Resend and calls this again.
 */
class ReadOtpTool : BaseTool() {
    override fun getName() = "read_otp"
    override fun getDisplayName() = site.bhavishya.agent.BhavishyaApplication.instance.getString(site.bhavishya.agent.R.string.tool_name_otp)
    override fun getDescriptionEN() =
        "Get the newest one-time code (OTP) that arrived on this phone, for the user's OWN login that they asked for. " +
            "Call it right after tapping 'Get OTP / Send code'; it waits up to wait_seconds for the SMS. Then type the " +
            "code yourself. If it says none arrived or the site says the code expired, tap Resend and call again."
    override fun getDescriptionCN() = getDescriptionEN()
    override fun getParameters() = listOf(
        ToolParameter("wait_seconds", "integer", "How long to wait for it, 5-90 (default 45)", false),
        ToolParameter("newer_than_seconds", "integer", "Only a code that came in the last N seconds (default 120)", false),
    )
    override fun execute(params: Map<String, Any>): ToolResult {
        if (!site.bhavishya.agent.service.BhavishyaNotificationListener.isConnected()) {
            return ToolResult.error("Notification access is off, so OTPs can't be read. Read the code from the screen if " +
                "the app shows it, or ask the user to turn on notification access for Bhavishya.")
        }
        val wait = ((params["wait_seconds"] as? Number)?.toInt() ?: 45).coerceIn(5, 90)
        val newer = ((params["newer_than_seconds"] as? Number)?.toInt() ?: 120).coerceIn(5, 600)
        val since = android.os.SystemClock.elapsedRealtime() - newer * 1_000L
        val otp = site.bhavishya.agent.service.OtpWatch.await(since, wait * 1_000L)
            ?: return ToolResult.error("No OTP arrived in $wait seconds. Tap Resend on the screen, then call read_otp again.")
        val age = (android.os.SystemClock.elapsedRealtime() - otp.at) / 1_000
        site.bhavishya.agent.ui.momo.MomoEvents.emit(site.bhavishya.agent.ui.momo.MomoEvent.OtpFilled)
        site.bhavishya.agent.floating.FloatingCircleManager.peek(
            site.bhavishya.agent.ui.momo.MomoLocale.text(site.bhavishya.agent.BhavishyaApplication.instance, site.bhavishya.agent.R.string.otp_filled_line))
        return ToolResult.success("OTP ${otp.code} from ${otp.from} (${age}s ago). Type it in the code field now.")
    }
}
