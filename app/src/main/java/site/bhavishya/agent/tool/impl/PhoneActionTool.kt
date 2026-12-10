// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.XLog
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale
import kotlin.math.pow

/** Phone functions done directly through Android, so no screen has to be navigated. */
class PhoneActionTool : BaseTool() {

    companion object {
        private const val TAG = "PhoneActionTool"
        private const val ACTIONS =
            "torch_on, torch_off, alarm, timer, calendar_event, dial, calculate, volume, " +
                "wifi_status, wifi_on, wifi_off, wifi_settings, bluetooth_on, bluetooth_off, bluetooth_settings, " +
                "dark_mode_on, dark_mode_off, take_photo"
    }

    override fun getName() = "phone_action"

    override fun getDisplayName() = "Phone action"

    override fun getDescriptionEN() =
        "Instant phone functions without touching the screen. ALWAYS use this instead of Settings, quick settings " +
            "or opening apps for: $ACTIONS. value: torch_on=optional seconds until it switches off by itself " +
            "(use this, not schedule_task); alarm=HH:mm (24h); timer=seconds; " +
            "calendar_event=title; take_photo=front (selfie) or back, takes the picture itself; dial=contact or number; calculate=expression like 18% of 2450; volume=0-100, up or down."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("action", "string", ACTIONS, true),
        ToolParameter("value", "string", "Input for the action, when it needs one", false),
        ToolParameter("start", "string", "calendar_event only: yyyy-MM-dd HH:mm", false),
        ToolParameter("label", "string", "Optional alarm or timer name", false),
        ToolParameter("repeat", "string", "alarm only: daily or weekdays", false)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val action = requireString(params, "action").trim().lowercase(Locale.ROOT)
        val value = optionalString(params, "value", "").trim()
        val label = optionalString(params, "label", "").trim()
        return try {
            when (action) {
                "torch_on" -> torchFor(value)
                "torch_off" -> {
                    SystemToggles.cancelTimedOff()
                    torch(false)
                }
                "wifi_status" -> ToolResult.success(SystemToggles.wifiStatus())
                "wifi_on" -> ToolResult.success(SystemToggles.setWifi(true))
                "wifi_off" -> ToolResult.success(SystemToggles.setWifi(false))
                "bluetooth_on" -> ToolResult.success(SystemToggles.setBluetooth(true))
                "bluetooth_off" -> ToolResult.success(SystemToggles.setBluetooth(false))
                "wifi_settings" -> open(Intent(Settings.ACTION_WIFI_SETTINGS), "Wi-Fi settings opened.")
                "bluetooth_settings" -> open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "Bluetooth settings opened.")
                "dark_mode_on" -> ToolResult.success(SystemToggles.setDark(true))
                "dark_mode_off" -> ToolResult.success(SystemToggles.setDark(false))
                "take_photo" -> takePhoto(value.lowercase(Locale.ROOT))
                "alarm" -> alarm(value, label, optionalString(params, "repeat", "").lowercase(Locale.ROOT))
                "timer" -> timer(value, label)
                "calendar_event" -> calendarEvent(value, optionalString(params, "start", "").trim())
                "dial" -> dial(value)
                "calculate" -> ToolResult.success("$value = ${calculate(value)}")
                "volume" -> volume(value.lowercase(Locale.ROOT))
                else -> ToolResult.error("action must be one of: $ACTIONS")
            }
        } catch (e: ScriptedUi.Failed) {
            ToolResult.error(e.message ?: "$action failed")
        } catch (e: android.content.ActivityNotFoundException) {
            XLog.w(TAG, "$action: no app handles it")
            ToolResult.error("No app on this phone can handle $action.")
        } catch (e: SecurityException) {
            XLog.w(TAG, "$action refused: ${e.javaClass.simpleName}")
            ToolResult.error("Android refused $action (missing permission).")
        }
    }

    private fun open(intent: Intent, done: String): ToolResult {
        ScriptedUi.start(intent)
        return ToolResult.success(done)
    }

    /**
     * Q171: Bhavishya's own camera screen (CameraX) — the lens is chosen, never switched by taps; 3-2-1 and the shot.
     * Session log: driving the camera app failed ("did not switch lens") and cost 6 AI rounds / 91k tokens.
     */
    private fun takePhoto(lens: String): ToolResult {
        val front = lens != "back" && lens != "rear"
        val side = if (front) "front" else "back"
        val app = site.bhavishya.agent.BhavishyaApplication.instance
        val shot = site.bhavishya.agent.ui.camera.PhotoActivity.capture({ ScriptedUi.start(it) }, app, front)
        val path = shot.path ?: return ToolResult.error("No photo was taken: ${shot.error ?: "unknown reason"}.")
        RecentImage.made(path)
        val kept = site.bhavishya.agent.ui.chat.ChatFiles.keep(path, site.bhavishya.agent.ui.chat.ChatFiles.Source.Made,
            app.getString(site.bhavishya.agent.R.string.files_note_camera))
        // Also in the phone's gallery, like any camera photo.
        runCatching { site.bhavishya.agent.ui.chat.ChatFiles.saveToGallery(app, listOfNotNull(kept ?: java.io.File(path))) }
        val finalPath = kept?.absolutePath ?: path
        return ToolResult.success("Photo taken with the $side camera. path=$finalPath — to describe it, look at this " +
            "file (it is attached as an image), not a screenshot.")
    }

    private fun torchFor(value: String): ToolResult {
        val seconds = if (value.isEmpty()) 0 else value.toIntOrNull()?.takeIf { it in 1..3_600 }
            ?: return ToolResult.error("For torch_on the value is the seconds until it switches off (1-3600).")
        SystemToggles.cancelTimedOff()
        val result = torch(true)
        if (seconds == 0 || !result.isSuccess) return result
        SystemToggles.offAfter(seconds) { torch(false) }
        return ToolResult.success("Torch is on and will switch off by itself in $seconds seconds.")
    }

    private fun torch(on: Boolean): ToolResult {
        val manager = BhavishyaApplication.instance.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return try {
            val camera = manager.cameraIdList.firstOrNull {
                val info = manager.getCameraCharacteristics(it)
                info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    info.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: return ToolResult.error("This phone has no flashlight.")
            manager.setTorchMode(camera, on)
            ToolResult.success("Torch is ${if (on) "on" else "off"}.")
        } catch (e: android.hardware.camera2.CameraAccessException) {
            XLog.w(TAG, "torch unavailable: reason=${e.reason}")
            ToolResult.error("The torch is not available while the camera is in use.")
        }
    }

    private fun alarm(value: String, label: String, repeat: String): ToolResult {
        val time = runCatching { LocalTime.parse(value.padStart(5, '0')) }.getOrNull()
            ?: return ToolResult.error("Give the alarm time as HH:mm (24-hour).")
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        val days = when (repeat) {
            "daily" -> (Calendar.SUNDAY..Calendar.SATURDAY).toList()
            "weekdays" -> (Calendar.MONDAY..Calendar.FRIDAY).toList()
            else -> emptyList()
        }
        if (days.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        return open(intent, "Alarm for $value sent to the clock app.")
    }

    private fun timer(value: String, label: String): ToolResult {
        val seconds = value.toIntOrNull()?.takeIf { it in 1..86_400 }
            ?: return ToolResult.error("Give the timer length in seconds (1-86400).")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return open(intent, "Timer for $seconds seconds sent to the clock app.")
    }

    private fun calendarEvent(title: String, start: String): ToolResult {
        if (title.isEmpty()) return ToolResult.error("Give the event title.")
        val begin = runCatching { LocalDateTime.parse(start, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull()
            ?: return ToolResult.error("Give start as yyyy-MM-dd HH:mm.")
        val millis = begin.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, millis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, millis + 3_600_000L)
        return open(intent, "Calendar event \"$title\" at $start is filled in; the user has to press Save.")
    }

    private fun dial(who: String): ToolResult {
        if (who.isEmpty()) return ToolResult.error("Give a contact name or number.")
        return when (val result = ContactResolver.resolveAsking(who)) {
            is ContactResolver.Result.Found -> open(
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(result.contact.number))),
                "Dialer opened for ${result.contact.name}; the user presses Call."
            )
            is ContactResolver.Result.Ambiguous ->
                ToolResult.error("Not sure which contact \"$who\" is: ${result.options.joinToString { it.name }}. Ask the user.")
            ContactResolver.Result.Missing ->
                ToolResult.error(if (ContactResolver.readable()) "No contact named \"$who\"." else ContactActions.NO_CONTACTS)
        }
    }

    private fun volume(value: String): ToolResult {
        val audio = BhavishyaApplication.instance.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val step = (max / 5).coerceAtLeast(1)
        val target = when (value) {
            "up" -> current + step
            "down" -> current - step
            else -> value.removeSuffix("%").toIntOrNull()?.takeIf { it in 0..100 }?.let { (it * max + 50) / 100 }
                ?: return ToolResult.error("Give volume as 0-100, up or down.")
        }.coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
        return ToolResult.success("Media volume is ${target * 100 / max}%.")
    }

    // ── Calculator ──

    private fun calculate(expression: String): String {
        val source = expression.lowercase(Locale.ROOT)
            .replace("of", "*").replace('×', '*').replace('÷', '/').replace('x', '*')
            .replace(",", "").replace("=", "").replace(Regex("\\s+"), "")
        if (source.isEmpty() || source.length > 200) throw ScriptedUi.Failed("Give a short arithmetic expression.")
        val result = Parser(source).parse()
        if (!result.isFinite()) throw ScriptedUi.Failed("The result is not a finite number.")
        return BigDecimal.valueOf(result).setScale(8, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    /** expression := term (+|- term)*, term := factor (*|/ factor)*, factor := -factor | primary (^ factor)? */
    private class Parser(private val s: String) {
        private var at = 0
        private var depth = 0
        private var percent = false

        fun parse(): Double = expression().also { if (at != s.length) bad() }

        private fun expression(): Double {
            var value = term()
            while (true) {
                val sign = when {
                    eat('+') -> 1
                    eat('-') -> -1
                    else -> return value
                }
                val next = term()
                // "100 + 10%" means ten percent of the 100, as on a phone calculator.
                value += sign * if (percent) value * next else next
            }
        }

        private fun term(): Double {
            percent = false
            var value = factor()
            while (true) {
                value = when {
                    eat('*') -> value * factor()
                    eat('/') -> value / factor()
                    else -> return value
                }
                percent = false
            }
        }

        private fun factor(): Double {
            if (++depth > 50) bad()
            val value = if (eat('-')) -factor() else {
                var base = primary()
                var isPercent = false
                while (eat('%')) {
                    base /= 100
                    isPercent = true
                }
                if (eat('^')) base.pow(factor()).also { percent = false } else base.also { percent = isPercent }
            }
            depth--
            return value
        }

        private fun primary(): Double {
            if (eat('(')) return expression().also { if (!eat(')')) bad() }
            val from = at
            while (at < s.length && (s[at].isDigit() || s[at] == '.')) at++
            return s.substring(from, at).toDoubleOrNull() ?: bad()
        }

        private fun eat(c: Char): Boolean = (at < s.length && s[at] == c).also { if (it) at++ }

        private fun bad(): Nothing = throw ScriptedUi.Failed("That is not an arithmetic expression I can read.")
    }
}
