// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult

/**
 * Asks the user a short question in the notch island and waits for the answer, so the task
 * keeps going without the user ever opening the Bhavishya app.
 */
class AskUserTool : BaseTool() {

    companion object {
        private const val TIMEOUT_MS = 3 * 60_000L
    }

    override fun getName(): String = "ask_user"

    override fun getDisplayName(): String = "Asking you"

    override fun getDescriptionEN(): String =
        "Ask the user one short question and wait for the answer (shown in the on-screen notch; " +
            "the user taps an option or speaks). Use it whenever you need a choice, a missing detail, " +
            "or consent mid-task (which contact, which item, permission dialogs, confirm before paying or sending). " +
            "Keep the question under 12 words and give 2-4 short options when the choices are known."

    override fun getDescriptionCN(): String = getDescriptionEN()

    override fun getParameters(): List<ToolParameter> = listOf(
        ToolParameter("question", "string", "The question, short and plain", true),
        ToolParameter("options", "string", "Optional choices separated by |, e.g. \"Allow|Don't allow\"", false),
        ToolParameter("kind", "string", "Optional. \"payment\" only when you have stopped on a payment/checkout page so the user can pay themselves (shows Momo's payment card).", false),
    )

    override fun execute(params: @JvmSuppressWildcards Map<String, Any>): ToolResult {
        val question = requireString(params, "question").trim()
        if (question.isEmpty()) return ToolResult.error("question is empty")
        val options = optionalString(params, "options", "")
            .split('|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(4)
        val kind = optionalString(params, "kind", "").trim().lowercase()
        val answer = FloatingCircleManager.askBlocking(question, options, TIMEOUT_MS, kind)
            ?: return ToolResult.error(
                "The user did not answer. Do not guess: stop and finish, asking this question in your final reply."
            )
        return ToolResult.success("User answered: $answer")
    }
}
