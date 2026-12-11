// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.schedule.Schedules
import site.bhavishya.agent.utils.XLog
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Time reminders for skills (AlarmManager, exact when Android allows). At the time, the user gets a
 * notification; tapping it runs the skill. Android may still delay an alarm (Doze, battery savers),
 * so the screen says "around".
 */
object SkillAlarms {
    private const val TAG = "SkillAlarms"
    private val app: Context get() = BhavishyaApplication.instance

    private fun code(id: String) = 60_000 + (id.hashCode() and 0x7FFF)

    private fun pending(id: String): PendingIntent = PendingIntent.getBroadcast(
        app, code(id),
        Intent(app, SkillReceiver::class.java).setAction(SkillReceiver.ACTION_FIRE).putExtra(SkillReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Sets (or clears) the alarm for [skill]. */
    fun arm(skill: TaughtSkill) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        alarms.cancel(pending(skill.id))
        val trigger = skill.trigger ?: return
        val next = TriggerTime.next(trigger, ZonedDateTime.now(ZoneId.systemDefault())) ?: return
        val at = next.toInstant().toEpochMilli()
        try {
            if (Schedules.canBeExact()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(skill.id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(skill.id))
            XLog.i(TAG, "armed ${skill.id} for ${Instant.ofEpochMilli(at)} exact=${Schedules.canBeExact()}")
        } catch (e: SecurityException) {
            XLog.e(TAG, "exact alarm refused; inexact", e)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(skill.id))
        }
    }

    fun disarm(id: String) {
        app.getSystemService(AlarmManager::class.java).cancel(pending(id))
        XLog.i(TAG, "disarmed $id")
    }

    /** App start / boot / update: alarms are lost on reboot. Off the main thread. */
    fun rearmAll() {
        Thread({
            try {
                SkillStore.all().forEach { arm(it) }
            } catch (e: Exception) {
                XLog.e(TAG, "rearm failed", e)
            }
        }, "skill-rearm").start()
    }

    /** The alarm went off: remind, then set the next one. */
    fun fired(id: String) {
        val skill = SkillStore.get(id) ?: return
        val trigger = skill.trigger
        if (trigger == null || !trigger.enabled) return
        XLog.i(TAG, "fired ${skill.id} '${skill.name}'")
        SkillNotices.reminder(skill)
        if (trigger.repeat == SkillTrigger.REPEAT_ONCE) {
            SkillStore.save(skill.copy(trigger = trigger.copy(enabled = false)))
        } else {
            arm(skill)
        }
    }
}

/** Alarms and notification buttons for Skills. Not exported. */
class SkillReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_FIRE = "site.bhavishya.agent.autoskill.FIRE"
        const val ACTION_SKIP = "site.bhavishya.agent.autoskill.SKIP"
        const val ACTION_STOP = "site.bhavishya.agent.autoskill.STOP"
        const val ACTION_REC_STOP = "site.bhavishya.agent.autoskill.REC_STOP"
        const val EXTRA_ID = "id"
        private const val TAG = "SkillReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID)
        XLog.i(TAG, "${intent.action} $id")
        when (intent.action) {
            ACTION_FIRE -> if (id != null) {
                val result = goAsync()
                Thread({
                    try { SkillAlarms.fired(id) } finally { result.finish() }
                }, "skill-fire").start()
            }
            ACTION_SKIP -> if (id != null) SkillNotices.clearReminder(id)
            ACTION_STOP -> SkillRunner.cancel()
            ACTION_REC_STOP -> SkillRecorder.stopFromNotification()
        }
    }
}
