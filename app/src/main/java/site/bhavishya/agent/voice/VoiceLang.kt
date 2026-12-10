// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.Locale

/**
 * Output voice language and script. Speech recognition uses the phone's recognizer independently.
 * "Auto" chooses the phone voice by script unless a specific Chirp voice is selected.
 */
object VoiceLang {
    private const val KEY = "voice_lang"

    /**
     * [tag] = BCP-47 for output voice; [piper] = Piper's language code (voices.json "language.family");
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

    /** Request multilingual input where the installed recognizer supports it; never tie STT to output TTS. */
    fun configureRecognition(intent: Intent) {
        val deviceLanguage = Locale.getDefault().toLanguageTag()
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, deviceLanguage)
        if (Build.VERSION.SDK_INT >= 34) {
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
        }
        XLog.i("VoiceLang", "recognition: device=$deviceLanguage, languageSwitchRequested=${Build.VERSION.SDK_INT >= 34}")
    }

    /** The phone voice's language for [text]: the chosen language when the text is in its script. */
    fun ttsLocale(text: String): Locale {
        val l = current()
        if (l != AUTO && l.scriptStart != 0 && text.any { l.ownScript(it) }) return Locale.forLanguageTag(l.tag)
        if (l != AUTO && l.scriptStart == 0 && l.tag != "en-IN") return Locale.forLanguageTag(l.tag)
        val hindi = text.any { it in 'ऀ'..'ॿ' }
        return Locale(if (hindi) "hi" else "en", "IN")
    }

    /** Output guidance for both chat and task replies; the input language is independent. */
    fun promptSection(): String {
        val chirpLanguage = ChirpTts.selected()?.languageCode
        val piperLanguage = if (chirpLanguage == null && PiperTts.isActive()) PiperTts.selected()?.family else null
        val l = chirpLanguage?.let { tag -> ALL.firstOrNull { it.tag == tag } }
            ?: piperLanguage?.let { family -> ALL.firstOrNull { it.piper == family } }
            ?: current()
        val tag = chirpLanguage ?: l.tag
        if (tag == AUTO.tag) return ""
        val language = if (l.tag != tag) Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH) else l.english
        XLog.d("VoiceLang", "prompt: output=$tag, source=${when { chirpLanguage != null -> "Chirp"; piperLanguage != null -> "Piper"; else -> "voice language" }}")
        return "\n\n## Spoken output language\nThe selected text-to-speech voice uses $language ($tag). " +
            "Speech recognition can accept a different input language. Unless the user explicitly asks for another " +
            "reply language, answer in $language${if (l.tag == tag && l.isIndicScript) " in its own script (not Roman letters)" else ""} " +
            "so the selected voice can read the reply. Do not shorten or omit the answer for speech.\n"
    }
}
