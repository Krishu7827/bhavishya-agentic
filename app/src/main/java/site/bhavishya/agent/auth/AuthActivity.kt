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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        XLog.d(TAG, "onCreate")
        
        setContent {
            val authSession = remember { AuthSession.getInstance(applicationContext) }
            val state by authSession.state.collectAsState()
            var errorMessage by remember { mutableStateOf<String?>(null) }
            
            // Track if we've already navigated (prevent double navigation)
            var hasNavigated by remember { mutableStateOf(false) }
            
            // Auto-navigate on success
            LaunchedEffect(state) {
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
    // Dark theme matching bhavishya.site
    // Bhavishya brand (from the logo): warm black + champagne gold.
    val darkBg = Color(0xFF0B0906)
    val purpleAccent = Color(0xFFD4B254)

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = purpleAccent,
            onPrimary = Color(0xFF15110A),
            background = darkBg,
            surface = Color(0xFF1A150D),
            onBackground = Color.White,
            onSurface = Color.White.copy(alpha = 0.8f)
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(darkBg)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(32.dp)
            ) {
                // Logo from PNG
                Image(
                    painter = painterResource(id = R.mipmap.ic_launcher),
                    contentDescription = "Bhavishya Logo",
                    modifier = Modifier.size(120.dp)
                )

                // Title
                Text(
                    text = "Bhavishya",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontSize = 36.sp
                )
                
                // Subtitle
                Text(
                    text = "Your AI Agent Assistant",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.6f)
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Status text
                when (state) {
                    is AuthSession.State.SignedOut -> {
                        Text(
                            text = "Sign in with Google to continue",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.6f)
                        )
                    }
                    is AuthSession.State.Restoring -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = purpleAccent
                            )
                            Text(
                                text = "Restoring session...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.6f)
                            )
                        }
                    }
                    is AuthSession.State.SigningIn -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = purpleAccent
                            )
                            Text(
                                text = "Signing in...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.6f)
                            )
                        }
                    }
                    is AuthSession.State.Available -> {
                        Text(
                            text = "Welcome, ${state.user.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = purpleAccent
                        )
                    }
                    is AuthSession.State.Unavailable -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFE0675F)
                            )
                            Button(
                                onClick = onRetryClick,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = purpleAccent,
                                    contentColor = Color(0xFF15110A)
                                )
                            ) {
                                Text("Retry")
                            }
                        }
                    }
                    is AuthSession.State.LogoutPending -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = purpleAccent
                            )
                            Text(
                                text = "Signing out...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.6f)
                            )
                        }
                    }
                }

                // Error message
                errorMessage?.let { error ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color.Red.copy(alpha = 0.1f)
                        )
                    ) {
                        Text(
                            text = error,
                            modifier = Modifier.padding(16.dp),
                            color = Color(0xFFE0675F),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                // Sign in button (only when SignedOut or Unavailable)
                if (state is AuthSession.State.SignedOut ||
                    (state is AuthSession.State.Unavailable && errorMessage != null)) {
                    Spacer(modifier = Modifier.height(8.dp))

                    GoogleSignInButton(
                        onClick = onSignInClick,
                        enabled = !isSigningIn
                    )
                }
            }
        }
    }
}
@Composable
private fun GoogleSignInButton(
    onClick: () -> Unit,
    enabled: Boolean
) {
    // Gold button on warm black, matching the Bhavishya logo.
    val purpleAccent = Color(0xFFD4B254)
    val ink = Color(0xFF15110A)

    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = purpleAccent,
            contentColor = ink,
            disabledContainerColor = purpleAccent.copy(alpha = 0.5f),
            disabledContentColor = ink.copy(alpha = 0.5f)
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Google "G" logo
            Text(
                text = "G",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = ink
            )
            Text(
                text = "Sign in with Google",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
