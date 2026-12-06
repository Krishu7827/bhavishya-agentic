// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.shake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.XLog

/**
 * Keeps shake to talk alive outside the app. Android only delivers the accelerometer to a
 * background app that shows a notification, so this is that notification.
 */
class ShakeService : Service() {

    companion object {
        private const val TAG = "ShakeService"
        private const val CHANNEL = "bhavishya_shake"
        private const val ID = 1021
        private const val ACTION_OFF = "site.bhavishya.agent.SHAKE_OFF"

        var isRunning = false
            private set
        // Stopping between startForegroundService() and startForeground() would crash the app.
        private var starting = false
        private var stopWanted = false

        fun start(context: Context) {
            stopWanted = false
            if (isRunning || starting) return
            starting = true
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ShakeService::class.java)) }
                .onFailure {
                    starting = false
                    // Refused while the app is in the background; the next app open starts it.
                    XLog.w(TAG, "start refused: ${it.javaClass.simpleName}")
                }
        }

        fun stop(context: Context) {
            if (starting) {
                stopWanted = true
                return
            }
            if (isRunning) context.stopService(Intent(context, ShakeService::class.java))
        }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = ShakeToTalk.sync()
    }
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(ID, notification())
        } catch (e: Exception) {
            XLog.w(TAG, "could not go foreground", e)
            starting = false
            stopSelf()
            return START_NOT_STICKY
        }
        starting = false
        if (intent?.action == ACTION_OFF) ShakeToTalk.isEnabled = false
        if (stopWanted || !ShakeToTalk.isEnabled || !ShakeToTalk.inBackground) {
            stopWanted = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (!watching) {
            ContextCompat.registerReceiver(this, screen, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            watching = true
        }
        isRunning = true
        ShakeToTalk.sync()
        return START_STICKY
    }

    override fun onDestroy() {
        if (watching) {
            runCatching { unregisterReceiver(screen) }
            watching = false
        }
        isRunning = false
        ShakeToTalk.sync()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Shake to talk", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, ShakeSettingsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val off = PendingIntent.getService(this, 1, Intent(this, ShakeService::class.java).setAction(ACTION_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_momo_mask)
            .setContentTitle("Shake to talk is on")
            .setContentText("Flick the phone to speak a task.")
            .setContentIntent(open)
            .addAction(0, "Turn off", off)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }
}
