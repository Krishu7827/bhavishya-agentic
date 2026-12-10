// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

/**
 * Indian-script text → IPA phonemes in the style espeak-ng gives Piper voices (Q239), on the phone, no library.
 * All Indian scripts share one Unicode layout (क U+0915, ক U+0995, ક U+0A95, க U+0B95, క U+0C15, ಕ U+0C95,
 * ക U+0D15 …), so every script is first mapped onto Devanagari by its offset and read with one table.
 * Hindi-style rules: consonants carry "ə" unless a vowel sign or virama follows; the final "ə" and the "ə" in
 * V C ə C V are dropped (कमरा → kəmraː); anusvara becomes the nasal of the next consonant or a nasal vowel.
 * Best for Hindi / Marathi / Nepali; other scripts are an approximation. Roman letters (Hinglish, English words)
 * are read with simple Indian-reading rules (Q240), so Piper can say every line in the same voice.
 */
object IndicG2p {
    private const val NASAL = "̃"   // combining tilde: nasal vowel

    private val CONS = mapOf(
        0x15 to "k", 0x16 to "kʰ", 0x17 to "ɡ", 0x18 to "ɡʱ", 0x19 to "ŋ", 0x1A to "tʃ", 0x1B to "tʃʰ", 0x1C to "dʒ",
        0x1D to "dʒʱ", 0x1E to "ɲ", 0x1F to "ʈ", 0x20 to "ʈʰ", 0x21 to "ɖ", 0x22 to "ɖʱ", 0x23 to "ɳ", 0x24 to "t̪",
        0x25 to "t̪ʰ", 0x26 to "d̪", 0x27 to "d̪ʱ", 0x28 to "n", 0x29 to "n", 0x2A to "p", 0x2B to "pʰ", 0x2C to "b",
        0x2D to "bʱ", 0x2E to "m", 0x2F to "j", 0x30 to "ɾ", 0x31 to "r", 0x32 to "l", 0x33 to "ɭ", 0x34 to "ɻ",
        0x35 to "ʋ", 0x36 to "ʃ", 0x37 to "ʂ", 0x38 to "s", 0x39 to "ɦ",
        0x58 to "q", 0x59 to "x", 0x5A to "ɣ", 0x5B to "z", 0x5C to "ɽ", 0x5D to "ɽʱ", 0x5E to "f", 0x5F to "j",
    )
    /** Consonant + nukta (़) as two code points. */
    private val NUKTA = mapOf(0x15 to "q", 0x16 to "x", 0x17 to "ɣ", 0x1C to "z", 0x21 to "ɽ", 0x22 to "ɽʱ", 0x2B to "f", 0x2F to "j")
    private val VOWELS = mapOf(
        0x05 to "ə", 0x06 to "aː", 0x07 to "ɪ", 0x08 to "iː", 0x09 to "ʊ", 0x0A to "uː", 0x0B to "ɾɪ", 0x0C to "lɪ",
        0x0D to "ɛ", 0x0E to "e", 0x0F to "eː", 0x10 to "ɛː", 0x11 to "ɔ", 0x12 to "o", 0x13 to "oː", 0x14 to "ɔː",
    )
    private val SIGNS = mapOf(
        0x3E to "aː", 0x3F to "ɪ", 0x40 to "iː", 0x41 to "ʊ", 0x42 to "uː", 0x43 to "ɾɪ", 0x45 to "ɛ", 0x46 to "e",
        0x47 to "eː", 0x48 to "ɛː", 0x49 to "ɔ", 0x4A to "o", 0x4B to "oː", 0x4C to "ɔː",
    )
    private const val VIRAMA = 0x4D
    private const val NUKTA_SIGN = 0x3C
    private val DIGITS = listOf("शून्य", "एक", "दो", "तीन", "चार", "पाँच", "छह", "सात", "आठ", "नौ")

    private class Tok(val ipa: String, val vowel: Boolean, val inherent: Boolean = false) {
        var nasal = false
        var anusvara = false
    }

    /** Offset (0x00..0x7F) of [c] inside its Indian-script block, or -1. */
    private fun offset(c: Char): Int = if (c.code in 0x0900..0x0D7F) (c.code - 0x0900) % 0x80 else -1

    /** Whole text → IPA with " " between words and , . ? ! kept. Latin letters are dropped (callers check). */
    fun toIpa(text: String, digitsAsHindi: Boolean = true): String {
        val sb = StringBuilder()
        var word = StringBuilder()
        var latin = StringBuilder()
        fun flush() {
            if (word.isNotEmpty()) { sb.append(wordIpa(word.toString())); word = StringBuilder() }
            if (latin.isNotEmpty()) { sb.append(latinIpa(latin.toString())); latin = StringBuilder() }
        }
        for (c in text) {
            when {
                // Q240: Roman Hinglish / English words are read the way an Indian reads Roman script.
                c in 'a'..'z' || c in 'A'..'Z' -> { if (word.isNotEmpty()) flush(); latin.append(c.lowercaseChar()) }
                c == '\'' && latin.isNotEmpty() -> {}
                offset(c) in 0x66..0x6F || c in '0'..'9' -> {
                    flush()
                    if (digitsAsHindi) {
                        val d = if (c in '0'..'9') c - '0' else offset(c) - 0x66
                        if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                        sb.append(wordIpa(DIGITS[d])).append(' ')
                    }
                }
                offset(c) == 0x64 || offset(c) == 0x65 -> { flush(); sb.append(". ") }   // । ॥
                offset(c) >= 0 -> word.append(c)
                c == ',' || c == ';' || c == ':' -> { flush(); sb.append(", ") }
                c == '.' || c == '!' || c == '?' -> { flush(); sb.append(c).append(' ') }
                c.isWhitespace() || c == '-' -> { flush(); if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ') }
                else -> flush()   // Latin letters, emoji, symbols
            }
        }
        flush()
        return sb.toString().replace(Regex(" +"), " ").trim()
    }

    private fun wordIpa(w: String): String {
        val toks = mutableListOf<Tok>()
        var i = 0
        while (i < w.length) {
            val o = offset(w[i])
            when {
                o in CONS -> {
                    var ipa = CONS.getValue(o)
                    var j = i + 1
                    if (j < w.length && offset(w[j]) == NUKTA_SIGN) { ipa = NUKTA[o] ?: ipa; j++ }
                    toks += Tok(ipa, vowel = false)
                    val next = if (j < w.length) offset(w[j]) else -1
                    when {
                        next in SIGNS -> { toks += Tok(SIGNS.getValue(next), vowel = true); j++ }
                        next == VIRAMA -> j++
                        else -> toks += Tok("ə", vowel = true, inherent = true)
                    }
                    i = j
                    continue
                }
                o in VOWELS -> toks += Tok(VOWELS.getValue(o), vowel = true)
                o == 0x02 -> toks.lastOrNull { it.vowel }?.anusvara = true          // ं
                o == 0x01 -> toks.lastOrNull { it.vowel }?.nasal = true             // ँ
                o == 0x03 -> toks += Tok("ɦ", vowel = false)                        // ः
                o == 0x50 -> { toks += Tok("oː", vowel = true); toks += Tok("m", vowel = false) }   // ॐ
            }
            i++
        }
        // Schwa deletion: final, then V C ə C V from the right.
        val vowels = toks.count { it.vowel }
        // …but a cluster ending in r / y / v / l keeps it: मित्र mɪt̪ɾə, भविष्य bʱəʋɪʂjə (धर्म still dʱəɾm).
        val sz = toks.size
        val clusterKeeps = sz >= 3 && !toks[sz - 2].vowel && !toks[sz - 3].vowel && toks[sz - 2].ipa in setOf("ɾ", "j", "ʋ", "l")
        if (vowels > 1 && toks.lastOrNull()?.inherent == true && !clusterKeeps) toks.removeAt(toks.lastIndex)
        var k = toks.size - 3
        while (k >= 2) {
            val t = toks[k]
            if (t.inherent && !t.anusvara && !toks[k - 1].vowel && toks[k - 2].vowel &&
                !toks[k + 1].vowel && k + 2 < toks.size && toks[k + 2].vowel) {
                toks.removeAt(k)
                k -= 2
            } else k--
        }
        val out = StringBuilder()
        for ((n, t) in toks.withIndex()) {
            if (!t.vowel) { out.append(t.ipa); continue }
            val next = toks.getOrNull(n + 1)
            if (t.anusvara && next != null && !next.vowel) {
                out.append(t.ipa).append(homorganic(next.ipa))
            } else if (t.anusvara || t.nasal) {
                out.append(t.ipa[0]).append(NASAL).append(t.ipa.substring(1))
            } else out.append(t.ipa)
        }
        return out.toString()
    }

    /** Roman letters, longest first. Hinglish spelling is close to Hindi sounds ("kar raha hoon", "nahi"). */
    private val LATIN = listOf(
        "tion" to "ʃən", "chh" to "tʃʰ", "aa" to "aː", "ee" to "iː", "ii" to "iː", "oo" to "uː", "uu" to "uː",
        "ai" to "ɛː", "au" to "ɔː", "ei" to "eː", "wh" to "ʋ", "ck" to "k", "ch" to "tʃ", "sh" to "ʃ", "th" to "t̪ʰ",
        "ph" to "f", "kh" to "kʰ", "gh" to "ɡʱ", "jh" to "dʒʱ", "dh" to "d̪ʱ", "bh" to "bʱ", "qu" to "kʋ",
        "a" to "ə", "b" to "b", "c" to "k", "d" to "d̪", "e" to "eː", "f" to "f", "g" to "ɡ", "h" to "ɦ", "i" to "ɪ",
        "j" to "dʒ", "k" to "k", "l" to "l", "m" to "m", "n" to "n", "o" to "oː", "p" to "p", "q" to "k", "r" to "ɾ",
        "s" to "s", "t" to "t̪", "u" to "ʊ", "v" to "ʋ", "w" to "ʋ", "x" to "ks", "y" to "j", "z" to "z",
    )

    private fun latinIpa(w: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < w.length) {
            // c before e / i / y sounds like s ("city", "service").
            if (w[i] == 'c' && i + 1 < w.length && w[i + 1] in "eiy") { out.append("s"); i++; continue }
            // "ay" only at the end is "e" (okay, day); inside a word it is a + y (gaya → ɡəjaː).
            if (w.startsWith("ay", i) && i + 2 == w.length && w.length > 2) { out.append("eː"); i += 2; continue }
            val match = LATIN.firstOrNull { w.startsWith(it.first, i) }
            if (match == null) { i++; continue }
            val (spell, ipa) = match
            val last = i + spell.length >= w.length
            out.append(when {
                // Word-final vowels are long in Hinglish: raha → ɾəɦaː, nahi → nəɦiː, karu → kəɾuː.
                last && spell == "a" && w.length > 1 -> "aː"
                last && spell == "i" -> "iː"
                last && spell == "u" -> "uː"
                last && spell == "y" && w.length > 2 -> "iː"
                last && spell == "e" && w.length > 3 -> ""        // silent e: "message", "phone"
                else -> ipa
            })
            i += spell.length
        }
        return out.toString()
    }

    private fun homorganic(c: String): String = when {
        c.startsWith("k") || c.startsWith("ɡ") || c == "q" || c == "x" || c == "ɣ" -> "ŋ"
        c.startsWith("tʃ") || c.startsWith("dʒ") || c == "ɲ" || c == "j" || c == "ʃ" -> "ɲ"
        c.startsWith("ʈ") || c.startsWith("ɖ") || c == "ɳ" || c == "ʂ" -> "ɳ"
        c.startsWith("p") || c.startsWith("b") || c == "m" || c == "f" || c == "ʋ" -> "m"
        else -> "n"
    }

    /** Something speakable: Indian-script or Roman letters (Q240: Piper reads both, so one voice everywhere). */
    fun readable(text: String): Boolean = text.count { offset(it) >= 0 || it in 'a'..'z' || it in 'A'..'Z' } >= 2
}
