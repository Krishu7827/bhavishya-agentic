// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent

import site.bhavishya.agent.agent.DefaultAgentService
import site.bhavishya.agent.base.BaseApp
import site.bhavishya.agent.channel.ChannelManager
import site.bhavishya.agent.service.ForegroundService
import site.bhavishya.agent.tool.ToolRegistry
import site.bhavishya.agent.utils.AppLogStore
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import com.blankj.utilcode.util.NetworkUtils

/**
 * Application entry point
 */

val appViewModel: AppViewModel by lazy { BhavishyaApplication.appViewModelInstance }
class BhavishyaApplication : BaseApp() {

    companion object {
        private const val TAG = "BhavishyaApplication"
        lateinit var instance: BhavishyaApplication
            private set
        lateinit var appViewModelInstance: AppViewModel
    }

    override fun onCreate() {
        super.onCreate()
        AppCapabilityCoordinator.markProcessStart()
        instance = this
        AppLogStore.init(this)
        XLog.setDEBUG(BuildConfig.DEBUG)
        ForegroundService.createNotificationChannel(this)
        registerNetworkCallback()
        appViewModelInstance = getAppViewModelProvider()[AppViewModel::class.java]
        KVUtils.init(this)
        // Hinglish, Hindi or English: keep the saved choice in force (Hinglish has its own locale now).
        runCatching { site.bhavishya.agent.ui.momo.MomoLocale.ensureApplied() }
        site.bhavishya.agent.shake.ShakeToTalk.init(this)
        site.bhavishya.agent.wakeword.HeyBhavishya.init(this)
        AppCapabilityCoordinator.trackScreens(this)
        // XML colours follow the app's own theme (Noir / Ivory), never the phone's dark mode.
        site.bhavishya.agent.ui.chat.ThemeManager.applyNightMode()
        ToolRegistry.getInstance().registerAllTools(ToolRegistry.DeviceType.MOBILE)
        site.bhavishya.agent.agent.skill.SkillRegistry.loadBuiltInSkills()
        site.bhavishya.agent.agent.PlaybookManager.loadAll(this)
        XLog.e(TAG, "BhavishyaApplication initialized, tools registered: ${ToolRegistry.getInstance().getAllTools().size}")

        // Write network logs to file (set to true when debugging)
        DefaultAgentService.FILE_LOGGING_ENABLED = BuildConfig.DEBUG
        DefaultAgentService.FILE_LOGGING_CACHE_DIR = cacheDir

        // Lightweight initialization (main thread)
        appViewModelInstance.initCommon()
        site.bhavishya.agent.schedule.ScheduledRunner.init(this)
        site.bhavishya.agent.autoskill.SkillAlarms.rearmAll()
        Thread({
            try {
                android.util.Log.e("BHAVISHYA_INIT", "app-async-init thread STARTED")
                // Restore auth session from stored tokens (blocking call)
                kotlinx.coroutines.runBlocking {
                    site.bhavishya.agent.auth.AuthSession.getInstance(instance).restore()
                }
                val hasConfig = KVUtils.hasLlmConfig()
                android.util.Log.e("BHAVISHYA_INIT", "app-async-init: hasLlmConfig=$hasConfig, canDrawOverlays=${android.provider.Settings.canDrawOverlays(instance)}")
                if (hasConfig) {
                    appViewModelInstance.initAgent()
                    appViewModelInstance.afterInit()
                }
            } catch (e: Exception) {
                android.util.Log.e("BHAVISHYA_INIT", "app-async-init CRASHED: ${e.message}", e)
            }
        }, "app-async-init").start()
    }

    private var networkListener: NetworkUtils.OnNetworkStatusChangedListener? = null

    /**
     * Listen for network recovery and automatically re-initialize channels.
     * Fixes channel initialization failures when booting with no network, and reconnects channels after network outages.
     */
    private fun registerNetworkCallback() {
        networkListener = object : NetworkUtils.OnNetworkStatusChangedListener {
            override fun onConnected(networkType: NetworkUtils.NetworkType?) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (KVUtils.hasLlmConfig()) {
                        XLog.i(TAG, "Network recovered (${networkType?.name}), checking and reconnecting dropped channels")
                        ChannelManager.reconnectIfNeeded()
                    }
                }, 2000)
            }

            override fun onDisconnected() {
                XLog.w(TAG, "Network disconnected")
            }
        }
        NetworkUtils.registerNetworkStatusChangedListener(networkListener)
    }

}
