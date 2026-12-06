// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.KeyEvent
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.XLog
import java.util.Locale

/** Plays songs and videos by name, and pauses or skips whatever is playing. */
class PlayMediaTool : BaseTool() {

    companion object {
        private const val TAG = "PlayMediaTool"
        private const val YOUTUBE = "com.google.android.youtube"
        private const val SPOTIFY = "com.spotify.music"
        private const val YT_MUSIC = "com.google.android.apps.youtube.music"
    }

    override fun getName() = "play_media"

    override fun getDisplayName() = "Play media"

    override fun getDescriptionEN() =
        "Play a song or video by name, or control playback, in one step. ALWAYS use this instead of opening the app " +
            "and searching by hand. action: play (default), pause, resume, next, previous. " +
            "app: youtube (default), spotify or youtube_music."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("query", "string", "Song, artist or video name; needed for play", false),
        ToolParameter("app", "string", "youtube, spotify or youtube_music", false),
        ToolParameter("action", "string", "play, pause, resume, next or previous", false)
    )

    private val audio
        get() = BhavishyaApplication.instance.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    override fun execute(params: Map<String, Any>): ToolResult {
        val action = optionalString(params, "action", "play").trim().lowercase(Locale.ROOT).ifEmpty { "play" }
        val query = optionalString(params, "query", "").trim()
        val app = optionalString(params, "app", "").trim().lowercase(Locale.ROOT)
        return try {
            when (action) {
                "pause" -> key(KeyEvent.KEYCODE_MEDIA_PAUSE, "Pause sent.")
                "resume" -> key(KeyEvent.KEYCODE_MEDIA_PLAY, "Resume sent.")
                "next" -> key(KeyEvent.KEYCODE_MEDIA_NEXT, "Next-track command sent.")
                "previous" -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous-track command sent.")
                "play" -> when {
                    query.isEmpty() -> key(KeyEvent.KEYCODE_MEDIA_PLAY, "Play sent.")
                    "spotify" in app -> fromSearch(SPOTIFY, "Spotify", query)
                    "music" in app -> fromSearch(YT_MUSIC, "YouTube Music", query)
                    else -> youtube(query)
                }
                else -> ToolResult.error("action must be play, pause, resume, next or previous")
            }
        } catch (e: ScriptedUi.Failed) {
            ToolResult.error(e.message ?: "Could not play it.")
        } catch (e: android.content.ActivityNotFoundException) {
            XLog.w(TAG, "player not available")
            ToolResult.error("That app is not installed or cannot search.")
        }
    }

    private fun key(code: Int, done: String): ToolResult {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
        return ToolResult.success(done)
    }

    private fun fromSearch(packageName: String, label: String, query: String): ToolResult {
        // Silence the old track first, so "sound is coming out" means the new request worked.
        if (audio.isMusicActive) {
            key(KeyEvent.KEYCODE_MEDIA_PAUSE, "")
            ScriptedUi.waitFor(1_500) { if (!audio.isMusicActive) true else null }
        }
        val silenced = !audio.isMusicActive
        // Best route: ask the player itself, the way voice assistants do. Works when it is already running.
        // With the player reachable, its own state tells us if it plays, whatever else makes sound.
        val canCheck = controllerFor(packageName) != null
        if (silenced || canCheck) playThroughPlayer(packageName, query)?.let { return playing(label, it) }
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage(packageName)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .putExtra(SearchManager.QUERY, query)
        ScriptedUi.start(intent)
        if (!silenced && !canCheck) return ToolResult.success("Asked $label to play \"$query\"; other audio is playing, so it is not verified.")
        if (soundStarted(packageName, 3_500)) return playing(label, nowPlaying(packageName) ?: query)

        // Spotify often loads the song into its bottom bar but leaves it paused: press play on it.
        resumeLoaded(packageName, query)?.let { return playing(label, it) }
        // Now that the app is open its player exists: ask it again.
        playThroughPlayer(packageName, query)?.let { return playing(label, it) }
        // Last: tap the song in the results ourselves.
        val service = requireAccessibilityService(2_000)
            ?: return notPlaying(label, query, "Accessibility is off, so the song could not be tapped.")
        val tapped = tapResult(service, packageName, query)
        if (tapped != null && soundStarted(packageName, 6_000)) return playing(label, nowPlaying(packageName) ?: tapped)
        resumeLoaded(packageName, query)?.let { return playing(label, it) }
        return notPlaying(label, query, if (tapped == null) "No matching song was found in the results." else
            "The song was tapped but no sound started.")
    }

    private fun playing(label: String, title: String) =
        ToolResult.success("$label is playing \"${title.replace('\n', ' ').take(120)}\" (sound confirmed).")

    /** Spelled out, because a song shown in the bottom bar looks as if it were playing. */
    private fun notPlaying(label: String, query: String, why: String) = ToolResult.error(
        "$label is NOT playing \"$query\": no sound is coming out. $why The song shown in $label's bottom bar " +
            "is only loaded, not playing. Tap the song's row in the results list (not the bottom bar), then call " +
            "play_media(action=\"resume\"); do not say it is playing unless a tool confirms sound."
    )

    /**
     * True once [packageName] itself has been playing for 0.7 s. Any-app audio is not proof: Bhavishya's
     * own spoken status ("… chala raha hoon") is media audio too and looked like the song playing.
     * Without Notification Access the player can't be asked, so only then any music counts.
     */
    private fun soundStarted(packageName: String, timeoutMs: Long): Boolean {
        var since = 0L
        return ScriptedUi.waitFor(timeoutMs) {
            val now = SystemClock.elapsedRealtime()
            val controller = controllerFor(packageName)
            val on = if (controller != null) {
                controller.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
            } else {
                audio.isMusicActive && !site.bhavishya.agent.voice.VoiceTts.isSpeaking()
            }
            if (!on) { since = 0L; null }
            else {
                if (since == 0L) since = now
                if (now - since >= 700) true else null
            }
        } != null
    }

    private fun controllerFor(packageName: String): android.media.session.MediaController? {
        val context = BhavishyaApplication.instance
        return try {
            context.getSystemService(android.media.session.MediaSessionManager::class.java)
                ?.getActiveSessions(android.content.ComponentName(context,
                    site.bhavishya.agent.service.BhavishyaNotificationListener::class.java))
                ?.firstOrNull { it.packageName == packageName }
        } catch (e: SecurityException) {
            null // no Notification Access
        }
    }

    private fun nowPlaying(packageName: String): String? {
        val meta = controllerFor(packageName)?.metadata ?: return null
        val title = meta.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val artist = meta.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
        return if (artist.isNullOrBlank()) title else "$title – $artist"
    }

    private fun matchesQuery(text: String, query: String): Boolean {
        val words = query.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{Nd}]+")).filter { it.length >= 3 }
        val l = text.lowercase(Locale.ROOT)
        return words.isEmpty() || words.any { it in l }
    }

    /** The player has the searched song loaded but paused: start it. Returns its title when sound starts. */
    private fun resumeLoaded(packageName: String, query: String): String? {
        val controller = controllerFor(packageName) ?: return null
        val loaded = nowPlaying(packageName) ?: return null
        if (!matchesQuery(loaded, query)) return null
        XLog.i(TAG, "$packageName has \"$loaded\" loaded but silent; pressing play")
        controller.transportControls.play()
        return if (soundStarted(packageName, 4_000)) loaded else null
    }

    /**
     * Asks the app's media player (its media session) to search and play, like Google Assistant does.
     * Needs Notification Access to see other apps' players. Returns the title once sound is heard, else null.
     */
    private fun playThroughPlayer(packageName: String, query: String): String? {
        val controller = controllerFor(packageName) ?: return null
        val actions = controller.playbackState?.actions ?: 0L
        if (actions != 0L && actions and android.media.session.PlaybackState.ACTION_PLAY_FROM_SEARCH == 0L) return null
        XLog.i(TAG, "asking the $packageName player to play \"$query\"")
        controller.transportControls.playFromSearch(query, android.os.Bundle())
        if (soundStarted(packageName, 5_000)) return nowPlaying(packageName) ?: query
        // Loaded but paused is common: one play press.
        return resumeLoaded(packageName, query)
    }

    private val sections = setOf("songs", "artists", "playlists", "albums", "podcasts", "podcasts & shows",
        "profiles", "genres & moods", "audiobooks", "videos", "episodes", "community playlists", "top result", "all")

    /** In the player's search results: filter to songs and tap the first that matches. Returns what was tapped. */
    private fun tapResult(service: site.bhavishya.agent.service.BhavishyaAccessibilityService, packageName: String,
                          query: String): String? {
        fun inApp() = service.getRootInActiveWindow()?.packageName?.toString() == packageName
        val words = query.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{Nd}]+")).filter { it.length >= 2 }
        fun matches(label: String): Boolean {
            val l = label.lowercase(Locale.ROOT)
            return words.isEmpty() || words.any { it in l }
        }
        // Results have loaded once something other than the search box mentions the query.
        val typed = query.trim().lowercase(Locale.ROOT)
        // The search box shows the query itself, and in some apps it is not an editable field.
        fun isSearchBox(item: ScriptedUi.Item) = item.node.isEditable ||
            item.node.className?.contains("EditText") == true || item.label.trim().lowercase(Locale.ROOT) == typed
        val loaded = ScriptedUi.waitFor(6_000) {
            if (!inApp()) null
            else ScriptedUi.items(service).firstOrNull { !isSearchBox(it) && matches(it.label) }
        } ?: return null
        val boxBottom = ScriptedUi.items(service).filter { isSearchBox(it) }.maxOfOrNull { it.bounds.bottom } ?: 0

        // An opened song, album or artist page: its big play button does it. The mini player at the
        // bottom also says "Play" but would resume the old song, so the lower part of the screen is skipped.
        val screenHeight = android.content.res.Resources.getSystem().displayMetrics.heightPixels
        ScriptedUi.items(service).firstOrNull {
            val l = it.label.trim().lowercase(Locale.ROOT)
            it.bounds.bottom < screenHeight * 0.72 &&
                (l == "play" || l == "shuffle play" || (l.startsWith("play ") && !l.startsWith("playlist")))
        }?.let { if (service.clickNode(it.node)) return loaded.label }

        // The "Songs" filter makes the first matching row a song, which plays on tap.
        val chip = ScriptedUi.items(service).firstOrNull { it.label.trim().equals("Songs", true) }
        var below = boxBottom
        if (chip != null && service.clickNode(chip.node)) {
            below = chip.bounds.bottom
            ScriptedUi.pause(900)
        }
        val row = ScriptedUi.waitFor(4_000) {
            if (!inApp()) null
            else ScriptedUi.items(service)
                .filter {
                    val l = it.label.trim()
                    // The bottom bar shows the loaded song too; tapping it only opens the player.
                    !isSearchBox(it) && it.bounds.top >= below && it.bounds.height() > 0 &&
                        it.bounds.bottom < screenHeight * 0.8 &&
                        l.lowercase(Locale.ROOT) !in sections && !l.startsWith("Search", true) && matches(l)
                }
                .minByOrNull { it.bounds.top }
        } ?: return null
        XLog.i(TAG, "tapping result: ${row.label.take(80)}")
        return if (service.clickNode(row.node)) row.label.replace('\n', ' ') else null
    }

    private fun youtube(query: String): ToolResult {
        val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))
        ScriptedUi.start(Intent(Intent.ACTION_VIEW, uri).setPackage(YOUTUBE))
        val service = requireAccessibilityService(2_000)
            ?: return ToolResult.error("YouTube results are open, but accessibility is off, so no video was tapped.")
        ScriptedUi.pause(700)
        val video = ScriptedUi.waitFor(8_000) {
            if (service.getRootInActiveWindow()?.packageName?.toString() != YOUTUBE) null
            else ScriptedUi.items(service)
                .filter { it.label.endsWith("play video", true) && !it.label.startsWith("Sponsored", true) }
                .minByOrNull { it.bounds.top }
        } ?: return ToolResult.error("YouTube results for \"$query\" are open. Tap the right video from the screen.")
        if (!service.clickNode(video.node)) return ToolResult.error("YouTube results are open; the video could not be tapped.")
        return ToolResult.success("Opened on YouTube: ${video.label.substringBefore(" – ").take(120)}")
    }
}
