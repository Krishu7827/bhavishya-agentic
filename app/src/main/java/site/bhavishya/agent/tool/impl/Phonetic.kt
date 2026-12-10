// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import java.util.Locale

/**
 * A rough "how it sounds" key for Hinglish / Hindi names (Q230), so a misheard or Devanagari spelling still matches
 * the real title: "Karachi" ~ "Kharch", "करण" ~ "Karan", "औजला" ~ "Aujla". Devanagari is written in Latin
 * letters first; aspirated pairs are merged (kh→k, bh→b …); vowels after the first letter are dropped; double
 * letters collapse. Only used to compare names, never shown.
 */
object Phonetic {
    private val CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j",
        'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n", 'त' to "t",
        'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh",
        'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
    )
    private val VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ii", 'उ' to "u", 'ऊ' to "uu", 'ए' to "e", 'ऐ' to "ai",
        'ओ' to "o", 'औ' to "au", 'ऋ' to "ri",
        'ा' to "aa", 'ि' to "i", 'ी' to "ii", 'ु' to "u", 'ू' to "uu", 'े' to "e", 'ै' to "ai", 'ो' to "o",
        'ौ' to "au", 'ृ' to "ri", 'ं' to "n", 'ँ' to "n", 'ः' to "h",
    )
    private const val VIRAMA = '्'
    private const val NUKTA = '़'

    /** Devanagari → plain Latin letters (other scripts pass through). */
    fun latin(word: String): String {
        val sb = StringBuilder()
        var inherent = false       // the "a" a consonant carries until a vowel sign or virama replaces it
        for (c in word) {
            when {
                c in CONSONANTS -> { if (inherent) sb.append('a'); sb.append(CONSONANTS.getValue(c)); inherent = true }
                c in VOWELS -> {
                    val isSign = c !in "अआइईउऊएऐओऔऋ"
                    if (inherent && !isSign) sb.append('a')
                    if (c == 'ं' || c == 'ँ' || c == 'ः') { if (inherent) sb.append('a') }
                    sb.append(VOWELS.getValue(c)); inherent = false
                }
                c == VIRAMA -> inherent = false
                c == NUKTA -> {}
                else -> { if (inherent) sb.append('a'); sb.append(c); inherent = false }
            }
        }
        if (inherent && sb.length <= 2) sb.append('a')    // a trailing schwa is usually silent ("karan" not "karana")
        return sb.toString()
    }

    fun key(word: String): String {
        var s = latin(word).lowercase(Locale.ROOT).filter { it.isLetter() }
        if (s.isEmpty()) return ""
        for ((a, b) in listOf("chh" to "c", "kh" to "k", "gh" to "g", "ch" to "c", "jh" to "j", "th" to "t",
            "dh" to "d", "ph" to "f", "bh" to "b", "sh" to "s", "ck" to "k", "q" to "k", "z" to "j", "w" to "v",
            "x" to "ks", "ee" to "i", "oo" to "u", "ng" to "n")) s = s.replace(a, b)
        val first = s[0]
        val rest = s.drop(1).filter { it !in "aeiouyh" }
        val out = StringBuilder().append(if (first in "aeiou") 'a' else first)
        for (c in rest) if (out.last() != c) out.append(c)
        return out.toString()
    }
}
