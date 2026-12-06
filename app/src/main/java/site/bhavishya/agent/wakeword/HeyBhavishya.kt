// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.wakeword

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog

/**
 * "Hey Bhavishya" on/off + sensitivity, and keeping the listening service alive within Android's
 * rules: the microphone service may only be started while a Bhavishya screen is visible
 * (Android 14+), so it is (re)started whenever one opens — e.g. once after a reboot.
 */
object HeyBhavishya : Application.ActivityLifecycleCallbacks {
    private const val TAG = "HeyBhavishya"
    private const val KEY_ON = "HEY_BHAVISHYA_ON"
    private const val KEY_SENS = "HEY_BHAVISHYA_SENSITIVITY"

    /** While the settings screen's own test is running, the service stays off the mic. */
    @Volatile var testing = false

    val isEnabled: Boolean get() = KVUtils.getString(KEY_ON, "0") == "1"

    /** 0 (strict) .. 1 (sensitive). Default 0.5 → threshold 0.5. */
    var sensitivity: Float
        get() = KVUtils.getString(KEY_SENS, "0.5").toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.5f
        set(v) { KVUtils.putString(KEY_SENS, v.coerceIn(0f, 1f).toString()) }

    /**
     * Three measured presets (held-out voices, streaming, see assets/wakeword/README.md):
     *  strict    0.98  x4 hops: recall 94 % clean / 83 % @10 dB, 0.3 false wakes/h
     *  balanced  0.975 x3 hops: recall 96 % clean / 87 % @10 dB, 1.3 false wakes/h   (default)
     *  sensitive 0.95  x2 hops: recall 98 % clean / 92 % @10 dB, 7.7 false wakes/h
     */
    private fun preset(): Int = when { sensitivity < 0.34f -> 0; sensitivity < 0.67f -> 1; else -> 2 }
    val threshold: Float get() = floatArrayOf(0.98f, 0.975f, 0.95f)[preset()]
    val consecutive: Int get() = intArrayOf(4, 3, 2)[preset()]

    fun init(app: Application) {
        app.registerActivityLifecycleCallbacks(this)
    }

    fun setEnabled(context: Context, on: Boolean) {
        KVUtils.putString(KEY_ON, if (on) "1" else "0")
        XLog.i(TAG, "enabled=$on")
        if (on) WakeWordService.start(context.applicationContext) else WakeWordService.stop(context.applicationContext)
    }

    override fun onActivityResumed(activity: Activity) {
        if (isEnabled && WakeWordEngine.hasMicPermission(activity) && !WakeWordService.isRunning) {
            WakeWordService.start(activity.applicationContext)
        }
        if (activity is site.bhavishya.agent.ui.settings.SettingsActivity) {
            activity.window.decorView.post { addSettingsRow(activity) }
        }
    }

    /** "Hey Bhavishya" row in Settings → Account, next to Shake to talk (added once per screen). */
    private fun addSettingsRow(activity: Activity) {
        val group = activity.findViewById<site.bhavishya.agent.widget.MenuGroup>(site.bhavishya.agent.R.id.userGroup) ?: return
        val existing = group.findViewWithTag<android.view.View>(ROW_TAG) as? site.bhavishya.agent.widget.MenuItem
        val label = if (isEnabled) "On" else "Off"
        if (existing != null) { existing.setTrailingText(label); return }
        val item = group.addMenuItem(
            leadingIcon = site.bhavishya.agent.R.drawable.ic_notch_mic,
            title = "Hey Bhavishya",
            onClick = { HeyBhavishyaActivity.start(activity) },
            showDivider = false,
        )
        item.tag = ROW_TAG
        item.setTrailingText(label)
        item.setLeadingIconColor(activity.getColor(site.bhavishya.agent.R.color.colorTextPrimary))
        item.setTitleColor(site.bhavishya.agent.ui.chat.ThemeManager.getColors().textPrimary)
        item.setTrailingTextColor(site.bhavishya.agent.ui.chat.ThemeManager.getColors().accent)
    }

    private const val ROW_TAG = "hey_bhavishya_row"

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
