// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.content.Context
import site.bhavishya.agent.R
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.service.BhavishyaNotificationListener
import java.util.Calendar

/**
 * What Momo could suggest right now, best first. Everything is worked out on the phone: nothing
 * is sent anywhere until the user taps the idea's button (then the normal task flow runs).
 * Ideas only suggest; Momo never acts on one by himself. Lines live in strings_momo.xml.
 */
object MomoIdeas {
    private val CHAT_APPS = mapOf("com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp", "org.telegram.messenger" to "Telegram")
    private val FOOD_APPS = listOf("com.application.zomato", "in.swiggy.android")

    fun suggest(context: Context, monitorsRunning: Int): List<MomoIdea> {
        val s = { id: Int -> context.getString(id) }
        val out = mutableListOf<MomoIdea>()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

        // Unread chats waiting in notifications
        runCatching {
            val byContact = linkedMapOf<Pair<String, String>, Int>()
            BhavishyaNotificationListener.getActiveNotificationList()?.forEach { sbn ->
                val app = CHAT_APPS[sbn.packageName] ?: return@forEach
                val title = sbn.notification.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.trim()
                if (title.isNullOrBlank() || title.contains("message", ignoreCase = true)) return@forEach
                val key = title.substringBefore(" (") to app
                byContact[key] = (byContact[key] ?: 0) + 1
            }
            byContact.entries.maxByOrNull { it.value }?.let { (k, n) ->
                val (who, app) = k
                out += MomoIdea(
                    id = "unread_$who",
                    text = context.getString(R.string.idea_unread, who, n),
                    cta = s(R.string.idea_yes),
                    prefill = context.getString(R.string.fill_unread, who, app),
                )
            }
        }

        if (monitorsRunning == 0) out += MomoIdea("autoreply", s(R.string.idea_autoreply), s(R.string.idea_see), action = "autoreply")
        if (hour in 6..10) {
            out += MomoIdea("news", s(R.string.idea_news), s(R.string.idea_yes), prefill = s(R.string.fill_news))
            out += MomoIdea("weather", s(R.string.idea_weather), s(R.string.idea_yes), prefill = s(R.string.fill_weather))
        }
        if (hour in 12..18) out += MomoIdea("missed", s(R.string.idea_missed), s(R.string.idea_yes), prefill = s(R.string.fill_missed))
        if (hour in 19..22 && FOOD_APPS.any { context.packageManager.getLaunchIntentForPackage(it) != null }) {
            out += MomoIdea("food", s(R.string.idea_food), s(R.string.idea_yes), prefill = s(R.string.fill_food))
        }
        if (hour >= 21 || hour <= 1) out += MomoIdea("alarm", s(R.string.idea_alarm), s(R.string.idea_yes), prefill = s(R.string.fill_alarm))

        // Features worth knowing about (only while they're off)
        out += MomoIdea("send", s(R.string.idea_send), s(R.string.idea_try), prefill = s(R.string.fill_send))
        out += MomoIdea("daily", s(R.string.idea_daily), s(R.string.idea_see), action = "daily")
        if (!FloatingCircleManager.wanted.value) out += MomoIdea("notch", s(R.string.idea_notch), s(R.string.idea_yes), action = "notch")
        if (!site.bhavishya.agent.wakeword.HeyBhavishya.isEnabled) {
            out += MomoIdea("hey", s(R.string.idea_hey), s(R.string.idea_see), action = "hey")
        }
        if (site.bhavishya.agent.shake.ShakeToTalk.isAvailable && !site.bhavishya.agent.shake.ShakeToTalk.isEnabled) {
            out += MomoIdea("shake", s(R.string.idea_shake), s(R.string.idea_see), action = "shake")
        }

        // Q119: tips live in the app now (no tips over other apps): one a day, he walks down and tells it.
        runCatching {
            val tips = context.resources.getStringArray(R.array.momo_tips)
            if (tips.isNotEmpty()) {
                val i = ((System.currentTimeMillis() / 86_400_000L) % tips.size).toInt()
                out += MomoIdea("tip_$i", tips[i], s(R.string.idea_ok))
            }
        }

        // Pet tricks: taught once, never again after he's seen it done. (Throwing is never taught.)
        out += MomoIdea("trick_pet", s(R.string.trick_pet), s(R.string.idea_ok), trick = true)
        out += MomoIdea("trick_tickle", s(R.string.trick_tickle), s(R.string.idea_ok), trick = true)
        if (FloatingCircleManager.wanted.value) out += MomoIdea("trick_move", s(R.string.trick_move), s(R.string.idea_ok), trick = true)
        return out
    }
}
