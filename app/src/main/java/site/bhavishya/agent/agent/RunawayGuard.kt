// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

/**
 * Q173 (as changed by the user): a task that is working is never cut short — an order flow (search → pick → cart →
 * login → OTP → address → confirm) easily takes 25+ rounds. A task stops early only when it is not getting anywhere:
 * the same screens repeating (StuckDetector), 3 actions that changed nothing, or the screen unreadable twice in a
 * row. Above that, a backstop: the user's own token budget (Settings → Budget) when set, else [DEFAULT_MAX_TOKENS];
 * and [MAX_ROUNDS] rounds. The session test had one search run 47 rounds / 1.16M tokens while going nowhere.
 */
object RunawayGuard {
    const val MAX_ROUNDS = 60
    const val DEFAULT_MAX_TOKENS = 1_200_000

    /** The token backstop: the user's budget when they set one (TaskBudget enforces it), else the default. */
    fun maxTokens(): Int = if (TaskBudget.getConfiguredMaxTokens() != null) Int.MAX_VALUE else DEFAULT_MAX_TOKENS
}
