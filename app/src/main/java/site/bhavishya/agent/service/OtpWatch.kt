// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.service

import android.os.SystemClock
import site.bhavishya.agent.utils.XLog

/**
 * Q180/Q190: the newest one-time code from any notification (SMS, Messages, the app itself), read by code and handed
 * to the AI when it asks (read_otp), so it can finish the user's own login. Kept in memory only, for 10 minutes.
 * Never sent anywhere else, never auto-replied (AutoReplyManager leaves OTP messages alone).
 */
object OtpWatch {
    private const val TAG = "OtpWatch"
    private const val KEEP_MS = 10 * 60_000L

    private val hint = Regex("\\b(otp|one[- ]time|verification|verify|code|passcode|pin)\\b|ओटीपी|सत्यापन|कोड", RegexOption.IGNORE_CASE)
    private val code = Regex("(?<![\\d₹.,])(\\d{4,8})(?![\\d,.]\\d)")

    class Otp(val code: String, val from: String, val at: Long)

    @Volatile private var latest: Otp? = null
    private val lock = Object()

    fun onNotification(pkg: String, title: String, text: String) {
        val body = "$title $text"
        if (!hint.containsMatchIn(body)) return
        val c = code.findAll(text).map { it.groupValues[1] }.firstOrNull { !it.startsWith("20") || it.length != 4 } ?: return
        latest = Otp(c, title.ifBlank { pkg }.take(40), SystemClock.elapsedRealtime())
        XLog.i(TAG, "one-time code from ${latest?.from}")
        synchronized(lock) { lock.notifyAll() }
    }

    /** The newest code that arrived after [sinceMs] (elapsedRealtime), waiting up to [waitMs]. Blocking. */
    fun await(sinceMs: Long, waitMs: Long): Otp? {
        val end = SystemClock.elapsedRealtime() + waitMs
        while (true) {
            latest?.takeIf { it.at >= sinceMs && SystemClock.elapsedRealtime() - it.at < KEEP_MS }?.let { return it }
            val left = end - SystemClock.elapsedRealtime()
            if (left <= 0) return null
            synchronized(lock) { lock.wait(minOf(left, 1_000L)) }
        }
    }
}
