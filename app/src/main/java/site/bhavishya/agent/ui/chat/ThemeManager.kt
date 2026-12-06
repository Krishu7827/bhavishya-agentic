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
        val textOnAccent: Int,
        // Momo redesign (v0.8): extra surfaces for cards, chips and the header wash.
        val surface2: Int = Color.parseColor("#231C11"),
        val accentSoft: Int = Color.parseColor("#2A2112"),
        val accent2: Int = Color.parseColor("#221B10"),
        val accent2Ink: Int = Color.parseColor("#E2AD5E"),
        val headerTop: Int = Color.parseColor("#1A140C"),
        val textTertiary: Int = Color.parseColor("#7D725C"),
    )

    private val themes = mapOf(
        // ── Momo redesign themes (v0.8). Sunrise is the default for everyone. ──
        // Sunrise / Bhor: cream morning, coral primary, soft lavender secondary, plum ink.
        "sunrise_light" to ChatColors(
            bg = Color.parseColor("#FFF8F2"), toolbarBg = Color.parseColor("#FFF1E8"),
            userBubble = Color.parseColor("#FFE3D7"), userText = Color.parseColor("#2B1B2E"),
            aiBubble = Color.parseColor("#FFFFFF"), aiBubbleBorder = Color.parseColor("#F2E1D6"),
            aiText = Color.parseColor("#2B1B2E"), avatarBg = Color.parseColor("#D4502F"),
            inputBorder = Color.parseColor("#F2E1D6"), sendColor = Color.parseColor("#D4502F"),
            toolOk = Color.parseColor("#D4502F"), toolDefault = Color.parseColor("#B9A3AE"),
            divider = Color.parseColor("#F2E1D6"),
            textPrimary = Color.parseColor("#2B1B2E"), textSecondary = Color.parseColor("#6E5A68"),
            cardBg = Color.parseColor("#FFFFFF"), accent = Color.parseColor("#D4502F"),
            textOnAccent = Color.parseColor("#FFFFFF"),
            surface2 = Color.parseColor("#FFEFE6"), accentSoft = Color.parseColor("#FFE3D7"),
            accent2 = Color.parseColor("#EEE9FF"), accent2Ink = Color.parseColor("#5442B0"),
            headerTop = Color.parseColor("#FFE6D8"), textTertiary = Color.parseColor("#8A7584"),
        ),
        // Sage + Terracotta: calm sand, sage secondary, clay primary.
        "sage_light" to ChatColors(
            bg = Color.parseColor("#F6F3EC"), toolbarBg = Color.parseColor("#EEF2E8"),
            userBubble = Color.parseColor("#E1EBDC"), userText = Color.parseColor("#1E2A22"),
            aiBubble = Color.parseColor("#FFFFFF"), aiBubbleBorder = Color.parseColor("#DDE2D3"),
            aiText = Color.parseColor("#1E2A22"), avatarBg = Color.parseColor("#B4532F"),
            inputBorder = Color.parseColor("#DDE2D3"), sendColor = Color.parseColor("#B4532F"),
            toolOk = Color.parseColor("#B4532F"), toolDefault = Color.parseColor("#A3AE9F"),
            divider = Color.parseColor("#DDE2D3"),
            textPrimary = Color.parseColor("#1E2A22"), textSecondary = Color.parseColor("#56645A"),
            cardBg = Color.parseColor("#FFFFFF"), accent = Color.parseColor("#B4532F"),
            textOnAccent = Color.parseColor("#FFFFFF"),
            surface2 = Color.parseColor("#ECEFE5"), accentSoft = Color.parseColor("#F6DFD3"),
            accent2 = Color.parseColor("#E1EBDC"), accent2Ink = Color.parseColor("#36603F"),
            headerTop = Color.parseColor("#E5EDDF"), textTertiary = Color.parseColor("#717E74"),
        ),
        // Lavender + Butter: airy white, violet primary, butter highlights.
        "lavender_light" to ChatColors(
            bg = Color.parseColor("#FBFAFF"), toolbarBg = Color.parseColor("#F4F1FF"),
            userBubble = Color.parseColor("#ECE8FF"), userText = Color.parseColor("#1E1B3A"),
            aiBubble = Color.parseColor("#FFFFFF"), aiBubbleBorder = Color.parseColor("#E5E2F4"),
            aiText = Color.parseColor("#1E1B3A"), avatarBg = Color.parseColor("#6550DD"),
            inputBorder = Color.parseColor("#E5E2F4"), sendColor = Color.parseColor("#6550DD"),
            toolOk = Color.parseColor("#6550DD"), toolDefault = Color.parseColor("#A9A5C4"),
            divider = Color.parseColor("#E5E2F4"),
            textPrimary = Color.parseColor("#1E1B3A"), textSecondary = Color.parseColor("#5B5778"),
            cardBg = Color.parseColor("#FFFFFF"), accent = Color.parseColor("#6550DD"),
            textOnAccent = Color.parseColor("#FFFFFF"),
            surface2 = Color.parseColor("#F1EFFB"), accentSoft = Color.parseColor("#ECE8FF"),
            accent2 = Color.parseColor("#FFF2BF"), accent2Ink = Color.parseColor("#6B4E00"),
            headerTop = Color.parseColor("#EFEBFF"), textTertiary = Color.parseColor("#7D7999"),
        ),
        // Bhavishya Noir — the brand theme. Colours sampled from the logo:
        // champagne gold #E2AD5E (light #F4DAA0, deep #9C642D) on warm black, cream text.
        "ember_dark" to ChatColors(
            bg = Color.parseColor("#0B0906"), toolbarBg = Color.parseColor("#14100A"),
            userBubble = Color.parseColor("#E2AD5E"), userText = Color.parseColor("#15110A"),
            aiBubble = Color.parseColor("#1A150D"), aiBubbleBorder = Color.parseColor("#2C2416"),
            aiText = Color.parseColor("#EDE6D3"), avatarBg = Color.parseColor("#E2AD5E"),
            inputBorder = Color.parseColor("#2C2416"), sendColor = Color.parseColor("#E2AD5E"),
            toolOk = Color.parseColor("#E2AD5E"), toolDefault = Color.parseColor("#6E634C"),
            divider = Color.parseColor("#201A10"),
            textPrimary = Color.parseColor("#F4F0E4"), textSecondary = Color.parseColor("#B5AA90"),
            cardBg = Color.parseColor("#1A150D"), accent = Color.parseColor("#E2AD5E"),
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
            aiText = Color.parseColor("#2A2316"), avatarBg = Color.parseColor("#9C642D"),
            inputBorder = Color.parseColor("#DCCFAE"), sendColor = Color.parseColor("#9C642D"),
            toolOk = Color.parseColor("#9C642D"), toolDefault = Color.parseColor("#B8AA88"),
            divider = Color.parseColor("#E5DBC2"),
            textPrimary = Color.parseColor("#1E1810"), textSecondary = Color.parseColor("#6B5E44"),
            cardBg = Color.parseColor("#FFFDF6"), accent = Color.parseColor("#9C642D"),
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

    /** Themes the user can pick (Settings → Theme). Sunrise is the default. */
    const val DEFAULT_THEME = "sunrise_light"
    val selectableThemes = listOf("sunrise_light", "sage_light", "lavender_light", "ember_dark")

    /**
     * Saved choice → a selectable theme. Old ids from before the Momo redesign map sensibly:
     * Ivory (ember_light) and other light themes → Sunrise; any dark theme → Noir.
     */
    fun themeId(): String {
        val saved = KVUtils.getString("THEME_ID", DEFAULT_THEME)
        return when {
            saved in selectableThemes -> saved
            saved.endsWith("_dark") -> "ember_dark"
            else -> DEFAULT_THEME
        }
    }

    private fun brandId(): String = themeId()

    fun displayName(id: String): String = when (id) {
        "sunrise_light" -> "Sunrise"
        "sage_light" -> "Sage + Terracotta"
        "lavender_light" -> "Lavender + Butter"
        "ember_dark" -> "Noir"
        else -> "Sunrise"
    }

    fun getColors(): ChatColors = themes[brandId()]!!

    /** The accent of a theme, for its swatch in the picker. */
    fun swatch(id: String): Int = (themes[id] ?: themes[DEFAULT_THEME]!!).sendColor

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
            textTertiary = androidx.compose.ui.graphics.Color(textTertiary),
            divider = androidx.compose.ui.graphics.Color(divider),
            inputBorder = androidx.compose.ui.graphics.Color(inputBorder),
            surface2 = androidx.compose.ui.graphics.Color(surface2),
            accentSoft = androidx.compose.ui.graphics.Color(accentSoft),
            accent2 = androidx.compose.ui.graphics.Color(accent2),
            accent2Ink = androidx.compose.ui.graphics.Color(accent2Ink),
            headerTop = androidx.compose.ui.graphics.Color(headerTop),
            onAccent = androidx.compose.ui.graphics.Color(textOnAccent),
            isDark = dark,
        )
    }

    fun isDark(): Boolean = brandId() == "ember_dark"

    /**
     * XML colours (values / values-night) must follow the APP theme, not the phone's dark mode —
     * otherwise a light app on a dark phone gets white text on cream (and the reverse).
     * Call at process start and whenever the theme changes.
     */
    fun applyNightMode() {
        val mode = if (isDark()) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
                   else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        if (androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode() != mode) {
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(mode)
        }
    }

    /**
     * Same as [applyNightMode] for activities that are not AppCompat (the Compose screens):
     * use from attachBaseContext so R.color / dialogs there match the app theme too.
     */
    fun themedContext(base: android.content.Context): android.content.Context {
        val config = android.content.res.Configuration(base.resources.configuration)
        val night = if (isDarkSafe()) android.content.res.Configuration.UI_MODE_NIGHT_YES
                    else android.content.res.Configuration.UI_MODE_NIGHT_NO
        config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return base.createConfigurationContext(config)
    }

    /** attachBaseContext can run before KVUtils is ready in odd restarts; default to Sunrise (light). */
    private fun isDarkSafe(): Boolean = runCatching { isDark() }.getOrDefault(false)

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
            // Text on the toolbar colour: cream on black, ink on ivory (never cream on cream).
            text = base.textPrimary
        )
    }
}
