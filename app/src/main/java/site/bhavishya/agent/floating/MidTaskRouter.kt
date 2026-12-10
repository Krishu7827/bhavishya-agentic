// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.floating

import site.bhavishya.agent.agent.llm.LlmSessionManager
import site.bhavishya.agent.utils.XLog

/**
 * What the user meant by talking to Momo while a task runs (Q90). Decided by meaning with one
 * small LLM call, so it works in any language; a short keyword fallback covers a failed call.
 *
 *  STOP      — stop the running task
 *  RELATED   — a correction or detail for the running task → steering queue
 *  UNRELATED — a different task → waits its turn ("Next: …")
 *  URGENT    — a different task that must happen first → current one pauses, then is offered again
 */
object MidTaskRouter {
    enum class Kind { STOP, RELATED, UNRELATED, URGENT }

    private const val TAG = "MidTaskRouter"

    private const val SYSTEM = "You route what a phone user said to their assistant while it was busy with a task. " +
        "The user may speak any language or mix (Hindi, Hinglish, English, Tamil...). " +
        "Answer with exactly one word:\n" +
        "STOP = they want the running task stopped or cancelled.\n" +
        "RELATED = a correction, detail or change for the running task.\n" +
        "UNRELATED = a different, new task that can wait until the running one is done.\n" +
        "URGENT = a different task they want done first / right now, before the running one."

    private val stopWords = Regex("^(ruko|ruk jao|stop|bas|rehne do|cancel|band karo|chhodo|रुको|बस|रहने दो)[.!। ]*$", RegexOption.IGNORE_CASE)
    private val urgentWords = Regex("(^|\\s)(pehle|pahle|abhi|turant|jaldi|first|urgent|right now|immediately|पहले|अभी|तुरंत)($|\\s|[.,!?।])", RegexOption.IGNORE_CASE)

    /** Blocking (call off the main thread). Never throws. */
    fun classify(runningTask: String, spoken: String): Kind {
        val said = spoken.trim()
        if (stopWords.matches(said)) return Kind.STOP
        val answer = runCatching {
            LlmSessionManager.singleShotCloud(
                SYSTEM,
                "Running task: \"${runningTask.take(300)}\"\nUser said: \"${said.take(300)}\"\nOne word:",
                0.0,
            )
        }.getOrNull()?.uppercase()?.trim().orEmpty()
        val kind = Kind.entries.firstOrNull { answer.startsWith(it.name) } ?: Kind.entries.firstOrNull { answer.contains(it.name) }
        if (kind != null) return kind
        XLog.w(TAG, "no clear answer ('${answer.take(30)}'), using the keyword fallback")
        return if (urgentWords.containsMatchIn(said)) Kind.URGENT else Kind.RELATED
    }
}
