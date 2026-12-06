// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.schedule

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.XLog

/** Everything the user is told about scheduled tasks. */
object ScheduleNotices {
    private const val TAG = "ScheduleNotices"
    private const val CHANNEL = "bhavishya_scheduled"
    private const val BASE_ID = 7_000

    private class Button(val label: String, val action: String)

    fun canNotify(): Boolean = NotificationManagerCompat.from(BhavishyaApplication.instance).areNotificationsEnabled()

    fun created(task: ScheduledTask) = show(
        task.id, t(R.string.sn_scheduled), "${Schedules.describe(task)}\n${task.prompt}",
        Button(t(R.string.common_cancel), ScheduledTaskReceiver.ACTION_CANCEL),
    )

    fun waiting(run: PendingRun, title: String) = show(
        run.id, title, run.prompt,
        Button(t(R.string.sched_run_now), ScheduledTaskReceiver.ACTION_RUN), Button(t(R.string.ref_skip), ScheduledTaskReceiver.ACTION_SKIP),
    )

    fun running(run: PendingRun) = show(run.id, t(R.string.sn_running), run.prompt)

    private fun t(id: Int): String = site.bhavishya.agent.ui.momo.MomoLocale.text(BhavishyaApplication.instance, id)

    fun result(run: PendingRun, title: String, detail: String) = show(run.id, title, detail.ifBlank { run.prompt })

    fun clear(id: Int) = NotificationManagerCompat.from(BhavishyaApplication.instance).cancel(BASE_ID + id)

    private fun show(id: Int, title: String, text: String, vararg buttons: Button) {
        val app = BhavishyaApplication.instance
        if (!canNotify()) {
            Handler(Looper.getMainLooper()).post { Toast.makeText(app, "$title: $text", Toast.LENGTH_LONG).show() }
            return
        }
        val manager = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, t(R.string.sn_channel), NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val builder = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notch_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
        buttons.forEachIndexed { index, button ->
            val intent = PendingIntent.getBroadcast(
                app, id * 10 + index,
                Intent(app, ScheduledTaskReceiver::class.java).setAction(button.action)
                    .putExtra(ScheduledTaskReceiver.EXTRA_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, button.label, intent)
        }
        try {
            manager.notify(BASE_ID + id, builder.build())
        } catch (e: SecurityException) {
            XLog.e(TAG, "notification refused", e)
        }
    }
}
