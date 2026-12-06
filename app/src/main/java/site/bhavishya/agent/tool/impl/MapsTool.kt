// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Intent
import android.net.Uri
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.utils.XLog
import java.util.Locale

/** Places and routes in one call through Google Maps links. */
class MapsTool : BaseTool() {

    override fun getName() = "maps"

    override fun getDisplayName() = "Maps"

    override fun getDescriptionEN() =
        "Use for anything about places, directions, distance or travel time; faster than navigating by hand. " +
            "action=search (places, 'petrol pump near me'), directions (distance and time to destination), " +
            "navigate (start turn-by-turn). Report only figures in the result. If it fails, carry on with the screen tools."

    override fun getDescriptionCN() = getDescriptionEN()

    override fun getParameters() = listOf(
        ToolParameter("action", "string", "search, directions or navigate", true),
        ToolParameter("destination", "string", "Place or search words, as the user said them", true),
        ToolParameter("origin", "string", "directions only: start point; default is the current location", false),
        ToolParameter("mode", "string", "directions/navigate: driving (default), bike, walking or transit", false)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val action = requireString(params, "action").trim().lowercase(Locale.ROOT)
        val destination = requireString(params, "destination").trim()
        if (destination.isEmpty()) return ToolResult.error("destination is empty")
        val mode = when (optionalString(params, "mode", "").trim().lowercase(Locale.ROOT)) {
            "bike", "two-wheeler", "motorcycle" -> "two-wheeler"
            "walk", "walking" -> "walking"
            "transit", "metro", "bus" -> "transit"
            "bicycle", "bicycling", "cycle" -> "bicycling"
            else -> "driving"
        }
        return try {
            when (action) {
                "search" -> search(destination)
                "directions", "distance" -> directions(destination, optionalString(params, "origin", "").trim(), mode)
                "navigate" -> navigate(destination, mode)
                else -> ToolResult.error("Unknown action: $action")
            }
        } catch (e: ScriptedUi.Failed) {
            XLog.w(TAG, "maps $action failed: ${e.message}")
            ToolResult.error("${e.message} Carry on with the screen tools; do not guess any figure.")
        } catch (e: android.content.ActivityNotFoundException) {
            ToolResult.error("Google Maps is not installed. Carry on another way.")
        }
    }

    private fun open(url: Uri.Builder) =
        ScriptedUi.start(Intent(Intent.ACTION_VIEW, url.build()).setPackage(MAPS))

    private fun url(path: String) = Uri.parse("https://www.google.com/maps/$path/").buildUpon().appendQueryParameter("api", "1")

    private fun search(query: String): ToolResult {
        val service = requireAccessibilityService() ?: return ToolResult.error("Accessibility service is not running")
        open(url("search").appendQueryParameter("query", query))
        val lines = read(service) { labels -> labels.any { place.containsMatchIn(it) } }
        return ToolResult.success("Google Maps results for $query, as shown:\n" + lines.take(30).joinToString("\n"))
    }

    private fun directions(destination: String, origin: String, mode: String): ToolResult {
        val service = requireAccessibilityService() ?: return ToolResult.error("Accessibility service is not running")
        val link = url("dir").appendQueryParameter("destination", destination).appendQueryParameter("travelmode", mode)
        if (origin.isNotEmpty()) link.appendQueryParameter("origin", origin)
        open(link)
        val lines = read(service) { labels -> labels.any { km.containsMatchIn(it) } && labels.any { duration.containsMatchIn(it) } }
        val figures = lines.filter { km.containsMatchIn(it) || duration.containsMatchIn(it) }.take(10)
        return ToolResult.success("Google Maps route to $destination ($mode), as shown:\n" + figures.joinToString("\n"))
    }

    private fun navigate(destination: String, mode: String): ToolResult {
        open(url("dir").appendQueryParameter("destination", destination)
            .appendQueryParameter("travelmode", if (mode == "transit") "driving" else mode)
            .appendQueryParameter("dir_action", "navigate"))
        return ToolResult.success("Google Maps navigation to $destination was opened.")
    }

    /** Waits until the screen shows what is wanted and has settled, then returns its labels. */
    private fun read(service: BhavishyaAccessibilityService, ready: (List<String>) -> Boolean): List<String> {
        fun labels() = if (service.getRootInActiveWindow()?.packageName?.toString() != MAPS) emptyList()
        else ScriptedUi.items(service).map { it.label.replace('\n', ' ').trim() }.distinct()
        ScriptedUi.waitFor(9_000) { if (ready(labels())) true else null }
            ?: throw ScriptedUi.Failed("Google Maps did not show the result in time.")
        ScriptedUi.pause(600)
        return labels()
    }

    companion object {
        private const val TAG = "MapsTool"
        private const val MAPS = "com.google.android.apps.maps"
        private val km = Regex("\\d\\s*(km|m|mi)\\b|किमी", RegexOption.IGNORE_CASE)
        private val duration = Regex("\\d\\s*(min|mins|hr|h|hours?)\\b|मिनट|घंटे", RegexOption.IGNORE_CASE)
        private val place = Regex("\\d\\s*(km|m)\\b|stars?\\b|reviews?\\b|\\bopen\\b|closed|directions", RegexOption.IGNORE_CASE)
    }
}
