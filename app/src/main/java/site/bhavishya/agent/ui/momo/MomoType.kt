// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.KVUtils

/**
 * Momo redesign type: Mukta for body (Latin + Devanagari, so Hindi and Hinglish look the same),
 * Baloo 2 for the mascot name and big friendly headings. Both SIL OFL 1.1, bundled in res/font.
 */
object MomoType {
    val Body = FontFamily(
        Font(R.font.mukta_regular, FontWeight.Normal),
        Font(R.font.mukta_medium, FontWeight.Medium),
        Font(R.font.mukta_semibold, FontWeight.SemiBold),
        Font(R.font.mukta_bold, FontWeight.Bold),
    )
    val Display = FontFamily(Font(R.font.baloo2_bold, FontWeight.Bold))

    /** The mascot's name. The user can rename it (onboarding, phase 4); "Momo" by default. */
    fun mascotName(): String =
        runCatching { KVUtils.getString("MOMO_NAME", "Momo") }.getOrDefault("Momo").ifBlank { "Momo" }
}
