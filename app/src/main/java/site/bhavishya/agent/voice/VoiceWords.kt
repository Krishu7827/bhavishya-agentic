// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.Locale

/**
 * Voice accuracy, free and with no added delay (v4, Q135/Q137/Q139). Everything here is an on-phone
 * lookup of about a millisecond: no network, no extra AI call, nothing read from other apps.
 *
 * - Google's recogniser is asked for 5 guesses; [pick] chooses the one that mentions names this
 *   phone knows (apps, contacts, words typed in Bhavishya), then [correct] fixes known mishearings
 *   ("chai beti" → ChatGPT). The other guesses go to the AI inside its normal call ([promptSection]),
 *   so it can choose the reading that makes sense.
 * - [hints] gives Google the names to listen for (where the recogniser supports it).
 * - It learns: words typed in Bhavishya's chat ([learnTyped]) and the user's corrections — retyping a
 *   misheard voice task remembers the pair ([learnFromRetype]). Settings → Voice → "My words" shows,
 *   adds, edits and deletes the pairs, so it gets better every day.
 */
object VoiceWords {
    private const val TAG = "VoiceWords"
    private const val K_PAIRS = "voice_words_pairs"
    private const val K_VOCAB = "voice_words_vocab"
    private const val K_MUSIC = "voice_words_music"
    private const val MAX_MUSIC = 150
    private const val MAX_PAIRS = 300
    private const val MAX_VOCAB = 400
    private const val MAX_HINTS = 100
    private const val RETYPE_WINDOW_MS = 3 * 60_000L
    private const val ALT_TTL_MS = 5 * 60_000L

    /** Popular apps people say and Google mishears. Lower-case heard form → the name. */
    private val BUILT_IN: List<Pair<String, String>> = listOf(
        "chai beti" to "ChatGPT", "chat gpt" to "ChatGPT", "chad gpt" to "ChatGPT", "chat jeep" to "ChatGPT",
        "chat gtp" to "ChatGPT", "chatgpd" to "ChatGPT", "chat gp" to "ChatGPT", "चैट जीपीटी" to "ChatGPT", "चाय बेटी" to "ChatGPT",
        "blank it" to "Blinkit", "blink it" to "Blinkit", "blinket" to "Blinkit", "ब्लिंकिट" to "Blinkit", "ब्लैंक इट" to "Blinkit",
        "zip to" to "Zepto", "zap to" to "Zepto", "septo" to "Zepto", "zeptoh" to "Zepto", "ज़ेप्टो" to "Zepto", "जेप्टो" to "Zepto",
        "sweggy" to "Swiggy", "swiggi" to "Swiggy", "swigy" to "Swiggy", "स्विगी" to "Swiggy",
        "jomato" to "Zomato", "zometo" to "Zomato", "zomatto" to "Zomato", "ज़ोमैटो" to "Zomato", "जोमैटो" to "Zomato",
        "phone pe" to "PhonePe", "fone pe" to "PhonePe", "phonepay" to "PhonePe", "phone pay" to "PhonePe", "फोनपे" to "PhonePe", "फ़ोन पे" to "PhonePe",
        "pay tm" to "Paytm", "paytime" to "Paytm", "पेटीएम" to "Paytm",
        "g pay" to "GPay", "gee pay" to "GPay", "जीपे" to "GPay",
        "flip kart" to "Flipkart", "flipcart" to "Flipkart", "फ्लिपकार्ट" to "Flipkart",
        "big basket" to "BigBasket", "mintra" to "Myntra", "मिंत्रा" to "Myntra",
        "me show" to "Meesho", "misho" to "Meesho", "मीशो" to "Meesho",
        "one mg" to "1mg", "1 mg" to "1mg", "pharm easy" to "PharmEasy", "farm easy" to "PharmEasy", "फार्मईज़ी" to "PharmEasy",
        "insta gram" to "Instagram", "you tube" to "YouTube", "यूट्यूब" to "YouTube",
        "rapid o" to "Rapido", "rapido bike" to "Rapido bike", "spot if i" to "Spotify",
        "bhavisha" to "Bhavishya", "bhavisya" to "Bhavishya", "bhavishy" to "Bhavishya",
    )

    private val COMMON = setOf(
        "the", "and", "for", "with", "this", "that", "from", "have", "what", "when", "please", "send", "open",
        "kar", "karo", "kardo", "karna", "mujhe", "mera", "meri", "mere", "kya", "hai", "hain", "nahi", "bhi",
        "aur", "par", "pe", "ko", "se", "ka", "ki", "ke", "wala", "wali", "abhi", "kal", "aaj", "bhejo", "bhej",
        "message", "call", "phone", "batao", "dikhao", "chalao", "laga", "lagao", "order", "search", "find",
        // Session log: "Spotify per bajao" lost to "Spotify pay bajao" because "pay" (from "Google Pay") was a
        // known word. Short Hinglish words and generic parts of app names never decide between guesses.
        "pay", "per", "pai", "app", "apps", "google", "lite", "plus", "pro", "music", "video", "videos",
    )

    // ---------------------------------------------------------------- picking and fixing

    /**
     * The best of Google's guesses: the first one, unless another mentions more names this phone
     * knows. The result has known mishearings fixed. Also remembers the guesses for the AI.
     */
    fun pick(guesses: List<String>): String {
        val clean = guesses.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return ""
        val known = knownWords()
        var best = 0
        var bestScore = -1
        clean.forEachIndexed { i, g ->
            val corrected = correct(g)
            val hits = words(corrected).count { it in known } + (if (corrected != g) 1 else 0)
            val score = hits * 2 + if (i == 0) 1 else 0
            if (score > bestScore) { best = i; bestScore = score }
        }
        val chosen = correct(clean[best])
        lastGuesses = clean.map { correct(it) }.distinct()
        lastChosen = chosen
        lastAt = SystemClock.elapsedRealtime()
        if (best != 0 || chosen != clean[0]) XLog.i(TAG, "picked guess #$best of ${clean.size}${if (chosen != clean[best]) " (corrected)" else ""}")
        return chosen
    }

    /** Fixes known mishearings (the user's own pairs first, longest first), whole words only. */
    fun correct(text: String): String {
        if (text.isBlank()) return text
        var out = text
        val all = (pairs() + BUILT_IN).sortedByDescending { it.first.length }
        for ((heard, meant) in all) {
            if (heard.isBlank()) continue
            val re = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(heard) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            if (re.containsMatchIn(out)) out = re.replace(out, Regex.escapeReplacement(meant))
        }
        return out
    }

    // Last voice result, for the AI and for learning from a retype.
    @Volatile private var lastGuesses: List<String> = emptyList()
    @Volatile private var lastChosen: String = ""
    @Volatile private var lastAt = 0L

    /**
     * A few lines for the system prompt when [request] came from the mic just now: the other guesses,
     * so the AI picks the reading that makes sense inside its normal call (Q135).
     */
    fun promptSection(request: String): String {
        val guesses = lastGuesses
        if (guesses.size < 2 || SystemClock.elapsedRealtime() - lastAt > ALT_TTL_MS) return ""
        if (!request.contains(lastChosen.take(30), ignoreCase = true)) return ""
        return buildString {
            append("\n\n## Spoken request\n")
            append("The user said this request aloud; speech recognition is not perfect. Other ways it was heard: ")
            append(guesses.filter { it != lastChosen }.take(4).joinToString(" | ") { "\"$it\"" })
            append(". If a word in the request makes no sense, use the reading that fits (often an app or contact name). Do not mention this to the user.\n")
        }
    }

    // ---------------------------------------------------------------- hints for Google

    /** Adds the names Google should listen for (Android 13+, where the recogniser supports it). */
    fun addHints(intent: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        runCatching {
            intent.putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(hints()))
        }
    }

    private fun hints(): List<String> {
        val out = LinkedHashSet<String>()
        out.addAll(BUILT_IN.map { it.second })
        out.addAll(pairs().map { it.second })
        out.addAll(appNames().take(40))
        out.addAll(vocab().entries.sortedByDescending { it.value }.map { it.key }.take(20))
        out.addAll(music().take(25))
        out.addAll(contactNames().take(40))
        return out.filter { it.length in 2..40 }.take(MAX_HINTS)
    }

    @Volatile private var appCache: List<String>? = null
    @Volatile private var appCacheAt = 0L

    private fun appNames(): List<String> {
        val cached = appCache
        if (cached != null && SystemClock.elapsedRealtime() - appCacheAt < 30 * 60_000L) return cached
        val names = runCatching {
            val pm = BhavishyaApplication.instance.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcher, 0).map { it.loadLabel(pm).toString().trim() }.filter { it.isNotEmpty() }.distinct()
        }.getOrDefault(emptyList())
        appCache = names
        appCacheAt = SystemClock.elapsedRealtime()
        return names
    }

    @Volatile private var contactCache: List<String>? = null
    @Volatile private var contactCacheAt = 0L

    /** Contact names, cached for 10 minutes (reading contacts can take a moment on big phonebooks). */
    private fun contactNames(): List<String> {
        val cached = contactCache
        if (cached != null && SystemClock.elapsedRealtime() - contactCacheAt < 10 * 60_000L) return cached
        val names = runCatching { site.bhavishya.agent.tool.impl.ContactResolver.names() }.getOrDefault(emptyList())
        contactCache = names
        contactCacheAt = SystemClock.elapsedRealtime()
        return names
    }

    /** Warms the caches off the main thread (called when the mic opens), so [pick] stays ~1 ms. */
    fun warm() {
        Thread({ runCatching { appNames(); contactNames(); knownCache = null; knownWords() } }, "VoiceWords").start()
    }

    @Volatile private var knownCache: Set<String>? = null
    @Volatile private var knownCacheAt = 0L

    private fun knownWords(): Set<String> {
        val cached = knownCache
        if (cached != null && SystemClock.elapsedRealtime() - knownCacheAt < 5 * 60_000L) return cached
        val out = HashSet<String>()
        (appNames() + contactNames() + music() + BUILT_IN.map { it.second } + pairs().map { it.second }).forEach { out.addAll(words(it)) }
        out.addAll(vocab().keys)
        return out.filter { it.length >= 4 && it !in COMMON }.toSet().also { knownCache = it; knownCacheAt = SystemClock.elapsedRealtime() }
    }

    // ---------------------------------------------------------------- learning

    /**
     * A song that really played (title and artist from the player itself, Q230): remembered, newest first, so the
     * recogniser is told to listen for it and [pick] prefers guesses that contain it ("Kharch Karod", "Karan Aujla").
     */
    fun learnMusic(vararg names: String?) {
        val fresh = names.mapNotNull { n -> n?.substringBefore(" (")?.trim()?.takeIf { it.length in 2..40 } }
        if (fresh.isEmpty()) return
        val list = (fresh + music()).distinctBy { it.lowercase(Locale.ROOT) }.take(MAX_MUSIC)
        KVUtils.putString(K_MUSIC, JSONArray().apply { list.forEach { put(it) } }.toString())
        knownCache = null
    }

    private fun music(): List<String> = runCatching {
        val a = JSONArray(KVUtils.getString(K_MUSIC, "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    /** A message the user typed in Bhavishya's chat: its unusual words become "known" (names, apps). */
    fun learnTyped(text: String) {
        val fresh = words(text).filter { it.length >= 4 && it !in COMMON && it.any { c -> c.isLetter() } }
        if (fresh.isEmpty()) return
        val v = vocab().toMutableMap()
        fresh.forEach { v[it] = (v[it] ?: 0) + 1 }
        val kept = v.entries.sortedByDescending { it.value }.take(MAX_VOCAB)
        KVUtils.putString(K_VOCAB, JSONObject().apply { kept.forEach { put(it.key, it.value) } }.toString())
    }

    /**
     * The user typed a task right after a voice task that was misheard: remember what changed
     * ("chai beti" → "ChatGPT"). Only when the two are clearly the same request.
     */
    fun learnFromRetype(typed: String) {
        val heard = lastChosen
        if (heard.isBlank() || SystemClock.elapsedRealtime() - lastAt > RETYPE_WINDOW_MS) return
        val a = heard.split(Regex("\\s+")).filter { it.isNotBlank() }
        val b = typed.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (a.isEmpty() || b.isEmpty() || a.size > 30 || b.size > 30) return
        val same = lcs(a.map { norm(it) }, b.map { norm(it) })
        // Same request with a word or two changed, not a new task.
        if (same.size < maxOf(2, (maxOf(a.size, b.size) * 0.5f).toInt())) return
        var i = 0; var j = 0
        val learned = ArrayList<Pair<String, String>>()
        for ((ai, bj) in same + (a.size to b.size)) {
            val gotA = a.subList(i, ai)
            val gotB = b.subList(j, bj)
            if (gotA.isNotEmpty() && gotB.isNotEmpty() && gotA.size <= 3 && gotB.size <= 3) {
                val h = gotA.joinToString(" ").trim(',', '.', '?', '!')
                val m = gotB.joinToString(" ").trim(',', '.', '?', '!')
                if (h.isNotBlank() && m.isNotBlank() && !h.equals(m, ignoreCase = true)) learned += h.lowercase(Locale.ROOT) to m
            }
            i = ai + 1; j = bj + 1
        }
        if (learned.isEmpty()) return
        learned.forEach { put(it.first, it.second) }
        lastChosen = ""
        XLog.i(TAG, "learned ${learned.size} correction(s) from a retyped task")
    }

    /** Index pairs (i in a, j in b) of a longest common subsequence. */
    private fun lcs(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
        val n = a.size; val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0; var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { out += i to j; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        return out
    }

    // ---------------------------------------------------------------- "My words" (Settings)

    /** The user's corrections, newest first: heard (lower-case) → meant. */
    fun pairs(): List<Pair<String, String>> = runCatching {
        val arr = JSONArray(KVUtils.getString(K_PAIRS, "[]"))
        (0 until arr.length()).mapNotNull { k ->
            val o = arr.optJSONObject(k) ?: return@mapNotNull null
            val h = o.optString("h").trim()
            val m = o.optString("m").trim()
            if (h.isEmpty() || m.isEmpty()) null else h to m
        }
    }.getOrDefault(emptyList())

    fun put(heard: String, meant: String) {
        val h = heard.trim().lowercase(Locale.ROOT)
        val m = meant.trim()
        if (h.isEmpty() || m.isEmpty() || h == m.lowercase(Locale.ROOT)) return
        val list = (listOf(h to m) + pairs().filter { it.first != h }).take(MAX_PAIRS)
        save(list)
        knownCache = null
    }

    fun remove(heard: String) = save(pairs().filter { it.first != heard.trim().lowercase(Locale.ROOT) })

    private fun save(list: List<Pair<String, String>>) {
        KVUtils.putString(K_PAIRS, JSONArray().apply { list.forEach { put(JSONObject().put("h", it.first).put("m", it.second)) } }.toString())
    }

    private fun vocab(): Map<String, Int> = runCatching {
        val o = JSONObject(KVUtils.getString(K_VOCAB, "{}"))
        o.keys().asSequence().associateWith { o.optInt(it) }
    }.getOrDefault(emptyMap())

    private fun words(s: String): List<String> =
        s.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun norm(w: String) = w.lowercase(Locale.ROOT).trim(',', '.', '?', '!', '"', '\'')
}
