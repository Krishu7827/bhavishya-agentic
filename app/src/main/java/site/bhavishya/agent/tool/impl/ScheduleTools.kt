// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import site.bhavishya.agent.schedule.Repeat
import site.bhavishya.agent.schedule.ScheduleNotices
import site.bhavishya.agent.schedule.ScheduledRunner
import site.bhavishya.agent.schedule.Schedules
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

class ScheduleTaskTool : BaseTool() {
    override fun getName() = "schedule_task"
    override fun getDisplayName() = "Schedule task"
    override fun getDescriptionEN() =
        "Save any instruction to be carried out by yourself on this phone at a later time, once or repeatedly. " +
            "Give either `time` or `in_minutes`."
    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("task", "string", "Complete standalone instruction to carry out at that time, without time words", true),
        ToolParameter("time", "string", "Local time as HH:mm, 24-hour", false),
        ToolParameter("in_minutes", "integer", "Alternative to time: run this many minutes from now", false),
        ToolParameter("date", "string", "Optional first date as yyyy-MM-dd; default is the next occurrence of the time", false),
        ToolParameter("repeat", "string", "once (default), daily, weekdays or weekly", false),
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        if (ScheduledRunner.runningId != null) {
            return ToolResult.error("This run is itself a scheduled task. Do it now; don't schedule anything.")
        }
        val task = requireString(params, "task").trim()
        if (task.isEmpty()) return ToolResult.error("task is empty")
        val repeat = Repeat.from(optionalString(params, "repeat", "once").ifBlank { "once" })
            ?: return ToolResult.error("repeat must be once, daily, weekdays or weekly")
        val now = ZonedDateTime.now()
        val inMinutes = if (params["in_minutes"]?.toString().isNullOrBlank()) 0 else optionalInt(params, "in_minutes", 0)
        val firstRun = if (inMinutes > 0) {
            now.plusMinutes(inMinutes.toLong())
        } else {
            val time = runCatching { LocalTime.parse(optionalString(params, "time", "").trim().padStart(5, '0')) }
                .getOrNull() ?: return ToolResult.error("Give time as HH:mm (24-hour) or in_minutes")
            val dateText = optionalString(params, "date", "").trim()
            val date = if (dateText.isEmpty()) null else {
                runCatching { LocalDate.parse(dateText) }.getOrNull()
                    ?: return ToolResult.error("date must be yyyy-MM-dd")
            }
            Schedules.firstRun(time.hour, time.minute, date, repeat, now)
        }
        if (!firstRun.isAfter(now.truncatedTo(ChronoUnit.MINUTES))) return ToolResult.error("That time has already passed")

        val saved = Schedules.add(task, firstRun, repeat)
        ScheduleNotices.created(saved)
        val notes = buildString {
            if (!Schedules.canBeExact()) append(" It may start a few minutes late: exact alarms are not allowed.")
            if (!ScheduleNotices.canNotify()) append(" Notifications are off; tell the user to turn them on.")
        }
        return ToolResult.success(
            "Scheduled ${Schedules.describe(saved)}.$notes The phone must be unlocked to run it. " +
                "Do not do the task now; call finish and tell the user."
        )
    }
}

class ListScheduledTasksTool : BaseTool() {
    override fun getName() = "list_scheduled_tasks"
    override fun getDisplayName() = "Scheduled tasks"
    override fun getDescriptionEN() = "List the tasks scheduled on this phone with their ids."
    override fun getDescriptionCN() = getDescriptionEN()
    override fun getParameters() = emptyList<ToolParameter>()

    override fun execute(params: Map<String, Any>): ToolResult {
        val tasks = Schedules.list()
        return ToolResult.success(
            if (tasks.isEmpty()) "No scheduled tasks."
            else tasks.joinToString("\n") { "${Schedules.describe(it)} — ${it.prompt}" }
        )
    }
}

class CancelScheduledTaskTool : BaseTool() {
    override fun getName() = "cancel_scheduled_task"
    override fun getDisplayName() = "Cancel scheduled task"
    override fun getDescriptionEN() = "Cancel a scheduled task by id (see list_scheduled_tasks)."
    override fun getDescriptionCN() = getDescriptionEN()
    override fun getParameters() = listOf(ToolParameter("id", "integer", "Id of the scheduled task", true))

    override fun execute(params: Map<String, Any>): ToolResult {
        val id = requireInt(params, "id")
        if (!Schedules.cancel(id)) return ToolResult.error("No scheduled task #$id")
        ScheduleNotices.clear(id)
        return ToolResult.success("Cancelled scheduled task #$id")
    }
}
