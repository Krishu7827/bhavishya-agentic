// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import site.bhavishya.agent.utils.KVUtils

/** How lively Momo is: one control instead of four switches (the switches stay under "Customize"). */
enum class MomoLevel(val id: String) { Calm("calm"), Normal("normal"), Playful("playful") }

/** Where Momo sits on top of other apps while a task runs. */
enum class MomoZone(val id: String) { BottomRight("br"), BottomLeft("bl"), MiddleRight("mr"), MiddleLeft("ml"), Custom("custom") }

object MomoPrefs {
    private const val K_LEVEL = "MOMO_LEVEL"
    private const val K_CUSTOM = "MOMO_CUSTOM"
    private const val K_SW = "MOMO_SW_"
    private const val K_ZONE = "MOMO_ZONE"
    private const val K_ZONE_X = "MOMO_ZONE_X"
    private const val K_ZONE_Y = "MOMO_ZONE_Y"
    private const val K_IDEAS_DAY = "MOMO_IDEAS_DAY"
    private const val K_IDEAS_COUNT = "MOMO_IDEAS_COUNT"
    private const val K_LAST_IDEA = "MOMO_LAST_IDEA_AT"
    private const val K_SNOOZE = "MOMO_IDEA_SNOOZE_"
    private const val K_TRICK = "MOMO_TRICK_DONE_"

    enum class Switch { Bubbles, Fun, Sounds, Ideas }

    var level: MomoLevel
        get() = KVUtils.getString(K_LEVEL, MomoLevel.Normal.id).let { v -> MomoLevel.entries.firstOrNull { it.id == v } } ?: MomoLevel.Normal
        set(v) { KVUtils.putString(K_LEVEL, v.id); KVUtils.putBoolean(K_CUSTOM, false) }

    val isCustom: Boolean get() = KVUtils.getBoolean(K_CUSTOM, false)

    private fun fromLevel(sw: Switch, l: MomoLevel): Boolean = when (l) {
        MomoLevel.Calm -> false
        MomoLevel.Normal, MomoLevel.Playful -> true
    }

    fun on(sw: Switch): Boolean =
        if (isCustom) KVUtils.getBoolean(K_SW + sw.name, fromLevel(sw, level)) else fromLevel(sw, level)

    /** Turning one switch makes the settings "custom", starting from what the level gave. */
    fun set(sw: Switch, value: Boolean) {
        if (!isCustom) Switch.entries.forEach { KVUtils.putBoolean(K_SW + it.name, fromLevel(it, level)) }
        KVUtils.putBoolean(K_CUSTOM, true)
        KVUtils.putBoolean(K_SW + sw.name, value)
    }

    val ideasPerDay: Int
        get() = if (level == MomoLevel.Playful) MomoTuning.IDEAS_PER_DAY_PLAYFUL else MomoTuning.IDEAS_PER_DAY_NORMAL

    private fun today(): String = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())

    val ideasShownToday: Int
        get() = if (KVUtils.getString(K_IDEAS_DAY, "") == today()) KVUtils.getInt(K_IDEAS_COUNT, 0) else 0

    fun noteIdeaShown() {
        val n = ideasShownToday + 1
        KVUtils.putString(K_IDEAS_DAY, today()); KVUtils.putInt(K_IDEAS_COUNT, n)
        KVUtils.putLong(K_LAST_IDEA, System.currentTimeMillis())
    }

    /**
     * Q205/Q206, inside the app: more than [ideasPerDay] ideas a day are fine, but at least 10 minutes apart;
     * Calm keeps it to one a day. (Outside the app the old limits stay.)
     */
    fun inAppIdeaDue(): Boolean =
        if (level == MomoLevel.Calm) ideasShownToday < 1
        else System.currentTimeMillis() - KVUtils.getLong(K_LAST_IDEA, 0L) >= 10 * 60_000L

    fun snooze(ideaId: String) = KVUtils.putLong(K_SNOOZE + ideaId, System.currentTimeMillis())
    fun isSnoozed(ideaId: String): Boolean =
        System.currentTimeMillis() - KVUtils.getLong(K_SNOOZE + ideaId, 0L) < MomoTuning.IDEA_SNOOZE_MS

    fun trickDone(id: String): Boolean = KVUtils.getBoolean(K_TRICK + id, false)
    fun markTrick(id: String) = KVUtils.putBoolean(K_TRICK + id, true)

    /** Quiet nights (11 PM–7 AM): no sounds over other apps except the urgent alarm. Off by default. */
    var quietNights: Boolean
        get() = KVUtils.getBoolean("momo_quiet_nights", false)
        set(v) { KVUtils.putBoolean("momo_quiet_nights", v) }

    var zone: MomoZone
        get() = KVUtils.getString(K_ZONE, MomoZone.BottomRight.id).let { v -> MomoZone.entries.firstOrNull { it.id == v } } ?: MomoZone.BottomRight
        set(v) { KVUtils.putString(K_ZONE, v.id) }

    /** A spot the user dragged Momo to (fractions of the screen, 0..1). */
    fun setCustomSpot(fx: Float, fy: Float) {
        KVUtils.putFloat(K_ZONE_X, fx.coerceIn(0f, 1f)); KVUtils.putFloat(K_ZONE_Y, fy.coerceIn(0f, 1f))
        zone = MomoZone.Custom
    }

    fun customSpot(): Pair<Float, Float> = KVUtils.getFloat(K_ZONE_X, 1f) to KVUtils.getFloat(K_ZONE_Y, 0.8f)
}
