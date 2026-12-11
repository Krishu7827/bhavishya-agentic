// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import kotlin.math.hypot

/** What is known about one element on the current screen. [x], [y]: its centre as 0..1 of the screen. */
data class NodeFacts(
    val id: String?,
    val text: String?,
    val desc: String?,
    val cls: String?,
    /** Text found inside it when it has none itself (a button made of an icon and a label). */
    val label: String?,
    val x: Float,
    val y: Float,
    val clickable: Boolean,
    val editable: Boolean,
)

/**
 * Scores how well an on-screen element matches a saved [Find]. Several signals add up, so a moved
 * button (same id and text, new place) or a renamed id (same text) is still found, while a
 * different element with only a similar position is not. Pure Kotlin, unit-tested.
 */
object LocatorScore {
    /** Enough to act on in the normal (fast) pass. */
    const val MIN = 40
    /** Enough in the recovery pass, where a changed id is not held against the element. */
    const val MIN_RELAXED = 30
    /** Two elements closer than this are a tie. */
    const val TIE = 5

    /**
     * @param mustText the saved text came from a variable (a shop name): only that text may match.
     * @param relaxed recovery pass: ignore a changed id.
     */
    fun score(want: Find, got: NodeFacts, mustText: Boolean, relaxed: Boolean): Int {
        var s = 0
        val wantId = want.id?.takeIf { it.isNotBlank() }
        if (wantId != null) {
            if (got.id == wantId) s += 50
            else if (!relaxed && !got.id.isNullOrBlank()) s -= 10
        }

        val wantText = want.text?.takeIf { it.isNotBlank() }
        if (wantText != null) {
            val sim = maxOf(
                TextMatch.similarity(wantText, got.text),
                TextMatch.similarity(wantText, got.label) * 0.95,
                TextMatch.similarity(wantText, got.desc) * 0.9,
            )
            when {
                sim >= 0.999 -> s += 40
                sim >= 0.85 -> s += 30
                sim >= 0.7 -> s += 18
                else -> {
                    if (mustText) return 0
                    s -= 20
                }
            }
            if (mustText && sim < 0.7) return 0
        }

        val wantDesc = want.desc?.takeIf { it.isNotBlank() }
        if (wantDesc != null) {
            val sim = maxOf(TextMatch.similarity(wantDesc, got.desc), TextMatch.similarity(wantDesc, got.text) * 0.9)
            when {
                sim >= 0.999 -> s += 30
                sim >= 0.8 -> s += 18
            }
        }

        val wantLabel = want.label?.takeIf { it.isNotBlank() }
        if (wantText == null && wantLabel != null) {
            val sim = maxOf(TextMatch.similarity(wantLabel, got.label), TextMatch.similarity(wantLabel, got.text))
            when {
                sim >= 0.999 -> s += 30
                sim >= 0.8 -> s += 18
            }
        }

        if (!want.cls.isNullOrBlank() && shortClass(want.cls) == shortClass(got.cls)) s += 5

        if (want.x >= 0f && want.y >= 0f && got.x >= 0f && got.y >= 0f) {
            val d = hypot((want.x - got.x).toDouble(), (want.y - got.y).toDouble())
            s += when {
                d < 0.05 -> 12
                d < 0.15 -> 6
                d > 0.5 -> -4
                else -> 0
            }
        }
        if (want.editable && !got.editable) s -= 40
        return s
    }

    private fun shortClass(c: String?): String = c?.substringAfterLast('.') ?: ""

    class Scored<T>(val item: T, val score: Int, val facts: NodeFacts)

    /**
     * The single best element, or null. When two different elements tie, the one nearer the saved
     * place wins; with no saved place, [strict] (risky steps) refuses to guess.
     */
    fun <T> best(cands: List<Scored<T>>, want: Find, min: Int, strict: Boolean): Scored<T>? {
        val ok = cands.filter { it.score >= min }.sortedByDescending { it.score }
        if (ok.isEmpty()) return null
        val top = ok[0]
        val rivals = ok.drop(1).filter { it.score > top.score - TIE }
        if (rivals.isEmpty()) return top
        if (want.x >= 0f && want.y >= 0f) {
            val all = listOf(top) + rivals
            val nearest = all.minByOrNull { hypot((want.x - it.facts.x).toDouble(), (want.y - it.facts.y).toDouble()) }!!
            val nd = hypot((want.x - nearest.facts.x).toDouble(), (want.y - nearest.facts.y).toDouble())
            val secondNearest = all.filter { it !== nearest }
                .minOf { hypot((want.x - it.facts.x).toDouble(), (want.y - it.facts.y).toDouble()) }
            // Clearly nearer, or not a risky step: take it.
            if (!strict || secondNearest - nd > 0.08) return nearest
            return null
        }
        return if (strict) null else top
    }
}
