// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import site.bhavishya.agent.utils.KVUtils
import java.util.Locale

/**
 * Q239: ONE language for the voice. What the user picks here is the language Google's speech recognition listens
 * in (STT), the language the reply is spoken in (TTS: Piper on the phone when a voice is downloaded, else the
 * phone's voice), and — for spoken requests — the language and script Momo answers in.
 * "Auto" keeps the old behaviour (Hindi recogniser for the Hindi app language, otherwise en-IN; voice by script).
 */
object VoiceLang {
    private const val KEY = "voice_lang"

    /**
     * [tag] = BCP-47 for Google STT/TTS; [piper] = Piper's language code (voices.json "language.family");
     * [scriptStart] = first code point of the Unicode block its script uses (0 = Latin).
     */
    data class Lang(val tag: String, val english: String, val native: String, val piper: String, val scriptStart: Int) {
        val isIndicScript get() = scriptStart in 0x0900..0x0D7F
        fun ownScript(c: Char) = scriptStart != 0 && c.code in scriptStart until scriptStart + 0x80
    }

    val AUTO = Lang("auto", "Auto (as now)", "Auto", "", 0)
    val ALL: List<Lang> = listOf(
        AUTO,
        Lang("hi-IN", "Hindi", "हिन्दी", "hi", 0x0900),
        Lang("en-IN", "English (India)", "English", "en", 0),
        Lang("mr-IN", "Marathi", "मराठी", "mr", 0x0900),
        Lang("bn-IN", "Bengali", "বাংলা", "bn", 0x0980),
        Lang("gu-IN", "Gujarati", "ગુજરાતી", "gu", 0x0A80),
        Lang("pa-IN", "Punjabi", "ਪੰਜਾਬੀ", "pa", 0x0A00),
        Lang("or-IN", "Odia", "ଓଡ଼ିଆ", "or", 0x0B00),
        Lang("ta-IN", "Tamil", "தமிழ்", "ta", 0x0B80),
        Lang("te-IN", "Telugu", "తెలుగు", "te", 0x0C00),
        Lang("kn-IN", "Kannada", "ಕನ್ನಡ", "kn", 0x0C80),
        Lang("ml-IN", "Malayalam", "മലയാളം", "ml", 0x0D00),
        Lang("ne-NP", "Nepali", "नेपाली", "ne", 0x0900),
        Lang("ur-IN", "Urdu", "اردو", "ur", 0x0600),
    )

    fun current(): Lang = runCatching { KVUtils.getString(KEY, "auto") }.getOrNull()
        ?.let { t -> ALL.firstOrNull { it.tag == t } } ?: AUTO

    fun set(lang: Lang) { KVUtils.putString(KEY, lang.tag) }

    /** What Google's recogniser should listen in. */
    fun sttTag(): String {
        val l = current()
        if (l != AUTO) return l.tag
        return if (site.bhavishya.agent.ui.momo.MomoLocale.saved() == "hi") "hi-IN" else "en-IN"
    }

    /** The phone voice's language for [text]: the chosen language when the text is in its script. */
    fun ttsLocale(text: String): Locale {
        val l = current()
        if (l != AUTO && l.scriptStart != 0 && text.any { l.ownScript(it) }) return Locale.forLanguageTag(l.tag)
        if (l != AUTO && l.scriptStart == 0 && l.tag != "en-IN") return Locale.forLanguageTag(l.tag)
        val hindi = text.any { it in 'ऀ'..'ॿ' }
        return Locale(if (hindi) "hi" else "en", "IN")
    }

    /**
     * For the system prompt when the request was spoken: answer in the voice language, in its own script, so the
     * on-phone voice can read it (Piper reads e.g. Marathi only in Devanagari).
     */
    fun promptSection(): String {
        val l = current()
        if (l == AUTO || l.tag == "en-IN") return ""
        return "\n\n## Voice language\nThe user chose ${l.english} (${l.native}) as their voice language: they speak to you " +
            "in it and replies are read aloud in it. Reply in ${l.english}, written in its own script" +
            (if (l.isIndicScript) " (not in Roman letters)" else "") +
            "; write English words and names in that script too as they are pronounced. Keep replies short and easy to say aloud.\n"
    }
}
