// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.shake

import site.bhavishya.agent.R
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.widget.CommonToolbar

/** Settings → Shake to talk. */
class ShakeSettingsActivity : BaseActivity() {

    companion object {
        private const val TEST_MS = 10_000L
        private const val STATUS_MS = 500L
        fun start(context: Context) = context.startActivity(Intent(context, ShakeSettingsActivity::class.java))
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var testResult: TextView
    private lateinit var testButton: Button
    private lateinit var micButton: Button
    private lateinit var overlayButton: Button
    private lateinit var batteryButton: Button
    private lateinit var enableSwitch: SwitchCompat
    private var detected = 0

    private val statusTick = object : Runnable {
        override fun run() {
            showStatus()
            handler.postDelayed(this, STATUS_MS)
        }
    }
    private val endTest = Runnable { stopTest() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.bg
        window.decorView.setBackgroundColor(colors.bg)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.bg) }
        root.addView(CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle(getString(R.string.set_shake))
            setTitleColor(colors.textPrimary)
            showBackButton(true) { finish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        root.addView(ScrollView(this).apply { addView(content) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)

        fun add(view: android.view.View, top: Int = 12, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) =
            content.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height).apply { topMargin = dp(top) })

        add(label(getString(R.string.shake_intro),
            14f, colors.textSecondary), 0)
        if (!ShakeToTalk.isAvailable) {
            add(label(getString(R.string.shake_no_sensor), 15f, colors.textPrimary))
        }

        enableSwitch = toggle(getString(R.string.shake_enable), ShakeToTalk.isEnabled) { on ->
            if (on == ShakeToTalk.isEnabled) return@toggle // only refreshed from the saved value
            ShakeToTalk.isEnabled = on
            Toast.makeText(this, getString(if (on) R.string.shake_on_toast else R.string.shake_off_toast), Toast.LENGTH_SHORT).show()
            // The island draws the listening state, so it needs the overlay permission.
            if (on && !FloatingCircleManager.canDrawOverlays(this)) FloatingCircleManager.turnOnByUser(this)
        }
        add(enableSwitch)
        add(toggle(getString(R.string.shake_background), ShakeToTalk.inBackground) { ShakeToTalk.inBackground = it })
        add(label(getString(R.string.shake_background_sub), 12f, colors.textSecondary), 2)
        add(toggle(getString(R.string.shake_vibrate), ShakeToTalk.vibrate) { ShakeToTalk.vibrate = it })

        val sensitivity = label("", 14f, colors.textPrimary)
        fun showSensitivity() {
            sensitivity.text = getString(
                R.string.shake_sensitivity,
                (ShakeDetector.MAX_THRESHOLD - ShakeToTalk.threshold).toInt(),
                (ShakeDetector.MAX_THRESHOLD - ShakeDetector.MIN_THRESHOLD).toInt(),
            )
        }
        showSensitivity()
        add(sensitivity, 18)
        val span = (ShakeDetector.MAX_THRESHOLD - ShakeDetector.MIN_THRESHOLD).toInt()
        add(SeekBar(this).apply {
            max = span
            // Further right = more sensitive = lower threshold.
            progress = (ShakeDetector.MAX_THRESHOLD - ShakeToTalk.threshold).toInt()
            progressTintList = ColorStateList.valueOf(colors.accent)
            thumbTintList = ColorStateList.valueOf(colors.accent)
            isEnabled = ShakeToTalk.isAvailable
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    ShakeToTalk.threshold = ShakeDetector.MAX_THRESHOLD - value
                    showSensitivity()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, 6)

        testButton = button(getString(R.string.shake_test)) { startTest() }.apply { isEnabled = ShakeToTalk.isAvailable }
        add(testButton, 18, dp(46))
        testResult = label("", 13f, colors.textSecondary)
        add(testResult, 6)

        status = label("", 14f, colors.textPrimary)
        add(status, 18)
        micButton = button(getString(R.string.notch_mic_allow)) {
            runCatching { AppCapabilityCoordinator.openSystemSettings(this, AppRequirement.MICROPHONE) }
        }
        add(micButton, 10, dp(46))
        overlayButton = button(getString(R.string.shake_allow_overlay)) { FloatingCircleManager.turnOnByUser(this) }
        add(overlayButton, 10, dp(46))
        batteryButton = button(getString(R.string.shake_battery)) {
            runCatching {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        }
        add(batteryButton, 10, dp(46))
    }

    override fun onResume() {
        super.onResume()
        // "Turn off" on the notification may have changed it.
        enableSwitch.isChecked = ShakeToTalk.isEnabled && ShakeToTalk.isAvailable
        handler.post(statusTick)
    }

    override fun onPause() {
        handler.removeCallbacks(statusTick)
        stopTest()
        super.onPause()
    }

    private fun startTest() {
        detected = 0
        testButton.isEnabled = false
        testResult.text = getString(R.string.shake_testing)
        ShakeToTalk.testListener = {
            detected++
            testResult.text = getString(R.string.shake_detected, detected)
        }
        handler.removeCallbacks(endTest)
        handler.postDelayed(endTest, TEST_MS)
    }

    private fun stopTest() {
        handler.removeCallbacks(endTest)
        if (ShakeToTalk.testListener == null) return
        ShakeToTalk.testListener = null
        testButton.isEnabled = true
        testResult.text = if (detected > 0) getString(R.string.shake_test_done, detected)
            else getString(R.string.shake_test_none)
    }

    private fun showStatus() {
        val micAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val overlay = FloatingCircleManager.canDrawOverlays(this)
        status.text = listOf(
            getString(if (ShakeToTalk.isListening()) R.string.shake_mic_listening else R.string.shake_mic_off),
            getString(if (micAllowed) R.string.shake_perm_mic_ok else R.string.shake_perm_mic_no),
            getString(if (overlay) R.string.shake_perm_ov_ok else R.string.shake_perm_ov_no),
        ).joinToString("\n")
        micButton.visibility = if (micAllowed) android.view.View.GONE else android.view.View.VISIBLE
        overlayButton.visibility = if (overlay) android.view.View.GONE else android.view.View.VISIBLE
        val unrestricted = (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        batteryButton.visibility = if (unrestricted || !ShakeToTalk.inBackground || !ShakeToTalk.isEnabled)
            android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
    }

    private fun toggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) = SwitchCompat(this).apply {
        val colors = ThemeManager.getColors()
        text = title; textSize = 15f; setTextColor(colors.textPrimary); typeface = Typeface.DEFAULT_BOLD
        isChecked = checked && ShakeToTalk.isAvailable
        isEnabled = ShakeToTalk.isAvailable
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(colors.accent, colors.textSecondary))
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    private fun button(title: String, onClick: () -> Unit) = Button(this).apply {
        val colors = ThemeManager.getColors()
        text = title; isAllCaps = false
        setTextColor(colors.textPrimary)
        background = GradientDrawable().apply {          // soft pill like the Compose screens (Q224)
            setColor(colors.surface2)
            cornerRadius = dp(22).toFloat()
        }
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
