// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import site.bhavishya.agent.R
import site.bhavishya.agent.auth.AuthActivity
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.widget.AlertDialog
import site.bhavishya.agent.widget.ConfirmDialog
import site.bhavishya.agent.widget.CommonToolbar
import site.bhavishya.agent.widget.InputDialog
import site.bhavishya.agent.widget.MenuGroup
import site.bhavishya.agent.widget.MenuItem
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.appViewModel
import site.bhavishya.agent.server.ConfigServerManager
import site.bhavishya.agent.service.ForegroundService
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import kotlinx.coroutines.launch

/**
 * Settings screen
 */
class SettingsActivity : BaseActivity() {

    // Poll permissions every second (same as original HomeActivity)
    private val handler = Handler(Looper.getMainLooper())
    private val permPoller = object : Runnable {
        override fun run() {
            refreshPermissions()
            handler.postDelayed(this, 1000)
        }
    }

    // Permission menu items — kept for onResume refresh
    private var permAccessibility: site.bhavishya.agent.widget.MenuItem? = null
    private var permNotification: site.bhavishya.agent.widget.MenuItem? = null
    private var permNotifAccess: site.bhavishya.agent.widget.MenuItem? = null
    private var permOverlay: site.bhavishya.agent.widget.MenuItem? = null
    private var permBattery: site.bhavishya.agent.widget.MenuItem? = null
    private var permStorage: site.bhavishya.agent.widget.MenuItem? = null
    private var externalAutomationItem: site.bhavishya.agent.widget.MenuItem? = null
    private var globalPromptItem: site.bhavishya.agent.widget.MenuItem? = null
    private var geminiVoiceItem: site.bhavishya.agent.widget.MenuItem? = null

    private val viewModel by lazy {
        ViewModelProvider(this)[SettingsViewModel::class.java]
    }

    // Keep MenuItem references for dynamic updates
    private val menuItems = mutableMapOf<String, MenuItem>()

    // Register channel config result callback
    private val channelConfigLauncher = ChannelConfigActivity.registerLauncher(this) { result ->
        result?.let {
            // Refresh settings after successful config (refresh "Bound"/"Unbound" status)
            viewModel.refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Force match theme from ThemeManager
        val themeColors = site.bhavishya.agent.ui.chat.ThemeManager.getColors()
        window.statusBarColor = themeColors.toolbarBg
        window.decorView.setBackgroundColor(themeColors.bg)

        setContentView(R.layout.activity_settings)

        // Override XML backgrounds with ThemeManager colors
        val contentFrame = findViewById<android.view.ViewGroup>(android.R.id.content)
        contentFrame?.setBackgroundColor(themeColors.bg)
        // Root LinearLayout has android:background="@color/colorBgPrimary" — override it
        (contentFrame?.getChildAt(0) as? android.view.View)?.setBackgroundColor(themeColors.bg)

        initToolbar()
        initMenuGroups()
        applyThemeToGroups(themeColors)
        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        geminiVoiceItem?.setTrailingText(if (site.bhavishya.agent.voice.GeminiTts.isEnabled()) "On" else "Optional")
        refreshSettings()
        refreshPermissions()
        refreshExternalAutomation()
        handler.removeCallbacks(permPoller)
        handler.postDelayed(permPoller, 1000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(permPoller)
    }

    private fun refreshPermissions() {
        val capabilities = AppCapabilityCoordinator.snapshot(this)
        permAccessibility?.setTrailingText(capabilities.accessibilityStatusLabel)
        permNotification?.setTrailingText(capabilities.notificationPermissionStatusLabel)
        permNotifAccess?.setTrailingText(capabilities.notificationAccessStatusLabel)
        permOverlay?.setTrailingText(if (capabilities.overlayGranted) "Enabled" else "Disabled")
        permBattery?.setTrailingText(if (capabilities.batteryOptimizationIgnored) "Unrestricted" else "Restricted")
        permStorage?.setTrailingText(if (capabilities.storageAccessGranted) "Enabled" else "Disabled")
    }

    private fun refreshExternalAutomation() {
        externalAutomationItem?.setTrailingText(
            if (KVUtils.isExternalAutomationEnabled()) "Enabled" else "Disabled"
        )
    }

    /** Refreshes the trailing label on the global-prompt row (#45). */
    private fun refreshGlobalPromptStatus() {
        val current = KVUtils.getGlobalPrompt()
        val label = if (current.isBlank()) {
            getString(R.string.global_prompt_not_set)
        } else {
            getString(R.string.global_prompt_set_status, current.length)
        }
        globalPromptItem?.setTrailingText(label)
    }

    /**
     * After sign-out, drop every screen of the old account (its chat stays in its own container)
     * so Back can't reveal it and the next account starts clean.
     */
    private fun openSignInFresh() {
        startActivity(
            Intent(this, site.bhavishya.agent.auth.AuthActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    private fun initToolbar() {
        findViewById<CommonToolbar>(R.id.toolbar).apply {
            setTitle(getString(R.string.settings_title))
            showBackButton(true) { finish() }
        }
    }

    private fun applyThemeToGroups(tc: site.bhavishya.agent.ui.chat.ThemeManager.ChatColors) {
        val groups = listOf(
            R.id.permissionsGroup, R.id.channelGroup, R.id.modelGroup,
            R.id.appearanceGroup, R.id.toolsGroup, R.id.remoteGroup
        )
        for (id in groups) {
            val g = findViewById<MenuGroup>(id) ?: continue
            g.setTitleColor(tc.aiText)
            g.setCardBackgroundColor(tc.toolbarBg)
            for (i in 0 until g.getMenuItemCount()) {
                g.getMenuItemAt(i)?.apply {
                    setTitleColor(tc.aiText)
                    setTrailingTextColor(tc.sendColor)
                    setLeadingIconColor(tc.aiText)
                    setTrailingIconColor(tc.aiText)
                }
            }
        }
        // Toolbar
        findViewById<CommonToolbar>(R.id.toolbar)?.apply {
            setBackgroundColor(tc.toolbarBg)
            setTitleColor(tc.aiText)
            findViewById<android.widget.ImageView>(R.id.ivBack)?.setColorFilter(tc.aiText)
        }
    }

    private fun refreshSettings() {
        viewModel.refresh()
    }

    private fun toggleExternalAutomation() {
        if (KVUtils.isExternalAutomationEnabled()) {
            KVUtils.setExternalAutomationEnabled(false)
            refreshExternalAutomation()
            Toast.makeText(this, "External Automation disabled", Toast.LENGTH_SHORT).show()
            return
        }

        ConfirmDialog.showWarm(
            context = this,
            title = "Enable External Automation?",
            message = "This lets trusted apps like Tasker, MacroDroid, or ADB start Bhavishya tasks with explicit Android intents. Keep it off unless you control the automation that will call it.",
            actionTitle = "Enable",
            cancelTitle = getString(R.string.common_cancel),
            onAction = {
                KVUtils.setExternalAutomationEnabled(true)
                refreshExternalAutomation()
                Toast.makeText(this, "External Automation enabled", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun initMenuGroups() {
        // User Profile
        val userGroup = findViewById<MenuGroup>(R.id.userGroup)
        val authSession = site.bhavishya.agent.auth.AuthSession.getInstance(this)
        
        // Apply dynamic theming from ThemeManager
        val themeColors = site.bhavishya.agent.ui.chat.ThemeManager.getColors()
        val isDark = site.bhavishya.agent.ui.chat.ThemeManager.isDark()
        
        // Card background - slightly elevated from main bg
        userGroup.setCardBackgroundColor(themeColors.aiBubble)
        // Title color - secondary text
        userGroup.setTitleColor(if (isDark) 0xFFB0A89E.toInt() else 0xFF6B5D52.toInt())
        
        val authState = authSession.state.value
        
        val userName = when (authState) {
            is site.bhavishya.agent.auth.AuthSession.State.Available -> authState.user.name
            else -> "Not signed in"
        }
        
        userGroup.setTitle("Account")
        
        // Create MenuItem first and capture reference
        lateinit var userItem: MenuItem
        userItem = userGroup.addMenuItem(
            leadingIcon = R.mipmap.ic_launcher,
            title = userName,
            trailingText = when (authState) {
                is site.bhavishya.agent.auth.AuthSession.State.Available -> "Tap to sign out"
                else -> "Tap to sign in"
            },
            onClick = {
                // Check CURRENT state at click time, not captured state
                val currentState = authSession.state.value
                site.bhavishya.agent.utils.XLog.d("SettingsActivity", "profile onClick: currentState=$currentState")
                when (currentState) {
                    is site.bhavishya.agent.auth.AuthSession.State.Available -> {
                        site.bhavishya.agent.utils.XLog.i("SettingsActivity", "Showing sign out dialog")
                        // Show sign out confirmation
                        AlertDialog.showWarm(
                            context = this,
                            title = "Sign Out",
                            message = "Are you sure you want to sign out?",
                            actionTitle = "Sign Out",
                            onAction = {
                                // Show loading immediately
                                lifecycleScope.launch {
                                    userItem.setTrailingText("Signing out...")
                                    userItem.isEnabled = false
                                    // Clear premium cache and stop this account's running task on logout
                                    site.bhavishya.agent.subscription.PremiumManager.clearCache()
                                    runCatching { site.bhavishya.agent.appViewModel.stopTask() }
                                    authSession.logout()
                                    // Show toast
                                    android.widget.Toast.makeText(this@SettingsActivity, "Signed out successfully", android.widget.Toast.LENGTH_SHORT).show()
                                    // Navigate to AuthActivity after logout
                                    XLog.i("SettingsActivity", "Logout complete, navigating to AuthActivity")
                                    openSignInFresh()
                                }
                            }
                        )
                    }
                    else -> {
                        site.bhavishya.agent.utils.XLog.i("SettingsActivity", "Navigating to AuthActivity")
                        // Navigate to AuthActivity
                        startActivity(Intent(this, site.bhavishya.agent.auth.AuthActivity::class.java))
                    }
                }
            },
            showDivider = false
        )
        
        // Apply dynamic colors to menu item
        userItem.setTitleColor(if (isDark) 0xFFF0EAE4.toInt() else 0xFF2C2218.toInt())
        userItem.setTrailingTextColor(if (isDark) 0xFFB0A89E.toInt() else 0xFF6B5D52.toInt())
        userItem.setTrailingIconColor(if (isDark) 0xFFB0A89E.toInt() else 0xFF6B5D52.toInt())
        
        menuItems["user_profile"] = userItem

        // Subscription entry - show premium status and link to plans
        val subscriptionItem = userGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_edit,
            title = "Subscription",
            onClick = {
                startActivity(Intent(this, site.bhavishya.agent.subscription.PlansActivity::class.java))
            },
            showDivider = false
        )
        subscriptionItem.setTrailingText("Free")
        subscriptionItem.setLeadingIconColor(getColor(R.color.colorTextPrimary))

        // Refer & earn: share your code, friends' sign-ups give both of you extra daily AI
        val referralItem = userGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_share,
            title = "Refer & earn",
            onClick = { site.bhavishya.agent.subscription.ReferralActivity.start(this) },
            showDivider = false
        )
        referralItem.setTrailingText("Extra AI")
        referralItem.setLeadingIconColor(getColor(R.color.colorTextPrimary))

        // Gemini voice (optional, user's own AI Studio key): speaks answers to spoken tasks
        geminiVoiceItem = userGroup.addMenuItem(
            leadingIcon = R.drawable.ic_notch_mic,
            title = "Gemini voice",
            onClick = { site.bhavishya.agent.voice.GeminiVoiceActivity.start(this) },
            showDivider = false
        )
        geminiVoiceItem?.setTrailingText(if (site.bhavishya.agent.voice.GeminiTts.isEnabled()) "On" else "Optional")
        geminiVoiceItem?.setLeadingIconColor(getColor(R.color.colorTextPrimary))

        // Update subscription status asynchronously (network on IO via PremiumManager)
        lifecycleScope.launch {
            if (authSession.state.value !is site.bhavishya.agent.auth.AuthSession.State.Available) return@launch
            val status = site.bhavishya.agent.subscription.PremiumManager.refresh(this@SettingsActivity) ?: return@launch
            subscriptionItem.setTrailingText(
                (if (status.isPremium) {
                    val planLabel = status.plan?.uppercase() ?: "Premium"
                    val daysText = status.remainingDays?.let { " ($it days)" } ?: ""
                    "$planLabel$daysText"
                } else "Free") + (status.usage?.let { " · ${it.percentUsed}% used today" } ?: "")
            )
        }

        // Permissions
        val permissionsGroup = findViewById<MenuGroup>(R.id.permissionsGroup)
        permissionsGroup.setTitle("Permissions")

        permAccessibility = permissionsGroup.addMenuItem(
            leadingIcon = R.drawable.ic_accessibility,
            title = getString(R.string.home_card_accessibility_title),
            onClick = {
                AppCapabilityCoordinator.openSystemSettings(this, AppRequirement.ACCESSIBILITY)
                Toast.makeText(this, R.string.home_enable_accessibility, Toast.LENGTH_LONG).show()
            },
            showDivider = true
        )

        permNotification = permissionsGroup.addMenuItem(
            leadingIcon = R.drawable.ic_notification,
            title = getString(R.string.home_card_notification_title),
            onClick = {
                if (!AppCapabilityCoordinator.isNotificationPermissionGranted(this@SettingsActivity)) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
                    }
                } else {
                    Toast.makeText(this@SettingsActivity, R.string.home_notification_enabled, Toast.LENGTH_SHORT).show()
                }
            },
            showDivider = true
        ).apply {
            setTrailingText(
                if (AppCapabilityCoordinator.isNotificationPermissionGranted(this@SettingsActivity)) "Enabled" else "Disabled"
            )
        }

        permNotifAccess = permissionsGroup.addMenuItem(
            leadingIcon = R.drawable.ic_notification,
            title = "Notification Access",
            onClick = {
                AppCapabilityCoordinator.openSystemSettings(this, AppRequirement.NOTIFICATION_ACCESS)
            },
            showDivider = true
        )

        permOverlay = permissionsGroup.addMenuItem(
            leadingIcon = R.drawable.ic_window,
            title = getString(R.string.home_card_system_window_title),
            onClick = {
                if (AppCapabilityCoordinator.snapshot(this@SettingsActivity).overlayGranted) {
                    Toast.makeText(this@SettingsActivity, R.string.home_overlay_enabled, Toast.LENGTH_SHORT).show()
                } else {
                    AppCapabilityCoordinator.openSystemSettings(this@SettingsActivity, AppRequirement.OVERLAY)
                }
            },
            showDivider = true
        )

        permBattery = permissionsGroup.addMenuItem(
            leadingIcon = R.drawable.ic_battery,
            title = getString(R.string.home_card_battery_title),
            onClick = {
                if (AppCapabilityCoordinator.snapshot(this@SettingsActivity).batteryOptimizationIgnored) {
                    Toast.makeText(this@SettingsActivity, R.string.home_battery_ignored, Toast.LENGTH_SHORT).show()
                } else {
                    AppCapabilityCoordinator.openSystemSettings(this@SettingsActivity, AppRequirement.BATTERY_OPTIMIZATION)
                }
            },
            showDivider = true
        )

        permStorage = permissionsGroup.addMenuItem(
            leadingIcon = R.drawable.ic_storage,
            title = getString(R.string.home_card_storage_title),
            onClick = {
                if (AppCapabilityCoordinator.snapshot(this@SettingsActivity).storageAccessGranted) {
                    Toast.makeText(this@SettingsActivity, R.string.home_storage_enabled, Toast.LENGTH_SHORT).show()
                } else {
                    AppCapabilityCoordinator.openSystemSettings(this@SettingsActivity, AppRequirement.STORAGE)
                }
            },
            showDivider = false
        )

        // Channel (hidden)
        val channelGroup = findViewById<MenuGroup>(R.id.channelGroup)
        channelGroup.setTitle(getString(R.string.settings_group_channel))

        menuItems[SettingsViewModel.MenuAction.DISCORD.name] = channelGroup.addMenuItem(
            leadingIcon = R.drawable.ic_channel_discord,
            title = getString(R.string.menu_discord),
            onClick = { viewModel.onMenuItemClick(SettingsViewModel.MenuAction.DISCORD) },
            showDivider = true
        )
        menuItems[SettingsViewModel.MenuAction.TELEGRAM.name] = channelGroup.addMenuItem(
            leadingIcon = R.drawable.ic_channel_telegram,
            title = getString(R.string.menu_telegram),
            onClick = { viewModel.onMenuItemClick(SettingsViewModel.MenuAction.TELEGRAM) },
            showDivider = true
        )
        menuItems[SettingsViewModel.MenuAction.WECHAT.name] = channelGroup.addMenuItem(
            leadingIcon = R.drawable.ic_channel_wechat,
            title = getString(R.string.menu_wechat),
            onClick = { viewModel.onMenuItemClick(SettingsViewModel.MenuAction.WECHAT) },
            showDivider = true
        )
        menuItems[SettingsViewModel.MenuAction.LAN_CONFIG.name] = channelGroup.addMenuItem(
            leadingIcon = R.drawable.ic_lan_config,
            title = getString(R.string.menu_lan_config),
            onClick = { viewModel.onMenuItemClick(SettingsViewModel.MenuAction.LAN_CONFIG) },
            showDivider = false
        )
        menuItems[SettingsViewModel.MenuAction.LAN_CONFIG.name]?.setLeadingIconColor(getColor(R.color.colorTextPrimary))


        val modelGroup = findViewById<MenuGroup>(R.id.modelGroup)
        modelGroup.setTitle(getString(R.string.settings_group_model))


        // Task Budget (inline in model group)
        modelGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_recent_history,
            title = "Task Budget",
            onClick = { showBudgetDialog() },
            showDivider = true
        ).apply {
            setTrailingText(site.bhavishya.agent.agent.TaskBudget.describeCurrentBudget())
        }

        // Global Prompt (#45) — user-defined persistent instructions
        globalPromptItem = modelGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_edit,
            title = getString(R.string.global_prompt_title),
            onClick = {
                val current = KVUtils.getGlobalPrompt()
                XLog.i("SettingsActivity", "open global prompt dialog: current.len=${current.length}")
                InputDialog.show(
                    context = this@SettingsActivity,
                    title = getString(R.string.global_prompt_dialog_title),
                    presetText = current,
                    hint = getString(R.string.global_prompt_hint),
                    maxLength = 2000,
                ) { text ->
                    KVUtils.setGlobalPrompt(text)
                    XLog.i("SettingsActivity", "global prompt saved: new.len=${text.length}, hasPrompt=${KVUtils.hasGlobalPrompt()}")
                    refreshGlobalPromptStatus()
                }
            },
            showDivider = false
        )
        globalPromptItem?.setLeadingIconColor(getColor(R.color.colorTextPrimary))
        refreshGlobalPromptStatus()

        // Appearance
        val appearanceGroup = findViewById<MenuGroup>(R.id.appearanceGroup)
        appearanceGroup.setTitle("Appearance")

        appearanceGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_slideshow,
            title = "Theme",
            onClick = {
                startActivity(Intent(this, ThemeActivity::class.java))
            },
            showDivider = false
        ).apply {
            val themeId = KVUtils.getString("THEME_ID", "abyss_dark")
            val label = themeId.replace("_", " ").replaceFirstChar { it.uppercase() }
            setTrailingText(label)
        }

        // Tools
        val toolsGroup = findViewById<MenuGroup>(R.id.toolsGroup)
        toolsGroup.setTitle("Tools")

        toolsGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_manage,
            title = "Manage Tools",
            onClick = {
                Toast.makeText(this, "12 tools enabled. Tool management coming soon.", Toast.LENGTH_SHORT).show()
            },
            showDivider = true
        ).apply {
            setTrailingText("12 enabled")
        }

        toolsGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_help,
            title = "Website / Support",
            onClick = {
                val website = "https://bhavishya.site/"
                XLog.i("SettingsActivity", "Website / Support tapped: opening $website")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, website.toUri()))
                } catch (error: Exception) {
                    XLog.e("SettingsActivity", "Failed to open Website / Support: $website", error)
                    Toast.makeText(this, "Unable to open website. Please visit $website in your browser.", Toast.LENGTH_LONG).show()
                }
            },
            showDivider = false
        )

        // Remote Control
        val remoteGroup = findViewById<MenuGroup>(R.id.remoteGroup)
        remoteGroup.setTitle("Remote Control")

        remoteGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_send,
            title = "Telegram Bot",
            onClick = {
                channelConfigLauncher.launch(ChannelConfigActivity.ChannelType.TELEGRAM)
            },
            showDivider = true
        ).apply {
            val token = KVUtils.getTelegramBotToken()
            setTrailingText(if (token.isNotEmpty()) "Connected" else "Not connected")
        }

        externalAutomationItem = remoteGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_share,
            title = "External Automation",
            onClick = { toggleExternalAutomation() },
            showDivider = true
        ).apply {
            setTrailingText(if (KVUtils.isExternalAutomationEnabled()) "Enabled" else "Disabled")
        }

        remoteGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_call,
            title = "WhatsApp",
            onClick = { },
            showDivider = true
        ).apply {
            setTrailingText("Coming soon")
        }

        remoteGroup.addMenuItem(
            leadingIcon = android.R.drawable.ic_menu_myplaces,
            title = "Web Dashboard",
            onClick = { },
            showDivider = false
        ).apply {
            setTrailingText("Coming soon")
        }
    }

    private fun observeViewModel() {
        val authSession = site.bhavishya.agent.auth.AuthSession.getInstance(this)
        
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Observe auth state changes
                launch {
                    var wasAvailable = false
                    authSession.state.collect { state ->
                        site.bhavishya.agent.utils.XLog.d("SettingsActivity", "observeViewModel: state changed to $state")
                        
                        // If user was signed in and now signed out, navigate to AuthActivity
                        if (wasAvailable && state is site.bhavishya.agent.auth.AuthSession.State.SignedOut) {
                            site.bhavishya.agent.utils.XLog.i("SettingsActivity", "User signed out, navigating to AuthActivity")
                            openSignInFresh()
                            return@collect
                        }
                        
                        wasAvailable = state is site.bhavishya.agent.auth.AuthSession.State.Available
                        
                        val userName = when (state) {
                            is site.bhavishya.agent.auth.AuthSession.State.Available -> state.user.name
                            else -> "Not signed in"
                        }
                        // Update trailing text and profile picture
                        val userItem = menuItems["user_profile"]
                        site.bhavishya.agent.utils.XLog.d("SettingsActivity", "observeViewModel: userItem=$userItem, userName=$userName")
                        userItem?.setTitle(userName)
                        userItem?.setTrailingText(
                            when (state) {
                                is site.bhavishya.agent.auth.AuthSession.State.Available -> "Tap to sign out"
                                else -> "Tap to sign in"
                            }
                        )
                        // Load profile picture if available
                        if (state is site.bhavishya.agent.auth.AuthSession.State.Available && !state.user.picture.isNullOrBlank()) {
                            userItem?.setLeadingIconFromUrl(state.user.picture)
                        } else {
                            userItem?.setLeadingIcon(R.mipmap.ic_launcher)
                        }
                        userItem?.isEnabled = true
                    }
                }
                
                // Observe settings changes and dynamically update UI
                launch {
                    viewModel.settingItems.collect { items ->
                        items.forEach { (key, value) ->
                            when (value) {
                                is SettingsViewModel.SettingValue.Text -> {
                                    menuItems[key]?.setTrailingText(value.text)
                                }
                                is SettingsViewModel.SettingValue.Switch -> {
                                    // Update switch state here if needed
                                }
                            }
                        }
                    }
                }

                // Observe H5 config changes (includes LLM/channel), refresh UI and re-initialize Agent and channels
                launch {
                    ConfigServerManager.configChanged.collect {
                        viewModel.refresh()
                        appViewModel.initAgent()
                        appViewModel.afterInit()
                    }
                }

                // Observe menu click events
                launch {
                    viewModel.menuClickEvent.collect { action ->
                        when (action) {
                            SettingsViewModel.MenuAction.WECHAT -> {
                                if (viewModel.isWechatBound()) {
                                    showUnbindDialog(getString(R.string.channel_wechat)) {
                                        viewModel.unbindWeChat()
                                        Toast.makeText(this@SettingsActivity, R.string.common_unbound_success, Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    viewModel.startWeChatQrLogin(this@SettingsActivity)
                                }
                            }
                            SettingsViewModel.MenuAction.DISCORD -> {
                                if (viewModel.isDiscordBound()) {
                                    showUnbindDialog(getString(R.string.channel_discord)) {
                                        viewModel.unbindDiscord()
                                        Toast.makeText(this@SettingsActivity, R.string.common_unbound_success, Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    channelConfigLauncher.launch(ChannelConfigActivity.ChannelType.DISCORD)
                                }
                            }
                            SettingsViewModel.MenuAction.TELEGRAM -> {
                                if (viewModel.isTelegramBound()) {
                                    showUnbindDialog(getString(R.string.channel_telegram)) {
                                        viewModel.unbindTelegram()
                                        Toast.makeText(this@SettingsActivity, R.string.common_unbound_success, Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    channelConfigLauncher.launch(ChannelConfigActivity.ChannelType.TELEGRAM)
                                }
                            }
                            SettingsViewModel.MenuAction.LAN_CONFIG -> {
                                val result = viewModel.toggleConfigServer(this@SettingsActivity)
                                if (result == getString(R.string.lan_config_no_wifi)) {
                                    Toast.makeText(this@SettingsActivity, R.string.lan_config_no_wifi, Toast.LENGTH_SHORT).show()
                                }
                            }
                            null -> {}
                            else -> {}
                        }
                        viewModel.clearMenuClickEvent()
                    }
                }
            }
        }
    }

    /**
     * Show unbind confirmation dialog
     */
    private fun showUnbindDialog(channelName: String, onUnbind: () -> Unit) {
        AlertDialog.showWarm(
            context = this,
            title = getString(R.string.unbind_title),
            message = getString(R.string.unbind_message, channelName, channelName),
            actionTitle = getString(R.string.unbind_action),
            onAction = onUnbind
        )
    }

    private fun showBudgetDialog() {
        val currentTokens = site.bhavishya.agent.agent.TaskBudget.getConfiguredMaxTokens()
        val currentCost = site.bhavishya.agent.agent.TaskBudget.getConfiguredMaxCost()

        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 32, 48, 16)
        }

        val tokenLabel = android.widget.TextView(this).apply {
            text = "Max tokens per task"
            setTextColor(getColor(R.color.colorTextPrimary))
        }
        layout.addView(tokenLabel)

        val tokenOptions = arrayOf("Unlimited", "10K", "50K", "100K", "200K", "250K", "500K")
        val tokenValues = arrayOf<Int?>(null, 10_000, 50_000, 100_000, 200_000, 250_000, 500_000)
        val selectedTokenIndex = when (currentTokens) {
            null -> 0
            else -> tokenValues.indexOfFirst { it == currentTokens }.takeIf { it >= 0 }
                ?: tokenValues.indices
                    .filter { tokenValues[it] != null }
                    .minByOrNull { kotlin.math.abs((tokenValues[it] ?: 0) - currentTokens) }
                ?: 0
        }

        val tokenSpinner = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, tokenOptions)
            setSelection(selectedTokenIndex)
        }
        layout.addView(tokenSpinner)

        val costLabel = android.widget.TextView(this).apply {
            text = "\nMax cost per task (USD)"
            setTextColor(getColor(R.color.colorTextPrimary))
        }
        layout.addView(costLabel)

        val costInput = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "Blank = no cost cap"
            setText(currentCost?.let { String.format("%.2f", it) } ?: "")
            setTextColor(getColor(R.color.colorTextPrimary))
        }
        layout.addView(costInput)

        android.app.AlertDialog.Builder(this)
            .setTitle("Task Budget")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                val newTokens = tokenValues[tokenSpinner.selectedItemPosition]
                val newCost = costInput.text.toString().trim().toDoubleOrNull()

                when (newTokens) {
                    null -> site.bhavishya.agent.agent.TaskBudget.clearMaxTokens()
                    else -> site.bhavishya.agent.agent.TaskBudget.saveMaxTokens(newTokens)
                }
                when {
                    newCost == null || newCost <= 0.0 -> site.bhavishya.agent.agent.TaskBudget.clearMaxCost()
                    else -> site.bhavishya.agent.agent.TaskBudget.saveMaxCost(newCost)
                }

                val summary = site.bhavishya.agent.agent.TaskBudget.describeCurrentBudget()
                Toast.makeText(this, "Budget: $summary", Toast.LENGTH_SHORT).show()
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
