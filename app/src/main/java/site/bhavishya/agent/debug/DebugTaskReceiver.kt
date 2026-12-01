// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import site.bhavishya.agent.service.AutoReplyManager
import site.bhavishya.agent.support.DebugReportManager
import site.bhavishya.agent.tool.ToolRegistry
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/**
 * Debug-only broadcast receiver for triggering tasks via ADB without UI interaction.
 *
 * Usage:
 *   adb shell am broadcast -a site.bhavishya.agent.DEBUG_TASK --es task "open my camera"
 *
 * Set Cloud LLM config (any provider):
 *   adb shell am broadcast -a site.bhavishya.agent.DEBUG_TASK --es task "config:" \
 *     --es api_key "sk-..." --es model_name "gpt-4o-mini"
 *
 * With custom base URL (OpenRouter, Groq, Ollama, etc.):
 *   adb shell am broadcast -a site.bhavishya.agent.DEBUG_TASK --es task "config:" \
 *     --es api_key "sk-..." --es base_url "https://api.openrouter.ai/v1" --es model_name "google/gemini-2.5-flash"
 */
class DebugTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!site.bhavishya.agent.BuildConfig.DEBUG) return
        val accessibilityAction = intent.getStringExtra("accessibility_action")?.trim().orEmpty()
        if (accessibilityAction.isNotEmpty()) {
            runAsync("debug-accessibility") {
                try {
                    require(accessibilityAction in setOf("inspect", "compare_navigation", "prepare_navigation", "navigate_contact")) { "Unknown accessibility diagnostic action" }
                    val service = site.bhavishya.agent.service.BhavishyaAccessibilityService.getInstance()
                        ?: error("Accessibility service is not connected; enable Bhavishya in Accessibility settings")
                    when (accessibilityAction) {
                        "inspect" -> AccessibilityDiagnostics.inspect(service)
                        "prepare_navigation", "navigate_contact" -> {
                            val success = AccessibilityDiagnostics.navigateContact(
                                service,
                                intent.getStringExtra("target_package")?.trim().orEmpty(),
                                intent.getStringExtra("target_contact")?.trim().orEmpty(),
                                prepareOnly = accessibilityAction == "prepare_navigation",
                            )
                            check(success) { "Contact navigation failed; see diagnostic log" }
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                android.widget.Toast.makeText(context, "Navigation complete; no message sent", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        "compare_navigation" -> AccessibilityDiagnostics.compareNavigation(
                            service,
                            intent.getStringExtra("target_package")?.trim().orEmpty(),
                            intent.getStringExtra("target_contact")?.trim().orEmpty(),
                        )
                    }
                } catch (e: Exception) {
                    XLog.e("A11yDiagnostics", "Accessibility diagnostic failed: action=$accessibilityAction", e)
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(context, e.message ?: "Accessibility diagnostic failed", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            return
        }
        val directTool = intent.getStringExtra("tool")?.trim().orEmpty()
        val paramsJson = firstNonBlank(
            decodeBase64Extra(intent, "params_b64"),
            intent.getStringExtra("params_json")?.trim()
        ).orEmpty()
        val backendAction = intent.getStringExtra("backend_action")?.trim().orEmpty()
        val supportAction = intent.getStringExtra("support_action")?.trim().orEmpty()
        val simulateMessage = intent.getStringExtra("simulate_message")?.trim().orEmpty()
        val task = intent.getStringExtra("task") ?: "open my camera"
        breadcrumb(
            context,
            "received tool=$directTool backend_action=$backendAction support_action=$supportAction simulate_contact=${intent.getStringExtra("simulate_contact").orEmpty()} simulate_message=$simulateMessage task=$task"
        )
        if (supportAction.isNotEmpty()) {
            handleSupportDebug(context, supportAction)
            return
        }
        if (directTool.isNotEmpty()) {
            runAsync("debug-tool-$directTool") {
                executeTool(intent, directTool, paramsJson)
            }
            return
        }
        if (simulateMessage.isNotEmpty()) {
            runAsync("debug-simulate-message") {
                simulateIncomingMessage(intent, simulateMessage)
            }
            return
        }

        XLog.i("DebugTaskReceiver", "Received debug task: $task")

        // "config:" used to set a provider/model/API key. AI now always goes through the
        // Bhavishya backend gateway, so there is nothing to configure.
        if (task.startsWith("config:")) {
            XLog.i("DebugTaskReceiver", "config: ignored — single backend LLM gateway")
            return
        }

        if (task == "cancel:" || task == "__cancel__") {
            try {
                val vm = site.bhavishya.agent.BhavishyaApplication.appViewModelInstance
                vm.stopTask()
                vm.clearTaskCallback()
                XLog.i("DebugTaskReceiver", "Debug task cancellation requested")
                breadcrumb(context, "cancel requested")
            } catch (e: Exception) {
                XLog.e("DebugTaskReceiver", "Failed to cancel debug task", e)
            }
            return
        }

        try {
            val vm = site.bhavishya.agent.BhavishyaApplication.appViewModelInstance
            vm.startTask(task, "debug_${System.currentTimeMillis()}") { /* no UI callback for debug */ }
            XLog.i("DebugTaskReceiver", "Task started: $task")
        } catch (e: Exception) {
            XLog.e("DebugTaskReceiver", "Failed to start task", e)
        }
    }

    private fun runAsync(name: String, block: () -> Unit) {
        val pending = goAsync()
        Thread({
            try {
                block()
            } catch (e: Exception) {
                XLog.e("DebugTaskReceiver", "Async debug action failed: $name", e)
            } finally {
                pending.finish()
            }
        }, name).start()
    }

    private fun executeTool(intent: Intent, toolName: String, paramsJson: String) {
        try {
            val params = mutableMapOf<String, Any>()
            if (paramsJson.isNotEmpty()) {
                val json = JSONObject(paramsJson)
                json.keys().forEach { key ->
                    val value = json.get(key)
                    when (value) {
                        JSONObject.NULL -> {}
                        is Int, is Long, is Double, is Boolean -> params[key] = value
                        else -> params[key] = value.toString()
                    }
                }
            }
            intent.extras?.keySet()
                ?.filter { it.startsWith("param_") }
                ?.forEach { key ->
                    val paramName = key.removePrefix("param_")
                    val value = intent.extras?.get(key)
                    if (!paramName.isNullOrEmpty() && value != null) {
                        params[paramName] = value.toString()
                    }
                }

            XLog.i("DebugTaskReceiver", "Executing debug tool: $toolName params=$params")
            breadcrumb(site.bhavishya.agent.BhavishyaApplication.instance, "executeTool start tool=$toolName params=$params")
            val result = ToolRegistry.getInstance().executeTool(toolName, params)
            if (result.isSuccess) {
                XLog.i("DebugTaskReceiver", "Debug tool success: $toolName -> ${result.data}")
                breadcrumb(site.bhavishya.agent.BhavishyaApplication.instance, "executeTool success tool=$toolName data=${result.data}")
            } else {
                XLog.w("DebugTaskReceiver", "Debug tool failed: $toolName -> ${result.error}")
                breadcrumb(site.bhavishya.agent.BhavishyaApplication.instance, "executeTool fail tool=$toolName error=${result.error}")
            }
        } catch (e: Exception) {
            XLog.e("DebugTaskReceiver", "Failed to execute debug tool", e)
            breadcrumb(site.bhavishya.agent.BhavishyaApplication.instance, "executeTool exception tool=$toolName error=${e.message}")
        }
    }

    private fun simulateIncomingMessage(intent: Intent, simulateMessage: String) {
        try {
            val contact = intent.getStringExtra("simulate_contact")?.trim().orEmpty()
            if (contact.isEmpty()) {
                XLog.w("DebugTaskReceiver", "simulate_message ignored because simulate_contact is empty")
                return
            }
            val app = intent.getStringExtra("simulate_app")?.trim().orEmpty().ifEmpty { "WhatsApp" }
            val ensureTargetEnabled = intent.getBooleanExtra("simulate_enable", true)
            XLog.i(
                "DebugTaskReceiver",
                "Simulating incoming message: contact=$contact app=$app ensureTargetEnabled=$ensureTargetEnabled message='$simulateMessage'"
            )
            breadcrumb(
                site.bhavishya.agent.BhavishyaApplication.instance,
                "simulateIncomingMessage contact=$contact app=$app ensureTargetEnabled=$ensureTargetEnabled message=$simulateMessage"
            )
            AutoReplyManager.getInstance().debugSimulateIncomingMessage(
                app,
                contact,
                simulateMessage,
                ensureTargetEnabled,
            )
        } catch (e: Exception) {
            XLog.e("DebugTaskReceiver", "Failed to simulate incoming message", e)
        }
    }

    private fun handleSupportDebug(context: Context, action: String) {
        try {
            when (action.lowercase()) {
                "build_debug_report" -> {
                    val output = DebugReportManager.buildReport(context)
                    XLog.i(
                        "DebugTaskReceiver",
                        "Built debug report: ${output.absolutePath} (${output.length()} bytes)"
                    )
                    breadcrumb(context, "support build_debug_report path=${output.absolutePath} bytes=${output.length()}")
                }
                else -> {
                    XLog.w("DebugTaskReceiver", "Unknown support_action=$action")
                    breadcrumb(context, "support unknown action=$action")
                }
            }
        } catch (e: Exception) {
            XLog.e("DebugTaskReceiver", "Failed support_action=$action", e)
            breadcrumb(context, "support exception action=$action error=${e.message}")
        }
    }

    private fun decodeBase64Extra(intent: Intent, key: String): String? {
        val encoded = intent.getStringExtra(key)
        if (encoded.isNullOrBlank()) return null
        return try {
            String(Base64.decode(encoded, Base64.DEFAULT)).trim()
        } catch (e: IllegalArgumentException) {
            XLog.w("DebugTaskReceiver", "Invalid base64 extra for $key", e)
            null
        }
    }

    private fun firstNonBlank(vararg values: String?): String? {
        for (value in values) {
            if (!value.isNullOrBlank()) return value.trim()
        }
        return null
    }

    private fun breadcrumb(context: Context?, message: String) {
        if (context == null) return
        runCatching {
            val dir = File(context.cacheDir, "debug_reports").apply { mkdirs() }
            val file = File(dir, "debug-receiver.log")
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            file.appendText("[$timestamp] $message\n")
        }
    }
}
