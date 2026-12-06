// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.utils

/**
 * The short spoken form of a final answer: the result in a sentence or two, plus the question
 * if the user has to reply. The screen is mentioned only when a list was left out.
 */
object SpokenBrief {
    private const val MAX = 170
    private const val MAX_WITH_QUESTION = 230
    private const val SHORT = 25
    private const val SENTENCES = 2
    private const val LIST_WORTH_MENTIONING = 3
    private val symbols = Regex("[\\p{So}\\p{Cs}\\x{FE0F}\\x{200D}]")
    private val spaces = Regex("\\s+")
    private val listMarker = Regex("^(•|-|\\d+[.)])\\s*")
    private val filler = Regex("^(task completed( successfully)?|done|success(fully)?|बहुत बढ़िया)[.!]*$", RegexOption.IGNORE_CASE)
    private val sentenceEnd = Regex("(?<=[.!?।])\\s+")

    private class Sentence(val text: String, val listItem: Boolean)

    fun of(answer: String): String {
        val sentences = sentences(answer)
        // Skip openers that say nothing ("Task completed!") and headings ("Details:").
        val index = sentences.indexOfFirst { !filler.matches(it.text) && !it.text.endsWith(":") }
        if (index < 0) return sentences.firstOrNull()?.text?.trimEnd(':') ?: answer.take(MAX)
        val items = sentences.count { it.listItem }
        // One list item is not the result; say what is there instead.
        if (sentences[index].listItem && items >= LIST_WORTH_MENTIONING) return "हो गया, $items points की list screen पर है"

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
            line = line.trimEnd('.', '।', ':') + stop + "पूरी list screen पर है"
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
