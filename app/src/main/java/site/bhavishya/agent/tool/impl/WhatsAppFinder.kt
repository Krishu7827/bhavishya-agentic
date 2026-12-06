// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Intent
import android.net.Uri
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.ContactMatchUtils
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.ConcurrentHashMap

/**
 * Opens a WhatsApp chat from a spoken name using WhatsApp's own search, so no contacts permission
 * is needed. Spelling variants are tried; when the person is not certain the user chooses.
 */
internal object WhatsAppFinder {
    private const val TAG = "WhatsAppFinder"
    private const val OPEN_MS = 7_000L
    private const val RESULTS_MS = 700L
    private const val ASK_MS = 60_000L
    private const val NONE = "Koi nahi"

    private val spelledOut = Regex("^(?:\\p{L}[\\s.\\-]+){2,}\\p{L}$")
    private val searchLabel = Regex("^(ask meta ai or search|search\\b.*|खोजें.*)", RegexOption.IGNORE_CASE)
    private val headers = setOf(
        "chats", "contacts", "messages", "groups", "unread", "favorites", "favourites", "all", "photos", "videos",
        "links", "documents", "audio", "gifs", "polls", "meta ai", "search", "invite to whatsapp", "other contacts"
    )

    /** What the user settled on earlier, so the same doubt is not asked twice. */
    private val chosen = ConcurrentHashMap<String, String>()

    /** "a d a r s h" is one name. */
    fun clean(query: String): String {
        val text = query.trim()
        return if (spelledOut.matches(text)) text.filter { it.isLetter() }.toString() else text
    }

    /** Opens the chat and returns its title. */
    fun open(service: BhavishyaAccessibilityService, query: String): String {
        var wanted = clean(query)
        if (wanted.isEmpty()) throw ScriptedUi.Failed("No contact name given.")
        val key = wanted.lowercase()
        chosen[key]?.let { wanted = it }
        if (WhatsAppUi.inChat(service, wanted)) return wanted
        direct(service, wanted)?.let { return it }

        repeat(2) { attempt ->
            val found = search(service, wanted)
            val sure = certain(found.matches)
            if (sure != null) return enter(service, sure)

            val options = found.matches.take(3).map { it.second }
            val answer = if (options.isNotEmpty()) {
                FloatingCircleManager.askBlocking("\"$wanted\" kaun hai?", options + NONE, ASK_MS)?.trim()
            } else if (attempt == 0) {
                FloatingCircleManager.askBlocking("\"$wanted\" nahi mila. Sahi naam bolo", listOf(NONE), ASK_MS)?.trim()
            } else null
            val picked = options.firstOrNull { it.equals(answer, true) }
            if (picked != null) {
                chosen[key] = picked
                search(service, picked)
                return enter(service, picked)
            }
            if (answer.isNullOrEmpty() || answer.equals(NONE, true) || attempt == 1) {
                throw ScriptedUi.Failed(unresolved(wanted, options.ifEmpty { found.seen }))
            }
            wanted = clean(answer)
        }
        throw ScriptedUi.Failed(unresolved(wanted, emptyList()))
    }

    private fun unresolved(wanted: String, names: List<String>) =
        "No certain WhatsApp match for \"$wanted\". " +
            if (names.isEmpty()) "Search showed nothing similar; ask the user for the saved name. Do not ask for permissions."
            else "Search showed: ${names.take(8).joinToString("; ")}. If one is clearly the same person (spelling or " +
                "nickname), call again with exactly that name; otherwise ask the user with ask_user."

    /** Only when contacts are already readable: the number opens the chat with no searching. */
    private fun direct(service: BhavishyaAccessibilityService, wanted: String): String? {
        val contact = (ContactResolver.resolve(wanted) as? ContactResolver.Result.Found)?.contact ?: return null
        val number = ContactResolver.international(contact.number) ?: return null
        try {
            ScriptedUi.start(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number")).setPackage(WhatsAppUi.PACKAGE))
        } catch (e: android.content.ActivityNotFoundException) {
            throw ScriptedUi.Failed("WhatsApp is not installed.")
        }
        return if (ScriptedUi.waitFor(4_000) { if (WhatsAppUi.inChat(service, contact.name)) true else null } != null) {
            contact.name
        } else null
    }

    private class Found(val matches: List<Pair<Int, String>>, val seen: List<String>)

    private fun search(service: BhavishyaAccessibilityService, wanted: String): Found {
        home(service)
        val matches = LinkedHashMap<String, Int>()
        val seen = LinkedHashSet<String>()
        for (query in variants(wanted)) {
            val field = ScriptedUi.editables(service).minByOrNull { ScriptedUi.bottomOf(it) }
                ?: throw ScriptedUi.Failed("WhatsApp's search box was lost.")
            if (!service.setNodeText(field, query)) throw ScriptedUi.Failed("Could not type in WhatsApp's search.")
            ScriptedUi.pause(RESULTS_MS)
            for (name in names(service)) {
                seen.add(name)
                ContactResolver.score(name, wanted)?.let { matches[name] = it }
            }
            if (matches.values.any { it <= 1 }) break
        }
        XLog.i(TAG, "search: matches=${matches.size}, seen=${seen.size}")
        return Found(matches.entries.map { it.value to it.key }.sortedBy { it.first }, seen.toList())
    }

    /** One clear person: same name or same sound; or the only name that begins with it. */
    private fun certain(matches: List<Pair<Int, String>>): String? {
        for (rank in 0..1) {
            val level = matches.filter { it.first == rank }
            if (level.size == 1) return level[0].second
            if (level.size > 1) return null
        }
        val rest = matches.filter { it.first <= 3 }
        return if (rest.size == 1 && rest[0].first == 2) rest[0].second else null
    }

    /** WhatsApp matches the start of words, so other spellings of the beginning are searched too. */
    private fun variants(wanted: String): List<String> {
        val word = ContactResolver.latin(wanted).substringBefore(' ')
        val single = word.replace(Regex("(.)\\1+", RegexOption.IGNORE_CASE), "$1")
        val long = single.replaceFirst(Regex("a", RegexOption.IGNORE_CASE), "aa")
        return listOf(wanted, single, long, single.take(3), single.take(2))
            .filter { it.length >= 2 }.distinctBy { it.lowercase() }
    }

    private fun home(service: BhavishyaAccessibilityService) {
        val launch = BhavishyaApplication.instance.packageManager.getLaunchIntentForPackage(WhatsAppUi.PACKAGE)
            ?: throw ScriptedUi.Failed("WhatsApp is not installed.")
        ScriptedUi.start(launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val entry = ScriptedUi.waitFor(OPEN_MS) {
            if (service.getRootInActiveWindow()?.packageName?.toString() != WhatsAppUi.PACKAGE) null
            else ScriptedUi.items(service).firstOrNull { searchLabel.containsMatchIn(it.label) }
        } ?: throw ScriptedUi.Failed("WhatsApp's search was not found.")
        service.clickNode(entry.node)
        // The home screen has its own field; wait for the search screen to take over.
        ScriptedUi.pause(500)
        ScriptedUi.waitFor(OPEN_MS) { ScriptedUi.editables(service).firstOrNull() }
            ?: throw ScriptedUi.Failed("WhatsApp's search box did not open.")
    }

    private fun names(service: BhavishyaAccessibilityService): List<String> {
        val below = ScriptedUi.editables(service).minOfOrNull { ScriptedUi.bottomOf(it) } ?: 0
        val rows = ScriptedUi.items(service).filter { it.bounds.top >= below && !it.node.isEditable }
        // Prefer the labels WhatsApp marks as names; fall back to every short label.
        val marked = rows.filter { it.node.viewIdResourceName.orEmpty().contains("name", true) }
        return marked.ifEmpty { rows }.map { it.label.trim() }
            .filter { it.length in 2..60 && it.lowercase() !in headers && !it.endsWith(" picture", true) }.distinct()
    }

    private fun enter(service: BhavishyaAccessibilityService, name: String): String {
        val aliases = ContactMatchUtils.buildNormalizedAliases(name)
        val row = ScriptedUi.waitFor(3_000) {
            ScriptedUi.items(service).firstOrNull { !it.node.isEditable && it.label.trim() == name }
        } ?: throw ScriptedUi.Failed("\"$name\" disappeared from the search results.")
        if (aliases.isEmpty() || !service.clickNode(row.node)) throw ScriptedUi.Failed("\"$name\" could not be opened.")
        ScriptedUi.waitFor(OPEN_MS) { if (WhatsAppUi.inChat(service, name)) true else null }
            ?: throw ScriptedUi.Failed("The chat with $name could not be verified, so nothing was done.")
        return name
    }
}
