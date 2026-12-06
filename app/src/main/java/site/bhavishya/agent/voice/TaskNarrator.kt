// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.MarkdownLite
import site.bhavishya.agent.utils.XLog

/**
 * Decides what to say while a task runs: what is being opened, typed or sent, what the model
 * just saw, and a human "still on it" when it has been quiet. Everything is built on the phone
 * from the tool call and the model's own text, so it adds no model call and no delay.
 * Text that looks like a password, OTP or long number is never read out.
 */
object TaskNarrator {
    private const val TAG = "TaskNarrator"
    private const val OBSERVATION_GAP_MS = 7_000L
    private const val WAIT_GAP_MS = 3_000L
    private const val APOLOGY_AFTER_MS = 40_000L
    private const val QUOTE_MAX = 40
    private const val OBSERVATION_MIN = 15
    private const val OBSERVATION_MAX = 100
    /** Quiet time before each "still on it" line; it grows so a long task isn't chatty. */
    private val QUIET_MS = longArrayOf(9_000, 13_000, 18_000, 25_000, 35_000)

    private val acks = listOf("ठीक है", "हाँ, करता हूँ", "ठीक है, देखता हूँ")
    private val thinking = listOf("हम्म, देख रहा हूँ", "एक second, check कर रहा हूँ", "हम्म, ज़रा देखता हूँ")
    private val apologies = listOf("माफ़ कीजिए, थोड़ा time लग रहा है", "Sorry, इसमें थोड़ा ज़्यादा time लग रहा है")
    private val stillOn = listOf("अभी भी इसी पर लगा हूँ", "काम चल रहा है, अभी पूरा नहीं हुआ", "कोशिश कर रहा हूँ, अभी हुआ नहीं")

    private val secretWords = Regex("password|passcode|\\botp\\b|\\bpin\\b|\\bcvv\\b|पासवर्ड|ओटीपी", RegexOption.IGNORE_CASE)
    private val longNumber = Regex("\\d(?:[ -]?\\d){3,}")
    private val internals = Regex("\\bn\\d+\\b|\\bnode\\b|\\(\\s*\\d+\\s*,", RegexOption.IGNORE_CASE)
    private val symbols = Regex("[\\p{So}\\p{Cs}\\x{FE0F}\\x{200D}]")
    private val spaces = Regex("\\s+")
    private val sentenceEnd = Regex("(?<=[.!?।])\\s+|\\n+")

    private val main = Handler(Looper.getMainLooper())
    private val said = HashSet<String>()
    private var startedAt = 0L
    private var lastSpokenAt = 0L
    private var quietCount = 0
    private var apologised = false
    private var timerPending = false
    private var secretTask = false
    private var app: String? = null
    private var typed: String? = null
    private var target: String? = null
    private var lastTool = ""
    private var lastAck: String? = null
    private var onQuiet: ((String) -> Unit)? = null

    private val quietTimer = Runnable {
        var line: String? = null
        val say = synchronized(this) {
            timerPending = false
            val listener = onQuiet
            // Research shows its own real steps; filler lines would only be noise.
            if (listener != null && quietCount < QUIET_MS.size && lastTool != "web_search") {
                line = quietLine()
                quietCount++
                spoke(line!!)
            }
            listener
        }
        line?.let { say?.invoke(it) }
    }

    /** "Okay" for a spoken task, not the same one twice in a row. */
    @Synchronized
    fun ack(): String = acks.filter { it != lastAck }.random().also { lastAck = it }

    /** A new task starts. [quietLine] receives the lines said after a silence. */
    @Synchronized
    fun reset(task: String, quietLine: (String) -> Unit) {
        end()
        startedAt = SystemClock.elapsedRealtime()
        lastSpokenAt = startedAt
        secretTask = secretWords.containsMatchIn(task)
        onQuiet = quietLine
    }

    /** The task ended. */
    @Synchronized
    fun end() {
        pause()
        said.clear()
        quietCount = 0
        apologised = false
        app = null
        typed = null
        target = null
        lastTool = ""
        onQuiet = null
    }

    /** Waiting for the user: nothing is said meanwhile. */
    @Synchronized
    fun pause() {
        main.removeCallbacks(quietTimer)
        timerPending = false
    }

    /** Line to speak before [tool] runs, or null to stay silent. */
    @Synchronized
    fun lineFor(tool: String, arguments: String, modelText: String?): String? {
        lastTool = tool
        if (tool == "ask_user" || tool == "finish") { pause(); return null }

        val line = milestone(tool, arguments)?.takeIf { it !in said }
            ?: overdueApology()
            ?: observation(tool, modelText)
        if (line != null) spoke(line) else if (!timerPending) restartTimer()
        return line
    }

    /** Line for a failed action the user should hear about, or null. */
    @Synchronized
    fun failureLine(tool: String, error: String?): String? {
        val contactMissing = error.orEmpty().let {
            it.contains("contact", ignoreCase = true) && it.contains("not found", ignoreCase = true) ||
                it.contains("Could not find", ignoreCase = true) || it.contains("No certain WhatsApp match")
        }
        val line = when (tool) {
            "make_call" -> if (contactMissing) "यह contact नहीं मिला" else "Call नहीं लग पाई"
            "send_message" -> if (contactMissing) "यह contact नहीं मिला" else "Message नहीं गया"
            "send_file" -> "File नहीं गई"
            "open_app" -> "App नहीं खुला"
            "phone_action" -> "यह काम नहीं हो पाया"
            "play_media" -> "यह चल नहीं पाया"
            "maps" -> "Maps वाला काम नहीं हो पाया"
            "web_search" -> "Google से जवाब नहीं पढ़ पाया"
            "whatsapp_share" -> if (contactMissing) "यह contact नहीं मिला" else "WhatsApp पर share नहीं हुआ"
            else -> null
        }?.takeIf { it !in said } ?: return null
        spoke(line)
        return line
    }

    private fun spoke(line: String) {
        said.add(line)
        lastSpokenAt = SystemClock.elapsedRealtime()
        restartTimer()
    }

    private fun restartTimer() {
        main.removeCallbacks(quietTimer)
        main.postDelayed(quietTimer, QUIET_MS[quietCount.coerceAtMost(QUIET_MS.lastIndex)])
        timerPending = true
    }

    private fun milestone(tool: String, arguments: String): String? {
        val args = runCatching { JSONObject(arguments) }.getOrNull() ?: JSONObject()
        fun arg(name: String) = args.optString(name).trim()
        return when (tool) {
            "open_app" -> {
                app = appName(arg("package_name").ifBlank { arg("app_name") })
                typed = null
                target = null
                "${app ?: "App"} खोल रहा हूँ"
            }
            "input_text" -> {
                typed = quotable(arg("text"))
                target = null
                typed?.let { "$it type कर रहा हूँ" } ?: "Type कर रहा हूँ"
            }
            "scroll_to_find" -> {
                target = quotable(arg("text"))
                target?.let { "$it ढूँढ रहा हूँ" }
            }
            "send_message" -> {
                val to = arg("contact").takeIf { it.isNotEmpty() && !longNumber.containsMatchIn(it) }
                val what = quotable(arg("message")) ?: "message"
                if (to != null) "$to को $what भेज रहा हूँ" else "$what भेज रहा हूँ"
            }
            "make_call" -> {
                val to = arg("contact").takeIf { it.isNotEmpty() && !longNumber.containsMatchIn(it) }
                if (to != null) "$to को call लगा रहा हूँ" else "Call लगा रहा हूँ"
            }
            "search_app_in_store" -> "Store में app ढूँढ रहा हूँ"
            "send_file" -> "File भेज रहा हूँ"
            "take_screenshot" -> "Screenshot ले रहा हूँ"
            "auto_reply" -> "Auto reply लगा रहा हूँ"
            "phone_action" -> when (arg("action").lowercase()) {
                "torch_on" -> "Torch चालू कर रहा हूँ"
                "torch_off" -> "Torch बंद कर रहा हूँ"
                "take_photo" -> "Photo ले रहा हूँ"
                "alarm" -> "Alarm लगा रहा हूँ"
                "timer" -> "Timer लगा रहा हूँ"
                "calendar_event" -> "Calendar में डाल रहा हूँ"
                "dial" -> "Number लगा रहा हूँ"
                else -> null
            }
            "play_media" -> if (arg("action").lowercase() in listOf("", "play"))
                quotable(arg("query"))?.let { "$it चला रहा हूँ" } else null
            "whatsapp_share" -> "WhatsApp पर share कर रहा हूँ"
            "web_search" -> quotable(arg("query"))?.let { "Google पर $it search कर रहा हूँ" } ?: "Google पर search कर रहा हूँ"
            "maps" -> when (arg("action").lowercase()) {
                "navigate" -> "रास्ता खोल रहा हूँ"
                else -> "Maps में देख रहा हूँ"
            }
            "meta_ai_image" -> when (arg("action").lowercase()) {
                "ask" -> "Meta AI से image के बारे में पूछ रहा हूँ"
                "edit" -> "Meta AI से image edit करवा रहा हूँ"
                else -> "Meta AI से image बनवा रहा हूँ"
            }
            else -> null
        }
    }

    /** [text] in quotes, shortened; null when it should not be read out. */
    private fun quotable(text: String): String? {
        val clean = text.replace(symbols, "").replace(spaces, " ").trim()
        if (clean.isEmpty() || secretTask || isSecret(clean)) return null
        if (clean.length <= QUOTE_MAX) return "“$clean”"
        val at = clean.lastIndexOf(' ', QUOTE_MAX)
        return "“${clean.take(if (at > QUOTE_MAX / 2) at else QUOTE_MAX)}…”"
    }

    private fun isSecret(text: String): Boolean {
        val oneToken = !text.contains(' ') && text.length >= 6 &&
            text.any { it.isDigit() } && text.any { it.isLetter() }
        return oneToken || text.contains('@') || longNumber.containsMatchIn(text) || secretWords.containsMatchIn(text)
    }

    /** What the model just saw, in its own words, after a silence. */
    private fun observation(tool: String, modelText: String?): String? {
        if (modelText.isNullOrBlank() || secretTask) return null
        val gap = if (tool == "wait") WAIT_GAP_MS else OBSERVATION_GAP_MS
        if (SystemClock.elapsedRealtime() - lastSpokenAt < gap) return null
        val sentence = MarkdownLite.plain(modelText)
            .split(sentenceEnd)
            .map { it.replace(symbols, "").replace(spaces, " ").trim().trimEnd('.', ':', '।') }
            .firstOrNull { it.length >= OBSERVATION_MIN } ?: return null
        return sentence.takeIf {
            it.length <= OBSERVATION_MAX && it !in said && it.count { c -> c == '"' } % 2 == 0 &&
                !internals.containsMatchIn(it) &&
                !secretWords.containsMatchIn(it) && !longNumber.containsMatchIn(it) && !it.contains('@')
        }
    }

    private fun overdueApology(): String? {
        val now = SystemClock.elapsedRealtime()
        if (apologised || now - startedAt < APOLOGY_AFTER_MS || now - lastSpokenAt < OBSERVATION_GAP_MS) return null
        apologised = true
        return apologies.random()
    }

    private fun quietLine(): String {
        overdueApology()?.let { return it }
        val choices = when {
            lastTool == "meta_ai_image" -> listOf("Meta AI के जवाब का इंतज़ार है", "अभी बन रहा है, थोड़ा और") + stillOn
            quietCount == 0 -> thinking
            lastTool == "wait" -> listOf("थोड़ा load हो रहा है", "बस load होने का इंतज़ार है")
            else -> listOfNotNull(
                target?.let { "$it अभी ढूँढ रहा हूँ" },
                typed?.takeUnless { it.contains('…') }?.let { "$it वाला result देख रहा हूँ" },
                app?.let { "$it में सही option देख रहा हूँ" },
            ).ifEmpty { listOf("सही option ढूँढ रहा हूँ") } + stillOn
        }
        // Context first, then the rest; never a line already said in this task.
        return choices.firstOrNull { quietCount > 0 && it !in said }
            ?: choices.filter { it !in said }.ifEmpty { stillOn }.random()
    }

    private fun appName(value: String): String? = runCatching {
        when {
            value.isEmpty() -> null
            !value.contains('.') -> value.replaceFirstChar { it.uppercase() }
            else -> {
                val packages = BhavishyaApplication.instance.packageManager
                packages.getApplicationLabel(packages.getApplicationInfo(value, 0)).toString()
            }
        }
    }.onFailure { XLog.w(TAG, "app name unavailable: ${it.javaClass.simpleName}") }.getOrNull()
}
