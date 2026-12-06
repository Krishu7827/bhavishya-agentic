// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class Repeat(val id: String) {
    ONCE("once"), DAILY("daily"), WEEKDAYS("weekdays"), WEEKLY("weekly");

    companion object {
        fun from(id: String?): Repeat? = values().firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }
    }
}

/** Any instruction the user wants run later. [nextRunAt] is epoch milliseconds. */
data class ScheduledTask(val id: Int, val prompt: String, val repeat: Repeat, val nextRunAt: Long)

/** A due task that hasn't started yet. [needsTap]: only the user may start it now. */
data class PendingRun(val id: Int, val prompt: String, val dueAt: Long, val needsTap: Boolean = false)

/** Storage and alarms for scheduled tasks. */
object Schedules {
    private const val TAG = "Schedules"
    private const val KEY_TASKS = "SCHEDULED_TASKS"
    private const val KEY_PENDING = "SCHEDULED_PENDING"
    private const val KEY_LAST_ID = "SCHEDULED_LAST_ID"
    private val format = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)

    private val app: Context get() = BhavishyaApplication.instance

    @Synchronized
    fun list(): List<ScheduledTask> = read(KEY_TASKS).mapNotNull { o ->
        val repeat = Repeat.from(o.optString("repeat")) ?: return@mapNotNull null
        ScheduledTask(o.optInt("id"), o.optString("prompt"), repeat, o.optLong("next"))
    }.sortedBy { it.nextRunAt }

    @Synchronized
    fun add(prompt: String, firstRun: ZonedDateTime, repeat: Repeat): ScheduledTask {
        val id = (KVUtils.getString(KEY_LAST_ID, "0").toIntOrNull() ?: 0) + 1
        KVUtils.putString(KEY_LAST_ID, id.toString())
        val task = ScheduledTask(id, prompt, repeat, firstRun.toInstant().toEpochMilli())
        writeTasks(list() + task)
        arm(task)
        return task
    }

    @Synchronized
    fun cancel(id: Int): Boolean {
        val tasks = list()
        val pending = pending()
        if (tasks.none { it.id == id } && pending.none { it.id == id }) return false
        writeTasks(tasks.filterNot { it.id == id })
        writePending(pending.filterNot { it.id == id })
        app.getSystemService(AlarmManager::class.java).cancel(alarmIntent(id))
        XLog.i(TAG, "cancelled #$id")
        return true
    }

    /**
     * The alarm for [id] went off: moves the task to its next time (or removes a one-time one)
     * and returns what is due now; null for a stale or duplicate alarm.
     */
    @Synchronized
    fun takeDue(id: Int): PendingRun? {
        val task = list().firstOrNull { it.id == id } ?: return null
        val now = System.currentTimeMillis()
        if (task.nextRunAt > now + 60_000) { arm(task); return null }
        val others = list().filterNot { it.id == id }
        if (task.repeat == Repeat.ONCE) {
            writeTasks(others)
        } else {
            val next = task.copy(nextRunAt = following(task.nextRunAt, task.repeat, now))
            writeTasks(others + next)
            arm(next)
        }
        return PendingRun(task.id, task.prompt, task.nextRunAt)
    }

    @Synchronized
    fun pending(): List<PendingRun> = read(KEY_PENDING).map { o ->
        PendingRun(o.optInt("id"), o.optString("prompt"), o.optLong("due"), o.optBoolean("tap"))
    }

    /** Adds or replaces the waiting run of a task. */
    @Synchronized
    fun putPending(run: PendingRun) = writePending(pending().filterNot { it.id == run.id } + run)

    @Synchronized
    fun removePending(id: Int) = writePending(pending().filterNot { it.id == id })

    /** After a reboot, update or process start. An overdue alarm fires at once. */
    fun rearmAll() = list().forEach { arm(it) }

    fun canBeExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun describe(task: ScheduledTask): String {
        val at = Instant.ofEpochMilli(task.nextRunAt).atZone(ZoneId.systemDefault()).format(format)
        return "#${task.id} · $at · ${task.repeat.id}"
    }

    /** First run for a wall-clock time; without a [date] it is the next time that clock shows. */
    fun firstRun(hour: Int, minute: Int, date: LocalDate?, repeat: Repeat, now: ZonedDateTime): ZonedDateTime {
        var at = (date ?: now.toLocalDate()).atTime(hour, minute).atZone(now.zone)
        if (date == null && !at.isAfter(now)) at = at.plusDays(1)
        while (repeat == Repeat.WEEKDAYS && isWeekend(at)) at = at.plusDays(1)
        return at
    }

    private fun following(previous: Long, repeat: Repeat, now: Long): Long {
        var at = Instant.ofEpochMilli(previous).atZone(ZoneId.systemDefault())
        do {
            at = if (repeat == Repeat.WEEKLY) at.plusWeeks(1) else at.plusDays(1)
        } while (at.toInstant().toEpochMilli() <= now || (repeat == Repeat.WEEKDAYS && isWeekend(at)))
        return at.toInstant().toEpochMilli()
    }

    private fun isWeekend(at: ZonedDateTime) = at.dayOfWeek == DayOfWeek.SATURDAY || at.dayOfWeek == DayOfWeek.SUNDAY

    private fun arm(task: ScheduledTask) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        try {
            if (canBeExact()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.nextRunAt, alarmIntent(task.id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.nextRunAt, alarmIntent(task.id))
            XLog.i(TAG, "armed ${describe(task)} exact=${canBeExact()}")
        } catch (e: SecurityException) {
            XLog.e(TAG, "exact alarm refused, using inexact", e)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.nextRunAt, alarmIntent(task.id))
        }
    }

    private fun alarmIntent(id: Int): PendingIntent = PendingIntent.getBroadcast(
        app, id,
        Intent(app, ScheduledTaskReceiver::class.java).setAction(ScheduledTaskReceiver.ACTION_FIRE)
            .putExtra(ScheduledTaskReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun read(key: String): List<JSONObject> = runCatching {
        val array = JSONArray(KVUtils.getString(key, "[]").ifBlank { "[]" })
        (0 until array.length()).map { array.getJSONObject(it) }
    }.onFailure { XLog.e(TAG, "unreadable $key", it) }.getOrDefault(emptyList())

    private fun writeTasks(tasks: List<ScheduledTask>) {
        val array = JSONArray()
        tasks.forEach {
            array.put(JSONObject().put("id", it.id).put("prompt", it.prompt)
                .put("repeat", it.repeat.id).put("next", it.nextRunAt))
        }
        KVUtils.putString(KEY_TASKS, array.toString())
    }

    private fun writePending(runs: List<PendingRun>) {
        val array = JSONArray()
        runs.forEach {
            array.put(JSONObject().put("id", it.id).put("prompt", it.prompt).put("due", it.dueAt).put("tap", it.needsTap))
        }
        KVUtils.putString(KEY_PENDING, array.toString())
    }
}
