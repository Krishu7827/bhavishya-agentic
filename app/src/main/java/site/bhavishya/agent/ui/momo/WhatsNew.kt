// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.R
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * What's new (Q195–Q197): each app version's highlights, read from assets/whats_new.json in the app's language.
 * The sidebar card shows the current version's highlights until closed, and comes back when versionCode changes
 * (a new version, not a new build). Keep the JSON and CHANGELOG.md in step (Q198).
 */
object WhatsNew {
    data class Line(val icon: Int, val text: String)
    data class Release(val version: String, val code: Int, val date: String, val highlights: List<Line>, val all: List<Line>)

    private const val TAG = "WhatsNew"
    private const val K_CLOSED = "WHATS_NEW_CLOSED_CODE"
    private const val K_WALKED = "WHATS_NEW_MOMO_WALKED_CODE"

    @Volatile private var cache: Pair<String, List<Release>>? = null

    /** Every version, newest first, in the app's language. Empty if the file can't be read. */
    fun releases(context: Context): List<Release> {
        val lang = MomoLocale.saved()
        cache?.takeIf { it.first == lang }?.let { return it.second }
        val list = runCatching {
            val json = context.assets.open("whats_new.json").bufferedReader().use { it.readText() }
            val arr = JSONObject(json).getJSONArray("releases")
            (0 until arr.length()).map { i ->
                val r = arr.getJSONObject(i)
                Release(
                    version = r.getString("version"),
                    code = r.optInt("code"),
                    date = shownDate(r.optString("date")),
                    highlights = lines(r.optJSONArray("highlights"), lang),
                    all = lines(r.optJSONArray("all"), lang),
                )
            }
        }.onFailure { XLog.w(TAG, "whats_new.json unreadable: ${it.message}") }.getOrDefault(emptyList())
        cache = lang to list
        return list
    }

    /** The release for this build, or the newest one listed. */
    fun current(context: Context): Release? =
        releases(context).let { all -> all.firstOrNull { it.code == BuildConfig.VERSION_CODE } ?: all.firstOrNull() }

    /** True until the user closes the card for this version. */
    fun cardDue(): Boolean = KVUtils.getInt(K_CLOSED, 0) < BuildConfig.VERSION_CODE

    fun closeCard() { KVUtils.putInt(K_CLOSED, BuildConfig.VERSION_CODE) }

    /** Settings → Help → "Show What's new again" (debug builds). */
    fun showAgain() {
        KVUtils.putInt(K_CLOSED, 0)
        KVUtils.putInt(K_WALKED, 0)
    }

    /** Q205: Momo walks down once per new version to point at the card. */
    fun momoShouldPoint(): Boolean = cardDue() && KVUtils.getInt(K_WALKED, 0) < BuildConfig.VERSION_CODE

    fun momoPointed() { KVUtils.putInt(K_WALKED, BuildConfig.VERSION_CODE) }

    /** "v0.8.0 (30) · 8 Dec 2026 · abc1234": version, build date and git hash (Q197). */
    fun versionLine(): String {
        val parts = BuildConfig.BUILD_FINGERPRINT.split('|')
        val hash = parts.getOrNull(0)?.takeIf { it.isNotBlank() && it != "unknown" }
        val date = parts.getOrNull(1)?.let { ts ->
            runCatching {
                SimpleDateFormat("d MMM yyyy", MomoLocale.dateLocale())
                    .format(SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(ts)!!)
            }.getOrNull()
        }
        return listOfNotNull("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", date, hash).joinToString(" · ")
    }

    private fun shownDate(iso: String): String = runCatching {
        SimpleDateFormat("d MMM yyyy", MomoLocale.dateLocale()).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso)!!)
    }.getOrDefault(iso)

    private fun lines(arr: JSONArray?, lang: String): List<Line> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = o.optString(lang).ifBlank { o.optString("hinglish") }.ifBlank { o.optString("en") }
            if (text.isBlank()) null else Line(iconFor(o.optString("icon")), text)
        }
    }

    private fun iconFor(name: String): Int = when (name) {
        "files" -> R.drawable.ph_folder_simple
        "cart" -> R.drawable.ph_shopping_cart
        "camera" -> R.drawable.ph_camera
        "tap" -> R.drawable.ph_hand_tap
        "photo" -> R.drawable.ph_image
        "group" -> R.drawable.ph_chat_teardrop_dots
        "details" -> R.drawable.ph_identification_card
        "rules" -> R.drawable.ph_list_checks
        "mic" -> R.drawable.ph_microphone
        "music" -> R.drawable.ph_music_notes
        "lock" -> R.drawable.ph_lock
        "theme" -> R.drawable.ph_palette
        "voice" -> R.drawable.ph_waveform
        "gift" -> R.drawable.ph_gift
        else -> R.drawable.ph_sparkle
    }
}
