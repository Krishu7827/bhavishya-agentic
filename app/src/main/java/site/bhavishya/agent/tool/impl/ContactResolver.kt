// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Context
import android.icu.text.Transliterator
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.utils.ContactMatchUtils
import site.bhavishya.agent.utils.XLog

/**
 * Looks a spoken name or number up in the phone book. Tolerates emoji and spelling variants
 * ("Aadarsh" / "Adarsh 😼"), and asks the user instead of guessing between two people.
 */
internal object ContactResolver {
    private const val TAG = "ContactResolver"
    private const val ASK_MS = 60_000L
    private const val NONE = "Koi nahi"

    data class Contact(val name: String, val number: String)

    sealed class Result {
        data class Found(val contact: Contact) : Result()
        data class Ambiguous(val options: List<Contact>) : Result()
        object Missing : Result()
    }

    private val numberLike = Regex("\\+?[\\d\\s\\-()]{7,}")
    private val repeated = Regex("(.)\\1+")
    private val refusal = Regex("^(koi nahi|nahi|nahin|no|cancel|rehne do|कोई नहीं|नहीं|रहने दो)$", RegexOption.IGNORE_CASE)

    fun isNumber(text: String) = numberLike.matches(text.trim())

    fun resolve(query: String): Result {
        val wanted = query.trim()
        if (isNumber(wanted)) return Result.Found(Contact(nameFor(wanted) ?: wanted, wanted))
        val key = ContactMatchUtils.normalizeText(wanted)
        if (key.isEmpty()) return Result.Missing
        val sound = sound(wanted)

        val ranked = all().mapNotNull { contact -> rank(contact.name, key, sound)?.let { it to contact } }
        fun tier(wantedRank: Int) = people(ranked.filter { it.first == wantedRank }.map { it.second })

        // Same name, or the same name spelled differently: one person is safe to use.
        for (strong in 0..1) {
            val matches = tier(strong)
            if (matches.size == 1) return Result.Found(matches[0])
            if (matches.size > 1) return Result.Ambiguous(matches.take(3))
        }
        // "Adarsh" → "Adarsh Kumar", when nobody else has that word in their name.
        val begins = tier(2)
        if (begins.size == 1 && tier(3).isEmpty()) return Result.Found(begins[0])
        val close = people(ranked.sortedBy { it.first }.map { it.second })
        return if (close.isEmpty()) Result.Missing else Result.Ambiguous(close.take(3))
    }

    /**
     * Like [resolve], but when the name is doubtful the choices are shown to the user, who can
     * tap one or say the correct name, so the task carries on where it was.
     */
    fun resolveAsking(query: String): Result {
        var wanted = query
        var result = resolve(wanted)
        repeat(2) {
            val doubtful = result as? Result.Ambiguous ?: return result
            val names = doubtful.options.map { it.name }
            val answer = FloatingCircleManager.askBlocking("\"$wanted\" kaun hai?", names + NONE, ASK_MS)?.trim()
                ?: return result
            doubtful.options.firstOrNull { it.name.equals(answer, ignoreCase = true) }?.let { return Result.Found(it) }
            if (refusal.matches(answer)) return result
            wanted = answer
            result = resolve(wanted)
        }
        return result
    }

    /** Digits with country code for a wa.me link, or null when the country is unknown. */
    fun international(number: String): String? {
        val digits = number.filter { it.isDigit() }.toString()
        if (number.trim().startsWith("+")) return digits
        if (digits.startsWith("00")) return digits.drop(2)
        val telephony = BhavishyaApplication.instance.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val india = telephony?.simCountryIso.equals("in", ignoreCase = true)
        return when {
            !india -> null
            digits.length == 10 -> "91$digits"
            digits.length == 11 && digits.startsWith("0") -> "91" + digits.drop(1)
            digits.length == 12 && digits.startsWith("91") -> digits
            else -> null
        }
    }

    fun readable() = BhavishyaApplication.instance.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Every saved name that has a number, A to Z. Empty without contacts access. */
    fun names(): List<String> = if (!readable()) emptyList() else
        all().map { it.name.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

    // ── Matching ──

    /** How well [name] matches [query]: 0 best to 4 close spelling; null when unrelated. */
    fun score(name: String, query: String): Int? {
        val key = ContactMatchUtils.normalizeText(query)
        return if (key.isEmpty()) null else rank(name, key, sound(query))
    }

    /** 0 same name, 1 same sound, 2 begins with it, 3 contains the word, 4 small spelling difference. */
    private fun rank(name: String, key: String, sound: String): Int? {
        val nameKey = ContactMatchUtils.normalizeText(name)
        if (nameKey.isEmpty()) return null
        if (nameKey == key) return 0
        val nameSound = sound(name)
        if (nameSound == sound) return 1
        if (nameSound.startsWith("$sound ")) return 2
        val words = nameSound.split(' ')
        if (sound.split(' ').all { it in words }) return 3
        if (sound.length >= 4) {
            val allowed = if (sound.length >= 7) 2 else 1
            if (nameSound.contains(sound) || (words + nameSound).any { distance(it, sound, allowed) <= allowed }) return 4
        }
        return null
    }

    /** Devanagari names in Latin letters, since most saved names are. */
    fun latin(text: String): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && text.any { it in 'ऀ'..'ॿ' }) {
            Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(text)
        } else text

    private fun sound(text: String): String {
        return ContactMatchUtils.normalizeText(latin(text))
            .replace("w", "v").replace("ph", "f").replace("ee", "i").replace("oo", "u")
            .replace(repeated, "$1")
    }

    /** Edit distance, giving up (limit + 1) when the lengths already differ too much. */
    private fun distance(a: String, b: String, limit: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val change = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(change, previous[j] + 1, current[j - 1] + 1)
            }
            previous = current
        }
        return previous[b.length]
    }

    /** One entry per person: the same number or the same name is not a second choice. */
    private fun people(contacts: List<Contact>) = contacts
        .distinctBy { it.number.filter { c -> c.isDigit() }.toString().takeLast(10) }
        .distinctBy { it.name.lowercase() }

    /** Primary numbers come first. */
    private fun all(): List<Contact> = runCatching {
        val found = ArrayList<Contact>()
        BhavishyaApplication.instance.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null,
            "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC"
        )?.use { cursor ->
            while (cursor.moveToNext() && found.size < 10_000) {
                val display = cursor.getString(0) ?: continue
                val number = cursor.getString(1) ?: continue
                found.add(Contact(display, number))
            }
        }
        found
    }.onFailure { XLog.w(TAG, "contacts not readable: ${it.javaClass.simpleName}") }.getOrDefault(emptyList())

    private fun nameFor(number: String): String? = runCatching {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        BhavishyaApplication.instance.contentResolver.query(
            uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
}
