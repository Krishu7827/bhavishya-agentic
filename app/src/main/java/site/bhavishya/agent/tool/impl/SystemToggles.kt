// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.XLog

/**
 * Wi-Fi, Bluetooth, dark theme and the timed torch. Apps may not flip these switches through an
 * API, so the right settings page is opened directly, one switch is tapped, and the real state is
 * read back before success is reported.
 */
internal object SystemToggles {
    private const val TAG = "SystemToggles"
    private const val OPEN_MS = 4_000L
    private const val CHANGE_MS = 3_000L

    private val app get() = BhavishyaApplication.instance
    private val main = Handler(Looper.getMainLooper())
    private var torchOff: Runnable? = null

    // ── Timed torch ──

    /** Runs [off] after [seconds], without the model and even if the screen sleeps. */
    @Synchronized
    fun offAfter(seconds: Int, off: () -> Unit) {
        cancelTimedOff()
        val lock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Bhavishya::TorchOff")
        lock.acquire(seconds * 1000L + 5_000L)
        val task = Runnable {
            runCatching(off).onFailure { XLog.w(TAG, "timed torch off failed: ${it.javaClass.simpleName}") }
            if (lock.isHeld) lock.release()
        }
        torchOff = task
        main.postDelayed(task, seconds * 1000L)
    }

    @Synchronized
    fun cancelTimedOff() {
        torchOff?.let { main.removeCallbacks(it) }
        torchOff = null
    }

    // ── Wi-Fi ──

    private fun wifi() = app.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private fun wifiConnected(): Boolean {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        return manager.allNetworks.any {
            manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    fun wifiStatus(): String {
        if (!wifi().isWifiEnabled) return "Wi-Fi is off."
        if (!wifiConnected()) return "Wi-Fi is on but not connected to a network."
        @Suppress("DEPRECATION")
        val name = wifi().connectionInfo?.ssid?.trim('"')
        if (!name.isNullOrBlank() && !name.startsWith("<")) return "Wi-Fi is connected to $name."
        // Android hides the name from apps without location access; the settings page shows it.
        val service = BhavishyaAccessibilityService.getInstance()
            ?: return "Wi-Fi is connected. Android hides the network name from this app."
        val from = front(service)
        ScriptedUi.start(settings(Settings.ACTION_WIFI_SETTINGS))
        val shown = ScriptedUi.waitFor(OPEN_MS) { connectedName(service) }
        if (shown == null) return "Wi-Fi is connected. The network name is on the Wi-Fi page now open."
        goBack(service, from)
        return "Wi-Fi is connected to $shown."
    }

    private fun connectedName(service: BhavishyaAccessibilityService): String? {
        val items = ScriptedUi.items(service)
        val state = items.firstOrNull { it.label.contains("Connected", true) && !it.label.contains("Not connected", true) }
            ?: return null
        val joined = state.label.substringBefore("Connected").trim(' ', ',', '.', ';')
        if (joined.isNotEmpty()) return joined.substringBefore(',')
        return items.filter { it.bounds.bottom <= state.bounds.top + 8 && state.bounds.top - it.bounds.bottom < 80 }
            .maxByOrNull { it.bounds.bottom }?.label?.takeUnless { it.equals("Wi-Fi", true) }
    }

    fun setWifi(on: Boolean): String {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI)
        else settings(Settings.ACTION_WIFI_SETTINGS)
        return flip("Wi-Fi", on, intent) { wifi().isWifiEnabled }
    }

    // ── Bluetooth ──

    fun bluetoothOn() = Settings.Global.getInt(app.contentResolver, "bluetooth_on", 0) != 0

    fun setBluetooth(on: Boolean) = flip("Bluetooth", on, settings(Settings.ACTION_BLUETOOTH_SETTINGS)) { bluetoothOn() }

    private fun flip(name: String, on: Boolean, page: Intent, isOn: () -> Boolean): String {
        val word = if (on) "on" else "off"
        if (isOn() == on) return "$name is already $word."
        val service = service()
        val from = front(service)
        ScriptedUi.start(page)
        val toggle = ScriptedUi.waitFor(OPEN_MS) {
            if (!onSettings(service)) null
            else switches(service).minByOrNull { it.second }?.first
        } ?: throw ScriptedUi.Failed("The $name switch was not found; its settings page is open.")
        service.clickNode(toggle)
        if (ScriptedUi.waitFor(CHANGE_MS) { if (isOn() == on) true else null } == null) {
            throw ScriptedUi.Failed("$name did not turn $word; its settings page is open.")
        }
        goBack(service, from)
        return "$name is $word."
    }

    // ── Dark theme ──

    private fun isDark(): Boolean {
        val mode = (app.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).nightMode
        if (mode == UiModeManager.MODE_NIGHT_YES) return true
        if (mode == UiModeManager.MODE_NIGHT_NO) return false
        return Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    fun setDark(on: Boolean): String {
        val word = if (on) "on" else "off"
        if (isDark() == on) return "Dark theme is already $word."
        val service = service()
        val from = front(service)
        try {
            ScriptedUi.start(settings("android.settings.DARK_THEME_SETTINGS"))
        } catch (e: android.content.ActivityNotFoundException) {
            ScriptedUi.start(settings(Settings.ACTION_DISPLAY_SETTINGS))
        }
        val labels = if (on) listOf("Dark theme", "Dark mode", "Use Dark theme", "Dark")
        else listOf("Dark theme", "Dark mode", "Use Dark theme", "Light")
        // The first tap may only open the theme page; the second one is the switch there.
        repeat(2) {
            val row = ScriptedUi.waitFor(OPEN_MS) {
                if (!onSettings(service)) null
                else ScriptedUi.items(service).firstOrNull { item -> labels.any { item.label.equals(it, true) } && item.node.isEnabled }
            } ?: throw ScriptedUi.Failed("The dark theme option was not found; display settings are open.")
            val beside = switches(service).firstOrNull { it.second in (row.bounds.top - 60)..(row.bounds.bottom + 60) }?.first
            service.clickNode(beside ?: row.node)
            if (ScriptedUi.waitFor(CHANGE_MS) { if (isDark() == on) true else null } != null) {
                goBack(service, from)
                return "Dark theme is $word."
            }
        }
        throw ScriptedUi.Failed("Dark theme did not turn $word; its settings page is open.")
    }

    // ── Screen ──

    private fun service() = BhavishyaAccessibilityService.getConnectedInstance(2_000)
        ?: throw ScriptedUi.Failed("Accessibility service is not running.")

    private fun settings(action: String) = Intent(action).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)

    private fun front(service: BhavishyaAccessibilityService) =
        service.getRootInActiveWindow()?.packageName?.toString().orEmpty()

    private fun onSettings(service: BhavishyaAccessibilityService) =
        front(service).let { it.contains("settings") || it == "com.android.systemui" }

    /** Leaves the settings page; if Back lands on the home screen instead, Bhavishya is brought back. */
    private fun goBack(service: BhavishyaAccessibilityService, from: String) {
        service.pressBack()
        if (from != app.packageName) return
        if (ScriptedUi.waitFor(700) { if (front(service) == from) true else null } != null) return
        app.packageManager.getLaunchIntentForPackage(from)?.let { ScriptedUi.start(it) }
    }

    /** Visible switches with the vertical centre of each. */
    private fun switches(service: BhavishyaAccessibilityService) = ScriptedUi.nodes(service) { it.isCheckable }
        .map { node -> node to android.graphics.Rect().also { node.getBoundsInScreen(it) }.centerY() }
}
