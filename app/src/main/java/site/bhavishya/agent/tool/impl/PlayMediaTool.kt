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
        /** When play_media last failed; a second failure within 90 s gets no retry offer (Q229: one retry). */
        @Volatile private var lastFailMs = 0L
        private val FILLER = setOf("song", "songs", "gaana", "gana", "gaane", "gane", "play", "bajao", "chalao", "by",
            "the", "ka", "ki", "ke", "on", "in", "spotify", "youtube", "music", "version", "wala", "wali", "audio", "video")
        /** Buttons next to a song row whose text also contains the song name; tapping them does not play it. */
        private val NOT_A_ROW = listOf("more options", "options for", "add to", "remove from", "download",
            "hide song", "share", "go to", "follow", "save to", "liked songs")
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
                "pause" -> pauseAll()
                "resume" -> resumeAny()
                "next" -> skip(KeyEvent.KEYCODE_MEDIA_NEXT, "Next")
                "previous" -> skip(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous")
                "play" -> {
                    val player = when {
                        query.isEmpty() -> null
                        "spotify" in app -> SPOTIFY
                        "music" in app -> YT_MUSIC
                        else -> YOUTUBE
                    }
                    val result = when (player) {
                        null -> resumeAny()
                        SPOTIFY -> fromSearch(SPOTIFY, "Spotify", query)
                        YT_MUSIC -> fromSearch(YT_MUSIC, "YouTube Music", query)
                        else -> youtube(query)
                    }
                    // Q167/Q178: ads are skipped (or muted) by code for the next 5 minutes — the user never taps.
                    if (player != null && result.isSuccess) {
                        site.bhavishya.agent.media.AdWatch.start(player)
                        result.withData(result.data.orEmpty() + " Ads in it are skipped automatically; don't wait for them.")
                    } else result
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

    /** Every player with a media session right now, most recent first; empty without Notification Access. */
    private fun controllers(): List<android.media.session.MediaController> {
        val context = BhavishyaApplication.instance
        return try {
            context.getSystemService(android.media.session.MediaSessionManager::class.java)
                ?.getActiveSessions(android.content.ComponentName(context,
                    site.bhavishya.agent.service.BhavishyaNotificationListener::class.java))
                .orEmpty()
        } catch (e: SecurityException) {
            emptyList() // no Notification Access
        }
    }

    private fun isPlaying(c: android.media.session.MediaController) =
        c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING

    /**
     * Is a song or video making sound? Players' own state when they can be asked; otherwise any media audio,
     * except Bhavishya's own spoken status, which is media audio too.
     */
    private fun anyPlaying(): Boolean {
        val list = controllers()
        return if (list.isNotEmpty()) list.any { isPlaying(it) }
        else audio.isMusicActive && !site.bhavishya.agent.voice.VoiceTts.isSpeaking()
    }

    /**
     * Session test 8 Dec: "pause karo" was answered "paused" twice while Spotify kept playing, because only a key
     * was sent. Now the players are asked directly and the result is checked before saying it worked.
     */
    private fun pauseAll(): ToolResult {
        if (!anyPlaying()) return ToolResult.success("Nothing is playing now; it is already quiet.")
        controllers().filter { isPlaying(it) }.forEach { it.transportControls.pause() }
        if (ScriptedUi.waitFor(1_500) { if (!anyPlaying()) true else null } != null)
            return ToolResult.success("Paused (checked: no sound now).")
        key(KeyEvent.KEYCODE_MEDIA_PAUSE, "")
        if (ScriptedUi.waitFor(1_500) { if (!anyPlaying()) true else null } != null)
            return ToolResult.success("Paused (checked: no sound now).")
        return ToolResult.error("Pause was sent but sound is still playing. Open the app that is playing and tap its " +
            "pause button, then check again; do not say it is paused while sound is still coming out.")
    }

    /**
     * Resume, or "play" with no song named. Session test 8 Dec: "gane bajao" was answered "gana baj raha hai" after
     * a bare play key that started nothing. Now success only when sound really starts.
     */
    private fun resumeAny(): ToolResult {
        if (anyPlaying()) return ToolResult.success("Something is already playing" +
            (controllers().firstOrNull { isPlaying(it) }?.let { c -> nowPlaying(c.packageName)?.let { ": \"$it\"" } } ?: "") + ".")
        val recent = controllers().firstOrNull()
        if (recent != null) recent.transportControls.play() else key(KeyEvent.KEYCODE_MEDIA_PLAY, "")
        if (ScriptedUi.waitFor(3_500) { if (anyPlaying()) true else null } != null) {
            val title = controllers().firstOrNull { isPlaying(it) }?.let { nowPlaying(it.packageName) }
            return ToolResult.success("Playing" + (title?.let { " \"$it\"" } ?: "") + " (sound confirmed).")
        }
        return ToolResult.error("Nothing started playing: there was no paused song to resume. If the user did not name " +
            "a song, pick a popular one that fits what they asked and call play_media again with query set.")
    }

    /** Next / previous: says the new title when the player reports one. */
    private fun skip(code: Int, label: String): ToolResult {
        val c = controllers().firstOrNull { isPlaying(it) } ?: controllers().firstOrNull()
        val before = c?.let { nowPlaying(it.packageName) }
        if (c != null) {
            if (code == KeyEvent.KEYCODE_MEDIA_NEXT) c.transportControls.skipToNext() else c.transportControls.skipToPrevious()
            val after = ScriptedUi.waitFor(2_500) { nowPlaying(c.packageName)?.takeIf { it != before } }
            if (after != null) return ToolResult.success("$label track: now \"$after\".")
            return ToolResult.success("$label-track command sent; the player did not report a new title, so check the screen.")
        }
        return key(code, "$label-track command sent; not verified (no access to the player), so check the screen.")
    }

    /**
     * Session test 9 Dec (Spotify): playFromSearch often starts a DIFFERENT song (the last one, a radio), and that was
     * reported as success, so the wrong song kept playing; the fallback then tapped "More options for song …" instead
     * of the song, and the error told the model to tap around by itself, so it wandered. Now: every "it plays" is
     * checked against the query (title + artist); a wrong song is not success; the song row itself is tapped (best
     * match, up to two rows); on failure the wrong song is paused and the model is told not to tap around (Q225).
     */
    private fun fromSearch(packageName: String, label: String, query: String): ToolResult {
        // Silence the old track first, so "sound is coming out" means the new request worked.
        if (audio.isMusicActive) {
            key(KeyEvent.KEYCODE_MEDIA_PAUSE, "")
            ScriptedUi.waitFor(1_500) { if (!audio.isMusicActive) true else null }
        }
        val silenced = !audio.isMusicActive
        val canVerify = silenced || controllerFor(packageName) != null
        if (packageName == SPOTIFY) return spotify(query, canVerify)

        // Other players: ask the player itself, the way voice assistants do (works when it is already running).
        if (canVerify) playThroughPlayer(packageName, query)?.let { return playing(label, it) }
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage(packageName)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .putExtra(SearchManager.QUERY, query)
        ScriptedUi.start(intent)
        if (!canVerify) return ToolResult.success("Asked $label to play \"$query\"; other audio is playing, so it is not verified.")
        rightSongStarted(packageName, query, 3_500)?.let { return playing(label, it) }
        resumeLoaded(packageName, query)?.let { return playing(label, it) }
        val service = requireAccessibilityService(2_000)
            ?: return notPlaying(packageName, label, query, "Accessibility is off, so the song could not be tapped.")
        var tappedAny: String? = null
        for (attempt in 0 until 2) {
            val tapped = tapResult(service, packageName, query, skip = attempt) ?: break
            tappedAny = tapped
            rightSongStarted(packageName, query, 6_000)?.let { return playing(label, it) }
            resumeLoaded(packageName, query)?.let { return playing(label, it) }
            if (!inPlayerApp(service, packageName)) break
        }
        return notPlaying(packageName, label, query, if (tappedAny == null) "No matching song was found in the results." else
            "The song was tapped but it did not start.")
    }

    /**
     * Spotify, fast and with no extra taps (Q227). Its own playFromSearch often starts a different song, and the old
     * route (ask the player 5 s → search intent 3.5 s → ask again → "Songs" chip → tap) took ~20 s. Now: open
     * Spotify's search for the query directly (spotify:search:), tap the best-matching SONG row, check the right
     * song plays. If the tap opened an album/artist page instead, press that page's Play once. Typical: 4–6 s.
     */
    private fun spotify(query: String, canVerify: Boolean): ToolResult {
        val label = "Spotify"
        ScriptedUi.start(Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(query))).setPackage(SPOTIFY))
        val service = requireAccessibilityService(2_000)
            ?: return notPlaying(SPOTIFY, label, query, "Accessibility is off, so the song could not be tapped.")
        var tappedAny: String? = null
        for (attempt in 0 until 2) {
            val tapped = tapResult(service, SPOTIFY, query, skip = attempt, extras = false) ?: break
            tappedAny = tapped
            if (!canVerify) return ToolResult.success("Tapped \"$tapped\" in Spotify; other audio is playing, so it is not verified.")
            rightSongStarted(SPOTIFY, query, 4_000)?.let { return playing(label, it) }
            // The row opened a page (album / artist) instead of playing: its own Play button, once.
            if (inPlayerApp(service, SPOTIFY) && pagePlay(service)) {
                rightSongStarted(SPOTIFY, query, 3_500)?.let { return playing(label, it) }
            }
            if (!inPlayerApp(service, SPOTIFY)) break
            // Back to the results only if the tap left them (a page opened); never a blind Back.
            if (ScriptedUi.items(service).none { it.node.isEditable }) {
                service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                ScriptedUi.pause(600)
            }
        }
        if (tappedAny == null) {
            // No results screen (old Spotify without spotify:search:): the standard "play from search" once.
            ScriptedUi.start(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(SPOTIFY)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").putExtra(SearchManager.QUERY, query))
            if (canVerify) rightSongStarted(SPOTIFY, query, 3_500)?.let { return playing(label, it) }
            resumeLoaded(SPOTIFY, query)?.let { return playing(label, it) }
        }
        val seen = runCatching { resultTitles(service) }.getOrDefault(emptyList())
        return notPlaying(SPOTIFY, label, query, if (tappedAny == null) "No matching song was found in the results." else
            "The song was tapped but it did not start.", seen)
    }

    /**
     * What the results screen shows (up to 5 rows), for the model's one retry (Q229): a misheard name
     * ("Karachi" for "Kharch Karod") can only be fixed by someone who sees the real titles.
     */
    private fun resultTitles(service: site.bhavishya.agent.service.BhavishyaAccessibilityService): List<String> {
        if (!inPlayerApp(service, SPOTIFY)) return emptyList()
        val screenHeight = android.content.res.Resources.getSystem().displayMetrics.heightPixels
        val items = ScriptedUi.items(service)
        val boxBottom = items.filter { it.node.isEditable }.maxOfOrNull { it.bounds.bottom } ?: 0
        return items.asSequence()
            .filter { it.bounds.top >= boxBottom && it.bounds.bottom < screenHeight * 0.8 && !it.node.isEditable }
            .map { it.label.replace('\n', ' ').trim() }
            .filter { l ->
                val low = l.lowercase(Locale.ROOT)
                l.length > 2 && low !in sections && !low.startsWith("search") && low != "like" && low != "unlike" &&
                    NOT_A_ROW.none { low.startsWith(it) }
            }
            .distinct().take(5).map { it.take(70) }.toList()
    }

    /** A song / album / artist page's big Play button (the mini player low on the screen is skipped). */
    private fun pagePlay(service: site.bhavishya.agent.service.BhavishyaAccessibilityService, waitMs: Long = 1_500): Boolean {
        val screenHeight = android.content.res.Resources.getSystem().displayMetrics.heightPixels
        fun find() = ScriptedUi.items(service).firstOrNull {
            val l = it.label.trim().lowercase(Locale.ROOT)
            it.bounds.bottom < screenHeight * 0.72 &&
                (l == "play" || l == "shuffle play" || (l.startsWith("play ") && !l.startsWith("playlist")))
        }
        val play = (if (waitMs > 0) ScriptedUi.waitFor(waitMs) { find() } else find()) ?: return false
        XLog.i(TAG, "pressing the page's play: ${play.label.take(60)}")
        return service.clickNode(play.node)
    }

    private fun inPlayerApp(service: site.bhavishya.agent.service.BhavishyaAccessibilityService, packageName: String) =
        service.getRootInActiveWindow()?.packageName?.toString() == packageName

    /**
     * Sound from [packageName] AND (when the player reports a title) the title/artist matches the query.
     * Returns the title, or null. A wrong song is logged and not counted.
     */
    private fun rightSongStarted(packageName: String, query: String, timeoutMs: Long): String? {
        if (!soundStarted(packageName, timeoutMs)) return null
        val now = nowPlaying(packageName) ?: return query
        if (matchesQuery(now, query)) return now
        XLog.w(TAG, "$packageName is playing \"$now\", not \"$query\": not counted")
        site.bhavishya.agent.utils.SessionTrace.eventKV("media_wrong_song", "app", packageName, "playing", now.take(80), "query", query.take(80))
        return null
    }

    private fun playing(label: String, title: String): ToolResult {
        site.bhavishya.agent.ui.momo.MomoEvents.emit(site.bhavishya.agent.ui.momo.MomoEvent.MusicPlaying)
        // Q230: the real title and artist become words the voice recogniser listens for next time.
        // Only what the player itself reports, never our (possibly misheard) query.
        runCatching {
            val real = controllers().firstOrNull { isPlaying(it) }?.let { nowPlaying(it.packageName) }
            if (real != null) site.bhavishya.agent.voice.VoiceWords.learnMusic(*real.split(" – ").toTypedArray())
        }
        return ToolResult.success("$label is playing \"${title.replace('\n', ' ').take(120)}\" (sound confirmed).")
    }

    /**
     * Spelled out, because a song shown in the bottom bar looks as if it were playing. A wrong song that started
     * is paused first, so it does not keep playing. The model is told NOT to tap around the player itself:
     * in the 9 Dec session that turned one failure into a long wander (Q225).
     */
    private fun notPlaying(packageName: String, label: String, query: String, why: String,
                           shown: List<String> = emptyList()): ToolResult {
        val c = controllerFor(packageName)
        val wrong = if (c != null && isPlaying(c)) nowPlaying(packageName) else null
        if (c != null && isPlaying(c)) c.transportControls.pause()
        val now = SystemClock.elapsedRealtime()
        val retryAllowed = now - lastFailMs > 90_000
        lastFailMs = now
        val list = if (shown.isEmpty()) "" else " $label's results showed: " + shown.joinToString("; ") { "\"$it\"" } + "."
        val next = if (retryAllowed && shown.isNotEmpty())
            " If one of these is CLEARLY the song the user meant (e.g. the name was misheard), call play_media ONE more " +
                "time with that exact title and artist. Otherwise, or if none fits, tell the user in one short line and " +
                "ask for the song name again."
        else " Tell the user in one short line that it did not start and ask for the song name again (or offer YouTube); " +
            "do not call play_media again for this."
        return ToolResult.error(
            "$label is NOT playing \"$query\". $why" +
                (wrong?.let { " A different song (\"${it.take(80)}\") had started; it was paused." } ?: "") +
                list + next + " Never tap around in $label yourself, and never say it is playing."
        )
    }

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

    /** Words of a query that identify the song (fillers like "song", "gaana", "play", "by" dropped). */
    private fun queryWords(query: String): List<String> =
        splitWords(query).filter { it.length >= 2 && it !in FILLER }

    /** Letters + Hindi vowel signs (p{M}), so "करण" stays one word. */
    private fun splitWords(text: String) =
        text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{M}\\p{Nd}]+")).filter { it.isNotEmpty() }

    /**
     * How many query words appear in [text]. Same word, prefix ("slow" ~ "slowed"), or same SOUND (Q230): speech
     * recognition writes "Karachi" for "Kharch", "करण औजला" for "Karan Aujla" — [Phonetic.key] makes those equal.
     */
    private fun matchCount(text: String, words: List<String>): Int {
        val tw = splitWords(text)
        val tk = tw.map { Phonetic.key(it) }
        return words.count { w ->
            val wk = Phonetic.key(w)
            tw.any { t -> t == w || (w.length >= 4 && t.startsWith(w)) || (t.length >= 4 && w.startsWith(t)) } ||
                (wk.length >= 3 && wk in tk)
        }
    }

    /** At least half of the identifying words (one is enough for one- or two-word queries). */
    private fun matchesQuery(text: String, query: String): Boolean {
        val words = queryWords(query)
        if (words.isEmpty()) return true
        val need = if (words.size <= 2) 1 else (words.size + 1) / 2
        return matchCount(text, words) >= need
    }

    /** The player has the searched song loaded but paused: start it. Returns its title when sound starts. */
    private fun resumeLoaded(packageName: String, query: String): String? {
        val controller = controllerFor(packageName) ?: return null
        val loaded = nowPlaying(packageName) ?: return null
        if (!matchesQuery(loaded, query)) return null
        XLog.i(TAG, "$packageName has \"$loaded\" loaded but silent; pressing play")
        controller.transportControls.play()
        return if (soundStarted(packageName, 2_500)) loaded else null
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
        rightSongStarted(packageName, query, 5_000)?.let { return it }
        // Loaded but paused is common: one play press (only if it is the right song).
        return resumeLoaded(packageName, query)
    }

    private fun isContainer(label: String): Boolean {
        val l = label.lowercase(Locale.ROOT)
        return listOf("artist", "playlist", "album", "profile", "podcast", "episode", "audiobook").any { it in l }
    }

    private val sections = setOf("songs", "artists", "playlists", "albums", "podcasts", "podcasts & shows",
        "profiles", "genres & moods", "audiobooks", "videos", "episodes", "community playlists", "top result", "all")

    /** In the player's search results: filter to songs and tap the first that matches. Returns what was tapped. */
    private fun tapResult(service: site.bhavishya.agent.service.BhavishyaAccessibilityService, packageName: String,
                          query: String, skip: Int = 0, extras: Boolean = true): String? {
        fun inApp() = service.getRootInActiveWindow()?.packageName?.toString() == packageName
        val words = queryWords(query)
        fun matches(label: String): Boolean = matchesQuery(label, query)
        fun isButton(label: String): Boolean {
            val l = label.trim().lowercase(Locale.ROOT)
            return l == "like" || l == "unlike" || NOT_A_ROW.any { l.startsWith(it) }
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
        if (extras && skip == 0 && pagePlay(service, waitMs = 0)) return loaded.label

        // The "Songs" filter makes the first matching row a song, which plays on tap.
        val chip = ScriptedUi.items(service).firstOrNull { it.label.trim().equals("Songs", true) }
        var below = boxBottom
        if (extras && chip != null && skip == 0 && service.clickNode(chip.node)) {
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
                        l.lowercase(Locale.ROOT) !in sections && !l.startsWith("Search", true) && !isButton(l) && matches(l)
                }
                // Best match first (most query words), then the higher row; [skip] = try the next one.
                // Songs before artist / album / playlist rows that match as well: a song plays on one tap.
                .sortedWith(compareByDescending<ScriptedUi.Item> { matchCount(it.label, words) }
                    .thenBy { isContainer(it.label) }.thenBy { it.bounds.top })
                .drop(skip)
                .firstOrNull()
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
        site.bhavishya.agent.ui.momo.MomoEvents.emit(site.bhavishya.agent.ui.momo.MomoEvent.MusicPlaying)
        return ToolResult.success("Opened on YouTube: ${video.label.substringBefore(" – ").take(120)}")
    }
}
