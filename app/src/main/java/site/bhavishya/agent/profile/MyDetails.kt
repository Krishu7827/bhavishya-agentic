// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.profile

import site.bhavishya.agent.utils.KVUtils

/**
 * Q188: "Mere details" — the user's own phone number, name, birth year and delivery address, kept on the phone
 * (Settings → General → Mere details). Filled the first time a task needs one (Momo asks once by voice) or by hand.
 * Q189 (user's choice): the AI may see and type these itself, because every app lays out login and address forms
 * differently. Never anyone else's details.
 */
object MyDetails {
    enum class Field(val key: String) { Phone("me_phone"), Name("me_name"), BirthYear("me_birth_year"), Address("me_address") }

    fun get(f: Field): String = KVUtils.getString(f.key, "").trim()

    fun set(f: Field, value: String) {
        val v = value.trim()
        if (v.isEmpty()) KVUtils.remove(f.key) else KVUtils.putString(f.key, v)
    }

    fun has(f: Field) = get(f).isNotEmpty()

    /** 10-digit Indian mobile, or any number with 8–15 digits (an optional leading +). */
    fun validPhone(v: String): Boolean {
        val d = v.filter { it.isDigit() }
        return d.length in 8..15
    }

    fun validYear(v: String): Boolean = v.trim().toIntOrNull()?.let { it in 1900..2026 } == true

    /** Aadhaar e-PDF password: first 4 letters of the name in capitals + birth year (UIDAI's rule). */
    fun aadhaarPassword(): String? {
        val letters = get(Field.Name).filter { it.isLetter() }.uppercase()
        val year = get(Field.BirthYear)
        if (letters.isEmpty() || !validYear(year)) return null
        return letters.take(4) + year.trim()
    }

    /** For the agent's prompt (Q189): what is saved, so it can fill login and address forms itself. */
    fun promptSection(): String {
        val lines = Field.entries.mapNotNull { f -> get(f).takeIf { it.isNotEmpty() }?.let { "- ${f.name}: $it" } }
        return buildString {
            append("\n## The user's own details (Mere details, saved on the phone)\n")
            if (lines.isEmpty()) {
                append("Nothing saved yet. When a task needs one (login number, delivery address), call ask_user once ")
                append("for it; the answer is saved for next time.\n")
            } else {
                lines.forEach { append(it).append('\n') }
                append("Use these for the user's own logins and orders without asking again. Missing ones: ask_user once.\n")
            }
        }
    }
}
