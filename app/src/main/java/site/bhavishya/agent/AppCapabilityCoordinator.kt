// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.service.BhavishyaNotificationListener
import site.bhavishya.agent.service.ForegroundService
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog

enum class ServiceBindingState {
    DISABLED,
    CONNECTING,
    READY,
    DEGRADED,
}

enum class AppRequirement(val label: String) {
    ACCESSIBILITY("Accessibility"),
    NOTIFICATION_PERMISSION("Notifications"),
    NOTIFICATION_ACCESS("Notification Access"),
    OVERLAY("Overlay"),
    BATTERY_OPTIMIZATION("Battery"),
    STORAGE("Storage"),
    MICROPHONE("Microphone"),
}

data class AppCapabilitySnapshot(
    val accessibilityState: ServiceBindingState,
    val notificationAccessState: ServiceBindingState,
    val notificationPermissionGranted: Boolean,
    val foregroundServiceRunning: Boolean,
    val overlayGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val storageAccessGranted: Boolean,
) {
    val canRunInteractiveTask: Boolean
        get() = accessibilityState == ServiceBindingState.READY

    val canRunMonitor: Boolean
        get() = accessibilityState == ServiceBindingState.READY &&
            notificationAccessState == ServiceBindingState.READY

    val accessibilityStatusLabel: String
        get() = when (accessibilityState) {
            ServiceBindingState.READY -> "Enabled"
            ServiceBindingState.CONNECTING -> "Connecting"
            ServiceBindingState.DEGRADED -> "Disconnected"
            ServiceBindingState.DISABLED -> "Disabled"
        }

    val notificationAccessStatusLabel: String
        get() = when (notificationAccessState) {
            ServiceBindingState.READY -> "Connected"
            ServiceBindingState.CONNECTING -> "Connecting"
            ServiceBindingState.DEGRADED -> "Disconnected"
            ServiceBindingState.DISABLED -> "Disabled"
        }

    val notificationPermissionStatusLabel: String
        get() = if (notificationPermissionGranted) "Enabled" else "Disabled"
}

object AppCapabilityCoordinator {
    private const val SERVICE_REBIND_GRACE_MS = 15_000L
    private const val PROCESS_START_REBIND_GRACE_MS = 30_000L
    private const val ACCESSIBILITY_INTERRUPT_GRACE_MS = 4_000L

    @Volatile
    private var processStartTimestamp: Long = System.currentTimeMillis()

    fun markProcessStart() {
        processStartTimestamp = System.currentTimeMillis()
    }

    fun snapshot(context: Context): AppCapabilitySnapshot {
        return AppCapabilitySnapshot(
            accessibilityState = accessibilityState(context),
            notificationAccessState = notificationAccessState(context),
            notificationPermissionGranted = isNotificationPermissionGranted(context),
            foregroundServiceRunning = ForegroundService.isRunning(),
            overlayGranted = Settings.canDrawOverlays(context),
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context),
            storageAccessGranted = hasStorageAccess(context),
        )
    }

    fun accessibilityState(context: Context): ServiceBindingState {
        return bindingState(
            enabled = BhavishyaAccessibilityService.isEnabledInSettings(context),
            running = BhavishyaAccessibilityService.isRunning(),
            pendingRepair = KVUtils.hasPendingAccessibilityReturn(),
            lastConnectedAt = KVUtils.getAccessibilityLastConnectedAt(),
            lastHeartbeatAt = KVUtils.getAccessibilityLastHeartbeatAt(),
            lastInterruptedAt = KVUtils.getAccessibilityLastInterruptedAt(),
            lastDisconnectedAt = KVUtils.getAccessibilityLastDisconnectedAt(),
        )
    }

    fun notificationAccessState(context: Context): ServiceBindingState {
        return bindingState(
            enabled = BhavishyaNotificationListener.isEnabledInSettings(context),
            running = BhavishyaNotificationListener.isConnected(),
            pendingRepair = KVUtils.hasPendingNotificationAccessReturn(),
            lastConnectedAt = KVUtils.getNotificationListenerLastConnectedAt(),
            lastDisconnectedAt = KVUtils.getNotificationListenerLastDisconnectedAt(),
        )
    }

    private fun bindingState(
        enabled: Boolean,
        running: Boolean,
        pendingRepair: Boolean,
        lastConnectedAt: Long,
        lastHeartbeatAt: Long = 0L,
        lastInterruptedAt: Long = 0L,
        lastDisconnectedAt: Long,
    ): ServiceBindingState {
        if (!enabled) return ServiceBindingState.DISABLED
        if (pendingRepair) return ServiceBindingState.CONNECTING

        val now = System.currentTimeMillis()
        val lastHealthyAt = maxOf(lastConnectedAt, lastHeartbeatAt)

        if (running) {
            if (lastInterruptedAt > lastHealthyAt) {
                return if (now - lastInterruptedAt <= ACCESSIBILITY_INTERRUPT_GRACE_MS) {
                    ServiceBindingState.CONNECTING
                } else {
                    ServiceBindingState.DEGRADED
                }
            }
            return ServiceBindingState.READY
        }

        // Process-young grace: after any process restart (manual force-stop, OS task-kill on
        // aggressive OEMs like Xiaomi/Samsung), the AccessibilityService singleton is null and
        // onServiceConnected hasn't fired yet for the new process. The OS rebinds within seconds.
        // Anchor the grace to PROCESS start time so a fresh process always gets a fair window
        // regardless of how stale lastHealthyAt is in MMKV.
        if (now - processStartTimestamp <= PROCESS_START_REBIND_GRACE_MS) {
            return ServiceBindingState.CONNECTING
        }

        if (lastHealthyAt <= 0L) return ServiceBindingState.CONNECTING

        if (now - lastHealthyAt <= SERVICE_REBIND_GRACE_MS) {
            return ServiceBindingState.CONNECTING
        }
        if (lastDisconnectedAt > 0L && lastDisconnectedAt >= lastHealthyAt) {
            return ServiceBindingState.DEGRADED
        }
        if (lastInterruptedAt > 0L && lastInterruptedAt >= lastHealthyAt) {
            return ServiceBindingState.DEGRADED
        }
        return ServiceBindingState.DEGRADED
    }

    fun missingMonitorRequirements(context: Context): List<AppRequirement> {
        val capabilities = snapshot(context)
        val missing = mutableListOf<AppRequirement>()
        if (capabilities.accessibilityState != ServiceBindingState.READY) {
            missing.add(AppRequirement.ACCESSIBILITY)
        }
        if (capabilities.notificationAccessState != ServiceBindingState.READY) {
            missing.add(AppRequirement.NOTIFICATION_ACCESS)
        }
        return missing
    }

    fun isNotificationPermissionGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    // ---------------------------------------------------------------- coming back after "Allow"

    private const val RETURN_POLL_MS = 600L
    private const val RETURN_WAIT_MS = 3 * 60_000L
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var visibleScreens = 0

    /** Momo's questions show inline in the chat, so the chat being on top is enough to ask (even without overlay). */
    @JvmStatic
    fun appInFront(): Boolean = site.bhavishya.agent.floating.FloatingCircleManager.chatScreenVisible
    /** Our full screens on display (not the tiny voice/clipboard helpers that sit over other apps). */
    private var appScreens = 0
    private val HELPER_SCREENS = setOf("VoiceInputActivity", "VoiceShortcutActivity", "ClipboardReaderActivity", "ExternalAutomationActivity")
    @Volatile private var returnTo: Class<out Activity>? = null

    /** Counts our screens on display, so we never pull the user back when they are already here. */
    fun trackScreens(app: android.app.Application) {
        app.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                visibleScreens++
                site.bhavishya.agent.utils.SessionTrace.event("bhavishya_screen", "screen" to activity.javaClass.simpleName)
                site.bhavishya.agent.service.KeyboardSuppressor.onAppVisibility(true)
                if (activity.javaClass.simpleName !in HELPER_SCREENS && appScreens++ == 0) {
                    // Momo is already on screen inside the app: the notch island steps aside.
                    site.bhavishya.agent.floating.FloatingCircleManager.hideForOwnApp()
                }
            }
            override fun onActivityStopped(activity: Activity) {
                if (visibleScreens > 0) visibleScreens--
                if (visibleScreens == 0) site.bhavishya.agent.service.KeyboardSuppressor.onAppVisibility(false)
                if (activity.javaClass.simpleName !in HELPER_SCREENS && appScreens > 0 && --appScreens == 0) {
                    site.bhavishya.agent.floating.FloatingCircleManager.showAfterOwnApp()
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /** The screen that asked for the permission, brought back to the front. */
    @JvmStatic
    fun returnIntent(context: Context): Intent =
        Intent(context, returnTo ?: site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

    private fun granted(context: Context, requirement: AppRequirement): Boolean = when (requirement) {
        AppRequirement.OVERLAY -> Settings.canDrawOverlays(context)
        AppRequirement.STORAGE -> hasStorageAccess(context)
        AppRequirement.MICROPHONE -> ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        else -> false
    }

    /** Settings pages with no callback: watch for the switch to flip, then go back to where the user was. */
    private fun comeBackWhenGranted(context: Context, requirement: AppRequirement) {
        if (requirement != AppRequirement.OVERLAY && requirement != AppRequirement.STORAGE &&
            requirement != AppRequirement.MICROPHONE) return
        if (granted(context, requirement)) return
        val app = context.applicationContext
        val until = android.os.SystemClock.elapsedRealtime() + RETURN_WAIT_MS
        val poll = object : Runnable {
            var left = false
            override fun run() {
                if (android.os.SystemClock.elapsedRealtime() > until) return
                if (visibleScreens > 0) {
                    // Back in the app without allowing (or not yet out of it): stop once they have been away.
                    if (!left) mainHandler.postDelayed(this, RETURN_POLL_MS)
                    return
                }
                left = true
                if (!granted(app, requirement)) { mainHandler.postDelayed(this, RETURN_POLL_MS); return }
                XLog.i("AppCapabilityCoordinator", "$requirement allowed; returning to the app")
                try {
                    // A connected accessibility service may open screens from the background; the app alone may not.
                    (BhavishyaAccessibilityService.getInstance() ?: app).startActivity(returnIntent(app))
                } catch (e: Exception) {
                    XLog.w("AppCapabilityCoordinator", "could not return after $requirement", e)
                }
            }
        }
        // Let the settings page open first, then watch.
        mainHandler.postDelayed(poll, 1_500L)
    }

    fun openSystemSettings(context: Context, requirement: AppRequirement) {
        returnTo = (context as? Activity)?.javaClass
        comeBackWhenGranted(context, requirement)
        when (requirement) {
            AppRequirement.ACCESSIBILITY -> {
                if (accessibilityState(context) == ServiceBindingState.READY) {
                    KVUtils.clearPendingAccessibilityReturn()
                } else {
                    KVUtils.markPendingAccessibilityReturn()
                }
                try {
                    XLog.i("AppCapabilityCoordinator", "openAccessibilitySettings: opening service details")
                    launch(context, Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").apply {
                        putExtra(Intent.EXTRA_COMPONENT_NAME,
                            ComponentName(context, BhavishyaAccessibilityService::class.java).flattenToString())
                    })
                } catch (e: Exception) {
                    XLog.w("AppCapabilityCoordinator", "openAccessibilitySettings: details unavailable, opening list: ${e.message}")
                    launch(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
            AppRequirement.NOTIFICATION_ACCESS -> {
                if (notificationAccessState(context) == ServiceBindingState.READY) {
                    KVUtils.clearPendingNotificationAccessReturn()
                } else {
                    KVUtils.markPendingNotificationAccessReturn()
                }
                launch(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            AppRequirement.OVERLAY -> {
                launch(
                    context,
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
                )
            }
            AppRequirement.BATTERY_OPTIMIZATION -> {
                launch(
                    context,
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = "package:${context.packageName}".toUri()
                    }
                )
            }
            AppRequirement.STORAGE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    launch(
                        context,
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = "package:${context.packageName}".toUri()
                        }
                    )
                }
            }
            AppRequirement.NOTIFICATION_PERMISSION -> Unit
            AppRequirement.MICROPHONE -> {
                launch(
                    context,
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = "package:${context.packageName}".toUri()
                    }
                )
            }
        }
    }

    private fun hasStorageAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    private fun launch(context: Context, intent: Intent) {
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
