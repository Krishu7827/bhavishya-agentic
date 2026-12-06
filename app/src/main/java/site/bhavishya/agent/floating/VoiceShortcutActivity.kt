// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.floating

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.ui.chat.ComposeChatActivity
import site.bhavishya.agent.utils.XLog

/**
 * Target of the launcher shortcut "Speak a task" (long-press the Bhavishya icon).
 *
 * Invisible trampoline: it opens the notch island with the mic on and closes itself, so the
 * user stays on the home screen. What they say runs as a task in a new chat. Without the
 * "Display over other apps" permission there is no island, so we open the chat instead and
 * point them to that setting.
 */
class VoiceShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        val started = try {
            FloatingCircleManager.startVoiceInNewChat()
        } catch (e: Exception) {
            XLog.e("VoiceShortcut", "startVoiceInNewChat failed", e)
            false
        }
        if (!started) {
            Toast.makeText(this, site.bhavishya.agent.ui.momo.MomoLocale.text(this, site.bhavishya.agent.R.string.notch_need_overlay), Toast.LENGTH_LONG).show()
            startActivity(Intent(this, ComposeChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            runCatching { AppCapabilityCoordinator.openSystemSettings(this, AppRequirement.OVERLAY) }
        }
        finish()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }
}
