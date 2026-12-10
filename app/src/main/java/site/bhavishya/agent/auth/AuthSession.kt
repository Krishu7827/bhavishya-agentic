// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.auth

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.utils.XLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Singleton repository for authentication state management.
 * 
 * Thread-safe, offline-first auth session with:
 * - Encrypted token storage (AuthTokenStore)
 * - Google Credential Manager sign-in
 * - Backend auth API integration (MongoDB, not Firebase)
 * - Automatic token refresh with retry on 401
 * - Network connectivity monitoring with auto-retry
 * - Generation counter for async result invalidation after logout
 *
 * INTEGRATION NOTES (do NOT implement here):
 * 
 * 1. BhavishyaApplication.onCreate must call AuthSession.restore() before initAgent:
 *    ```
 *    override fun onCreate() {
 *        super.onCreate()
 *        // ... existing init ...
 *        
 *        // Block runtime init until auth session is Available
 *        val session = AuthSession.getInstance(this)
 *        session.restore()  // suspend function, call from coroutine scope
 *        
 *        // Observe state and proceed only when Available:
 *        lifecycleScope.launch {
 *            session.state.collect { state ->
 *                when (state) {
 *                    is AuthSession.State.Available -> {
 *                        // Proceed with agent initialization
 *                        if (KVUtils.hasLlmConfig()) {
 *                            appViewModelInstance.initAgent()
 *                            appViewModelInstance.afterInit()
 *                        }
 *                    }
 *                    is AuthSession.State.SignedOut, is AuthSession.State.Unavailable -> {
 *                        // Navigate to AuthActivity
 *                        startActivity(Intent(this, AuthActivity::class.java))
 *                    }
 *                    else -> { /* Restoring, SigningIn, LogoutPending - wait */ }
 *                }
 *            }
 *        }
 *    }
 *    ```
 * 
 * 2. On session loss (SignedOut after Available), cancel active task:
 *    ```
 *    appViewModel.stopTask()
 *    ChannelManager.disconnectAll()
 *    // Stop ForegroundService if running
 *    ForegroundService.stop(this)
 *    ```
 * 
 * 3. AppViewModel.startTask must check AuthSession.state first:
 *    ```
 *    fun startTask(...) {
 *        val session = AuthSession.getInstance(application)
 *        val state = session.state.value
 *        if (state !is AuthSession.State.Available) {
 *            onEvent(TaskEvent.Failed("Authentication required"))
 *            return
 *        }
 *        // Proceed with task...
 *    }
 *    ```
 */
class AuthSession private constructor(private val context: Context) {

    companion object {
        private const val TAG = "AuthSession"
        const val SERVER_CLIENT_ID = "1047696225901-sujo59rj92o47q69o6fsvpiuc08785d3.apps.googleusercontent.com"
        
        @Volatile
        private var instance: AuthSession? = null
        
        fun getInstance(context: Context): AuthSession {
            return instance ?: synchronized(this) {
                instance ?: AuthSession(context.applicationContext).also { instance = it }
            }
        }
    }

    /**
     * Authentication state machine.
     * 
     * - SignedOut: No valid session, user needs to sign in
     * - Restoring: Checking stored tokens against backend (initial state after restore())
     * - SigningIn: Credential Manager flow in progress
     * - Available: Valid session with user info
     * - Unavailable: Temporary error (network, server), retry available
     * - LogoutPending: Logout in progress, block other operations
     */
    sealed class State {
        object SignedOut : State()
        object Restoring : State()
        object SigningIn : State()
        data class Available(val user: User) : State()
        data class Unavailable(val message: String) : State()
        object LogoutPending : State()
        
        val isAuthenticated: Boolean get() = this is Available
    }

    /**
     * User profile from backend.
     */
    data class User(
        val id: String,
        val email: String,
        val name: String,
        val picture: String?
    )

    /**
     * Internal session data.
     */
    private data class Session(
        val user: User,
        val sessionId: String,
        val accessToken: String,
        val refreshToken: String,
        val expiresAt: Long  // Unix timestamp in milliseconds
    )

    private val _state = MutableStateFlow<State>(State.SignedOut)

    /**
     * True right after a sign-in that created a new account. The sign-in screen reads it once
     * (see [consumeJustSignedUp]) to offer the "friend's referral code" step.
     */
    @Volatile private var justSignedUp = false

    fun consumeJustSignedUp(): Boolean = justSignedUp.also { justSignedUp = false }
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()
    private val generation = AtomicInteger(0)
    
    private val api = AuthApi()
    private val store = AuthTokenStore(context)
    private val credentialManager = CredentialManager.create(context)
    
    private var currentSession: Session? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var retryJob: Job? = null

    /**
     * Current access token (if session is Available).
     * Automatically refreshes if expired.
     */
    val accessToken: String?
        get() = currentSession?.let { session ->
            if (System.currentTimeMillis() > session.expiresAt - 60_000L) {
                // Expired within 1 minute margin, trigger refresh
                CoroutineScope(Dispatchers.IO).launch { refresh() }
            }
            session.accessToken
        }

    /**
     * Restore session from encrypted storage.
     * Called from Application.onCreate.
     * 
     * Checks stored tokens against backend /auth/me.
     * - If valid: transition to Available
     * - If expired/revoked: clear and transition to SignedOut
     * - If offline: transition to Unavailable with auto-retry on network
     */
    suspend fun restore() {
        val gen = generation.get()
        XLog.i(TAG, "restore: starting, generation=$gen")
        
        _state.value = State.Restoring
        
        mutex.withLock {
            try {
                val stored = store.read()
                if (stored == null) {
                    XLog.i(TAG, "restore: no stored session")
                    _state.value = State.SignedOut
                    return
                }
                
                val user = User(
                    id = stored.optString("userId"),
                    email = stored.optString("userEmail"),
                    name = stored.optString("userName"),
                    picture = stored.optString("userPicture")
                )
                
                val session = Session(
                    user = user,
                    sessionId = stored.optString("sessionId"),
                    accessToken = stored.optString("accessToken"),
                    refreshToken = stored.optString("refreshToken"),
                    expiresAt = stored.optLong("expiresAt", 0L)
                )
                
                // Verify with backend
                if (!isNetworkAvailable()) {
                    XLog.w(TAG, "restore: offline, scheduling retry")
                    currentSession = session
                    _state.value = State.Unavailable("No network connection")
                    scheduleNetworkRetry()
                    return
                }
                
                try {
                    val response = withContext(Dispatchers.IO) {
                        api.request("auth/me", accessToken = session.accessToken)
                    }
                    
                    if (gen != generation.get()) {
                        XLog.i(TAG, "restore: generation changed, aborting")
                        return
                    }
                    
                    // Session verified
                    currentSession = session
                    _state.value = State.Available(session.user)
                    XLog.i(TAG, "restore: session restored for ${user.email}")
                    
                } catch (e: AuthApiException) {
                    if (gen != generation.get()) return
                    
                    when (e.code) {
                        "SESSION_REVOKED", "ACCESS_TOKEN_EXPIRED" -> {
                            XLog.i(TAG, "restore: session expired, attempting refresh")
                            try {
                                // restore() already holds the mutex; Kotlin's Mutex is not
                                // re-entrant, so refreshInternal must not lock it again.
                                currentSession = session
                                refreshInternal(session.refreshToken, gen, mutexHeld = true)
                            } catch (refreshError: Exception) {
                                XLog.e(TAG, "restore: refresh failed", refreshError)
                                // Only clear session if refresh token is truly invalid
                                if (refreshError is AuthApiException && 
                                    refreshError.code == "REFRESH_TOKEN_INVALID") {
                                    XLog.i(TAG, "restore: refresh token invalid, clearing session")
                                    clearSession()
                                    _state.value = State.SignedOut
                                } else {
                                    // Network error, backend error - keep session, show error
                                    XLog.w(TAG, "restore: temporary error, keeping session for retry")
                                    currentSession = session
                                    _state.value = State.Unavailable(
                                        if (refreshError is AuthApiException) "Authentication error: ${refreshError.code}"
                                        else "Network error. Will retry."
                                    )
                                }
                            }
                        }
                        else -> {
                            XLog.e(TAG, "restore: backend error ${e.code}")
                            _state.value = State.Unavailable("Authentication error: ${e.code}")
                        }
                    }
                }
            } catch (e: Exception) {
                XLog.e(TAG, "restore: unexpected error", e)
                if (gen == generation.get()) {
                    _state.value = State.Unavailable("Failed to restore session")
                }
            } finally {
                // Never leave the app stuck on Restoring (Splash waits on it forever).
                // Covers the early "generation changed" returns and a discarded refresh.
                val fallback = if (gen == generation.get()) {
                    State.Unavailable("Failed to restore session")
                } else {
                    State.SignedOut  // a logout/revoke bumped the generation
                }
                if (_state.compareAndSet(State.Restoring, fallback)) {
                    XLog.w(TAG, "restore: ended while still Restoring, moved to $fallback")
                }
            }
        }
    }

    /**
     * Start Google sign-in flow via Credential Manager.
     * Called from AuthActivity.
     * 
     * 1. Get Google ID token via Credential Manager
     * 2. Send to backend /auth/google
     * 3. Store encrypted tokens
     * 4. Transition to Available
     * 
     * @param activity Required for Credential Manager UI
     * @throws GetCredentialCancellationException if user cancels
     * @throws GetCredentialException for other credential errors
     */
    /** Set by [login] when the account was deleted and can still be restored (ISO date or "?"). */
    @Volatile var pendingRestoreUntil: String? = null
        private set

    fun clearPendingRestore() { pendingRestoreUntil = null }

    suspend fun login(activity: Activity) {
        val gen = generation.get()
        XLog.i(TAG, "login: starting, generation=$gen")
        
        if (_state.value is State.SigningIn || _state.value is State.LogoutPending) {
            XLog.w(TAG, "login: already in progress (${_state.value})")
            return
        }
        
        _state.value = State.SigningIn
        
        try {
            // Get Google ID token
            val idToken = getGoogleIdToken(activity)
            XLog.d(TAG, "login: got Google ID token")
            
            // Send to backend
            val response = withContext(Dispatchers.IO) {
                api.request("auth/google", JSONObject().put("idToken", idToken))
            }
            
            if (gen != generation.get()) {
                XLog.i(TAG, "login: generation changed, aborting")
                return
            }
            
            // Parse response
            val userObj = response.getJSONObject("user")
            val user = User(
                id = userObj.getString("id"),
                email = userObj.getString("email"),
                name = userObj.getString("name"),
                picture = userObj.optString("picture")
            )
            
            val expiresIn = response.getLong("expiresIn") * 1000L
            val session = Session(
                user = user,
                sessionId = response.getString("sessionId"),
                accessToken = response.getString("accessToken"),
                refreshToken = response.getString("refreshToken"),
                expiresAt = System.currentTimeMillis() + expiresIn
            )
            
            mutex.withLock {
                currentSession = session
                storeSession()
            }
            
            // Set before the state flips, so the sign-in screen sees it when it navigates on.
            justSignedUp = response.optBoolean("isNewUser")
            // Momo v2: a deleted account signed in again inside its 30 days → offer restore.
            pendingRestoreUntil = if (userObj.has("deletedAt")) userObj.optString("restoreUntil", "").ifBlank { "?" } else null
            if (pendingRestoreUntil != null) XLog.i(TAG, "login: account is deleted, restorable until $pendingRestoreUntil")
            _state.value = State.Available(user)
            XLog.i(TAG, "login: success for ${user.email}, isNewUser=$justSignedUp")
            
        } catch (e: GetCredentialCancellationException) {
            XLog.d(TAG, "login: user cancelled")
            if (gen == generation.get()) {
                _state.value = State.SignedOut
            }
            throw e
        } catch (e: Exception) {
            XLog.e(TAG, "login: failed", e)
            if (gen == generation.get()) {
                _state.value = State.Unavailable(getUserFriendlyError(e))
            }
            throw e
        }
    }

    /**
     * Refresh access token using refresh token.
     * Called automatically when token expires or on 401 response.
     * 
     * Atomic: generation check ensures stale async results are discarded.
     */
    suspend fun refresh() {
        val gen = generation.get()
        XLog.d(TAG, "refresh: starting, generation=$gen")
        
        val session = currentSession ?: run {
            XLog.w(TAG, "refresh: no current session")
            return
        }
        
        try {
            refreshInternal(session.refreshToken, gen)
        } catch (e: Exception) {
            XLog.e(TAG, "refresh: failed", e)
            if (gen == generation.get() && e is AuthApiException && e.code == "REFRESH_TOKEN_INVALID") {
                clearSession()
                _state.value = State.SignedOut
            }
            throw e
        }
    }

    /**
     * Internal refresh implementation.
     */
    private suspend fun refreshInternal(refreshToken: String, gen: Int, mutexHeld: Boolean = false) {
        val response = withContext(Dispatchers.IO) {
            api.request("auth/refresh", JSONObject().put("refreshToken", refreshToken))
        }
        
        if (gen != generation.get()) {
            XLog.i(TAG, "refreshInternal: generation changed, discarding")
            return
        }
        
        if (mutexHeld) applyRefreshResponse(response) else mutex.withLock { applyRefreshResponse(response) }
    }

    /** Applies a successful /auth/refresh response. Caller must hold [mutex]. */
    private fun applyRefreshResponse(response: JSONObject) {
            currentSession ?: return
            val userObj = response.getJSONObject("user")
            val user = User(
                id = userObj.getString("id"),
                email = userObj.getString("email"),
                name = userObj.getString("name"),
                picture = userObj.optString("picture")
            )
            
            val expiresIn = response.getLong("expiresIn") * 1000L
            val newSession = Session(
                user = user,
                sessionId = response.getString("sessionId"),
                accessToken = response.getString("accessToken"),
                refreshToken = response.getString("refreshToken"),
                expiresAt = System.currentTimeMillis() + expiresIn
            )
            
            currentSession = newSession
            storeSession()
            _state.value = State.Available(user)
            XLog.d(TAG, "refreshInternal: success")
    }

    /**
     * Logout and clear session.
     * 
     * 1. Lock locally
     * 2. Set state to LogoutPending (block other operations)
     * 3. Call backend /auth/logout with refresh token
     * 4. Clear local tokens only on success
     * 5. Transition to SignedOut
     * 
     * Generation counter invalidates any in-flight operations.
     */
    suspend fun logout() {
        val gen = generation.incrementAndGet()
        XLog.i(TAG, "logout: starting, new generation=$gen")
        
        val refreshToken = currentSession?.refreshToken
        
        _state.value = State.LogoutPending
        
        mutex.withLock {
            try {
                if (refreshToken != null && isNetworkAvailable()) {
                    // Notify backend
                    withContext(Dispatchers.IO) {
                        try {
                            api.request("auth/logout", JSONObject().put("refreshToken", refreshToken))
                            XLog.d(TAG, "logout: backend notified")
                        } catch (e: Exception) {
                            XLog.w(TAG, "logout: backend notify failed, proceeding with local logout")
                        }
                    }
                }
                
                clearSession()
                XLog.i(TAG, "logout: complete")
                
            } finally {
                _state.value = State.SignedOut
            }
        }
    }

    /**
     * Access token for a backend call, refreshed first if it expires within a minute.
     * Null when signed out. Safe to call from any thread (via runBlocking in interceptors).
     */
    suspend fun freshAccessToken(): String? {
        val session = currentSession ?: return null
        if (System.currentTimeMillis() > session.expiresAt - 60_000L) {
            try { refresh() } catch (e: Exception) { XLog.w(TAG, "freshAccessToken: refresh failed", e) }
        }
        return currentSession?.accessToken
    }

    /** Refreshes now (server said the token expired). Null if the session is gone. */
    suspend fun forceRefreshToken(): String? {
        try { refresh() } catch (e: Exception) { XLog.w(TAG, "forceRefreshToken: refresh failed", e) }
        return currentSession?.accessToken
    }

    /**
     * Execute authenticated API request with automatic token refresh on 401.
     * 
     * If ACCESS_TOKEN_EXPIRED, refreshes token once and retries.
     * If SESSION_REVOKED, immediately logs out.
     */
    suspend fun <T> withAuth(block: suspend (accessToken: String) -> T): T {
        val session = currentSession ?: throw IllegalStateException("No active session")
        val gen = generation.get()
        
        try {
            return block(session.accessToken)
        } catch (e: AuthApiException) {
            if (e.code == "ACCESS_TOKEN_EXPIRED" && gen == generation.get()) {
                XLog.d(TAG, "withAuth: token expired, refreshing")
                refresh()
                val newSession = currentSession ?: throw IllegalStateException("Session lost after refresh")
                return block(newSession.accessToken)
            }
            if (e.code == "SESSION_REVOKED") {
                XLog.w(TAG, "withAuth: session revoked, logging out")
                generation.incrementAndGet()
                clearSession()
                _state.value = State.SignedOut
            }
            throw e
        }
    }

    /**
     * Check if network is available.
     */
    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
               caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Schedule automatic retry when network recovers.
     */
    private fun scheduleNetworkRetry() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        
        networkCallback?.let {
            try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {}
        }
        
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                XLog.i(TAG, "networkRetry: network available, attempting restore")
                retryJob?.cancel()
                retryJob = CoroutineScope(Dispatchers.IO).launch {
                    delay(2000)  // Debounce
                    restore()
                }
            }
        }
        
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        cm.registerNetworkCallback(request, networkCallback!!)
    }

    /**
     * Get Google ID token via Credential Manager.
     */
    private suspend fun getGoogleIdToken(activity: Activity): String {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(
                GetSignInWithGoogleOption.Builder(SERVER_CLIENT_ID)
                    .setNonce(generateSecureRandomNonce())
                    .build()
            )
            .build()
        
        XLog.d(TAG, "getGoogleIdToken: launching Credential Manager")
        val result = credentialManager.getCredential(activity, request)
        
        val credential = result.credential
        if (credential is CustomCredential && 
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            try {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                XLog.d(TAG, "getGoogleIdToken: got credential")
                return googleIdTokenCredential.idToken
                    ?: throw IllegalStateException("No ID token in credential")
            } catch (e: GoogleIdTokenParsingException) {
                XLog.e(TAG, "getGoogleIdToken: parsing failed", e)
                throw IllegalStateException("Failed to parse Google credential")
            }
        }
        
        throw IllegalStateException("Unexpected credential type: ${credential.type}")
    }

    private fun generateSecureRandomNonce(): String {
        val bytes = java.security.SecureRandom().generateSeed(32)
        return android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
    }

    /**
     * Store current session to encrypted storage.
     */
    private fun storeSession() {
        val session = currentSession ?: return
        store.write(JSONObject().apply {
            put("userId", session.user.id)
            put("userEmail", session.user.email)
            put("userName", session.user.name)
            put("userPicture", session.user.picture)
            put("sessionId", session.sessionId)
            put("accessToken", session.accessToken)
            put("refreshToken", session.refreshToken)
            put("expiresAt", session.expiresAt)
        })
    }

    /**
     * Clear session from memory and encrypted storage.
     */
    private fun clearSession() {
        currentSession = null
        store.clear()
        networkCallback?.let {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {}
        }
        networkCallback = null
    }

    /**
     * Convert exception to user-friendly message.
     */
    private fun getUserFriendlyError(e: Exception): String {
        return when {
            e is AuthApiException -> when (e.code) {
                "INVALID_TOKEN" -> "Invalid Google account. Try again."
                else -> "Authentication failed. Please try again."
            }
            e.message?.contains("network", ignoreCase = true) == true -> "No network connection"
            else -> "Sign-in failed. Please try again."
        }
    }
}
