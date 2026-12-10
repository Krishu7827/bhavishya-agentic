// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.XLog
import java.util.Calendar
import kotlin.random.Random

/**
 * Momo's sounds (v2): Bhavishya's own, made in code by tools/sounds/momo_voice.py — a squishy
 * dough body plus a tiny voice that only says "mo". Each sound has 3 versions, picked at random,
 * plus a small pitch wobble, so the same chirp never gets old.
 *
 * Rules
 *  - Inside the app ([play]): the "Sounds" switch, and never on silent/vibrate.
 *  - Over other apps ([playOver]): only real events (touch, ask, done, error, guard, auto-reply
 *    sent/failed, urgent alarm), quieter, and never on silent/vibrate, during a call, while other
 *    audio plays, or in Do Not Disturb. Quiet nights (setting, off by default): only the alarm.
 */
enum class MomoSound(vararg val res: Int) {
    // Touch and body
    Pop(R.raw.momo_pop, R.raw.momo_pop_2, R.raw.momo_pop_3),
    Tick(R.raw.momo_tick, R.raw.momo_tick_2, R.raw.momo_tick_3),
    Bonk(R.raw.momo_bonk, R.raw.momo_bonk_2, R.raw.momo_bonk_3),
    Thud(R.raw.momo_thud, R.raw.momo_thud_2, R.raw.momo_thud_3),
    Whoosh(R.raw.momo_whoosh, R.raw.momo_whoosh_2, R.raw.momo_whoosh_3),
    // Interface
    Ding(R.raw.momo_ding, R.raw.momo_ding_2, R.raw.momo_ding_3),
    Ting(R.raw.momo_ting, R.raw.momo_ting_2, R.raw.momo_ting_3),
    SheetOpen(R.raw.momo_sheet_open, R.raw.momo_sheet_open_2, R.raw.momo_sheet_open_3),
    SheetClose(R.raw.momo_sheet_close, R.raw.momo_sheet_close_2, R.raw.momo_sheet_close_3),
    Toggle(R.raw.momo_toggle, R.raw.momo_toggle_2, R.raw.momo_toggle_3),
    // Voice: feelings
    Giggle(R.raw.momo_giggle, R.raw.momo_giggle_2, R.raw.momo_giggle_3),
    Purr(R.raw.momo_purr, R.raw.momo_purr_2, R.raw.momo_purr_3),
    Coo(R.raw.momo_coo, R.raw.momo_coo_2, R.raw.momo_coo_3),
    Hello(R.raw.momo_hello, R.raw.momo_hello_2, R.raw.momo_hello_3),
    Grumble(R.raw.momo_grumble, R.raw.momo_grumble_2, R.raw.momo_grumble_3),
    Hmph(R.raw.momo_hmph, R.raw.momo_hmph_2, R.raw.momo_hmph_3),
    Ugh(R.raw.momo_ugh, R.raw.momo_ugh_2, R.raw.momo_ugh_3),
    Dizzy(R.raw.momo_dizzy, R.raw.momo_dizzy_2, R.raw.momo_dizzy_3),
    Sniff(R.raw.momo_sniff, R.raw.momo_sniff_2, R.raw.momo_sniff_3),
    Phew(R.raw.momo_phew, R.raw.momo_phew_2, R.raw.momo_phew_3),
    // Voice: task events
    ListenOn(R.raw.momo_listen_on, R.raw.momo_listen_on_2, R.raw.momo_listen_on_3),
    ListenOff(R.raw.momo_listen_off, R.raw.momo_listen_off_2, R.raw.momo_listen_off_3),
    Think(R.raw.momo_think, R.raw.momo_think_2, R.raw.momo_think_3),
    Hum(R.raw.momo_hum, R.raw.momo_hum_2, R.raw.momo_hum_3),
    Ask(R.raw.momo_ask, R.raw.momo_ask_2, R.raw.momo_ask_3),
    Done(R.raw.momo_done, R.raw.momo_done_2, R.raw.momo_done_3),
    Error(R.raw.momo_error, R.raw.momo_error_2, R.raw.momo_error_3),
    Guard(R.raw.momo_guard, R.raw.momo_guard_2, R.raw.momo_guard_3),
    Hiss(R.raw.momo_hiss, R.raw.momo_hiss_2, R.raw.momo_hiss_3),
    // Sleep and quirks
    Yawn(R.raw.momo_yawn, R.raw.momo_yawn_2, R.raw.momo_yawn_3),
    Snore(R.raw.momo_snore, R.raw.momo_snore_2, R.raw.momo_snore_3),
    Mumble(R.raw.momo_mumble, R.raw.momo_mumble_2, R.raw.momo_mumble_3),
    Stretch(R.raw.momo_stretch, R.raw.momo_stretch_2, R.raw.momo_stretch_3),
    Hiccup(R.raw.momo_hiccup, R.raw.momo_hiccup_2, R.raw.momo_hiccup_3),
    Sneeze(R.raw.momo_sneeze, R.raw.momo_sneeze_2, R.raw.momo_sneeze_3),
    Burp(R.raw.momo_burp, R.raw.momo_burp_2, R.raw.momo_burp_3),
    // Auto-reply
    Sent(R.raw.momo_sent, R.raw.momo_sent_2, R.raw.momo_sent_3),
    UhOh(R.raw.momo_uhoh, R.raw.momo_uhoh_2, R.raw.momo_uhoh_3),
    Alarm(R.raw.momo_alarm, R.raw.momo_alarm_2, R.raw.momo_alarm_3),
    // The glass drop (tools/sounds/momo_fx.py)
    Splash(R.raw.momo_splash, R.raw.momo_splash_2, R.raw.momo_splash_3),
    Bubbles(R.raw.momo_bubbles, R.raw.momo_bubbles_2, R.raw.momo_bubbles_3),
    Boing(R.raw.momo_boing, R.raw.momo_boing_2, R.raw.momo_boing_3),
}

object MomoSounds {
    private const val TAG = "MomoSounds"
    /** Over other apps Momo is a guest: this much quieter than inside the app. */
    private const val OVER_APPS_VOLUME = 0.55f
    /** Only these may play over other apps (spec §5). */
    private val OVER_APPS = setOf(
        MomoSound.Pop, MomoSound.Giggle, MomoSound.Purr, MomoSound.Whoosh, MomoSound.Bonk, MomoSound.Thud,
        MomoSound.ListenOn, MomoSound.ListenOff, MomoSound.Ask, MomoSound.Done, MomoSound.Error, MomoSound.Guard,
        MomoSound.Sent, MomoSound.UhOh, MomoSound.Alarm,
        MomoSound.Hiccup, MomoSound.Sneeze, MomoSound.Yawn, MomoSound.Burp,
        MomoSound.Splash, MomoSound.Bubbles, MomoSound.Boing,
    )

    private var pool: SoundPool? = null
    private val ids = HashMap<Int, Int>()
    private var audio: AudioManager? = null
    private var notif: NotificationManager? = null
    private val lastPlayed = HashMap<MomoSound, Long>()

    fun init(context: Context) {
        if (pool != null) return
        val app = context.applicationContext
        audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        notif = app.getSystemService(NotificationManager::class.java)
        pool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        MomoSound.entries.forEach { s -> s.res.forEach { r -> ids[r] = pool!!.load(app, r, 1) } }
    }

    private fun ringerNormal(): Boolean = audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL

    private fun allowed(): Boolean {
        if (!MomoPrefs.on(MomoPrefs.Switch.Sounds)) return false
        return ringerNormal()
    }

    /** Inside the app. */
    fun play(sound: MomoSound, jitter: Boolean = true) {
        if (!allowed()) return
        emit(sound, MomoTuning.SOUND_VOLUME, jitter)
    }

    /** Over other apps: only real events, quieter, and only when nothing says "be quiet". */
    fun playOver(sound: MomoSound) {
        if (sound !in OVER_APPS) return
        val why = overAppsBlock(sound)
        if (why != null) {
            XLog.d(TAG, "over-apps $sound muted: $why")
            return
        }
        emit(sound, MomoTuning.SOUND_VOLUME * OVER_APPS_VOLUME, jitter = true)
    }

    private fun overAppsBlock(sound: MomoSound): String? {
        val a = audio ?: return "not ready"
        if (!MomoPrefs.on(MomoPrefs.Switch.Sounds)) return "sounds switch off"
        if (!ringerNormal()) return "silent/vibrate"
        if (a.mode == AudioManager.MODE_IN_CALL || a.mode == AudioManager.MODE_IN_COMMUNICATION || a.mode == AudioManager.MODE_RINGTONE) return "call"
        if (a.isMusicActive) return "other audio playing"
        val filter = notif?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        if (filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) return "do not disturb"
        if (MomoPrefs.quietNights && sound != MomoSound.Alarm) {
            val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (h >= 23 || h < 7) return "quiet night"
        }
        return null
    }

    private fun emit(sound: MomoSound, volume: Float, jitter: Boolean) {
        val p = pool ?: return
        val res = sound.res.random()
        val id = ids[res] ?: return
        val now = System.currentTimeMillis()
        if (now - (lastPlayed[sound] ?: 0L) < 60) return
        lastPlayed[sound] = now
        val rate = if (jitter) 1f + (Random.nextFloat() * 2f - 1f) * MomoTuning.PITCH_JITTER else 1f
        p.play(id, volume, volume, 1, 0, rate)
    }
}
