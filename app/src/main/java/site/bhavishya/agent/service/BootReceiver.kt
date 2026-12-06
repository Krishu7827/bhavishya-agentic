// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import site.bhavishya.agent.utils.XLog

/**
 * Boot broadcast receiver retained for future restart hooks.
 * Bhavishya no longer starts a persistent foreground notification on boot.
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            XLog.i(TAG, "Boot broadcast received, no foreground service needed at boot")
        }
        // Alarms are lost on reboot and update, and shift with the clock or time zone.
        site.bhavishya.agent.schedule.Schedules.rearmAll()
    }
}
