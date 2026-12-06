// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import site.bhavishya.agent.utils.XLog

/** Alarms and notification buttons of scheduled tasks. Not exported. */
class ScheduledTaskReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_FIRE = "site.bhavishya.agent.schedule.FIRE"
        const val ACTION_RUN = "site.bhavishya.agent.schedule.RUN"
        const val ACTION_SKIP = "site.bhavishya.agent.schedule.SKIP"
        const val ACTION_CANCEL = "site.bhavishya.agent.schedule.CANCEL"
        const val EXTRA_ID = "id"
        private const val TAG = "ScheduledTaskReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_ID, -1)
        if (id < 0) return
        XLog.i(TAG, "${intent.action} #$id")
        when (intent.action) {
            ACTION_FIRE -> Schedules.takeDue(id)?.let { ScheduledRunner.enqueue(it) }
            ACTION_RUN -> { ScheduleNotices.clear(id); ScheduledRunner.runByUser(id) }
            ACTION_SKIP -> { ScheduleNotices.clear(id); Schedules.removePending(id) }
            ACTION_CANCEL -> { ScheduleNotices.clear(id); Schedules.cancel(id) }
        }
    }
}
