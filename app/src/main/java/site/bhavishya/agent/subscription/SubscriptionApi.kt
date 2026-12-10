package site.bhavishya.agent.subscription

import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.auth.AuthApiException
import site.bhavishya.agent.utils.XLog
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Error from a subscription endpoint, with the backend's code (e.g. ALREADY_ON_PLAN). */
class SubscriptionApiException(val status: Int, val code: String, message: String) : Exception(message)

/**
 * Subscription endpoints. The user is identified only by the access token — never send a
 * userId. 401s are thrown as [AuthApiException] so AuthSession.withAuth refreshes and retries.
 */
class SubscriptionApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private val baseUrl get() = BuildConfig.AUTH_BASE_URL.trimEnd('/')

    fun getPlans(): List<Plan> {
        val json = call("GET", "/plans", token = null)
        val arr = json.getJSONArray("plans")
        return (0 until arr.length()).map { i ->
            val p = arr.getJSONObject(i)
            val features = p.optJSONArray("features")
            Plan(
                id = p.getString("id"),
                name = p.getString("name"),
                displayName = p.getString("displayName"),
                razorpayPlanId = p.optStringOrNull("razorpayPlanId"),
                playProductId = p.optStringOrNull("playProductId"),
                price = p.getInt("price"),
                currency = p.getString("currency"),
                period = p.getString("period"),
                durationDays = p.optInt("durationDays", 0).takeIf { it > 0 },
                features = features?.let { f -> (0 until f.length()).map { f.getString(it) } } ?: emptyList(),
                isFree = p.optBoolean("isFree", false)
            )
        }.sortedBy { it.price }
    }

    fun getStatus(token: String): SubscriptionStatus = SubscriptionStatus.from(call("GET", "/subscription/status", token))

    fun activateFreeTrial(token: String): SubscriptionStatus =
        SubscriptionStatus.from(call("POST", "/subscription/free-trial", token, JSONObject()))

    /** Starts a purchase or an upgrade (no downgrades). Open [CheckoutResult.checkoutUrl] in the browser. */
    fun startCheckout(token: String, planId: String): CheckoutResult {
        val json = call("POST", "/subscription/checkout", token, JSONObject().put("planId", planId))
        return CheckoutResult(
            subscriptionId = json.getString("subscriptionId"),
            checkoutUrl = json.getString("checkoutUrl"),
            kind = json.optString("kind", "new"),
            effectiveAt = json.optStringOrNull("effectiveAt")?.let(::parseInstant)
        )
    }

    /**
     * After a Google Play purchase: the server checks the token with Google, acknowledges it and
     * activates the plan. Safe to repeat (also used for purchases left unconfirmed by a crash).
     */
    fun verifyPlayPurchase(token: String, purchaseToken: String, productId: String): SubscriptionStatus =
        SubscriptionStatus.from(call("POST", "/subscription/play/verify", token,
            JSONObject().put("purchaseToken", purchaseToken).put("productId", productId)))

    /** refund=true → cancel now + full refund (only within 7 days of payment). */
    fun cancel(token: String, refund: Boolean): SubscriptionStatus =
        SubscriptionStatus.from(call("POST", "/subscription/cancel", token, JSONObject().put("refund", refund)))

    /** The user's referral code and bonus. Creates the code on first call. */
    fun getReferral(token: String): ReferralInfo = ReferralInfo.from(call("GET", "/referral", token))

    /** Payments and refunds, newest first (Usage & plan page). */
    fun getPayments(token: String): List<PaymentEntry> {
        val arr = call("GET", "/subscription/payments", token).optJSONArray("payments") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(PaymentEntry::from) }
    }

    /** What deleting the account would do right now (refund amount), shown before confirming. */
    fun previewDeleteAccount(token: String): AccountDeletePreview =
        AccountDeletePreview.from(call("GET", "/account/delete-preview", token))

    /** Soft delete: sessions end, auto-renew stops, refund rule applies; restorable for 30 days. */
    fun deleteAccount(token: String): AccountDeletePreview =
        AccountDeletePreview.from(call("DELETE", "/account", token, JSONObject()))

    /** Undo a delete within 30 days (after signing in again). */
    fun restoreAccount(token: String): JSONObject = call("POST", "/account/restore", token, JSONObject())

    /** A new user enters a friend's code; both get extra daily AI. Throws with the server's reason. */
    fun applyReferral(token: String, code: String): ReferralInfo =
        ReferralInfo.from(call("POST", "/referral/apply", token, JSONObject().put("code", code)))

    private fun call(method: String, path: String, token: String?, body: JSONObject? = null): JSONObject {
        val builder = Request.Builder().url(baseUrl + path).header("Accept", "application/json")
        if (token != null) builder.header("Authorization", "Bearer $token")
        when (method) {
            "POST" -> builder.post((body ?: JSONObject()).toString().toRequestBody("application/json".toMediaType()))
            "DELETE" -> builder.delete((body ?: JSONObject()).toString().toRequestBody("application/json".toMediaType()))
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            XLog.i("SubscriptionApi", "$method $path → ${response.code}")
            val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
            if (response.isSuccessful) return json

            val error = json.optJSONObject("error")
            val code = error?.optString("code").orEmpty()
            if (response.code == 401) throw AuthApiException(401, code)
            // Older servers send {"error": "text"}; show it so mismatches are visible.
            val message = error?.optString("message")?.takeIf { it.isNotBlank() }
                ?: (json.opt("error") as? String)?.takeIf { it.isNotBlank() }
                ?: "Something went wrong (HTTP ${response.code}). Please try again."
            throw SubscriptionApiException(response.code, code.ifEmpty { "HTTP_${response.code}" }, message)
        }
    }
}

data class CheckoutResult(
    val subscriptionId: String,
    val checkoutUrl: String,
    /** new | upgrade */
    val kind: String,
    val effectiveAt: Long?
)

/** Server view of the user's subscription. The app never derives this on its own. */
data class SubscriptionStatus(
    val isPremium: Boolean,
    val plan: String?,
    val planId: String?,
    val expiresAt: Long?,
    val freeTrialUsed: Boolean,
    val current: CurrentSubscription?,
    val refundOwed: Boolean,
    /** Today's AI usage (daily token quota, resets 00:00 IST). */
    val usage: UsageInfo? = null,
    /** Passed to Google Play as obfuscatedAccountId (ties the purchase to this account). */
    val playAccountId: String? = null,
    /** The server can verify Play purchases (configured). */
    val playBilling: Boolean = false
) {
    val remainingDays: Int?
        get() = expiresAt?.let { ((it - System.currentTimeMillis()) / 86_400_000L).toInt().coerceAtLeast(0) }

    /** The paid plan currently giving access (not the trial). */
    val currentPaid: CurrentSubscription? get() = current?.takeIf { !it.isTrial }

    companion object {
        fun from(json: JSONObject) = SubscriptionStatus(
            isPremium = json.optBoolean("isPremium", false),
            plan = json.optStringOrNull("plan"),
            planId = json.optStringOrNull("planId"),
            expiresAt = json.optStringOrNull("expiresAt")?.let(::parseInstant),
            freeTrialUsed = json.optBoolean("freeTrialUsed", false),
            current = json.optJSONObject("current")?.let { c ->
                CurrentSubscription(
                    id = c.getString("id"),
                    planId = c.getString("planId"),
                    plan = c.optStringOrNull("plan"),
                    status = c.optString("status"),
                    isTrial = c.optBoolean("isTrial", false),
                    provider = c.optString("provider", "razorpay"),
                    playProductId = c.optStringOrNull("playProductId"),
                    playPurchaseToken = c.optStringOrNull("playPurchaseToken"),
                    currentPeriodEnd = c.optStringOrNull("currentPeriodEnd")?.let(::parseInstant),
                    cancelAtPeriodEnd = c.optBoolean("cancelAtPeriodEnd", false),
                    refund = c.optJSONObject("refund")?.let { r ->
                        RefundOffer(
                            amountPaise = r.optLong("amount"),
                            currency = r.optString("currency", "INR"),
                            until = r.optStringOrNull("until")?.let(::parseInstant)
                        )
                    }
                )
            },
            refundOwed = json.optBoolean("refundOwed", false),
            playAccountId = json.optStringOrNull("playAccountId"),
            playBilling = json.optBoolean("playBilling", false),
            usage = json.optJSONObject("usage")?.let { u ->
                UsageInfo(
                    tier = u.optString("tier", "none"),
                    percentUsed = u.optInt("percentUsed", 0).coerceIn(0, 100),
                    usedTokens = u.optLong("usedTokens"),
                    limitTokens = u.optLong("limitTokens"),
                    resetsAt = u.optStringOrNull("resetsAt")?.let(::parseInstant)
                )
            }
        )
    }
}

data class CurrentSubscription(
    val id: String,
    val planId: String,
    val plan: String?,
    val status: String,
    val isTrial: Boolean,
    /** razorpay | play | trial */
    val provider: String = "razorpay",
    val playProductId: String? = null,
    val playPurchaseToken: String? = null,
    val currentPeriodEnd: Long?,
    val cancelAtPeriodEnd: Boolean,
    /** Present while a full refund is still possible (7 days from payment). */
    val refund: RefundOffer?
)

data class UsageInfo(
    val tier: String,
    val percentUsed: Int,
    val usedTokens: Long,
    val limitTokens: Long,
    val resetsAt: Long?
) {
    val exhausted: Boolean get() = percentUsed >= 100
}

/** Server view of the user's referral code and the extra daily AI it earned. */
data class ReferralInfo(
    val code: String,
    val referredCount: Int,
    val bonusTokensPerDay: Long,
    val bonusDays: Int,
    val bonusUntil: Long?,
    val usedCode: Boolean,
    val canApply: Boolean,
    val applyUntil: Long?
) {
    val bonusActive: Boolean get() = (bonusUntil ?: 0L) > System.currentTimeMillis()

    companion object {
        fun from(json: JSONObject) = ReferralInfo(
            code = json.getString("code"),
            referredCount = json.optInt("referredCount", 0),
            bonusTokensPerDay = json.optLong("bonusTokensPerDay", 0),
            bonusDays = json.optInt("bonusDays", 0),
            bonusUntil = json.optStringOrNull("bonusUntil")?.let(::parseInstant),
            usedCode = json.optBoolean("usedCode", false),
            canApply = json.optBoolean("canApply", false),
            applyUntil = json.optStringOrNull("applyUntil")?.let(::parseInstant)
        )
    }
}

data class RefundOffer(val amountPaise: Long, val currency: String, val until: Long?) {
    val display: String get() = "₹" + if (amountPaise % 100 == 0L) "${amountPaise / 100}" else String.format("%.2f", amountPaise / 100.0)
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() && it != "null" }

private fun parseInstant(value: String): Long? = runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()

/** One payment or refund on the Usage & plan page. Amounts are in paise. */
data class PaymentEntry(
    val id: String,
    val kind: String,          // payment | refund
    val amountPaise: Long,
    val currency: String,
    val status: String,
    val plan: String?,
    val at: Long?,
) {
    companion object {
        fun from(o: JSONObject) = PaymentEntry(
            id = o.optString("id"),
            kind = o.optString("kind", "payment"),
            amountPaise = o.optLong("amount"),
            currency = o.optString("currency", "INR"),
            status = o.optString("status"),
            plan = o.optStringOrNull("plan"),
            at = o.optStringOrNull("createdAt")?.let(::parseInstant),
        )
    }
}

/** Delete-account preview / result. */
data class AccountDeletePreview(
    val refundPaise: Long,
    val restoreUntil: Long?,
    val hasPaidPlan: Boolean,
) {
    companion object {
        fun from(o: JSONObject) = AccountDeletePreview(
            refundPaise = o.optLong("refundAmount", 0L),
            restoreUntil = o.optStringOrNull("restoreUntil")?.let(::parseInstant),
            hasPaidPlan = o.optBoolean("hasPaidPlan", false),
        )
    }
}
