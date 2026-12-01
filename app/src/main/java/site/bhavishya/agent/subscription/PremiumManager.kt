// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.subscription

import android.content.Context
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Client-side view of the subscription. The server is the only source of truth:
 * this caches the last server answer for offline checks and never decides on its own.
 */
object PremiumManager {

    private const val TAG = "PremiumManager"
    private const val CACHE_KEY_PREMIUM = "subscription_is_premium"
    private const val CACHE_KEY_PLAN = "subscription_plan"
    private const val CACHE_KEY_EXPIRES = "subscription_expires_at_ms"
    private const val CACHE_KEY_UPDATED = "subscription_updated_at"
    private const val KEY_PENDING_ID = "subscription_pending_checkout_id"
    private const val KEY_PENDING_KIND = "subscription_pending_checkout_kind"
    private const val KEY_PENDING_AT = "subscription_pending_checkout_at"

    private val api = SubscriptionApi()

    /** Premium per the last server answer, and not past its expiry. */
    fun isPremium(@Suppress("UNUSED_PARAMETER") context: Context? = null): Boolean =
        KVUtils.getBoolean(CACHE_KEY_PREMIUM, false) &&
            KVUtils.getLong(CACHE_KEY_EXPIRES, 0L) > System.currentTimeMillis()

    fun getPlan(context: Context? = null): String =
        if (isPremium(context)) KVUtils.getString(CACHE_KEY_PLAN, "free").ifEmpty { "free" } else "free"

    fun getRemainingDays(@Suppress("UNUSED_PARAMETER") context: Context? = null): Int? {
        val remaining = KVUtils.getLong(CACHE_KEY_EXPIRES, 0L) - System.currentTimeMillis()
        return if (remaining > 0) TimeUnit.MILLISECONDS.toDays(remaining).toInt() else null
    }

    /**
     * Runs a subscription call with a fresh access token (refreshed and retried once on 401).
     * Throws if the user isn't signed in.
     */
    suspend fun <T> authed(context: Context, block: (api: SubscriptionApi, token: String) -> T): T =
        withContext(Dispatchers.IO) {
            val session = AuthSession.getInstance(context)
            if (session.state.value !is AuthSession.State.Available) {
                throw SubscriptionApiException(401, "SIGNED_OUT", "Please sign in first.")
            }
            session.withAuth { token -> block(api, token) }
        }

    /** Fetches status from the server and caches it. Returns null on failure. */
    suspend fun refresh(context: Context): SubscriptionStatus? = try {
        authed(context) { api, token -> api.getStatus(token) }.also(::cache)
    } catch (e: Exception) {
        XLog.e(TAG, "refresh failed", e)
        null
    }

    fun cache(status: SubscriptionStatus) {
        KVUtils.putBoolean(CACHE_KEY_PREMIUM, status.isPremium)
        KVUtils.putString(CACHE_KEY_PLAN, status.plan ?: "free")
        KVUtils.putLong(CACHE_KEY_EXPIRES, status.expiresAt ?: 0L)
        KVUtils.putLong(CACHE_KEY_UPDATED, System.currentTimeMillis())
        XLog.i(TAG, "cached: premium=${status.isPremium} plan=${status.plan} days=${status.remainingDays}")
    }

    // ---- checkout in progress (survives the app being killed while the browser is open)

    data class PendingCheckout(val subscriptionId: String, val kind: String, val startedAt: Long)

    fun setPendingCheckout(subscriptionId: String, kind: String) {
        KVUtils.putString(KEY_PENDING_ID, subscriptionId)
        KVUtils.putString(KEY_PENDING_KIND, kind)
        KVUtils.putLong(KEY_PENDING_AT, System.currentTimeMillis())
    }

    fun getPendingCheckout(): PendingCheckout? {
        val id = KVUtils.getString(KEY_PENDING_ID, "")
        val at = KVUtils.getLong(KEY_PENDING_AT, 0L)
        if (id.isEmpty() || System.currentTimeMillis() - at > TimeUnit.HOURS.toMillis(2)) return null
        return PendingCheckout(id, KVUtils.getString(KEY_PENDING_KIND, "new"), at)
    }

    fun clearPendingCheckout() = KVUtils.remove(KEY_PENDING_ID, KEY_PENDING_KIND, KEY_PENDING_AT)

    /** True when the server shows this checkout as done (active now, or scheduled for a downgrade). */
    fun isConfirmed(status: SubscriptionStatus, subscriptionId: String): Boolean =
        status.current?.let { it.id == subscriptionId && it.status == "active" } == true ||
            status.scheduled?.id == subscriptionId

    /**
     * After the browser says "success", wait until the server agrees (callback/webhook may
     * take a few seconds). Returns the confirming status, or null on timeout.
     */
    suspend fun awaitConfirmation(context: Context, subscriptionId: String, timeoutMs: Long = 30_000): SubscriptionStatus? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var wait = 1_000L
        while (System.currentTimeMillis() < deadline) {
            val status = refresh(context)
            if (status != null && isConfirmed(status, subscriptionId)) return status
            delay(wait)
            wait = (wait * 3 / 2).coerceAtMost(4_000L)
        }
        return null
    }

    /** Clear cached premium status (on logout). */
    fun clearCache() {
        KVUtils.putBoolean(CACHE_KEY_PREMIUM, false)
        KVUtils.putString(CACHE_KEY_PLAN, "free")
        KVUtils.putLong(CACHE_KEY_EXPIRES, 0L)
        KVUtils.putLong(CACHE_KEY_UPDATED, 0)
        clearPendingCheckout()
        XLog.i(TAG, "Cache cleared")
    }
}
