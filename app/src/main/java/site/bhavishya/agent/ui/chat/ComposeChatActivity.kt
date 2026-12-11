// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.chat

import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.R
import site.bhavishya.agent.ServiceBindingState
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import site.bhavishya.agent.TaskEvent
import site.bhavishya.agent.agent.ResponseStyle
import site.bhavishya.agent.automation.ExternalAutomationContract
import site.bhavishya.agent.automation.ExternalAutomationEntrypoint
import site.bhavishya.agent.appViewModel
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.ui.settings.SettingsActivity
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.Executors

/**
 * Bhavishya Chat Activity — Compose shell for the chat screen.
 *
 * Chat runtime ownership lives in [ChatSessionController].
 * This activity keeps lifecycle wiring, task flows, and sidebar/history UI state.
 */
class ComposeChatActivity : ComponentActivity() {

    companion object {
        private const val TAG = "ComposeChatActivity"
        const val EXTRA_TASK = "task"
        private const val EXTRA_CHAT = "chat"
        /** With EXTRA_TASK: start the task in a new chat (app-icon "Speak a task" shortcut). */
        const val EXTRA_NEW_CHAT = "new_chat"
        const val EXTRA_SPOKEN = "spoken"
        /** From Momo's long-press menu: open the auto-reply people picker. */
        const val EXTRA_OPEN_AUTO_REPLY = "open_auto_reply"
        /** Files to attach in the chat (paths): Files → "Send with Momo", "Share to Bhavishya". */
        const val EXTRA_ATTACH = "attach_paths"
        /** With EXTRA_ATTACH: shared in from another app → a new chat, Momo asks what to do (Q162). */
        const val EXTRA_SHARED = "shared_in"
        /** Text to put in the input box (not sent). */
        const val EXTRA_PREFILL = "prefill"
        /** Text to send right away with the attached files ("Explain this"). */
        const val EXTRA_SEND_TEXT = "send_text"
        /** Open this chat (Files → "Go to chat"). */
        const val EXTRA_CONVERSATION = "conversation_id"
    }

    /** Files (and words) arriving from outside the chat, for ChatScreen to pick up once. */
    data class Incoming(val paths: List<String>, val askWhat: Boolean, val prefill: String, val sendText: String)
    private val _incoming = mutableStateOf<Incoming?>(null)

    private val executor = Executors.newSingleThreadExecutor()
    private val conversationStore by lazy { ConversationStore(this) }

    // Compose state — observed by ChatScreen
    private val _messages = mutableStateListOf<ChatMessage>()
    private val _modelStatus = mutableStateOf("No model loaded")
    private val _isLocalModelActive = mutableStateOf(false) // one backend gateway; kept for ChatScreen's flag
    private val _needsPermission = mutableStateOf(false)
    private var openingAccessibilitySettings = false

    // Permission setup checklist (shown when chat opens / before sending if anything is missing)
    private val _showPermissionsSetup = mutableStateOf(false)
    // Momo redesign: one-time intro before the (unchanged) permission checklist.
    private val _momoIntroDone = mutableStateOf(site.bhavishya.agent.ui.momo.MomoIntroPrefs.isDone())
    private val _permissionRows = mutableStateListOf<PermissionRow>()
    private var permissionsSkippedThisVisit = false
    /** A message/task the user sent while permissions were missing; sent once they're done. */
    private var pendingAfterPermissions: (() -> Unit)? = null
    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshPermissions(showIfMissing = false)
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                // Denied twice → Android won't ask again; open the app's notification settings.
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: Exception) {}
            }
            refreshPermissions(showIfMissing = false)
        }

    // Profile + today's AI usage (ring around the avatar)
    private val _userPicture = mutableStateOf<String?>(null)
    private val _userName = mutableStateOf<String?>(null)
    private val _usagePercent = mutableStateOf<Int?>(null)
    private val _openAutoReply = mutableStateOf(false)
    private var lastUsageRefreshAt = 0L
    private var lastAccessibilityState: ServiceBindingState? = null
    private val _isAwaitingReply = mutableStateOf(false)
    private val _isTaskRunning = mutableStateOf(false)
    private val _inputEnabled = mutableStateOf(true)    // False when model not ready (no task running)
    private val _conversations = mutableStateListOf<ChatHistoryManager.ConversationSummary>()
    private val _isDownloading = mutableStateOf(false)
    private val _downloadProgress = mutableStateOf(0)

    // Session-level token tracking for chat mode
    private val _sessionTokens = mutableStateOf(0)
    private val _sessionCost = mutableStateOf(0.0)
    private var deferLocalChatBootstrapForAutoTask = false
    private var pendingExternalRequestId: String? = null
    private var pendingExternalReturnAction: String? = null
    private var pendingExternalReturnPackage: String? = null

    private val chatSessionController by lazy {
        ChatSessionController(
            activity = this,
            executor = executor,
            uiState = ChatSessionUiState(
                messages = _messages,
                modelStatus = _modelStatus,
                isAwaitingReply = _isAwaitingReply,
                inputEnabled = _inputEnabled,
                isDownloading = _isDownloading,
                downloadProgress = _downloadProgress,
                sessionTokens = _sessionTokens,
                sessionCost = _sessionCost,
            ),
            onPersistConversation = { saveChat() },
            onRefreshSidebarHistory = { refreshSidebarHistory() },
            isTaskRunning = { appViewModel.isTaskRunning() },
        )
    }

    private val taskFlowController by lazy {
        TaskFlowController(
            activity = this,
            executor = executor,
            appViewModel = appViewModel,
            chatSessionController = chatSessionController,
            currentConversationId = { conversationStore.currentConversationId },
            uiState = TaskFlowUiState(
                messages = _messages,
                modelStatus = _modelStatus,
                isAwaitingReply = _isAwaitingReply,
                isTaskRunning = _isTaskRunning,
            ),
            onPersistConversation = { saveChat() },
            onTaskSettled = { deferLocalChatBootstrapForAutoTask = false },
            onTaskTerminal = { sendExternalAutomationTerminalCallback(it) },
        )
    }

    private val activeTaskShellController by lazy {
        ActiveTaskShellController(appViewModel = appViewModel)
    }

    // Permission polling
    private val permHandler = Handler(Looper.getMainLooper())
    private val permPoller = object : Runnable {
        override fun run() {
            refreshPermissions(showIfMissing = false)
            permHandler.postDelayed(this, 1000)
        }
    }

    // XML colours and dialogs here follow the app theme, not the phone's dark mode.
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(site.bhavishya.agent.ui.momo.MomoLocale.wrap(site.bhavishya.agent.ui.chat.ThemeManager.themedContext(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)

        // Spoken tasks from the notch island go through the same flow as typed ones,
        // so they land in this chat thread.
        FloatingCircleManager.onVoiceTask = { text ->
            // No permission sheet here: the user is in another app; sendTask reports what is missing.
            runOnUiThread { taskFlowController.sendTask(text, ResponseStyle.SPOKEN) }
        }
        // App-icon long-press "Speak a task": same flow, but in a fresh chat thread.
        FloatingCircleManager.onVoiceTaskNewChat = { text ->
            runOnUiThread {
                if (!appViewModel.isTaskRunning()) newChat()
                taskFlowController.sendTask(text, ResponseStyle.SPOKEN)
            }
        }

        // The notch island stays up everywhere until the user closes it with ✕.
        FloatingCircleManager.showIdleIfAllowed()

        // Status bar color
        val themeColors = ThemeManager.getColors()
        window.statusBarColor = themeColors.headerTop
        // Light themes (Sunrise, Sage, Lavender) need dark status-bar icons.
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !ThemeManager.isDark()

        // Build Compose colors from ThemeManager
        val composeColors = with(ThemeManager) { themeColors.toComposeColors() }

        setContent {
            if (!_momoIntroDone.value) {
                site.bhavishya.agent.ui.momo.MomoIntro(colors = composeColors) { lang ->
                    _momoIntroDone.value = true
                    site.bhavishya.agent.ui.momo.MomoLocale.apply(lang)
                }
                return@setContent
            }
            val activeTasks by activeTaskShellController.activeTasks.collectAsState()

            val notchOn by FloatingCircleManager.wanted.collectAsState()

            ChatScreen(
                incoming = _incoming.value,
                onIncomingTaken = { _incoming.value = null },
                onOpenFiles = { site.bhavishya.agent.ui.files.FilesActivity.start(this) },
                onOpenSkills = { site.bhavishya.agent.autoskill.ui.SkillsActivity.start(this) },
                openAutoReply = _openAutoReply.value,
                onAutoReplyOpened = { _openAutoReply.value = false },
                notchOn = notchOn,
                onTurnOnNotch = { FloatingCircleManager.turnOnByUser(this) },
                messages = _messages.toList(),
                modelStatus = _modelStatus.value,
                needsPermission = _needsPermission.value,
                isAwaitingReply = _isAwaitingReply.value,
                isTaskRunning = _isTaskRunning.value,
                inputEnabled = _inputEnabled.value,
                isDownloading = _isDownloading.value,
                downloadProgress = _downloadProgress.value,
                isLocalModel = _isLocalModelActive.value,
                sessionTokens = _sessionTokens.value,
                sessionCost = _sessionCost.value,
                onSendChat = { text -> withPermissions { sendChat(text) } },
                onSendTask = { text, style -> withPermissions { taskFlowController.sendTask(text, style) } },
                onStartMonitor = { target -> withPermissions { taskFlowController.startMonitor(target) } },
                onSendDirectMessage = { contact, app, message ->
                    withPermissions { taskFlowController.sendTask("send \"$message\" to $contact on $app") }
                },
                userPictureUrl = _userPicture.value,
                userName = _userName.value,
                usagePercent = _usagePercent.value,
                onOpenUsage = { site.bhavishya.agent.subscription.PlansActivity.start(this) },
                onPickTheme = { id ->
                    site.bhavishya.agent.utils.KVUtils.putString("THEME_ID", id)
                    ThemeManager.applyNightMode()
                    // Restart so every screen (and the notch) picks up the new colours.
                    packageManager.getLaunchIntentForPackage(packageName)?.let {
                        it.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                    }
                    finishAffinity()
                },
                onNewChat = { newChat() },
                onOpenSettings = { SettingsActivity.start(this) },
                onOpenModels = { site.bhavishya.agent.subscription.PlansActivity.start(this) },
                onFixPermissions = {
                    XLog.i(TAG, "permissions: banner tapped")
                    refreshPermissions(showIfMissing = false)
                    _showPermissionsSetup.value = true
                },
                // No attach button until image upload really works — a dead "+" only disappoints.
                onAttach = null,
                conversations = _conversations.toList(),
                currentConversationId = conversationStore.currentConversationId,
                onSelectConversation = { loadConversation(it) },
                onDeleteConversation = { conv ->
                    val deleted = conversationStore.deleteConversation(conv)
                    XLog.i(TAG, "Delete conversation: ${conv.file.absolutePath} deleted=$deleted")
                    refreshSidebarHistory()
                },
                onRenameConversation = { conv, newName ->
                    val renamed = conversationStore.renameConversation(conv, newName)
                    XLog.i(TAG, "Rename conversation: '${conv.title}' → '$newName' renamed=$renamed")
                    refreshSidebarHistory()
                },
                activeTasks = activeTasks,
                onStopTask = { contact ->
                    // Kaam tab already confirms this with its own snackbar.
                    activeTaskShellController.stopTask(contact)
                    _isTaskRunning.value = appViewModel.isTaskRunning()
                },
                onStopAllTasks = {
                    _isAwaitingReply.value = false
                    _isTaskRunning.value = false
                    // Momo's status line says "Theek hai, rok diya" — no extra toast.
                    activeTaskShellController.stopAllTasks()
                },
                onModelSwitch = { modelId, displayName -> switchModel(modelId, displayName) },
                colors = composeColors,
            )
            if (_showPermissionsSetup.value) {
                PermissionsSetupDialog(
                    rows = _permissionRows.toList(),
                    colors = composeColors,
                    onAllow = { requestPermission(it) },
                    onLater = { closePermissionsSetup(skipped = true) },
                )
            }
        }

        refreshSidebarHistory()

        // Restore last conversation if Activity was recreated (e.g., system killed it during a task)
        if (_messages.isEmpty()) {
            conversationStore.restoreLastConversation()?.let { restored ->
                syncSidebar(restored.conversations)
                if (restored.messages.isNotEmpty()) {
                    _messages.addAll(restored.messages)
                    XLog.i(
                        TAG,
                        "Restored ${restored.messages.size} messages from conversation ${restored.conversationId}"
                    )
                }
            }
        }

        deferLocalChatBootstrapForAutoTask = shouldDeferLocalChatBootstrap(intent)
        if (!deferLocalChatBootstrapForAutoTask) {
            chatSessionController.loadModelIfReady(
                conversationId = conversationStore.currentConversationId,
                visibleMessages = _messages.toList(),
            )
        }
        appViewModel.onBeforeTask = {
            chatSessionController.releaseForTask()
        }

        // Debug: auto-trigger task from ADB intent
        // Usage: adb shell am start -n site.bhavishya.agent/.ui.chat.ComposeChatActivity --es task "open my camera"
        handleIntentAutomation(intent, initialDelayMs = 2000)

    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deferLocalChatBootstrapForAutoTask = shouldDeferLocalChatBootstrap(intent)
        handleIntentAutomation(intent, initialDelayMs = 1000)
    }

    override fun onResume() {
        super.onResume()
        FloatingCircleManager.chatScreenVisible = true
        openingAccessibilitySettings = false
        // e.g. back from granting "Display over other apps".
        FloatingCircleManager.showIdleIfAllowed()
        FloatingCircleManager.refreshWanted()
        permissionsSkippedThisVisit = false // ask again on every visit until everything is allowed
        refreshPermissions(showIfMissing = true)
        refreshUsage(force = true)
        _isTaskRunning.value = appViewModel.isTaskRunning()
        refreshSidebarHistory()
        permHandler.removeCallbacks(permPoller)
        permHandler.postDelayed(permPoller, 1000)
        activeTaskShellController.onResume()
        if (!deferLocalChatBootstrapForAutoTask) {
            chatSessionController.onResume(
                conversationId = conversationStore.currentConversationId,
                visibleMessages = _messages.toList(),
            )
        }
    }

    override fun onPause() {
        super.onPause()
        FloatingCircleManager.chatScreenVisible = false
        saveChat()
        ChatSeen.mark(conversationStore.currentConversationId)
        permHandler.removeCallbacks(permPoller)
        activeTaskShellController.onPause()
        chatSessionController.onPause(conversationStore.currentConversationId)
    }

    override fun onDestroy() {
        super.onDestroy()
        FloatingCircleManager.onVoiceTask = null
        FloatingCircleManager.onVoiceTaskNewChat = null
        chatSessionController.onDestroy()
        executor.shutdown()
    }

    // ==================== PERMISSIONS ====================

    /** Everything Bhavishya asks for, in the order the checklist shows them. */
    private fun permissionStatus(): List<PermissionRow> {
        val snap = AppCapabilityCoordinator.snapshot(this)
        return listOf(
            // CONNECTING means the user already switched it on; don't nag while it binds.
            PermissionRow(AppRequirement.ACCESSIBILITY, snap.accessibilityState != ServiceBindingState.DISABLED),
            PermissionRow(AppRequirement.NOTIFICATION_PERMISSION, snap.notificationPermissionGranted),
            PermissionRow(AppRequirement.NOTIFICATION_ACCESS, snap.notificationAccessState != ServiceBindingState.DISABLED),
            PermissionRow(AppRequirement.OVERLAY, snap.overlayGranted),
            PermissionRow(
                AppRequirement.MICROPHONE,
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ),
            PermissionRow(AppRequirement.BATTERY_OPTIMIZATION, snap.batteryOptimizationIgnored),
        )
    }

    /**
     * Updates the checklist; closes it (and sends any waiting message) once everything is on.
     * @param showIfMissing open the checklist when something is missing (chat screen opened).
     */
    private fun refreshPermissions(showIfMissing: Boolean) {
        val rows = permissionStatus()
        if (rows != _permissionRows.toList()) {
            _permissionRows.clear()
            _permissionRows.addAll(rows)
        }
        val accessibility = AppCapabilityCoordinator.accessibilityState(this)
        if (accessibility != lastAccessibilityState) {
            XLog.i(TAG, "permissions: accessibility $lastAccessibilityState -> $accessibility")
            lastAccessibilityState = accessibility
        }
        _needsPermission.value = accessibility != ServiceBindingState.READY

        val missing = rows.filterNot { it.granted }
        if (missing.isEmpty()) {
            if (_showPermissionsSetup.value) {
                XLog.i(TAG, "permissions: all granted")
                Toast.makeText(this, getString(R.string.perm_all_set, site.bhavishya.agent.ui.momo.MomoType.mascotName()), Toast.LENGTH_SHORT).show()
                closePermissionsSetup(skipped = false)
            }
            return
        }
        if (showIfMissing && !permissionsSkippedThisVisit && !_showPermissionsSetup.value) {
            XLog.i(TAG, "permissions: missing ${missing.map { it.requirement }} — showing setup")
            _showPermissionsSetup.value = true
        }
    }

    /** Runs [action] now if everything is allowed; otherwise asks first and runs it afterwards. */
    private fun withPermissions(action: () -> Unit) {
        val missing = permissionStatus().filterNot { it.granted }
        if (missing.isEmpty()) {
            action()
            return
        }
        pendingAfterPermissions = action
        refreshPermissions(showIfMissing = false)
        _showPermissionsSetup.value = true
    }

    private fun closePermissionsSetup(skipped: Boolean) {
        _showPermissionsSetup.value = false
        if (skipped) permissionsSkippedThisVisit = true
        // Never lose what the user typed: send it either way (tasks report what's missing).
        pendingAfterPermissions?.let { pending ->
            pendingAfterPermissions = null
            pending()
        }
    }

    private fun requestPermission(requirement: AppRequirement) {
        XLog.i(TAG, "permissions: allow $requirement")
        try {
            when (requirement) {
                AppRequirement.NOTIFICATION_PERMISSION ->
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                AppRequirement.MICROPHONE -> {
                    if (shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO) ||
                        !KVUtils.getBoolean("mic_permission_asked", false)) {
                        KVUtils.putBoolean("mic_permission_asked", true)
                        micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    } else {
                        // Denied with "don't ask again": only the app settings page can grant it.
                        AppCapabilityCoordinator.openSystemSettings(this, requirement)
                    }
                }
                AppRequirement.ACCESSIBILITY -> {
                    openingAccessibilitySettings = true
                    AppCapabilityCoordinator.openSystemSettings(this, requirement)
                }
                else -> AppCapabilityCoordinator.openSystemSettings(this, requirement)
            }
        } catch (e: Exception) {
            openingAccessibilitySettings = false
            XLog.e(TAG, "permissions: could not open settings for $requirement", e)
            Toast.makeText(this, R.string.accessibility_welcome_settings_failed, Toast.LENGTH_LONG).show()
        }
    }

    // ==================== USAGE ====================

    /** Once per screen: finish Google Play purchases that were paid but never confirmed. */
    private var playPurchasesChecked = false

    /** Profile picture + today's AI usage for the avatar ring. Rate-limited unless forced. */
    private fun refreshUsage(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastUsageRefreshAt < 5_000L) return
        lastUsageRefreshAt = now
        val state = site.bhavishya.agent.auth.AuthSession.getInstance(this).state.value
        if (state is site.bhavishya.agent.auth.AuthSession.State.Available) {
            _userPicture.value = state.user.picture?.takeIf { it.isNotBlank() && it != "null" }
            _userName.value = state.user.name
        }
        lifecycleScope.launch {
            if (site.bhavishya.agent.BuildConfig.IN_APP_PURCHASES && !playPurchasesChecked &&
                state is site.bhavishya.agent.auth.AuthSession.State.Available) {
                playPurchasesChecked = true
                runCatching { site.bhavishya.agent.subscription.PlayBilling.confirmUnacknowledged(this@ComposeChatActivity) }
            }
            val status = site.bhavishya.agent.subscription.PremiumManager.refresh(this@ComposeChatActivity)
            status?.usage?.let { _usagePercent.value = it.percentUsed }
        }
    }

    // ==================== CHAT ====================

    /** Always true: AI is the backend gateway (sign-in/plan/quota are checked per request). */
    private fun requireCloudModelForUi(): Boolean = true

    private fun sendChat(text: String, responseStyle: ResponseStyle = ResponseStyle.TEXT) {
        if (requireCloudModelForUi()) chatSessionController.sendChat(text, responseStyle)
    }

    private fun handleIntentAutomation(intent: Intent?, initialDelayMs: Long) {
        // Files → "Go to chat"
        intent?.getStringExtra(EXTRA_CONVERSATION)?.let { id ->
            intent.removeExtra(EXTRA_CONVERSATION)
            _conversations.firstOrNull { it.id == id }?.let { if (it.id != conversationStore.currentConversationId) loadConversation(it) }
        }
        // Files to attach (Q145, Q162, Files → Send with Momo)
        val attach = intent?.getStringArrayListExtra(EXTRA_ATTACH)
        val prefill = intent?.getStringExtra(EXTRA_PREFILL).orEmpty()
        val sendNow = intent?.getStringExtra(EXTRA_SEND_TEXT).orEmpty()
        if (attach != null || prefill.isNotEmpty() || sendNow.isNotEmpty()) {
            val shared = intent?.getBooleanExtra(EXTRA_SHARED, false) == true
            intent?.removeExtra(EXTRA_ATTACH); intent?.removeExtra(EXTRA_PREFILL); intent?.removeExtra(EXTRA_SEND_TEXT); intent?.removeExtra(EXTRA_SHARED)
            if (shared && !appViewModel.isTaskRunning() && _messages.isNotEmpty()) newChat()
            _incoming.value = Incoming(attach.orEmpty(), askWhat = shared, prefill = prefill, sendText = sendNow)
            XLog.i(TAG, "intent: ${attach?.size ?: 0} file(s) to attach (shared=$shared)")
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_AUTO_REPLY, false) == true) {
            intent.removeExtra(EXTRA_OPEN_AUTO_REPLY)
            XLog.i(TAG, "intent: open the auto-reply picker (from Momo's menu)")
            _openAutoReply.value = true
        }
        val taskText = intent?.getStringExtra(EXTRA_TASK)?.takeIf { it.isNotBlank() }
        val chatText = intent?.getStringExtra(EXTRA_CHAT)?.takeIf { it.isNotBlank() }
        val automationText = taskText ?: chatText ?: return
        val isTask = taskText != null
        val inNewChat = isTask && intent?.getBooleanExtra(EXTRA_NEW_CHAT, false) == true
        val responseStyle = if (intent?.getBooleanExtra(EXTRA_SPOKEN, false) == true) ResponseStyle.SPOKEN else ResponseStyle.TEXT
        intent?.removeExtra(EXTRA_NEW_CHAT)
        intent?.removeExtra(EXTRA_SPOKEN)
        captureExternalAutomationCallback(intent, isTask)

        XLog.i(
            TAG,
            if (isTask) "Auto-task from intent: $automationText" else "Auto-chat from intent: $automationText"
        )

        val handler = Handler(Looper.getMainLooper())
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (isTask) {
                    if (inNewChat && !appViewModel.isTaskRunning()) newChat()
                    taskFlowController.sendTask(automationText, responseStyle)
                    return
                }
                if (chatSessionController.isModelReady()) {
                    sendChat(automationText, responseStyle)
                } else {
                    handler.postDelayed(this, 1000)
                }
            }
        }, initialDelayMs)
    }

    /** Only the old on-device model needed to defer chat while a task ran; the gateway doesn't. */
    @Suppress("UNUSED_PARAMETER")
    private fun shouldDeferLocalChatBootstrap(intent: Intent?): Boolean = false

    private fun captureExternalAutomationCallback(intent: Intent?, isTask: Boolean) {
        pendingExternalRequestId = null
        pendingExternalReturnAction = null
        pendingExternalReturnPackage = null
        if (!isTask) return
        pendingExternalRequestId = intent?.getStringExtra(ExternalAutomationEntrypoint.EXTRA_EXTERNAL_REQUEST_ID)
        pendingExternalReturnAction = intent?.getStringExtra(ExternalAutomationEntrypoint.EXTRA_EXTERNAL_RETURN_ACTION)
        pendingExternalReturnPackage = intent?.getStringExtra(ExternalAutomationEntrypoint.EXTRA_EXTERNAL_RETURN_PACKAGE)
    }

    private fun sendExternalAutomationTerminalCallback(event: TaskEvent) {
        val returnAction = pendingExternalReturnAction ?: return
        val requestId = pendingExternalRequestId
        val returnPackage = pendingExternalReturnPackage
        val status: String
        var result: String? = null
        var error: String? = null
        when (event) {
            is TaskEvent.Completed -> {
                status = ExternalAutomationContract.STATUS_COMPLETED
                result = event.answer
            }
            is TaskEvent.Failed -> {
                status = ExternalAutomationContract.STATUS_FAILED
                error = event.error
            }
            is TaskEvent.Cancelled -> {
                status = ExternalAutomationContract.STATUS_CANCELLED
                error = "Task cancelled."
            }
            is TaskEvent.Blocked -> {
                status = ExternalAutomationContract.STATUS_BLOCKED
                error = "Task blocked by a system dialog."
            }
            else -> return
        }
        ExternalAutomationContract.sendCallback(
            context = this,
            returnAction = returnAction,
            requestId = requestId,
            status = status,
            result = result,
            error = error,
            returnPackage = returnPackage,
            mode = ExternalAutomationContract.Mode.TASK,
        )
        pendingExternalRequestId = null
        pendingExternalReturnAction = null
        pendingExternalReturnPackage = null
    }

    private fun syncTaskAgentConfig() {
        if (!appViewModel.updateAgentConfig()) {
            XLog.w(TAG, "syncTaskAgentConfig: failed to update task agent config")
        }
    }

    private fun switchModel(modelId: String, displayName: String) {
        chatSessionController.switchModel(modelId, displayName)
        if (modelId != "NONE") {
            syncTaskAgentConfig()
        }
        XLog.i(TAG, "Model switched to: $modelId ($displayName)")
    }

    private fun newChat() {
        val session = conversationStore.startNewConversation(_messages, currentConversationModelName())
        syncSidebar(session.conversations)
        _messages.clear()
        _sessionTokens.value = 0
        _sessionCost.value = 0.0
        _isAwaitingReply.value = false
        _isTaskRunning.value = false
        chatSessionController.startNewConversationRuntime()
    }

    private fun loadConversation(conv: ChatHistoryManager.ConversationSummary) {
        val session = conversationStore.openConversation(conv, _messages, currentConversationModelName())
        syncSidebar(session.conversations)
        _messages.clear()
        _messages.addAll(session.messages)
        _isAwaitingReply.value = false
        _isTaskRunning.value = false
        chatSessionController.restoreConversationRuntime(session.conversationId, session.messages)
    }

    private fun saveChat() {
        refreshUsage()
        syncSidebar(conversationStore.saveCurrent(_messages, currentConversationModelName()))
    }

    private fun refreshSidebarHistory() {
        syncSidebar(conversationStore.refreshSidebar())
    }

    private fun syncSidebar(convos: List<ChatHistoryManager.ConversationSummary>) {
        _conversations.clear()
        _conversations.addAll(convos)
    }

    private fun currentConversationModelName(): String {
        return "Bhavishya AI"
    }
}
