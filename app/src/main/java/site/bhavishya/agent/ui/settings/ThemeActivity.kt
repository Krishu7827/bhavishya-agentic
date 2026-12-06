// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.settings

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import site.bhavishya.agent.R
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.widget.CommonToolbar

class ThemeActivity : BaseActivity() {

    data class ThemeConfig(
        val id: String,
        val name: String,
        val isDark: Boolean,
        val bg: Int,
        val userBubble: Int,
        val aiBubble: Int,
        val avatar: Int,
        val inputBar: Int,
        val accent: Int
    )

    // Momo redesign (v0.8): three light themes + Noir. Colours mirror ThemeManager.
    private val themes = listOf(
        ThemeConfig("ember_dark", "Noir", true, Color.parseColor("#0B0906"), Color.parseColor("#E2AD5E"), Color.parseColor("#1A150D"), Color.parseColor("#E2AD5E"), Color.parseColor("#14100A"), Color.parseColor("#E2AD5E")),
        ThemeConfig("sunrise_light", "Sunrise", false, Color.parseColor("#FFF8F2"), Color.parseColor("#FFE3D7"), Color.parseColor("#FFFFFF"), Color.parseColor("#D4502F"), Color.parseColor("#F2E1D6"), Color.parseColor("#D4502F")),
        ThemeConfig("sage_light", "Sage + Terracotta", false, Color.parseColor("#F6F3EC"), Color.parseColor("#E1EBDC"), Color.parseColor("#FFFFFF"), Color.parseColor("#B4532F"), Color.parseColor("#DDE2D3"), Color.parseColor("#B4532F")),
        ThemeConfig("lavender_light", "Lavender + Butter", false, Color.parseColor("#FBFAFF"), Color.parseColor("#ECE8FF"), Color.parseColor("#FFFFFF"), Color.parseColor("#6550DD"), Color.parseColor("#E5E2F4"), Color.parseColor("#6550DD")),
    )

    private var selectedThemeId = site.bhavishya.agent.ui.chat.ThemeManager.DEFAULT_THEME

    private val themeSlots = listOf(R.id.themeEmberDark, R.id.themeEmberLight, R.id.themeAbyssLight, R.id.themeMossLight)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tc = site.bhavishya.agent.ui.chat.ThemeManager.getColors()
        window.statusBarColor = tc.toolbarBg
        window.decorView.setBackgroundColor(tc.bg)

        setContentView(R.layout.activity_theme)

        val contentFrame = findViewById<android.view.ViewGroup>(android.R.id.content)
        contentFrame?.setBackgroundColor(tc.bg)
        (contentFrame?.getChildAt(0) as? android.view.View)?.setBackgroundColor(tc.bg)

        findViewById<CommonToolbar>(R.id.toolbar).apply {
            setTitle("Appearance")
            setTitleColor(tc.aiText)
            setBackgroundColor(tc.toolbarBg)
            showBackButton(true) { finish() }
            findViewById<android.widget.ImageView>(R.id.ivBack)?.setColorFilter(tc.aiText)
        }
        findViewById<TextView>(R.id.tvCurrentTheme)?.setTextColor(tc.aiText)

        selectedThemeId = site.bhavishya.agent.ui.chat.ThemeManager.themeId()

        // Slots in activity_theme.xml: one under "Dark Themes", three under "Light Themes".
        val viewIds = themeSlots
        listOf(R.id.themeAbyssDark, R.id.themeMossDark, R.id.themeOnyxDark, R.id.themeOnyxLight).forEach {
            findViewById<View>(it)?.visibility = View.GONE
        }

        themes.forEachIndexed { index, theme ->
            val view = findViewById<View>(viewIds[index])
            setupThemePreview(view, theme)
        }

        updateSelection()
    }

    private fun setupThemePreview(view: View, theme: ThemeConfig) {
        val card = view.findViewById<LinearLayout>(R.id.cardPreview)
        val userBubble = view.findViewById<View>(R.id.previewUserBubble)
        val userBubble2 = view.findViewById<View>(R.id.previewUserBubble2)
        val aiBubble = view.findViewById<View>(R.id.previewAiBubble)
        val avatar = view.findViewById<View>(R.id.previewAvatar)
        val inputBar = view.findViewById<View>(R.id.previewInputBar)
        val name = view.findViewById<TextView>(R.id.tvThemeName)

        // Card background
        val cardBg = GradientDrawable().apply {
            setColor(theme.bg)
            cornerRadius = dp(12f)
        }
        card.background = cardBg

        // User bubble
        userBubble.background = roundRect(theme.userBubble, 8f)
        userBubble2.background = roundRect(theme.userBubble, 8f)

        // AI bubble
        aiBubble.background = roundRect(theme.aiBubble, 8f)

        // Avatar
        avatar.background = oval(theme.avatar)

        // Input bar
        inputBar.background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(dp(1).toInt(), theme.inputBar)
            cornerRadius = dp(6f)
        }

        name.text = theme.name

        view.setOnClickListener {
            selectedThemeId = theme.id
            KVUtils.putString("THEME_ID", theme.id)

            // App-level dark/light only. (The old `cmd uimode` call tried to flip the whole
            // phone, silently failed without shell permission, and left XML colours on the
            // phone's mode — the cause of inverted/invisible text.)
            site.bhavishya.agent.ui.chat.ThemeManager.applyNightMode()

            // Restart app to apply theme everywhere
            val intent = packageManager.getLaunchIntentForPackage(packageName)
            intent?.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            finishAffinity()
        }
    }

    private fun updateSelection() {
        val allViews = themeSlots

        themes.forEachIndexed { index, theme ->
            val view = findViewById<View>(allViews[index])
            val indicator = view.findViewById<View>(R.id.selectedIndicator)
            val isSelected = theme.id == selectedThemeId

            if (isSelected) {
                indicator.visibility = View.VISIBLE
                indicator.background = roundRect(theme.accent, 2f)
            } else {
                indicator.visibility = View.INVISIBLE
            }
        }

        val current = themes.find { it.id == selectedThemeId }
        val label = current?.name ?: selectedThemeId
        findViewById<TextView>(R.id.tvCurrentTheme).text = "Current: $label"
    }

    private fun roundRect(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius)
    }

    private fun oval(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun dp(v: Int): Float = v * resources.displayMetrics.density
}
