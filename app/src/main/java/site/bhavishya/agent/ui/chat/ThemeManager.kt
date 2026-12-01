// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.chat

import android.graphics.Color
import site.bhavishya.agent.utils.KVUtils

/**
 * Runtime theme color provider.
 * Reads saved theme ID from KVUtils and returns the appropriate colors.
 */
object ThemeManager {

    data class ChatColors(
        val bg: Int,
        val toolbarBg: Int,
        val userBubble: Int,
        val userText: Int,
        val aiBubble: Int,
        val aiBubbleBorder: Int,
        val aiText: Int,
        val avatarBg: Int,
        val inputBorder: Int,
        val sendColor: Int,
        val toolOk: Int,
        val toolDefault: Int,
        val divider: Int,
        // Additional colors for general UI
        val textPrimary: Int,
        val textSecondary: Int,
        val cardBg: Int,
        val accent: Int,
        val textOnAccent: Int
    )

    private val themes = mapOf(
        // Bhavishya Noir — the brand theme. Colours sampled from the logo:
        // champagne gold #D4B254 (light #EBD28A, deep #9C8448) on warm black, cream text.
        "ember_dark" to ChatColors(
            bg = Color.parseColor("#0B0906"), toolbarBg = Color.parseColor("#14100A"),
            userBubble = Color.parseColor("#D4B254"), userText = Color.parseColor("#15110A"),
            aiBubble = Color.parseColor("#1A150D"), aiBubbleBorder = Color.parseColor("#2C2416"),
            aiText = Color.parseColor("#EDE6D3"), avatarBg = Color.parseColor("#D4B254"),
            inputBorder = Color.parseColor("#2C2416"), sendColor = Color.parseColor("#D4B254"),
            toolOk = Color.parseColor("#D4B254"), toolDefault = Color.parseColor("#6E634C"),
            divider = Color.parseColor("#201A10"),
            textPrimary = Color.parseColor("#F4F0E4"), textSecondary = Color.parseColor("#B5AA90"),
            cardBg = Color.parseColor("#1A150D"), accent = Color.parseColor("#D4B254"),
            textOnAccent = Color.parseColor("#15110A")
        ),
        "abyss_dark" to ChatColors(
            bg = Color.parseColor("#0C111B"), toolbarBg = Color.parseColor("#151D2E"),
            userBubble = Color.parseColor("#2563EB"), userText = Color.parseColor("#F0F5FF"),
            aiBubble = Color.parseColor("#1E2D45"), aiBubbleBorder = Color.parseColor("#2A3D5A"),
            aiText = Color.parseColor("#D0DAE8"), avatarBg = Color.parseColor("#1D4ED8"),
            inputBorder = Color.parseColor("#1E293B"), sendColor = Color.parseColor("#60A5FA"),
            toolOk = Color.parseColor("#38BDF8"), toolDefault = Color.parseColor("#475569"),
            divider = Color.parseColor("#1A2234"),
            textPrimary = Color.parseColor("#F0F5FF"), textSecondary = Color.parseColor("#94A3B8"),
            cardBg = Color.parseColor("#1E2D45"), accent = Color.parseColor("#60A5FA"),
            textOnAccent = Color.parseColor("#0C111B")
        ),
        "moss_dark" to ChatColors(
            bg = Color.parseColor("#0F1410"), toolbarBg = Color.parseColor("#161E16"),
            userBubble = Color.parseColor("#2D7A4F"), userText = Color.parseColor("#EEF7F0"),
            aiBubble = Color.parseColor("#243524"), aiBubbleBorder = Color.parseColor("#334833"),
            aiText = Color.parseColor("#D0E0D0"), avatarBg = Color.parseColor("#2D7A4F"),
            inputBorder = Color.parseColor("#233023"), sendColor = Color.parseColor("#6EE7A0"),
            toolOk = Color.parseColor("#4ADE80"), toolDefault = Color.parseColor("#4A6350"),
            divider = Color.parseColor("#1C261C"),
            textPrimary = Color.parseColor("#EEF7F0"), textSecondary = Color.parseColor("#8CB898"),
            cardBg = Color.parseColor("#243524"), accent = Color.parseColor("#6EE7A0"),
            textOnAccent = Color.parseColor("#0F1410")
        ),
        "onyx_dark" to ChatColors(
            bg = Color.parseColor("#111111"), toolbarBg = Color.parseColor("#1A1A1A"),
            userBubble = Color.parseColor("#444444"), userText = Color.parseColor("#F0F0F0"),
            aiBubble = Color.parseColor("#2C2C2C"), aiBubbleBorder = Color.parseColor("#404040"),
            aiText = Color.parseColor("#DDDDDD"), avatarBg = Color.parseColor("#444444"),
            inputBorder = Color.parseColor("#2A2A2A"), sendColor = Color.parseColor("#999999"),
            toolOk = Color.parseColor("#A3A3A3"), toolDefault = Color.parseColor("#555555"),
            divider = Color.parseColor("#222222"),
            textPrimary = Color.parseColor("#F0F0F0"), textSecondary = Color.parseColor("#999999"),
            cardBg = Color.parseColor("#2C2C2C"), accent = Color.parseColor("#CCCCCC"),
            textOnAccent = Color.parseColor("#111111")
        ),
        // Bhavishya Ivory — light version of the brand: cream paper, black + deep gold.
        "ember_light" to ChatColors(
            bg = Color.parseColor("#F7F3E8"), toolbarBg = Color.parseColor("#EFE7D3"),
            userBubble = Color.parseColor("#1A150D"), userText = Color.parseColor("#F4E7C2"),
            aiBubble = Color.parseColor("#FFFDF6"), aiBubbleBorder = Color.parseColor("#E2D6B8"),
            aiText = Color.parseColor("#2A2316"), avatarBg = Color.parseColor("#9C7A2E"),
            inputBorder = Color.parseColor("#DCCFAE"), sendColor = Color.parseColor("#9C7A2E"),
            toolOk = Color.parseColor("#9C7A2E"), toolDefault = Color.parseColor("#B8AA88"),
            divider = Color.parseColor("#E5DBC2"),
            textPrimary = Color.parseColor("#1E1810"), textSecondary = Color.parseColor("#6B5E44"),
            cardBg = Color.parseColor("#FFFDF6"), accent = Color.parseColor("#9C7A2E"),
            textOnAccent = Color.parseColor("#FFFFFF")
        ),
        "abyss_light" to ChatColors(
            bg = Color.parseColor("#E8EDF4"), toolbarBg = Color.parseColor("#DDE4EE"),
            userBubble = Color.parseColor("#2563EB"), userText = Color.parseColor("#FFFFFF"),
            aiBubble = Color.parseColor("#D5DFEE"), aiBubbleBorder = Color.parseColor("#B0C0D8"),
            aiText = Color.parseColor("#334155"), avatarBg = Color.parseColor("#2563EB"),
            inputBorder = Color.parseColor("#C8D4E4"), sendColor = Color.parseColor("#2563EB"),
            toolOk = Color.parseColor("#2563EB"), toolDefault = Color.parseColor("#94A3B8"),
            divider = Color.parseColor("#C8D4E4"),
            textPrimary = Color.parseColor("#334155"), textSecondary = Color.parseColor("#64748B"),
            cardBg = Color.parseColor("#FFFFFF"), accent = Color.parseColor("#2563EB"),
            textOnAccent = Color.parseColor("#FFFFFF")
        ),
        "moss_light" to ChatColors(
            bg = Color.parseColor("#E4EFE4"), toolbarBg = Color.parseColor("#D8E8D8"),
            userBubble = Color.parseColor("#2D7A4F"), userText = Color.parseColor("#FFFFFF"),
            aiBubble = Color.parseColor("#D0E8D0"), aiBubbleBorder = Color.parseColor("#A8C8A8"),
            aiText = Color.parseColor("#2A4A2A"), avatarBg = Color.parseColor("#2D7A4F"),
            inputBorder = Color.parseColor("#B8D0B8"), sendColor = Color.parseColor("#2D7A4F"),
            toolOk = Color.parseColor("#2D7A4F"), toolDefault = Color.parseColor("#8CB898"),
            divider = Color.parseColor("#C0D8C0"),
            textPrimary = Color.parseColor("#2A4A2A"), textSecondary = Color.parseColor("#4A6350"),
            cardBg = Color.parseColor("#FFFFFF"), accent = Color.parseColor("#2D7A4F"),
            textOnAccent = Color.parseColor("#FFFFFF")
        ),
        "onyx_light" to ChatColors(
            bg = Color.parseColor("#E8E8E8"), toolbarBg = Color.parseColor("#DEDEDE"),
            userBubble = Color.parseColor("#444444"), userText = Color.parseColor("#F5F5F5"),
            aiBubble = Color.parseColor("#D8D8D8"), aiBubbleBorder = Color.parseColor("#BBBBBB"),
            aiText = Color.parseColor("#2A2A2A"), avatarBg = Color.parseColor("#444444"),
            inputBorder = Color.parseColor("#CCCCCC"), sendColor = Color.parseColor("#555555"),
            toolOk = Color.parseColor("#666666"), toolDefault = Color.parseColor("#BBBBBB"),
            divider = Color.parseColor("#CCCCCC"),
            textPrimary = Color.parseColor("#2A2A2A"), textSecondary = Color.parseColor("#666666"),
            cardBg = Color.parseColor("#FFFFFF"), accent = Color.parseColor("#444444"),
            textOnAccent = Color.parseColor("#FFFFFF")
        )
    )

    /**
     * Every screen uses the Bhavishya brand theme. Old saved choices (abyss/moss/onyx) map to
     * the brand theme of the same brightness so the app never shows off-brand colours.
     */
    private fun brandId(): String =
        if (KVUtils.getString("THEME_ID", "ember_dark").endsWith("_light")) "ember_light" else "ember_dark"

    fun getColors(): ChatColors = themes[brandId()]!!

    fun ChatColors.toComposeColors(): BhavishyaColors {
        val dark = isDark()
        return BhavishyaColors(
            background = androidx.compose.ui.graphics.Color(bg),
            surface = androidx.compose.ui.graphics.Color(toolbarBg),
            userBubble = androidx.compose.ui.graphics.Color(userBubble),
            userText = androidx.compose.ui.graphics.Color(userText),
            aiBubble = androidx.compose.ui.graphics.Color(aiBubble),
            aiBubbleBorder = androidx.compose.ui.graphics.Color(aiBubbleBorder),
            aiText = androidx.compose.ui.graphics.Color(aiText),
            avatar = androidx.compose.ui.graphics.Color(avatarBg),
            accent = androidx.compose.ui.graphics.Color(sendColor),
            // Cream / warm-taupe text from the brand palette (never cool greys).
            textPrimary = androidx.compose.ui.graphics.Color(textPrimary),
            textSecondary = androidx.compose.ui.graphics.Color(textSecondary),
            textTertiary = if (dark) androidx.compose.ui.graphics.Color(0xFF7D725C.toInt())
                           else androidx.compose.ui.graphics.Color(0xFFA39472.toInt()),
            divider = androidx.compose.ui.graphics.Color(divider),
            inputBorder = androidx.compose.ui.graphics.Color(inputBorder),
        )
    }

    fun isDark(): Boolean = brandId() == "ember_dark"

    /**
     * Get colors optimized for floating overlay UI.
     * Uses toolbar background and accent colors.
     */
    data class FloatingColors(
        val background: Int,
        val accent: Int,
        val text: Int
    )

    fun getFloatingColors(): FloatingColors {
        val base = getColors()
        return FloatingColors(
            background = base.toolbarBg,
            accent = base.sendColor,
            text = if (isDark()) base.aiText else base.userText
        )
    }
}
