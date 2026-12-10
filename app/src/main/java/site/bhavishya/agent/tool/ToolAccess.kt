// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.ui.momo.MomoLocale
import site.bhavishya.agent.utils.SessionTrace
import site.bhavishya.agent.utils.XLog
import java.util.Locale

/**
 * Q210: one permission gate for every tool. Before a tool runs, what it needs is checked here; anything missing is
 * asked for at that moment ("Contacts ki permission chahiye, de doon?" · Do / Rehne do) → Android's own dialog or
 * settings page → the tool runs on. Declined or unanswered → the AI gets the real reason instead of a misleading
 * "not found". The table lives here so the whole app's needs can be read in one place.
 */
object ToolAccess {
    enum class Need { Contacts, NotificationAccess, Accessibility, Files, Camera, Notifications }

    private const val TAG = "ToolAccess"
    private const val ASK_MS = 60_000L
    private const val WAIT_MS = 60_000L

    /** Tools that read or drive the screen. */
    private val SCREEN = setOf(
        "tap", "tap_node", "long_press", "swipe", "input_text", "get_screen_info", "find_node_info", "scroll_to_find",
        "find_and_tap", "repeat_actions", "send_message", "whatsapp_share", "whatsapp_read_images",
    )
    /** Tools that read notifications (OTP SMS, chats). */
    private val NOTIFICATIONS = setOf("read_otp", "get_notifications")
    private val numberLike = Regex("\\+?[\\d\\s\\-()]{7,}")
    /** A "Rehne do" is remembered for a while, so the same task doesn't ask again on every step. */
    private const val DECLINE_MS = 5 * 60_000L
    private val declinedAt = java.util.concurrent.ConcurrentHashMap<Need, Long>()

    fun needs(name: String, params: Map<String, Any>): List<Need> {
        fun p(key: String) = params[key]?.toString()?.trim().orEmpty()
        val out = ArrayList<Need>(2)
        if (name in SCREEN) out += Need.Accessibility
        if (name in NOTIFICATIONS) out += Need.NotificationAccess
        when (name) {
            // Auto-reply listens to chat notifications.
            "auto_reply" -> if (p("action").lowercase(Locale.ROOT) in setOf("on", "enable", "start")) {
                out += Need.NotificationAccess
                // The urgent popup/alarm and the "auto-reply on" notice are notifications.
                out += Need.Notifications
            }
            // Reminders arrive as notifications.
            "schedule_task" -> out += Need.Notifications
            // A phone call to a name needs the phone's contacts (a WhatsApp call searches WhatsApp instead).
            "make_call" -> if (!p("app").contains("whats", true) && !numberLike.matches(p("contact"))) out += Need.Contacts
            "phone_action" -> {
                if (p("action").equals("dial", true) && p("value").isNotEmpty() && !numberLike.matches(p("value"))) out += Need.Contacts
                // Momo's own camera (take_photo / selfie).
                if (p("action").equals("take_photo", true)) out += Need.Camera
            }
            // A Meta AI image has to be found in the gallery after Save, or it can't be sent on (only the text went).
            "meta_ai_image" -> if (p("action").lowercase(Locale.ROOT) != "ask") out += Need.Files
        }
        return out
    }

    fun has(context: Context, need: Need): Boolean = when (need) {
        Need.Contacts -> context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        Need.NotificationAccess -> AppCapabilityCoordinator.notificationAccessState(context) == site.bhavishya.agent.ServiceBindingState.READY
        // Enabled is enough: the service may be rebinding for a moment, and tools wait for that themselves.
        Need.Accessibility -> BhavishyaAccessibilityService.isEnabledInSettings(context)
        Need.Files -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) android.os.Environment.isExternalStorageManager()
            else context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        Need.Camera -> context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        Need.Notifications -> android.os.Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
    }

    /** Null when the tool may run; otherwise the result to give the AI. Blocking: call from the task thread. */
    fun ensure(name: String, params: Map<String, Any>): ToolResult? {
        val ctx = BhavishyaApplication.instance
        for (need in needs(name, params)) {
            if (has(ctx, need)) continue
            XLog.i(TAG, "$name needs $need: asking the user")
            SessionTrace.event("permission_ask", "tool" to name, "need" to need.name)
            val ok = askAndWait(ctx, need)
            SessionTrace.event("permission_result", "tool" to name, "need" to need.name, "granted" to ok)
            // Notifications only make alerts/reminders visible: the tool still runs without them.
            if (!ok && need != Need.Notifications) return ToolResult.error(reason(need))
        }
        return null
    }

    /**
     * Ask for one need right now (for a tool that only needs it in some cases, e.g. auto_reply when a name can't be
     * matched). True when it is (or becomes) available. Blocking: call from the task thread.
     */
    fun askFor(need: Need, tool: String): Boolean {
        val ctx = BhavishyaApplication.instance
        if (has(ctx, need)) return true
        SessionTrace.event("permission_ask", "tool" to tool, "need" to need.name)
        val ok = askAndWait(ctx, need)
        SessionTrace.event("permission_result", "tool" to tool, "need" to need.name, "granted" to ok)
        return ok
    }

    private fun askAndWait(ctx: Context, need: Need): Boolean {
        // Never block the main thread (a debug receiver can call tools there): no asking, just "not available".
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return false
        declinedAt[need]?.let { if (SystemClock.elapsedRealtime() - it < DECLINE_MS) return false }
        val ok = askAndWaitNow(ctx, need)
        if (ok) declinedAt.remove(need) else declinedAt[need] = SystemClock.elapsedRealtime()
        return ok
    }

    private fun askAndWaitNow(ctx: Context, need: Need): Boolean {
        val yes = MomoLocale.text(ctx, R.string.perm_yes)
        val no = MomoLocale.text(ctx, R.string.perm_no)
        val question = MomoLocale.text(ctx, when (need) {
            Need.Contacts -> R.string.perm_ask_contacts
            Need.NotificationAccess -> R.string.perm_ask_notifications
            Need.Accessibility -> R.string.perm_ask_accessibility
            Need.Files -> R.string.perm_ask_files
            Need.Camera -> R.string.perm_ask_camera
            Need.Notifications -> R.string.perm_ask_notif_post
        })
        val canShow = FloatingCircleManager.canDrawOverlays() || AppCapabilityCoordinator.appInFront()
        if (!canShow) return askByNotification(ctx, need, question)
        val answer = FloatingCircleManager.askBlocking(question, listOf(yes, no), ASK_MS)?.trim() ?: return false
        // A tapped button gives the label; a spoken answer is checked by its first word (no \\b: unreliable for Hindi).
        val first = answer.lowercase(Locale.ROOT).split(' ', ',', '.', '!').firstOrNull().orEmpty()
        if (!answer.equals(yes, true) && first !in setOf("haan", "han", "ha", "yes", "ok", "okay", "do", "allow", "हाँ", "हां", "दो", "दे")) {
            return false
        }
        runCatching {
            when (need) {
                Need.Contacts -> PermissionAskActivity.request(ctx, android.Manifest.permission.READ_CONTACTS)
                Need.NotificationAccess -> AppCapabilityCoordinator.openSystemSettings(ctx, AppRequirement.NOTIFICATION_ACCESS)
                Need.Accessibility -> AppCapabilityCoordinator.openSystemSettings(ctx, AppRequirement.ACCESSIBILITY)
                Need.Files -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    AppCapabilityCoordinator.openSystemSettings(ctx, AppRequirement.STORAGE)
                } else {
                    PermissionAskActivity.request(ctx, android.Manifest.permission.READ_EXTERNAL_STORAGE)
                }
                Need.Camera -> PermissionAskActivity.request(ctx, android.Manifest.permission.CAMERA)
                Need.Notifications -> PermissionAskActivity.request(ctx, "android.permission.POST_NOTIFICATIONS")
            }
        }.onFailure { XLog.w(TAG, "could not open the $need screen", it); return false }
        // Settings pages have no callback: watch for the switch to flip.
        val until = SystemClock.elapsedRealtime() + WAIT_MS
        while (SystemClock.elapsedRealtime() < until) {
            if (has(ctx, need)) return true
            site.bhavishya.agent.agent.PermissionConsentSession.checkCancellation()
            Thread.sleep(500)
        }
        return has(ctx, need)
    }

    /**
     * Momo can't appear (no overlay, app in the background): the same question as a notification; tapping it opens
     * the permission dialog / settings page. Waits like [askAndWait] for the switch to flip.
     */
    private fun askByNotification(ctx: Context, need: Need, question: String): Boolean {
        if (!has(ctx, Need.Notifications)) return false
        val channel = "bhavishya_permission_ask"
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java) ?: return false
        if (android.os.Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(channel) == null) {
            nm.createNotificationChannel(android.app.NotificationChannel(channel, MomoLocale.text(ctx, R.string.perm_channel),
                android.app.NotificationManager.IMPORTANCE_HIGH))
        }
        val open = when (need) {
            Need.NotificationAccess -> android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            Need.Accessibility -> android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            Need.Files -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))
                else android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))
            else -> android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))
        }.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = android.app.PendingIntent.getActivity(ctx, need.ordinal + 7100, open,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = androidx.core.app.NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_bhavishya)
            .setContentTitle(question)
            .setContentText(MomoLocale.text(ctx, R.string.perm_tap_to_allow))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(channel, need.ordinal, n) }.onFailure { return false }
        val until = SystemClock.elapsedRealtime() + WAIT_MS
        while (SystemClock.elapsedRealtime() < until) {
            if (has(ctx, need)) { runCatching { nm.cancel(channel, need.ordinal) }; return true }
            site.bhavishya.agent.agent.PermissionConsentSession.checkCancellation()
            Thread.sleep(500)
        }
        runCatching { nm.cancel(channel, need.ordinal) }
        return has(ctx, need)
    }

    private fun reason(need: Need) = when (need) {
        Need.Contacts -> "The user did not give contacts permission (they were asked). Don't ask for it again in this task; " +
            "use WhatsApp search for the name, or the Phone app's own search, or tell the user in one line."
        Need.NotificationAccess -> "Notification access is off and the user did not turn it on (they were asked), so " +
            "notifications/OTP/auto-reply can't work. Tell the user in one line; do not pretend it worked."
        Need.Accessibility -> "Accessibility is off and the user did not turn it on (they were asked), so the screen " +
            "can't be read or tapped. Tell the user in one line and finish."
        Need.Camera -> "Camera permission was not given (the user was asked), so no photo can be taken. Tell the user in one line."
        Need.Notifications -> "Notification permission was not given (the user was asked): it still works, but alerts and " +
            "reminders won't show. Say so in one line."
        Need.Files -> "Files access is off and the user did not turn it on (they were asked), so a made image can't be " +
            "found to send. Tell the user in one line; do not send the text alone as if the image went."
    }
}
