package site.bhavishya.agent.service

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.XLog

/** Disables only our own service; never interacts with a payment app's controls. */
class PaymentAppGuard(private val service: BhavishyaAccessibilityService) {
    companion object {
        private const val TAG = "PaymentAppGuard"
        /** Short grace period so passing through an app (e.g. share sheet) doesn't trigger. */
        private const val DELAY_MS = 1_000L
        /** Known UPI/bank apps: switch off at once (they check as soon as they open). */
        private const val KNOWN_APP_DELAY_MS = 0L
        private const val MAX_WAIT_ATTEMPTS = 30
        private const val CHANNEL_ID = "bhavishya_payment_safety"
        private const val NOTIFICATION_ID = 1006

        // Exact package IDs, not display-name substrings. See README for coverage limits.
        private val KNOWN_APPS = mapOf(
            "com.phonepe.app" to "PhonePe",
            "com.google.android.apps.nbu.paisa.user" to "Google Pay",
            "net.one97.paytm" to "Paytm",
            "in.org.npci.upiapp" to "BHIM",
            "com.sbi.lotusintouch" to "YONO SBI",
            "com.sbi.SBIFreedomPlus" to "YONO Lite SBI",
            "com.hdfcbank.android.now" to "HDFC Bank",
            "com.csam.icici.bank.imobile" to "ICICI iMobile",
            "com.axis.mobile" to "Axis Mobile",
            "com.msf.kbank.mobile" to "Kotak Bank (Old)",
            "com.idfcfirstbank.optimus" to "IDFC FIRST Bank",
            "com.Version1" to "PNB ONE",
            "com.bankofbaroda.mconnect" to "bob World",
            "com.canarabank.mobility" to "Canara ai1",
            "com.infrasoft.uboi" to "Union ease",
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    /** Last real app (not keyboard/system UI) we saw in front. */
    private var currentApp: String? = null
    /** App that last raised TYPE_WINDOW_STATE_CHANGED — works even when a window's tree is hidden. */
    private var lastEventApp: String? = null
    private var pendingPackage: String? = null
    private var pendingDisable: Runnable? = null
    private var disabling = false

    fun onConnected() {
        XLog.i(TAG, "onConnected: delayMs=$DELAY_MS; UPI handlers + ${KNOWN_APPS.size} known packages")
        service.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        inspectForeground()
    }

    fun onEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.takeIf { isRealApp(it) }?.let { lastEventApp = it }
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            inspectForeground()
        }
    }

    fun stop() {
        cancelPending("service interrupted/unbound/destroyed")
        currentApp = null
        lastEventApp = null
    }

    private fun screenUsable(): Boolean =
        service.getSystemService(PowerManager::class.java).isInteractive &&
            !service.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /**
     * Keyboards, system UI (biometric/PIN prompts, shade), and the framework itself sit on top of
     * a payment app without meaning the user left it, so they never count as "the app in front".
     */
    private fun isRealApp(pkg: String): Boolean {
        if (pkg == "android" || pkg == "com.android.systemui" || pkg.endsWith(".systemui")) return false
        return pkg !in imePackages()
    }

    private fun imePackages(): Set<String> = try {
        service.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .enabledInputMethodList.map { it.packageName }.toSet()
    } catch (_: Exception) { emptySet() }

    /**
     * The real app in front: the active/focused application window if its tree is readable,
     * otherwise the last app that changed window state (secure/"data sensitive" payment screens
     * can hide their tree, which used to make the guard think nothing was in front).
     */
    private fun resolveForegroundApp(): String? {
        if (!screenUsable()) return null
        val windows = service.windows
        try {
            val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            val top = apps.firstOrNull { it.isFocused } ?: apps.firstOrNull { it.isActive } ?: apps.maxByOrNull { it.layer }
            val pkg = top?.root?.let { root ->
                try { root.packageName?.toString() } finally { root.recycle() }
            }
            if (pkg != null && isRealApp(pkg)) return pkg
        } catch (e: Exception) {
            XLog.w(TAG, "window inspection failed, using last event app", e)
        } finally {
            windows.forEach { it.recycle() }
        }
        return lastEventApp
    }

    private fun paymentReason(pkg: String): String? {
        if (pkg == service.packageName) return null
        KNOWN_APPS[pkg]?.let { return "known app: $it" }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay"))
            .addCategory(Intent.CATEGORY_DEFAULT).setPackage(pkg)
        return if (service.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .any { it.activityInfo?.packageName == pkg && it.activityInfo.exported }) {
            "registered UPI handler"
        } else null
    }

    private fun inspectForeground() {
        if (disabling) return
        try {
            // Unknown/ambiguous (locked screen, keyboard, system prompt): keep the current decision.
            val pkg = resolveForegroundApp() ?: return
            if (pkg == currentApp) return
            XLog.i(TAG, "foreground: $currentApp -> $pkg")
            currentApp = pkg
            val reason = paymentReason(pkg)
            if (reason == null) {
                cancelPending("switched to non-payment app $pkg")
                // Left the payment app before we had to switch off: the island can come back.
                site.bhavishya.agent.floating.FloatingCircleManager.resumeAfterSecureApp()
                return
            }
            if (pendingPackage == pkg) return
            cancelPending("switched to another payment app")
            // Known payment apps check for accessibility / overlays the moment they open, so
            // react immediately; the grace period is only for the broader UPI-handler match.
            val delay = if (pkg in KNOWN_APPS) KNOWN_APP_DELAY_MS else DELAY_MS
            XLog.i(TAG, "schedule: package=$pkg, reason=$reason, delayMs=$delay")
            // Step the notch island out of the way first: UPI apps flag floating windows too.
            site.bhavishya.agent.floating.FloatingCircleManager.suspendForSecureApp()
            pendingPackage = pkg
            pendingDisable = Runnable { disableIfStillForeground(pkg, 0) }.also {
                handler.postDelayed(it, delay)
            }
        } catch (e: Exception) {
            XLog.e(TAG, "Unable to inspect foreground payment app", e)
        }
    }

    private fun cancelPending(reason: String) {
        pendingDisable?.let {
            handler.removeCallbacks(it)
            XLog.i(TAG, "cancel: package=$pendingPackage, reason=$reason")
        }
        pendingDisable = null
        pendingPackage = null
    }

    private fun disableIfStillForeground(pkg: String, attempt: Int) {
        try {
            // Screen locked / off right now: wait for it instead of giving up.
            if (!screenUsable()) {
                if (attempt < MAX_WAIT_ATTEMPTS) {
                    pendingDisable = Runnable { disableIfStillForeground(pkg, attempt + 1) }.also {
                        handler.postDelayed(it, 1_000L)
                    }
                } else {
                    cancelPending("screen stayed locked")
                    currentApp = null
                }
                return
            }
            pendingDisable = null
            pendingPackage = null
            val foreground = resolveForegroundApp()
            XLog.i(TAG, "timer expired: expected=$pkg, foreground=$foreground")
            if (foreground != null && foreground != pkg) {
                currentApp = foreground
                XLog.i(TAG, "cancel: user left the payment app")
                return
            }
            disabling = true
            val app = service.applicationContext
            try {
                val model = BhavishyaApplication.appViewModelInstance
                XLog.i(TAG, "before disable: taskRunning=${model.isTaskRunning()}")
                if (model.isTaskRunning()) model.stopTask()
            } catch (e: Exception) {
                XLog.e(TAG, "Task cancellation unavailable; still disabling accessibility", e)
            }
            XLog.i(TAG, "disableSelf: payment package=$pkg")
            service.disableSelf()
            // Confirmation must survive service teardown and must not announce OFF prematurely.
            confirmDisabled(app, 0)
        } catch (e: Exception) {
            disabling = false
            XLog.e(TAG, "Could not disable accessibility for payment package=$pkg", e)
            Toast.makeText(service, R.string.payment_accessibility_disable_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDisabled(context: Context, attempt: Int) {
        val enabled = BhavishyaAccessibilityService.isEnabledInSettings(context)
        XLog.i(TAG, "disable confirmation: enabled=$enabled, attempt=$attempt")
        if (!enabled) {
            notifyDisabled(context)
        } else if (attempt < 10) {
            handler.postDelayed({ confirmDisabled(context, attempt + 1) }, 200)
        } else {
            XLog.e(TAG, "Accessibility disable not confirmed; manual Settings action needed")
            Toast.makeText(context, R.string.payment_accessibility_disable_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun notifyDisabled(context: Context) {
        // Never draw over the payment app; explain in the island when the user is back.
        site.bhavishya.agent.floating.FloatingCircleManager.queueSafetyNotice()
        try {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, context.getString(R.string.payment_safety_channel), NotificationManager.IMPORTANCE_DEFAULT
            ))
            val allowed = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
            XLog.i(TAG, "notifyDisabled: notificationsAllowed=$allowed")
            if (!allowed) {
                XLog.w(TAG, "Off notification blocked; showing Toast with Settings guidance")
                Toast.makeText(context, R.string.payment_accessibility_off_notifications_blocked, Toast.LENGTH_LONG).show()
                return
            }
            val settings = PendingIntent.getActivity(context, NOTIFICATION_ID,
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_momo_mask)
                .setContentTitle(context.getString(R.string.payment_accessibility_off_title))
                .setContentText(context.getString(R.string.payment_accessibility_off_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.payment_accessibility_off_text)))
                .setContentIntent(settings)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build())
            XLog.i(TAG, "Off notification posted; re-enable requires user Settings action")
        } catch (e: Exception) {
            XLog.e(TAG, "Off notification failed", e)
            Toast.makeText(context, R.string.payment_accessibility_off_notifications_blocked, Toast.LENGTH_LONG).show()
        }
    }
}
