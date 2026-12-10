// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

/**
 * Every number that decides how Momo behaves, in one place. Change a number here and it changes
 * everywhere: the chat screen, the overlay and the mood preview.
 */
object MomoTuning {
    // Heat: seconds since the last progress (not since the start).
    val thinkingHeat = intArrayOf(6, 12, 20)   // chat reply: sweat · steam · red
    val workingHeat = intArrayOf(12, 20, 35)   // task step: sweat · steam · red

    // Bubbles
    const val BUBBLE_MS = 3000L
    const val BUBBLE_GAP_MS = 5000L
    const val TOUCH_BUBBLE_MS = 1800L
    const val BUBBLE_MAX_WORDS = 6

    // Touch
    const val HOLD_FOR_PET_MS = 350L
    /** Overlay Momo: hold this long for the menu (Stop · Open chat · Hide) and the ×. */
    const val HOLD_FOR_MENU_MS = 450L
    const val MOVE_SLOP_DP = 10f
    const val DIZZY_TAPS = 5
    const val DIZZY_WINDOW_MS = 2200L
    const val GIGGLE_REVERSALS = 2
    /** One giggle is short, and he needs a breath before the next one (it used to go on and on). */
    const val GIGGLE_MS = 600L
    const val GIGGLE_COOLDOWN_MS = 2_500L

    // Throwing
    const val THROW_SPEED_DP = 650f
    const val GRAVITY_DP = 2600f
    const val WALL_BOUNCE = 0.55f
    const val FLOOR_BOUNCE = 0.32f
    const val ANGRY_IMPACT_DP = 2200f
    const val ANGRY_MS = 1500L
    const val BACK_TURNED_MS = 3000L
    const val SULK_THROWS = 3
    const val SULK_WINDOW_MS = 60_000L
    const val SULK_MS = 20_000L

    // Ideas and idling
    const val IDLE_BEFORE_IDEA_MS = 8_000L
    const val IDEAS_PER_DAY_NORMAL = 2
    const val IDEAS_PER_DAY_PLAYFUL = 3
    const val IDEA_SNOOZE_MS = 24 * 60 * 60 * 1000L
    const val SLEEP_AFTER_MS = 120_000L

    // Overlay Momo during a task
    const val OVERLAY_DP = 84
    const val OVERLAY_CALM_DP = 56
    const val OVERLAY_NEAR_MS = 5_000L
    const val OVERLAY_NEAR_SCALE = 1.5f        // how much bigger he gets when he comes closer
    const val OVERLAY_MOVE_MS = 280L           // corner ⇄ near, and the slide after a drag
    const val OVERLAY_END_MS = 1_500L          // v4 (Q121): with nothing to show he tucks in sooner
    const val OVERLAY_FRAME_MS = 33L           // ~30 fps
    const val OVERLAY_EDGE_DP = 10             // gap from the screen side
    const val OVERLAY_BOTTOM_DP = 96           // bottom spots sit this far above the nav bar
    const val OVERLAY_REST_SCALE = 0.34f       // (v3) resting Momo; v4 tucks him instead
    const val OVERLAY_TUCK_SCALE = 0.62f       // v4 (Q120/Q138): tucked at the edge like the accessibility button
    const val OVERLAY_SHELF_FRAC = 0.74f       // his "shelf" (bottom of Momo) at ~74% of the screen; centre ≈ 70%
    const val WALK_DP_PER_S = 38f              // resting walk / climb speed
    const val DROP_ZONE_FRAC = 0.2f            // the bottom strip you drop him on
    const val OVERLAY_FUN_AFTER_MS = 15_000L   // first fun line (Normal and Playful)
    const val OVERLAY_FUN2_AFTER_MS = 28_000L  // second fun line (Playful only)
    const val OVERLAY_HINT_AFTER_MS = 4_000L   // the one-time "tap me" hint
    const val PROGRESS_FRESH_MS = 4_000L       // a progress line older than this is skipped
    const val PHEW_MS = 1_200L                 // relief puff when a slow step moves on

    // Sounds: a small random pitch change so repeats don't sound robotic
    const val PITCH_JITTER = 0.05f
    const val SOUND_VOLUME = 0.6f
}
