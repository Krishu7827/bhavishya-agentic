# Auth Integration Guide

This directory contains the complete Google sign-in implementation using Credential Manager.

## Files

- **AuthSession.kt** - Singleton repository managing authentication state
- **AuthActivity.kt** - Compose-based login screen
- **AuthApi.kt** - HTTP transport for backend API
- **AuthTokenStore.kt** - Encrypted token storage using AndroidKeystore

## Backend Contract

The backend (MongoDB, not Firebase) exposes:

```
POST /auth/google     {idToken} -> {user,isNewUser,sessionId,accessToken,expiresIn,refreshToken}
POST /auth/refresh    {refreshToken} -> same fields
GET  /auth/me         Bearer -> {user,sessionId}
POST /auth/logout     {refreshToken} -> 204
GET  /health          -> {status:"ok"}
```

Error codes: `SESSION_REVOKED`, `ACCESS_TOKEN_EXPIRED`, `INVALID_TOKEN`, `REFRESH_TOKEN_INVALID`

## Integration in BhavishyaApplication

```kotlin
override fun onCreate() {
    super.onCreate()
    // ... existing initialization ...
    
    // Must restore auth session BEFORE initializing agent
    val authSession = AuthSession.getInstance(this)
    
    // Observe auth state and block until Available
    lifecycleScope.launch {
        authSession.state.collect { state ->
            when (state) {
                is AuthSession.State.Available -> {
                    // User is authenticated, proceed with main app
                    if (KVUtils.hasLlmConfig()) {
                        appViewModelInstance.initAgent()
                        appViewModelInstance.afterInit()
                    }
                }
                is AuthSession.State.SignedOut,
                is AuthSession.State.Unavailable -> {
                    // Navigate to AuthActivity
                    val intent = Intent(this@BhavishyaApplication, AuthActivity::class.java)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                }
                is AuthSession.State.Restoring,
                is AuthSession.State.SigningIn,
                is AuthSession.State.LogoutPending -> {
                    // Wait for auth operation to complete
                }
            }
        }
    }
}
```

## Integration in AppViewModel

```kotlin
fun startTask(
    task: String,
    taskId: String,
    agentPromptOverride: String? = null,
    onEvent: (TaskEvent) -> Unit,
) {
    // Check auth session FIRST
    val authSession = AuthSession.getInstance(getApplication())
    val authState = authSession.state.value
    
    if (authState !is AuthSession.State.Available) {
        onEvent(TaskEvent.Failed("Authentication required"))
        return
    }
    
    onBeforeTask?.invoke()
    taskOrchestrator.taskEventCallback = onEvent
    if (!updateAgentConfig()) {
        onEvent(TaskEvent.Failed("AI service not ready"))
        return
    }
    taskOrchestrator.startNewTask(Channel.LOCAL, task, taskId, agentPromptOverride)
}
```

## Session Loss Handling

When authentication is lost during operation:

```kotlin
// In BhavishyaApplication or relevant activity:
lifecycleScope.launch {
    authSession.state.collect { state ->
        if (state is AuthSession.State.SignedOut) {
            // Cancel any running task
            appViewModelInstance.stopTask()
            
            // Disconnect all channels
            ChannelManager.disconnectAll()
            
            // Stop foreground service if running
            ForegroundService.stop(this@BhavishyaApplication)
            
            // Navigate to auth
            startActivity(Intent(this@BhavishyaApplication, AuthActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            })
        }
    }
}
```

## Authenticated API Calls

For any API call requiring authentication:

```kotlin
// In repositories/services:
class SomeRepository(private val context: Context) {
    private val authSession = AuthSession.getInstance(context)
    
    suspend fun fetchProtectedData(): SomeData {
        return authSession.withAuth { accessToken ->
            // Use accessToken for API call
            apiClient.get("/protected-endpoint", accessToken)
        }
    }
}
```

## Key Features

1. **Thread-safe**: All token operations are serialized with Mutex
2. **Auto-refresh**: Tokens automatically refresh on 401 responses
3. **Offline-first**: Works offline, auto-retries when network returns
4. **Process death recovery**: Handles process death gracefully
5. **Secure storage**: Uses AndroidKeystore AES-GCM for token encryption
6. **Generation counter**: Invalidates stale async results after logout

## Public Web Client ID

Used for Credential Manager:
```
1047696225901-sujo59rj92o47q69o6fsvpiuc08785d3.apps.googleusercontent.com
```

## Notes

- Never expose raw tokens in logs or UI
- All network operations use IO dispatcher
- Cancellation-safe coroutines
- Double-tap suppression on sign-in button
