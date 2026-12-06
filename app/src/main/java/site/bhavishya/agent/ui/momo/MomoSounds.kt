// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import site.bhavishya.agent.R
import kotlin.random.Random

/**
 * Momo's sounds: one map, one player. Interface sounds are Kenney's "Interface Sounds" (CC0).
 * Voice sounds (giggle, purr, grumble…) are Bhavishya's own, made in code (tools/sounds/momo_sounds.py).
 * To swap any sound, drop a new file in res/raw with the same name; a null entry stays silent.
 *
 * Rules: only inside the app (never from the overlay), never when the phone is on silent or
 * vibrate, and only when the "Sounds" switch (or the level) allows it.
 */
enum class MomoSound(val res: Int?) {
    Pop(R.raw.momo_pop), Tick(R.raw.momo_tick), Bonk(R.raw.momo_bonk), Thud(R.raw.momo_thud),
    Whoosh(R.raw.momo_whoosh), Ding(R.raw.momo_ding), Ting(R.raw.momo_ting), Phew(R.raw.momo_phew),
    Error(R.raw.momo_error), Ask(R.raw.momo_ask), SheetOpen(R.raw.momo_sheet_open),
    SheetClose(R.raw.momo_sheet_close), Toggle(R.raw.momo_toggle), Hiss(R.raw.momo_hiss),
    // Voice
    Giggle(R.raw.momo_giggle), Purr(R.raw.momo_purr), Coo(R.raw.momo_coo), Hello(R.raw.momo_hello),
    Grumble(R.raw.momo_grumble), Hmph(R.raw.momo_hmph), Dizzy(R.raw.momo_dizzy), Sniff(R.raw.momo_sniff),
}

object MomoSounds {
    private var pool: SoundPool? = null
    private val ids = HashMap<MomoSound, Int>()
    private var audio: AudioManager? = null
    private val lastPlayed = HashMap<MomoSound, Long>()

    fun init(context: Context) {
        if (pool != null) return
        val app = context.applicationContext
        audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        pool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        MomoSound.entries.forEach { s -> s.res?.let { ids[s] = pool!!.load(app, it, 1) } }
    }

    private fun allowed(): Boolean {
        if (!MomoPrefs.on(MomoPrefs.Switch.Sounds)) return false
        return audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL
    }

    fun play(sound: MomoSound, jitter: Boolean = true) {
        val p = pool ?: return
        val id = ids[sound] ?: return
        if (!allowed()) return
        val now = System.currentTimeMillis()
        if (now - (lastPlayed[sound] ?: 0L) < 60) return
        lastPlayed[sound] = now
        val rate = if (jitter) 1f + (Random.nextFloat() * 2f - 1f) * MomoTuning.PITCH_JITTER else 1f
        val v = MomoTuning.SOUND_VOLUME
        p.play(id, v, v, 1, 0, rate)
    }
}
