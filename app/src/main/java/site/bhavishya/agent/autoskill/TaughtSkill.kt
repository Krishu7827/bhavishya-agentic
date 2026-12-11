// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

/**
 * A skill the user taught by doing it once. Stored as small JSON on the phone (see [SkillJson]).
 *
 * Normal runs need no AI: each step finds its element with the accessibility tree ([Find] holds
 * several ways to recognise it), acts, and waits for the screen to react. A skill with variables
 * (`{shop}`, `{qty}`) runs once per data row. Pure Kotlin.
 */
data class TaughtSkill(
    val id: String,
    val name: String,
    val appPkg: String,
    val appLabel: String,
    val steps: List<SkillStep>,
    /** Extra phrases that start it by voice or chat ("store routine", "dukaan kholo"). */
    val voice: List<String> = emptyList(),
    /** Texts that prove it worked ("Punched in", "Saved"). Checked after the last step. */
    val success: List<String> = emptyList(),
    val trigger: SkillTrigger? = null,
    /** When a step's element can't be found on the phone, ask AI once (sends that screen's labels). */
    val aiHeal: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val runs: Int = 0,
    val lastRunAt: Long = 0L,
    /** One plain line about the last run, for the list. */
    val lastResult: String = "",
    val v: Int = SCHEMA,
) {
    /** Variable names in step order, each once. */
    val vars: List<String>
        get() = steps.flatMap { TextMatch.varsIn(it.value) + TextMatch.varsIn(it.find?.text) }.distinct()

    val hasRisk: Boolean get() = steps.any { it.risk }

    companion object {
        const val SCHEMA = 1
    }
}

enum class StepAction(val key: String) {
    OPEN_APP("open_app"),
    TAP("tap"),
    LONG_TAP("long_tap"),
    SET_TEXT("set_text"),
    /** Bhavishya pauses; the user does this part (password, OTP, selfie) and taps "Aage". */
    WAIT_USER("wait_user"),
    BACK("back");

    companion object {
        fun from(key: String?): StepAction? = entries.firstOrNull { it.key == key }
    }
}

/**
 * How to recognise an element again, best first: resource id, text, description, then the text
 * inside it ([label]), its class and where it sat on screen ([x], [y] as 0..1 of the screen).
 * [text] may hold a variable (`{shop}`): then that text must match.
 */
data class Find(
    val pkg: String? = null,
    val id: String? = null,
    val text: String? = null,
    val desc: String? = null,
    val cls: String? = null,
    val label: String? = null,
    val x: Float = -1f,
    val y: Float = -1f,
    val editable: Boolean = false,
) {
    /** What a person would call it ("Punch In", "Search"). */
    val shown: String? get() = (text ?: label ?: desc)?.takeIf { it.isNotBlank() }

    val hasIdentity: Boolean
        get() = !id.isNullOrBlank() || !text.isNullOrBlank() || !desc.isNullOrBlank() || !label.isNullOrBlank()
}

data class SkillStep(
    val id: String,
    val action: StepAction,
    val find: Find? = null,
    /** SET_TEXT: the text, may be a template like "{qty}". WAIT_USER: unused. */
    val value: String? = null,
    /** What to tell the user (WAIT_USER), or the user's own note. */
    val note: String? = null,
    /** Submits / saves / pays / punches: covered by the run's one consent, never retried blindly. */
    val risk: Boolean = false,
    /** SET_TEXT: press the keyboard's Enter/Search after typing. */
    val submit: Boolean = false,
    /** If it can't be done, carry on (a popup that sometimes appears). */
    val optional: Boolean = false,
    /** 0 = default for the action. */
    val timeoutMs: Long = 0L,
)

/** A time to remind the user; tapping the reminder runs the skill. */
data class SkillTrigger(
    val hour: Int,
    val minute: Int,
    val repeat: String = REPEAT_DAILY,
    val enabled: Boolean = true,
) {
    companion object {
        const val REPEAT_DAILY = "daily"
        const val REPEAT_WEEKDAYS = "weekdays"
        const val REPEAT_ONCE = "once"
    }
}
