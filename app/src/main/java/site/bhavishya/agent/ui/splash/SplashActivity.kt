// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.splash

import androidx.activity.compose.setContent
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import site.bhavishya.agent.R
import site.bhavishya.agent.auth.AuthActivity
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.ui.chat.ComposeChatActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Splash screen - checks auth state and navigates to appropriate screen
 * Shows minimum 1.5 seconds for branding
 */
class SplashActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Momo redesign: Momo is asleep, wakes up and waves while we check your sign-in.
        val colors = with(site.bhavishya.agent.ui.chat.ThemeManager) { getColors().toComposeColors() }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !colors.isDark
        setContent { site.bhavishya.agent.ui.momo.MomoSplash(colors) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { /* Back press disabled on splash screen */ }
        })

        // Check auth state and navigate with minimum splash duration
        val authSession = AuthSession.getInstance(this)
        lifecycleScope.launch {
            // Minimum splash duration for branding
            val startTime = System.currentTimeMillis()
            val minDuration = 1500L // 1.5 seconds

            authSession.state.collect { state ->
                when (state) {
                    is AuthSession.State.Available -> {
                        // Ensure minimum splash duration
                        val elapsed = System.currentTimeMillis() - startTime
                        if (elapsed < minDuration) {
                            delay(minDuration - elapsed)
                        }
                        navigateToChat()
                    }
                    is AuthSession.State.SignedOut,
                    is AuthSession.State.Unavailable -> {
                        // Ensure minimum splash duration
                        val elapsed = System.currentTimeMillis() - startTime
                        if (elapsed < minDuration) {
                            delay(minDuration - elapsed)
                        }
                        navigateToAuth()
                    }
                    is AuthSession.State.Restoring,
                    is AuthSession.State.SigningIn,
                    is AuthSession.State.LogoutPending -> { /* Wait */ }
                }
            }
        }
    }

    private fun navigateToChat() {
        val intent = Intent(this, ComposeChatActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        getIntent()?.getStringExtra("task")?.let { intent.putExtra("task", it) }
        startActivity(intent)
        finish()
    }

    private fun navigateToAuth() {
        val intent = Intent(this, AuthActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}
