// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import java.util.Locale

/**
 * Text helpers for Skills (teach once, run many times): matching on-screen labels, spotting risky
 * buttons and secret fields, and filling `{variables}`. Pure Kotlin, no Android: JVM unit-tested.
 */
object TextMatch {
    private val NON_WORD = Regex("[^\\p{L}\\p{N}\\p{M}]+")
    private val VAR = Regex("\\{([a-z_][a-z0-9_]{0,30})\\}")

    /** Lower case, punctuation to spaces, single spaces. Hindi letters and their matras are kept. */
    fun norm(s: CharSequence?): String =
        if (s == null) "" else NON_WORD.replace(s.toString().lowercase(Locale.ROOT), " ").trim()

    fun tokens(s: CharSequence?): List<String> = norm(s).split(' ').filter { it.isNotEmpty() }

    /** True when [needle]'s words appear, in order and whole, inside [hay]. */
    fun containsWords(hay: CharSequence?, needle: CharSequence?): Boolean {
        val h = norm(hay)
        val n = norm(needle)
        if (h.isEmpty() || n.isEmpty()) return false
        return " $h ".contains(" $n ")
    }

    /**
     * 0..1, where 1 is the same words. The better of word overlap and spelling distance, so
     * "SHARMA STORES" ≈ "Sharma Store" and "Punch-In" = "punch in".
     */
    fun similarity(a: CharSequence?, b: CharSequence?): Double {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        val ta = x.split(' ').map(::stem).toSet()
        val tb = y.split(' ').map(::stem).toSet()
        val inter = ta.intersect(tb).size.toDouble()
        val jaccard = inter / (ta.size + tb.size - inter)
        val xs = x.replace(" ", "").take(MAX_EDIT)
        val ys = y.replace(" ", "").take(MAX_EDIT)
        val edit = 1.0 - levenshtein(xs, ys).toDouble() / maxOf(xs.length, ys.length)
        return maxOf(jaccard, edit)
    }

    private const val MAX_EDIT = 80

    private fun stem(w: String): String = if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    // ---------- Risky buttons (they get the run's one consent and never a blind retry) ----------

    private val RISKY = listOf(
        "submit", "save", "pay", "send", "confirm", "punch", "place order", "order now", "deliver", "delivered",
        "mark", "check in", "check out", "checkin", "checkout", "clock in", "clock out", "approve", "transfer",
        "book", "buy", "proceed", "finish", "complete", "accept", "reject", "update", "post", "upload",
        "जमा", "भेज", "भेजें", "पुष्टि", "सेव", "भुगतान", "पंच", "सबमिट", "डिलीवर",
    )

    fun looksRisky(label: CharSequence?): Boolean {
        if (label.isNullOrBlank()) return false
        return RISKY.any { containsWords(label, it) }
    }

    // ---------- Secret fields (never recorded: the user types them during the run) ----------

    private val SECRET = Regex("(^|[^a-z])(password|passwd|pwd|passcode|otp|cvv|mpin|upi_?pin|pin|secret)([^a-z]|$)")

    /** Field id, hint or description says password / PIN / OTP / CVV. "pincode" and "spinner" are not secret. */
    fun looksSecret(vararg hints: String?): Boolean =
        hints.any { h -> !h.isNullOrBlank() && SECRET.containsMatchIn(h.lowercase(Locale.ROOT)) }

    /** 4–8 digits alone, like an OTP. Such texts are never used as "it worked" markers. */
    fun looksLikeCode(s: CharSequence?): Boolean = s != null && Regex("^\\s*\\d{4,8}\\s*$").matches(s)

    // ---------- Variables ----------

    fun varsIn(template: String?): List<String> =
        if (template == null) emptyList() else VAR.findAll(template).map { it.groupValues[1] }.toList()

    fun hasVars(template: String?): Boolean = template != null && VAR.containsMatchIn(template)

    /** Replaces `{name}` with the row's value; unknown names are left as they are. */
    fun fill(template: String?, values: Map<String, String>): String? =
        template?.let { t -> VAR.replace(t) { m -> values[m.groupValues[1]] ?: m.value } }

    /** A safe variable name from what the user typed ("Shop name" → "shop_name"). */
    fun varName(raw: String?, fallback: String = "value"): String {
        val cleaned = (raw ?: "").lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_").trim('_').take(30)
        val base = cleaned.ifEmpty { fallback }
        return if (base[0].isDigit()) "v_$base".take(30) else base
    }
}
