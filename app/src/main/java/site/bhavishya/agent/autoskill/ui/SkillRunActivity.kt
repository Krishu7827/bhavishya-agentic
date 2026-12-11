// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import site.bhavishya.agent.R
import site.bhavishya.agent.autoskill.SkillNotices
import site.bhavishya.agent.autoskill.SkillRunner
import site.bhavishya.agent.autoskill.SkillStore
import site.bhavishya.agent.autoskill.TaughtSkill
import site.bhavishya.agent.utils.XLog

/**
 * No screen of its own: the reminder's tap lands here (Android asks to unlock first), and that tap
 * is the user's go-ahead, so the skill starts at once. A skill that needs data rows opens its run
 * page instead, because rows must be seen before anything is submitted.
 */
class SkillRunActivity : ComponentActivity() {
    companion object {
        private const val TAG = "SkillRunActivity"
        private const val EXTRA_ID = "skill_id"
        private const val EXTRA_SOURCE = "source"

        fun intent(context: Context, skillId: String, source: SkillRunner.Source): Intent =
            Intent(context, SkillRunActivity::class.java)
                .putExtra(EXTRA_ID, skillId)
                .putExtra(EXTRA_SOURCE, source.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_ID)
        val source = runCatching { SkillRunner.Source.valueOf(intent.getStringExtra(EXTRA_SOURCE) ?: "") }
            .getOrDefault(SkillRunner.Source.MANUAL)
        XLog.i(TAG, "tap to run id=$id source=$source")
        id?.let { SkillNotices.clearReminder(it) }
        val skill = SkillStore.get(id)
        when {
            skill == null -> SkillNotices.toast(SkillNotices.t(R.string.sk_err_gone))
            skill.vars.isNotEmpty() -> startActivity(SkillsActivity.runIntent(this, skill.id, ""))
            else -> {
                val reason = SkillUiRun.launch(this, skill, emptyList(), source)
                if (reason != null) {
                    SkillNotices.toast(reason)
                    startActivity(SkillsActivity.editIntent(this, skill.id))
                }
            }
        }
        finish()
    }
}

/** Starts a run whose result goes to the notification shade (runs not started from chat or voice). */
object SkillUiRun {
    fun launch(context: Context, skill: TaughtSkill, rows: List<Map<String, String>>, source: SkillRunner.Source): String? =
        SkillRunner.start(context, skill, rows, source, ownsTaskLock = false, listener = object : SkillRunner.Listener {
            override fun onDone(outcome: SkillRunner.Outcome) {
                SkillNotices.result(skill.name, outcome.message(), outcome.allOk, skill.id)
            }
        })
}
