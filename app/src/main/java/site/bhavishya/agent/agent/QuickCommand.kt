// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

import java.util.Locale

/**
 * Simple phone commands run straight through a tool, with no model call: instant, free, and the
 * reply is what the phone actually did. Only a request made up entirely of known words matches;
 * anything else goes to the model as before.
 */
object QuickCommand {

    data class Command(val toolName: String, val params: Map<String, Any>, val done: (String) -> String)

    private const val MAX_LENGTH = 90

    private fun words(list: String) = list.split(' ').toSet()

    private val filler = words(
        "kar karo kardo kr kro krdo krna karna do de dena dijiye please plz pls the a my mera meri phone fone " +
            "ka ki ke ko zara jara jaldi abhi turn switch put bhai yaar na to ji " +
            "फ़ोन फोन कर करो दो दे देना ज़रा जल्दी अभी प्लीज की का को मेरा"
    )
    private val on = words("on chalu chaalu jala jalao jalado open start enable ऑन चालू जलाओ जला खोलो")
    private val off = words("off band bandh bujha bujhao close stop disable ऑफ बंद बुझाओ बुझा")
    private val torch = words("torch tourch flashlight flash torchlight टॉर्च टार्च फ्लैशलाइट")
    private val volume = words("volume awaz awaaz aawaz sound वॉल्यूम वोल्यूम आवाज़ आवाज")
    private val up = words("up badhao badha badhado increase tez zyada jyada बढ़ाओ बढ़ा तेज़ तेज ज्यादा")
    private val down = words("down kam ghatao decrease dheere dhire low कम घटाओ धीरे")
    private val full = words("full max maximum फुल")
    private val mute = words("mute silent zero म्यूट")
    private val volumeFiller = words("media percent % प्रतिशत pe par per thoda thodi थोड़ा थोड़ी")
    private val wifi = words("wifi वाईफाई वाईफ़ाई")
    private val bluetooth = words("bluetooth blutooth ब्लूटूथ")
    private val settingsWords = words("setting settings सेटिंग सेटिंग्स")
    private val statusWords = words(
        "kaun kon sa si konsa kaunsa kaunsi which is am i connected connect hai h status naam name kya kis se " +
            "check batao btao bata network कौन सा कनेक्ट कनेक्टेड है नाम बताओ क्या"
    )
    private val dark = words("dark darr black डार्क ब्लैक")
    private val light = words("light लाइट")
    private val theme = words("theme mode team them थीम मोड")
    private val themeFiller = words("setting settings me mein main set lagao laga में सेटिंग")
    private val timer = words("timer टाइमर")
    private val timerFiller = words("lagao laga lagado set chalao for of लगाओ लगा")
    private val alarm = words("alarm अलार्म")
    private val alarmFiller = words("lagao laga lagado set for at baje bje ka लगाओ लगा बजे")
    private val morning = words("am subah morning सुबह")
    private val evening = words("pm shaam sham evening dopahar दोपहर शाम")
    private val night = words("raat night रात")
    private val song = words("gaana gana song music video media गाना गाने म्यूज़िक")
    private val pause = words("pause roko rok rokdo stop band पॉज़ रोको बंद")
    private val next = words("next agla skip अगला")
    private val previous = words("previous pichla pichhla पिछला")
    private val resume = words("resume chalu dobara रिज्यूम चालू")
    private val mathFiller = words(
        "kitna kitne hota hoga hai h what is calculate calculation calculator karo kar do batao btao equals ka = कितना होता है"
    )

    private val selfie = words("selfie selfi सेल्फी सेल्फ़ी")
    private val photo = words("photo foto picture pic फोटो फ़ोटो")
    private val shoot = words("lo le lelo khicho khincho kheencho khich khinch click take capture nikalo लो ले खींचो खिंचो क्लिक")
    private val frontLens = words("front aage आगे फ्रंट फ़्रंट")
    private val backLens = words("back rear peeche piche पीछे बैक")
    private val photoFiller = words("camera कैमरा se से ek एक one with from an meri मेरी karke करके aur और open kholo खोलो")

    private val numbers = mapOf(
        "ek" to 1, "one" to 1, "teen" to 3, "char" to 4, "chaar" to 4, "paanch" to 5, "panch" to 5, "das" to 10,
        "एक" to 1, "दो" to 2, "तीन" to 3, "चार" to 4, "पांच" to 5, "पाँच" to 5, "दस" to 10
    )

    // "do" is both "give" and "two"; right before a time unit it is the number.
    private val duration = Regex(
        "(?<![\\p{L}\\d])(\\d+|ek|do|teen|char|chaar|paanch|panch|das|one|एक|दो|तीन|चार|पांच|पाँच|दस)\\s*" +
            "(seconds?|secs?|सेकंड|minutes?|minut|mins?|मिनट)\\s*(?:(?:ke|के)\\s+)?(?:baad|bad|later|बाद)(?![\\p{L}])"
    )
    private val joiner = words("aur and or phir fir then और फिर")
    private val clockTime = Regex("^(\\d{1,2})(?::(\\d{2}))?(am|pm)?$")
    private val maths = Regex("^[\\d.()+\\-*/%^×÷x ]+( ?of ?[\\d.() ]+)?$")

    fun parse(request: String): Command? {
        if (request.length > MAX_LENGTH || request.contains('\n')) return null
        val text = request.lowercase(Locale.ROOT)
            .replace(Regex("wi[\\s-]?fi"), "wifi")
            .replace(Regex("वाई[\\s-]?फाई"), "वाईफाई")
            .replace(Regex("flash\\s+light"), "flashlight")
            .replace(Regex("[?!,।\"'“”]|\\.(?!\\d)"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return null
        timedTorch(text)?.let { return it }
        // Anything about a later time belongs to the model and the scheduler.
        if (duration.containsMatchIn(text)) return null
        val tokens = text.split(' ')
        return photoCommand(tokens)
            ?: torchSwitch(tokens)?.let { torchCommand(it) }
            ?: volumeCommand(tokens)
            ?: radio(tokens, wifi, "wifi", "Wi-Fi")
            ?: radio(tokens, bluetooth, "bluetooth", "Bluetooth")
            ?: themeCommand(tokens)
            ?: timerCommand(tokens)
            ?: alarmCommand(tokens)
            ?: mediaCommand(tokens)
            ?: calculation(text)
    }

    private fun List<String>.has(set: Set<String>) = any { it in set }

    private fun List<String>.only(vararg sets: Set<String>) = all { token -> token in filler || sets.any { token in it } }

    private fun phone(action: String, value: String = "", done: (String) -> String) = Command(
        "phone_action", if (value.isEmpty()) mapOf("action" to action) else mapOf("action" to action, "value" to value), done
    )

    private fun media(action: String, reply: String) = Command("play_media", mapOf("action" to action)) { reply }

    // ── Torch ──

    /** true = on, false = off, null = not a torch command. */
    private fun torchSwitch(tokens: List<String>): Boolean? {
        if (!tokens.has(torch) || !tokens.only(torch, on, off, light)) return null
        val wantsOn = tokens.has(on)
        return if (wantsOn == tokens.has(off)) null else wantsOn
    }

    private fun torchCommand(turnOn: Boolean) =
        phone(if (turnOn) "torch_on" else "torch_off") { if (turnOn) "Torch on ho gaya." else "Torch off ho gaya." }

    /** "torch on karo aur 2 minute baad band kar dena" */
    private fun timedTorch(text: String): Command? {
        val match = duration.find(text) ?: return null
        val amount = match.groupValues[1].let { it.toIntOrNull() ?: if (it == "do") 2 else numbers[it] } ?: return null
        val unit = match.groupValues[2]
        val seconds = if (unit.startsWith("sec") || unit == "सेकंड") amount else amount * 60
        if (seconds !in 1..3_600) return null
        val before = text.substring(0, match.range.first).trim().split(' ').filter { it !in joiner }
        val after = text.substring(match.range.last + 1).trim().split(' ').filter { it.isNotEmpty() }
        if (torchSwitch(before) != true) return null
        if (!after.has(off) || after.has(on) || !after.only(off, torch)) return null
        val spoken = if (seconds % 60 == 0) "${seconds / 60} minute" else "$seconds second"
        return phone("torch_on", seconds.toString()) { "Torch on ho gaya, $spoken baad apne aap off ho jayega." }
    }

    // ── Camera ──

    private fun photoCommand(tokens: List<String>): Command? {
        val isSelfie = tokens.has(selfie)
        if (!isSelfie && !(tokens.has(photo) && tokens.has(shoot))) return null
        if (!tokens.only(selfie, photo, shoot, frontLens, backLens, photoFiller)) return null
        val back = tokens.has(backLens)
        if (back && tokens.has(frontLens)) return null
        val useFront = !back && (isSelfie || tokens.has(frontLens))
        return phone("take_photo", if (useFront) "front" else "back") {
            val what = if (useFront) "Selfie" else "Photo"
            if (it.startsWith("Photo saved")) "$what le li." else "Shutter daba diya; photo confirm nahi hui, gallery check karo."
        }
    }

    // ── Volume, radios, theme ──

    private fun volumeCommand(tokens: List<String>): Command? {
        if (!tokens.has(volume)) return null
        val levels = tokens.mapNotNull { it.removeSuffix("%").toIntOrNull() }
        val rest = tokens.filter { it.removeSuffix("%").toIntOrNull() == null }
        if (!rest.only(volume, volumeFiller, up, down, full, mute, off)) return null
        val value = when {
            levels.size == 1 && levels[0] in 0..100 -> levels[0].toString()
            levels.isNotEmpty() -> return null
            rest.has(full) -> "100"
            rest.has(mute) -> "0"
            rest.has(up) && !rest.has(down) -> "up"
            rest.has(down) && !rest.has(up) -> "down"
            else -> return null
        }
        return phone("volume", value) { it }
    }

    private fun radio(tokens: List<String>, name: Set<String>, id: String, label: String): Command? {
        if (!tokens.has(name)) return null
        if (tokens.has(settingsWords) && tokens.only(name, settingsWords, on)) {
            return phone("${id}_settings") { "$label settings khol di." }
        }
        if (tokens.only(name, on, off) && tokens.has(on) != tokens.has(off)) {
            val turnOn = tokens.has(on)
            return phone("${id}_" + if (turnOn) "on" else "off") { "$label ${if (turnOn) "on" else "off"} hai." }
        }
        val asks = tokens.has(words("kaun kon konsa kaunsa kaunsi which status connected कौन कनेक्टेड"))
        return if (id == "wifi" && asks && tokens.only(name, statusWords, on)) phone("wifi_status") { it } else null
    }

    private fun themeCommand(tokens: List<String>): Command? {
        if (!tokens.has(theme)) return null
        val isDark = tokens.has(dark)
        if (isDark == tokens.has(light) || !tokens.only(dark, light, theme, themeFiller, on, off)) return null
        val turnOn = if (isDark) !tokens.has(off) else false
        return phone(if (turnOn) "dark_mode_on" else "dark_mode_off") {
            if (turnOn) "Dark theme on ho gaya." else "Dark theme off ho gaya."
        }
    }

    // ── Clock ──

    private fun timerCommand(tokens: List<String>): Command? {
        if (!tokens.has(timer)) return null
        val units = mapOf("second" to 1, "seconds" to 1, "sec" to 1, "सेकंड" to 1, "minute" to 60, "minutes" to 60,
            "minut" to 60, "min" to 60, "mins" to 60, "मिनट" to 60, "hour" to 3600, "hours" to 3600, "ghanta" to 3600,
            "ghante" to 3600, "घंटा" to 3600, "घंटे" to 3600)
        val at = tokens.indexOfFirst { it in units }
        if (at < 1) return null
        val amount = tokens[at - 1].let { it.toIntOrNull() ?: if (it == "do") 2 else numbers[it] } ?: return null
        val rest = tokens.filterIndexed { i, _ -> i != at && i != at - 1 }
        if (!rest.only(timer, timerFiller)) return null
        val seconds = amount.toLong() * units.getValue(tokens[at])
        if (seconds !in 1L..86_400L) return null
        return phone("timer", seconds.toString()) { "$amount ${tokens[at]} ka timer laga diya." }
    }

    private fun alarmCommand(tokens: List<String>): Command? {
        if (!tokens.has(alarm)) return null
        val times = tokens.mapNotNull { clockTime.find(it) }
        if (times.size != 1) return null
        val rest = tokens.filter { clockTime.find(it) == null }
        if (!rest.only(alarm, alarmFiller, morning, evening, night)) return null
        var hour = times[0].groupValues[1].toInt()
        val minute = times[0].groupValues[2].ifEmpty { "0" }.toInt()
        val half = times[0].groupValues[3]
        if (hour > 23 || minute > 59) return null
        val isMorning = half == "am" || rest.has(morning)
        val isEvening = half == "pm" || rest.has(evening)
        val isNight = rest.has(night)
        hour = when {
            hour > 12 || hour == 0 -> hour
            isMorning -> hour % 12
            isEvening -> hour % 12 + 12
            isNight -> if (hour == 12) 0 else if (hour >= 6) hour + 12 else hour
            else -> return null // "7 baje" alone could be either; the model can ask.
        }
        val time = String.format(Locale.ROOT, "%02d:%02d", hour, minute)
        return phone("alarm", time) { "$time ka alarm laga diya." }
    }

    // ── Media and arithmetic ──

    private fun mediaCommand(tokens: List<String>): Command? {
        if (!tokens.has(song) || !tokens.only(song, pause, next, previous, resume, words("wala vala वाला"))) return null
        return when {
            tokens.has(next) -> media("next", "Agla gaana.")
            tokens.has(previous) -> media("previous", "Pichla gaana.")
            tokens.has(pause) -> media("pause", "Gaana rok diya.")
            tokens.has(resume) -> media("resume", "Gaana chalu kar diya.")
            else -> null
        }
    }

    private fun calculation(text: String): Command? {
        val spoken = text
            .replace(Regex("\\bplus\\b|प्लस"), "+").replace(Regex("\\bminus\\b|माइनस"), "-")
            .replace(Regex("\\b(into|multiply|multiplied by|guna|times)\\b"), "*")
            .replace(Regex("\\b(divided by|divide by|divide|bhag)\\b"), "/")
            .replace(Regex("\\bpercent\\b|प्रतिशत"), "%")
        val expression = spoken.split(' ').filter { it !in mathFiller && it !in filler }.joinToString(" ").trim()
        if (!maths.matches(expression)) return null
        if (!Regex("\\d\\s*([+*/^×÷x]|-|% ?of)\\s*\\(?\\d|\\)\\s*[+\\-*/]").containsMatchIn(expression)) return null
        // 12-12-2026 or a phone number is not a sum.
        if (Regex("\\d+-\\d+-\\d+|^\\+?\\d{5,}-\\d{3,}$").containsMatchIn(expression)) return null
        return phone("calculate", expression) { it }
    }
}
