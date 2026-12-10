// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.files

import android.os.Bundle
import androidx.activity.ComponentActivity
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.chat.BhavishyaColors
import site.bhavishya.agent.ui.chat.ThemeManager

/**
 * The Files screens (Files, the viewer, mini apps): the app's theme and language, edge to edge, and
 * the same "rises like a sheet" motion as Settings (Q156).
 */
abstract class ThemedActivity : ComponentActivity() {
    protected lateinit var colors: BhavishyaColors
        private set

    /** Rise over the chat like Settings; mini apps opened from the home screen just appear. */
    protected open val sheetMotion: Boolean = true

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(site.bhavishya.agent.ui.momo.MomoLocale.wrap(ThemeManager.themedContext(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val theme = ThemeManager.getColors()
        @Suppress("DEPRECATION")
        window.statusBarColor = theme.bg
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !ThemeManager.isDark()
        colors = with(ThemeManager) { theme.toComposeColors() }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        if (sheetMotion) overridePendingTransition(R.anim.stay, R.anim.sheet_down)
    }

    companion object {
        /** Call right after startActivity from an Activity. */
        fun rise(context: android.content.Context) {
            @Suppress("DEPRECATION")
            (context as? android.app.Activity)?.overridePendingTransition(R.anim.sheet_up, R.anim.stay)
        }
    }
}
