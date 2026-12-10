// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import site.bhavishya.agent.R

/**
 * Things that happen while Momo works, for his 1–2 s reactions (Q204): in the app always, outside only while he
 * is big (Q208). Code anywhere calls [MomoEvents.emit]; nothing waits for the reaction and nothing blocks the chat.
 */
enum class MomoEvent(
    val react: MomoReact,
    @DrawableRes val badge: Int?,
    @StringRes val line: Int?,
    val sound: MomoSound?,
) {
    /** A file or photo was attached: he leans in. */
    Attached(MomoReact.Sniff, R.drawable.ph_magnifying_glass, R.string.momo_ev_attached, null),
    /** A photo was taken: wink and a flash. */
    PhotoTaken(MomoReact.Wink, R.drawable.ph_camera, null, null),
    /** Music started: he nods along. */
    MusicPlaying(MomoReact.Happy, R.drawable.ph_music_notes, null, null),
    /** An ad was skipped: a little kick. */
    AdSkipped(MomoReact.Happy, R.drawable.ph_footprints, null, MomoSound.Bonk),
    /** A question about money: he holds up his shield. */
    MoneyAsked(MomoReact.None, R.drawable.ph_shield_check, null, null),
    /** A standing rule was saved: he notes it in his little diary. */
    RuleSaved(MomoReact.Wink, R.drawable.ph_note_pencil, R.string.momo_ev_rule, null),
    /** An OTP was filled: "shh". */
    OtpFilled(MomoReact.Wink, R.drawable.ph_lock, R.string.momo_ev_otp, null),
    /** Task done: ding and joy. */
    Done(MomoReact.Happy, null, null, MomoSound.Ding),
    /** Task failed: a sniff. */
    Error(MomoReact.Sniff, null, null, MomoSound.Error),
}

object MomoEvents {
    private val flow = MutableSharedFlow<MomoEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<MomoEvent> get() = flow

    /** From any thread; dropped when nobody is listening. */
    fun emit(e: MomoEvent) {
        flow.tryEmit(e)
        runCatching { MomoOverlay.reactTo(e) }
    }

    /** Calm (Q206): small reactions, no sounds; Normal and Playful get everything. */
    internal val calm: Boolean get() = runCatching { MomoPrefs.level == MomoLevel.Calm }.getOrDefault(false)
}
