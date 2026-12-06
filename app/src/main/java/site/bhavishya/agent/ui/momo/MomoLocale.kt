// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.util.Locale

/**
 * App language, chosen in the Momo intro or in Settings: "hinglish" (default), "hi" or "en".
 * Each has its own resources: values (English), values-hi (Hindi, "aap"), values-b+hi+Latn (Hinglish).
 * Android 13+ applies the choice to every screen; on older Android, AppCompat screens follow it and
 * [wrap] localizes the rest (Compose activities, the overlay).
 */
object MomoLocale {
    fun tagFor(lang: String): String = when (lang) {
        "hi" -> "hi"
        "en" -> "en"
        else -> "hi-Latn"
    }

    /** The saved choice; Hinglish until the user picks. */
    fun saved(): String = runCatching { KVUtils.getString(MomoIntroPrefs.KEY_LANG, "hinglish") }
        .getOrNull()?.ifBlank { null } ?: "hinglish"

    fun apply(lang: String) {
        val tag = tagFor(lang)
        runCatching { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag)) }
            .onFailure { XLog.e("MomoLocale", "setApplicationLocales($tag) failed", it) }
        XLog.i("MomoLocale", "app language → $tag (chosen: $lang)")
    }

    private const val KEY_MIGRATED = "APP_LANG_HILATN"

    private fun langFor(tag: String): String? = when {
        tag.startsWith("hi-Latn", ignoreCase = true) -> "hinglish"
        tag.startsWith("hi", ignoreCase = true) -> "hi"
        tag.startsWith("en", ignoreCase = true) -> "en"
        else -> null
    }

    /**
     * App start. The first time this version runs, the saved choice wins (Hinglish used to run as
     * English, now it has its own locale). After that, a change made in Android's "App languages"
     * screen is remembered as the user's choice.
     */
    fun ensureApplied() {
        val saved = saved()
        val current = runCatching { AppCompatDelegate.getApplicationLocales().toLanguageTags() }.getOrDefault("")
        val migrated = runCatching { KVUtils.getBoolean(KEY_MIGRATED, false) }.getOrDefault(true)
        when {
            !migrated -> {
                apply(saved)
                runCatching { KVUtils.putBoolean(KEY_MIGRATED, true) }
            }
            current.isEmpty() -> apply(saved)
            else -> {
                val fromSystem = langFor(current.substringBefore(',')) ?: return
                if (fromSystem != saved) {
                    runCatching { KVUtils.putString(MomoIntroPrefs.KEY_LANG, fromSystem) }
                    XLog.i("MomoLocale", "language changed in Android settings → $fromSystem")
                }
            }
        }
    }

    /** Dates and day names: Hindi script for Hindi, English names for English and Hinglish. */
    fun dateLocale(): Locale = if (saved() == "hi") Locale("hi", "IN") else Locale.ENGLISH

    @Volatile private var cached: Pair<String, Context>? = null

    /**
     * Text for places without an Activity (notch, overlay, notifications, toasts from services).
     * Cached per language, so it's cheap to call often.
     */
    fun text(base: Context, id: Int, vararg args: Any): String {
        val lang = saved()
        val ctx = cached?.takeIf { it.first == lang }?.second
            ?: wrap(base.applicationContext).also { cached = lang to it }
        return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
    }

    /** A context in [lang] right now, before it's saved (the intro switches as you tap a language). */
    fun contextFor(base: Context, lang: String): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tagFor(lang)))
        return base.createConfigurationContext(config)
    }

    /**
     * A context that speaks the chosen language. Android 13+ already does this for the whole app;
     * before that, Compose activities ([attachBaseContext]) and overlay windows need it.
     */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val locale = Locale.forLanguageTag(tagFor(saved()))
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
