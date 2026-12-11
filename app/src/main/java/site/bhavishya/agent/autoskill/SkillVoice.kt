// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import site.bhavishya.agent.utils.XLog

/**
 * Starting a skill by voice or chat, on the phone (no AI): "punch in chalao", "start my store
 * routine", or exactly one of the skill's phrases. A phrase inside a longer sentence starts it only
 * with a run word (chalao / start / run / karo …) and no question word, so "store routine kab
 * hai?" still goes to Momo as a normal question.
 */
object SkillVoice {
    private const val TAG = "SkillVoice"
    private const val MIN_PHRASE = 3

    class Match(val skill: TaughtSkill, val phrase: String, val rest: String)

    private val RUN_WORDS = listOf(
        "run", "start", "execute", "chalao", "chala", "chalado", "chala do", "chalaao", "shuru", "shuru karo",
        "karo", "kar do", "kardo", "kro", "kr do", "chalu", "chalu karo",
        "चलाओ", "चला", "चला दो", "शुरू", "शुरू करो", "करो", "कर दो", "चालू",
    )
    private val QUESTION_WORDS = listOf(
        "what", "when", "how", "why", "which", "who", "kya", "kab", "kaise", "kyu", "kyun", "kaun", "kitna", "kitne",
        "क्या", "कब", "कैसे", "क्यों", "कौन", "कितना",
    )

    /** Pure matching over [skills]; used by [match] and by tests. */
    fun matchIn(text: String, skills: List<TaughtSkill>): Match? {
        val n = TextMatch.norm(text)
        if (n.length < MIN_PHRASE) return null
        val question = text.contains('?') || QUESTION_WORDS.any { TextMatch.containsWords(n, it) }
        var best: Match? = null
        var bestLen = 0
        for (skill in skills) {
            for (p in (skill.voice + skill.name)) {
                val pn = TextMatch.norm(p)
                if (pn.length < MIN_PHRASE) continue
                if (n != pn) {
                    if (question || !TextMatch.containsWords(n, pn)) continue
                    val outside = " $n ".replaceFirst(" $pn ", " ").trim()
                    if (RUN_WORDS.none { TextMatch.containsWords(outside, it) }) continue
                }
                // Longest phrase wins ("store routine evening" over "store routine").
                if (best == null || pn.length > bestLen) {
                    best = Match(skill, p, restOf(text, p))
                    bestLen = pn.length
                }
            }
        }
        return best
    }

    fun match(text: String): Match? {
        val skills = try {
            SkillStore.all()
        } catch (e: Exception) {
            XLog.e(TAG, "skills unreadable", e)
            return null
        }
        if (skills.isEmpty()) return null
        return matchIn(text, skills)?.also { XLog.i(TAG, "'${text.take(60)}' → skill ${it.skill.id} via '${it.phrase}'") }
    }

    /** The data part: what comes after the phrase, without a run word at its end ("Sharma 12, Gupta 8"). */
    fun restOf(text: String, phrase: String): String {
        val idx = text.lowercase().indexOf(phrase.lowercase())
        if (idx < 0) return ""
        var rest = text.substring(idx + phrase.length).trim().trimStart(':', '-', ',', '.', '—').trim()
        for (w in RUN_WORDS.sortedByDescending { it.length }) {
            rest = rest.replace(Regex("(?i)(^|\\s)" + Regex.escape(w) + "[\\s.!]*$"), "").trim()
        }
        return rest
    }
}
