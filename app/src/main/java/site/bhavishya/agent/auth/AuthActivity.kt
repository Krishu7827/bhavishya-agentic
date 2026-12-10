// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.auth

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.splash.SplashActivity
import site.bhavishya.agent.utils.XLog
import kotlinx.coroutines.launch
import androidx.credentials.exceptions.GetCredentialCancellationException

/**
 * Google sign-in screen using Credential Manager.
 * 
 * Material3 design with:
 * - Bhavishya branding
 * - Google sign-in button
 * - Current auth state display
 * - User-friendly error messages
 * - Retry button for network/errors
 * - Double-tap suppression
 * - Cancellation-safe
 * 
 * On success, navigates to SplashActivity (which then routes to chat).
 */
class AuthActivity : ComponentActivity() {

    companion object {
        private const val TAG = "AuthActivity"
    }

    // Prevent double-tap on sign-in button
    private var isSigningIn = mutableStateOf(false)

    // XML colours and dialogs here follow the app theme, not the phone's dark mode.
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(site.bhavishya.agent.ui.momo.MomoLocale.wrap(site.bhavishya.agent.ui.chat.ThemeManager.themedContext(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        XLog.d(TAG, "onCreate")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !site.bhavishya.agent.ui.chat.ThemeManager.isDark()

        setContent {
            val authSession = remember { AuthSession.getInstance(applicationContext) }
            val state by authSession.state.collectAsState()
            var errorMessage by remember { mutableStateOf<String?>(null) }
            
            // Track if we've already navigated (prevent double navigation)
            var hasNavigated by remember { mutableStateOf(false) }
            var askRestore by remember { mutableStateOf(false) }
            var restoring by remember { mutableStateOf(false) }
            
            // Auto-navigate on success
            LaunchedEffect(state) {
                if (state is AuthSession.State.Available && authSession.pendingRestoreUntil != null) {
                    askRestore = true
                    return@LaunchedEffect
                }
                if (state is AuthSession.State.Available && !hasNavigated) {
                    hasNavigated = true
                    XLog.i(TAG, "onCreate: navigating to SplashActivity")
                    navigateToSplash()
                }
                
                // Reset navigation flag if signed out
                if (state is AuthSession.State.SignedOut) {
                    hasNavigated = false
                }
            }
            
            // Clear error when state changes
            LaunchedEffect(state) {
                if (state !is AuthSession.State.Unavailable) {
                    errorMessage = null
                }
            }
            
            if (askRestore) {
                val colors = with(site.bhavishya.agent.ui.chat.ThemeManager) { getColors().toComposeColors() }
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {},
                    containerColor = colors.aiBubble,
                    icon = { site.bhavishya.agent.ui.momo.Momo(mood = site.bhavishya.agent.ui.momo.MomoMood.Waving, size = 72.dp) },
                    title = { androidx.compose.material3.Text(stringResource(R.string.restore_title), color = colors.textPrimary) },
                    text = { androidx.compose.material3.Text(stringResource(R.string.restore_body), color = colors.textSecondary) },
                    confirmButton = {
                        androidx.compose.material3.TextButton(enabled = !restoring, onClick = {
                            restoring = true
                            lifecycleScope.launch {
                                runCatching {
                                    site.bhavishya.agent.subscription.PremiumManager.authed(this@AuthActivity) { api, token -> api.restoreAccount(token) }
                                }.onSuccess {
                                    XLog.i(TAG, "restore: account restored")
                                    authSession.clearPendingRestore()
                                    askRestore = false
                                    hasNavigated = true
                                    navigateToSplash()
                                }.onFailure {
                                    XLog.e(TAG, "restore failed", it)
                                    restoring = false
                                    errorMessage = it.message
                                }
                            }
                        }) { androidx.compose.material3.Text(stringResource(R.string.restore_yes), color = colors.accent) }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(enabled = !restoring, onClick = {
                            XLog.i(TAG, "restore: user said no, signing out")
                            authSession.clearPendingRestore()
                            askRestore = false
                            lifecycleScope.launch { authSession.logout() }
                        }) { androidx.compose.material3.Text(stringResource(R.string.restore_no), color = colors.textSecondary) }
                    },
                )
            }

            AuthScreen(
                state = state,
                errorMessage = errorMessage,
                isSigningIn = isSigningIn.value,
                onSignInClick = {
                    if (!isSigningIn.value) {
                        isSigningIn.value = true
                        errorMessage = null
                        lifecycleScope.launch {
                            try {
                                authSession.login(this@AuthActivity)
                            } catch (e: GetCredentialCancellationException) {
                                XLog.d(TAG, "onSignInClick: user cancelled")
                                // User cancelled, state will reset to SignedOut
                            } catch (e: Exception) {
                                XLog.e(TAG, "onSignInClick: failed", e)
                                errorMessage = getUserFriendlyError(e)
                            } finally {
                                isSigningIn.value = false
                            }
                        }
                    }
                },
                onRetryClick = {
                    lifecycleScope.launch {
                        authSession.restore()
                    }
                }
            )
        }
    }
    
    private fun navigateToSplash() {
        // Brand-new account: first ask for a friend's referral code (skippable), then continue.
        if (AuthSession.getInstance(applicationContext).consumeJustSignedUp()) {
            startActivity(site.bhavishya.agent.subscription.ReferralActivity.welcomeIntent(this, intent?.extras))
            finish()
            return
        }
        val intent = Intent(this, SplashActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        // Forward any extras
        getIntent()?.extras?.let { intent.putExtras(it) }
        startActivity(intent)
        finish()
    }
    
    private fun getUserFriendlyError(e: Exception): String {
        return when {
            e.message?.contains("network", ignoreCase = true) == true -> 
                getString(R.string.auth_error_network)
            e.message?.contains("“No credential\"", ignoreCase = true) == true ->
                getString(R.string.auth_error_no_account)
            else -> getString(R.string.auth_error_generic)
        }
    }
}

@Composable
private fun AuthScreen(
    state: AuthSession.State,
    errorMessage: String?,
    isSigningIn: Boolean,
    onSignInClick: () -> Unit,
    onRetryClick: () -> Unit
) {
    // Momo redesign: the first screen a new person sees — Momo says hi, in the app's theme.
    val c = remember { with(site.bhavishya.agent.ui.chat.ThemeManager) { getColors().toComposeColors() } }
    val busy = state is AuthSession.State.Restoring || state is AuthSession.State.SigningIn ||
        state is AuthSession.State.LogoutPending || isSigningIn
    val mood = when {
        busy -> site.bhavishya.agent.ui.momo.MomoMood.Thinking
        errorMessage != null || state is AuthSession.State.Unavailable -> site.bhavishya.agent.ui.momo.MomoMood.Error
        state is AuthSession.State.Available -> site.bhavishya.agent.ui.momo.MomoMood.Done
        else -> site.bhavishya.agent.ui.momo.MomoMood.Waving
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(c.headerTop, c.background)))
            .systemBarsPadding()
            .padding(horizontal = 28.dp, vertical = 24.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.Center),
        ) {
            site.bhavishya.agent.ui.momo.Momo(mood = mood, size = 168.dp)
            Spacer(Modifier.height(18.dp))
            Text(
                stringResource(R.string.intro_hello, site.bhavishya.agent.ui.momo.MomoType.mascotName()),
                fontFamily = site.bhavishya.agent.ui.momo.MomoType.Display,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
                lineHeight = 34.sp,
                color = c.textPrimary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.auth_body),
                fontFamily = site.bhavishya.agent.ui.momo.MomoType.Body,
                fontSize = 16.sp,
                lineHeight = 23.sp,
                color = c.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            val line: String? = when (state) {
                is AuthSession.State.Restoring -> stringResource(R.string.auth_checking)
                is AuthSession.State.SigningIn -> stringResource(R.string.auth_signing_in)
                is AuthSession.State.LogoutPending -> stringResource(R.string.auth_signing_out)
                is AuthSession.State.Available -> stringResource(R.string.auth_welcome, state.user.name.substringBefore(' '))
                is AuthSession.State.Unavailable -> state.message
                is AuthSession.State.SignedOut -> null
            }
            val shown = errorMessage ?: line
            if (shown != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                    Text(
                        shown,
                        fontFamily = site.bhavishya.agent.ui.momo.MomoType.Body,
                        fontSize = 14.sp,
                        color = if (errorMessage != null || state is AuthSession.State.Unavailable) Color(0xFFD4483B) else c.textSecondary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            if (state is AuthSession.State.Unavailable && errorMessage == null) {
                Surface(
                    onClick = onRetryClick,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                    color = c.surface2,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 14.dp)) {
                        Text(stringResource(R.string.common_retry), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = c.textPrimary)
                    }
                }
            }
            if (state is AuthSession.State.SignedOut ||
                (state is AuthSession.State.Unavailable && errorMessage != null)) {
                GoogleSignInButton(onClick = onSignInClick, enabled = !isSigningIn, colors = c)
            }
            Text(
                stringResource(R.string.auth_terms),
                fontFamily = site.bhavishya.agent.ui.momo.MomoType.Body,
                fontSize = 12.sp,
                color = c.textTertiary,
            )
        }
    }
}

/** Standard light Google button (white, hairline, coloured G) — familiar and trusted. */
@Composable
private fun GoogleSignInButton(
    onClick: () -> Unit,
    enabled: Boolean,
    colors: site.bhavishya.agent.ui.chat.BhavishyaColors,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
        color = Color.White,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFDADCE0)),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(vertical = 14.dp),
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Color(0xFF4285F4))) { append("G") }
                },
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(if (enabled) R.string.auth_google else R.string.auth_wait),
                fontFamily = site.bhavishya.agent.ui.momo.MomoType.Body,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF1F1F1F),
            )
        }
    }
}
