// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.autoskill.ui.SkillRunActivity
import site.bhavishya.agent.autoskill.ui.SkillsActivity
import site.bhavishya.agent.utils.XLog

/** Everything Skills tell the user in the notification shade: reminders, progress, results, recording. */
object SkillNotices {
    private const val TAG = "SkillNotices"
    private const val CH_REMIND = "bhavishya_skill_remind"
    private const val CH_RUN = "bhavishya_skill_run"
    private const val RUN_ID = 7_900
    private const val REC_ID = 7_901
    private const val REMIND_BASE = 8_000

    private val app get() = BhavishyaApplication.instance
    private var lastProgressAt = 0L

    fun t(id: Int, vararg args: Any): String = site.bhavishya.agent.ui.momo.MomoLocale.text(app, id, *args)

    fun canNotify(): Boolean = NotificationManagerCompat.from(app).areNotificationsEnabled()

    private fun channels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val m = app.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(CH_REMIND, t(R.string.sk_ch_remind), NotificationManager.IMPORTANCE_HIGH))
        m.createNotificationChannel(NotificationChannel(CH_RUN, t(R.string.sk_ch_run), NotificationManager.IMPORTANCE_LOW))
    }

    private fun remindId(skillId: String) = REMIND_BASE + (skillId.hashCode() and 0x3FF)

    /** "Punch in ka time" — tap (or "Chalao") runs it. The tap is the user's go-ahead. */
    fun reminder(skill: TaughtSkill) {
        if (!canNotify()) {
            XLog.w(TAG, "notifications off; reminder for ${skill.id} not shown")
            return
        }
        channels()
        val run = PendingIntent.getActivity(
            app, remindId(skill.id),
            SkillRunActivity.intent(app, skill.id, SkillRunner.Source.SCHEDULE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val skip = PendingIntent.getBroadcast(
            app, remindId(skill.id) + 1,
            Intent(app, SkillReceiver::class.java).setAction(SkillReceiver.ACTION_SKIP).putExtra(SkillReceiver.EXTRA_ID, skill.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(app, CH_REMIND)
            .setSmallIcon(R.drawable.ic_notch_mic)
            .setContentTitle(t(R.string.sk_remind_title, skill.name))
            .setContentText(t(R.string.sk_remind_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(run)
            .setAutoCancel(true)
            .addAction(0, t(R.string.sk_run), run)
            .addAction(0, t(R.string.sk_not_today), skip)
            .build()
        notify(remindId(skill.id), n)
    }

    fun clearReminder(skillId: String) = NotificationManagerCompat.from(app).cancel(remindId(skillId))

    /** Running: one quiet line that updates, with Stop. Throttled. */
    fun progress(skillName: String, line: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastProgressAt < 400) return
        lastProgressAt = now
        if (!canNotify()) return
        channels()
        val n = NotificationCompat.Builder(app, CH_RUN)
            .setSmallIcon(R.drawable.ic_notch_mic)
            .setContentTitle(skillName)
            .setContentText(line)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(0, t(R.string.sk_stop), stopIntent())
            .build()
        notify(RUN_ID, n)
    }

    fun result(skillName: String, message: String, ok: Boolean, skillId: String) {
        NotificationManagerCompat.from(app).cancel(RUN_ID)
        lastProgressAt = 0L
        if (!canNotify()) {
            toast("$skillName: $message")
            return
        }
        channels()
        val open = PendingIntent.getActivity(
            app, RUN_ID + 2, SkillsActivity.editIntent(app, skillId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(app, if (ok) CH_RUN else CH_REMIND)
            .setSmallIcon(R.drawable.ic_notch_mic)
            .setContentTitle(skillName)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        notify(RUN_ID + 1, n)
    }

    fun recording(skillName: String) {
        if (!canNotify()) return
        channels()
        val stop = PendingIntent.getBroadcast(
            app, REC_ID,
            Intent(app, SkillReceiver::class.java).setAction(SkillReceiver.ACTION_REC_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(app, CH_RUN)
            .setSmallIcon(R.drawable.ic_notch_mic)
            .setContentTitle(t(R.string.sk_rec_title, skillName))
            .setContentText(t(R.string.sk_rec_text))
            .setOngoing(true)
            .addAction(0, t(R.string.sk_rec_done), stop)
            .build()
        notify(REC_ID, n)
    }

    fun clearRecording() = NotificationManagerCompat.from(app).cancel(REC_ID)

    private fun stopIntent(): PendingIntent = PendingIntent.getBroadcast(
        app, RUN_ID + 3,
        Intent(app, SkillReceiver::class.java).setAction(SkillReceiver.ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun toast(text: String) = Handler(Looper.getMainLooper()).post { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }

    private fun notify(id: Int, n: android.app.Notification) {
        try {
            app.getSystemService(NotificationManager::class.java).notify(id, n)
        } catch (e: SecurityException) {
            XLog.e(TAG, "notification refused", e)
        }
    }
}
