// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.model.chat.request.ChatRequest
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.agent.llm.LlmSessionManager
import site.bhavishya.agent.agent.llm.ScreenshotVision
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.XLog

/**
 * Layer 3 of a skill run, used only after the phone-side search failed: one AI call that picks,
 * from the current screen's element list, the element doing the saved step's job. Never on a
 * screen with a password field. A low-confidence answer means "stop and tell the user".
 */
object AiHeal {
    private const val TAG = "SkillAiHeal"
    private const val MAX_ELEMENTS = 80

    private const val SYSTEM = "You repair one step of a saved phone automation. The app changed and the saved " +
        "element was not found. From the numbered list of elements now on screen, pick the ONE element that does " +
        "the same job as the saved target. If none clearly does, answer index -1. Never pick something that does " +
        "a different action (for example Cancel instead of Save). Reply with JSON only: {\"index\": <number>, \"confidence\": <0 to 1>}"

    fun pick(svc: BhavishyaAccessibilityService, skill: TaughtSkill, step: SkillStep, want: Find): NodeFinder.Seen? {
        val all = NodeFinder.snapshot(svc)
        if (all.any { it.node.isPassword }) {
            XLog.i(TAG, "screen has a password field; AI not asked")
            return null
        }
        val cands = all.filter { s ->
            if (step.action == StepAction.SET_TEXT) s.facts.editable
            else s.facts.clickable || s.facts.text != null || s.facts.desc != null
        }.take(MAX_ELEMENTS)
        if (cands.isEmpty()) return null
        val list = cands.mapIndexed { i, s ->
            val f = s.facts
            listOfNotNull(
                "$i",
                f.cls?.substringAfterLast('.'),
                (f.text ?: f.label)?.let { "text=\"${it.take(60)}\"" },
                f.desc?.let { "desc=\"${it.take(60)}\"" },
                f.id?.substringAfter(":id/")?.let { "id=$it" },
                if (f.clickable) "tappable" else null,
                if (f.editable) "input" else null,
            ).joinToString(" | ")
        }.joinToString("\n")
        val target = listOfNotNull(
            want.text?.let { "text=\"$it\"" },
            want.label?.let { "inner text=\"$it\"" },
            want.desc?.let { "desc=\"$it\"" },
            want.id?.substringAfter(":id/")?.let { "id=$it" },
            want.cls?.substringAfterLast('.')?.let { "type=$it" },
        ).joinToString(", ")
        val user = "Skill: ${skill.name} (app ${skill.appLabel})\n" +
            "Step: ${step.action.key}${if (step.risk) " (submits/saves)" else ""}\n" +
            "Saved target: $target\n\nElements on screen now:\n$list"
        val started = System.currentTimeMillis()
        val answer = LlmSessionManager.singleShotCloud(SYSTEM, user, 0.0)
        XLog.i(TAG, "AI answered in ${System.currentTimeMillis() - started} ms: ${answer?.take(80)}")
        if (answer == null) return null
        val index = Regex("\"index\"\\s*:\\s*(-?\\d+)").find(answer)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val confidence = Regex("\"confidence\"\\s*:\\s*([0-9.]+)").find(answer)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        if (index !in cands.indices) return null
        val min = if (step.risk) 0.85 else 0.7
        if (confidence < min) {
            XLog.w(TAG, "AI not sure enough ($confidence < $min); stopping instead")
            return null
        }
        val picked = cands[index]
        if (step.risk) {
            // A submit must still look like the saved one.
            val saved = want.text ?: want.label ?: want.desc
            val now = picked.facts.text ?: picked.facts.label ?: picked.facts.desc
            if (saved != null && TextMatch.similarity(saved, now) < 0.5 && !TextMatch.looksRisky(now)) {
                XLog.w(TAG, "AI pick '$now' doesn't look like '$saved' for a risky step; refused")
                return null
            }
        }
        XLog.i(TAG, "AI picked #$index '${picked.facts.text ?: picked.facts.label ?: picked.facts.desc}' conf=$confidence")
        return picked
    }
}

/**
 * Data rows from free text or a photo (a register page, a WhatsApp list), with one AI call. Used
 * only when [RowsParser] could not read the text on the phone. The user always sees the rows before
 * anything runs.
 */
object AiRows {
    private const val TAG = "SkillAiRows"

    private fun system(vars: List<String>) = "Extract data rows for a phone automation. Each row needs these fields: " +
        vars.joinToString(", ") + ". Read every entry in the input, in order. Keep names and numbers exactly as written " +
        "(fix only obvious spacing). Leave a field empty if it is missing. Reply with JSON only: an array of objects " +
        "with exactly those keys, values as strings. No other text."

    fun fromText(text: String, vars: List<String>): List<Map<String, String>>? {
        if (vars.isEmpty() || text.isBlank()) return null
        val answer = LlmSessionManager.singleShotCloud(system(vars), text.take(6_000), 0.0) ?: return null
        return parse(answer, vars)
    }

    fun fromImage(path: String, vars: List<String>, note: String): List<Map<String, String>>? {
        if (vars.isEmpty()) return null
        val image = ScreenshotVision.imageMessage(path, "Photo with the data to read." + if (note.isNotBlank()) " Note: $note" else "")
            ?: return null
        val messages: List<ChatMessage> = listOf(SystemMessage.from(system(vars)), image, UserMessage.from("Read the rows now."))
        return try {
            val answer = LlmSessionManager.createCloudChatModel(0.0)
                .chat(ChatRequest.builder().messages(messages).build())
                .aiMessage().text()
            parse(answer ?: return null, vars)
        } catch (e: Exception) {
            XLog.e(TAG, "photo rows failed", e)
            null
        }
    }

    fun lastError(): String? = LlmSessionManager.lastError

    private fun parse(answer: String, vars: List<String>): List<Map<String, String>>? {
        val start = answer.indexOf('[')
        val end = answer.lastIndexOf(']')
        if (start < 0 || end <= start) {
            XLog.w(TAG, "no JSON array in answer")
            return null
        }
        return try {
            val arr = JSONArray(answer.substring(start, end + 1))
            (0 until arr.length()).mapNotNull { i ->
                val o: JSONObject = arr.optJSONObject(i) ?: return@mapNotNull null
                val row = vars.associateWith { v -> o.optString(v, "").trim() }
                if (row.values.all { it.isEmpty() }) null else row
            }.take(RowsParser.MAX_ROWS)
        } catch (e: Exception) {
            XLog.w(TAG, "rows JSON unreadable", e)
            null
        }
    }
}
