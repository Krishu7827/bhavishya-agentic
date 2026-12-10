// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.utils

/**
 * The short spoken form of a final answer: the result in a sentence or two, plus the question
 * if the user has to reply. The screen is mentioned only when a list was left out.
 */
object SpokenBrief {
    // v4 (Q122/Q134): one short sentence is spoken at the end of a task.
    private const val MAX = 130
    private const val MAX_WITH_QUESTION = 200
    private const val SHORT = 25
    private const val SENTENCES = 1
    private const val CARD_MAX = 90
    private const val CARD_ROWS = 5
    private const val ROW_MAX = 60
    private const val LIST_WORTH_MENTIONING = 3
    private val symbols = Regex("[\\p{So}\\p{Cs}\\x{FE0F}\\x{200D}]")
    private val spaces = Regex("\\s+")
    private val listMarker = Regex("^(•|-|\\d+[.)])\\s*")
    private val filler = Regex("^(task completed( successfully)?|done|success(fully)?|बहुत बढ़िया)[.!]*$", RegexOption.IGNORE_CASE)
    private val sentenceEnd = Regex("(?<=[.!?।])\\s+")

    private class Sentence(val text: String, val listItem: Boolean)

    /**
     * The one line on Momo's card after a task ("Alarm 7 baje laga diya"): the result's first real
     * sentence, cut to ~90 characters. A question the user must answer is kept whole.
     */
    fun cardLine(answer: String): String {
        val spoken = of(answer)
        if (spoken.trimEnd().endsWith("?")) return spoken
        if (spoken.length <= CARD_MAX) return spoken
        val at = spoken.lastIndexOf(' ', CARD_MAX)
        return spoken.take(if (at > CARD_MAX / 2) at else CARD_MAX).trimEnd(',', ';', ' ', '।', '.') + "…"
    }

    /**
     * Q166: what Momo's answer card shows — the one line, then up to [CARD_ROWS] list rows ("• …") and "+N more".
     * Before this the card said "the list is on screen" and left after 2.5 s, so the list was never seen.
     */
    fun cardText(answer: String): String {
        val rows = MarkdownLite.plain(answer)
            .replace(symbols) { if (it.value == "°") it.value else "" }
            .lines().map { it.replace(spaces, " ").trim() }
            .filter { listMarker.containsMatchIn(it) }
            .map { it.replace(listMarker, "").trim() }
            .filter { it.isNotEmpty() }
        val head = cardLine(answer)
        if (rows.size < 2) return head
        val shown = rows.take(CARD_ROWS).joinToString("\n") { "• " + if (it.length > ROW_MAX) it.take(ROW_MAX).trimEnd() + "…" else it }
        val more = if (rows.size > CARD_ROWS) "\n" + say(site.bhavishya.agent.R.string.brief_more_rows, rows.size - CARD_ROWS) else ""
        // The head may itself be a list row ("1. …") or the "list is on screen" line; then the rows say it all.
        val headIsRow = rows.any { head.startsWith(it.take(20)) } || head == say(site.bhavishya.agent.R.string.brief_list_count, rows.size)
        return (if (headIsRow) "" else head.removeSuffix(say(site.bhavishya.agent.R.string.brief_list_on_screen)).trimEnd('।', ' ', '.') + "\n") + shown + more
    }

    /** Lines Momo says, in the app's language (Q176b — no hard-coded Hindi). */
    private fun say(id: Int, vararg args: Any): String = runCatching {
        site.bhavishya.agent.ui.momo.MomoLocale.text(site.bhavishya.agent.BhavishyaApplication.instance, id, *args)
    }.getOrDefault("")

    fun of(answer: String): String {
        val sentences = sentences(answer)
        // Skip openers that say nothing ("Task completed!") and headings ("Details:").
        val index = sentences.indexOfFirst { !filler.matches(it.text) && !it.text.endsWith(":") }
        if (index < 0) return sentences.firstOrNull()?.text?.trimEnd(':') ?: answer.take(MAX)
        val items = sentences.count { it.listItem }
        // One list item is not the result; say what is there instead.
        if (sentences[index].listItem && items >= LIST_WORTH_MENTIONING) return say(site.bhavishya.agent.R.string.brief_list_count, items)

        var line = sentences[index].text
        var next = index + 1
        var taken = 1
        while (next < sentences.size && (taken < SENTENCES || line.length < SHORT)) {
            val more = sentences[next]
            if (more.listItem || more.text.endsWith(":") || line.length + more.text.length >= MAX) break
            line += " " + more.text
            next++
            taken++
        }
        if (line.length > MAX) {
            val at = line.lastIndexOf(' ', MAX)
            line = line.take(if (at > MAX / 2) at else MAX).trimEnd(',', ';', ' ') + "…"
        }
        val rest = sentences.drop(next)
        // Something is being asked: the user has to hear that.
        val question = rest.firstOrNull { it.text.endsWith("?") }?.text
        if (question != null && !line.endsWith("?") && line.length + question.length < MAX_WITH_QUESTION) {
            line += " $question"
        }
        if (rest.count { it.listItem } >= LIST_WORTH_MENTIONING) {
            val stop = if (line.endsWith("?") || line.endsWith("!") || line.endsWith("…")) " " else "। "
            line = line.trimEnd('.', '।', ':') + stop + say(site.bhavishya.agent.R.string.brief_list_on_screen)
        }
        return line
    }

    private fun sentences(answer: String): List<Sentence> {
        val out = mutableListOf<Sentence>()
        MarkdownLite.plain(answer)
            .replace(symbols) { if (it.value == "°") it.value else "" }
            .lines()
            .map { it.replace(spaces, " ").trim() }
            .filter { it.isNotEmpty() }
            .forEach { raw ->
                val listItem = listMarker.containsMatchIn(raw)
                val parts = mutableListOf<String>()
                for (piece in raw.replace(listMarker, "").trim().split(sentenceEnd)) {
                    // "Super Smash Bros. Version" in quotes or brackets is one sentence.
                    val open = parts.lastOrNull()?.let { p ->
                        p.count { it == '"' } % 2 == 1 || p.count { it == '(' } > p.count { it == ')' }
                    } == true
                    if (open) parts[parts.lastIndex] = parts.last() + " " + piece else parts.add(piece)
                }
                parts.map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(Sentence(it, listItem)) }
            }
        return out
    }
}
