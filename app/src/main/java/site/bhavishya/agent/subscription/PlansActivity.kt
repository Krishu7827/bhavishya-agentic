// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.subscription

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.utils.XLog
import site.bhavishya.agent.widget.CommonToolbar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Plans + manage subscription. Every action asks the server and then re-renders from the
 * server's answer, so the screen can never disagree with the backend.
 *
 * Payment runs in the browser (hosted Razorpay checkout). The backend's result page sends the
 * user back here via bhavishya://subscription/result?status=…&subscriptionId=…; the link only
 * triggers a server check — success is shown once the server confirms it.
 */
class PlansActivity : BaseActivity() {

    companion object {
        private const val TAG = "PlansActivity"
        fun start(context: Context) {
            context.startActivity(Intent(context, PlansActivity::class.java))
        }
    }

    private lateinit var progressBar: ProgressBar
    private lateinit var progressLabel: TextView
    private lateinit var plansContainer: LinearLayout

    private var plans: List<Plan> = emptyList()
    private var status: SubscriptionStatus? = null
    private var busy = false
    /** A deep link is being handled; skip the generic on-resume check. */
    private var handlingReturn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.toolbarBg
        window.decorView.setBackgroundColor(colors.bg)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bg)
        }
        val toolbar = CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle("Subscription")
            setTitleColor(colors.textPrimary)
            showBackButton(true) { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        progressBar = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER; topMargin = dp(32) })
        progressLabel = TextView(this).apply {
            setTextColor(colors.textSecondary); textSize = 14f; gravity = Gravity.CENTER; visibility = View.GONE
        }
        root.addView(progressLabel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val scroll = ScrollView(this)
        plansContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        scroll.addView(plansContainer)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)

        if (!handleReturn(intent)) load()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleReturn(intent)
    }

    override fun onResume() {
        super.onResume()
        // Came back from the browser without a result link (closed the tab, link blocked…):
        // ask the server whether that checkout went through.
        val pending = PremiumManager.getPendingCheckout() ?: return
        if (handlingReturn || busy) return
        lifecycleScope.launch {
            val fresh = PremiumManager.refresh(this@PlansActivity) ?: return@launch
            if (PremiumManager.isConfirmed(fresh, pending.subscriptionId)) {
                PremiumManager.clearPendingCheckout()
                announceSuccess(fresh, pending.kind)
            }
            status = fresh
            if (plans.isNotEmpty()) render()
        }
    }

    // ------------------------------------------------------------------ loading

    private fun load() {
        lifecycleScope.launch {
            setBusy(true, "Loading plans…")
            try {
                if (!awaitSignedIn()) {
                    toast("Please sign in to manage your subscription.")
                    finish(); return@launch
                }
                plans = PremiumManager.authed(this@PlansActivity) { api, _ -> api.getPlans() }
                status = PremiumManager.authed(this@PlansActivity) { api, token -> api.getStatus(token) }
                    .also(PremiumManager::cache)
                render()
            } catch (e: Exception) {
                XLog.e(TAG, "load failed", e)
                showError("Couldn't load plans", e)
            } finally {
                setBusy(false)
            }
        }
    }

    /** The app may be cold-started by the deep link while the session is still restoring. */
    private suspend fun awaitSignedIn(): Boolean {
        val session = AuthSession.getInstance(this)
        val settled = withTimeoutOrNull(15_000) {
            session.state.first { it !is AuthSession.State.Restoring && it !is AuthSession.State.SigningIn }
        }
        return settled is AuthSession.State.Available
    }

    // ------------------------------------------------------- return from checkout

    /** @return true if the intent was a checkout result link (and is being handled). */
    private fun handleReturn(intent: Intent?): Boolean {
        if (intent == null) return false
        val data: Uri = intent.data ?: return false
        if (data.scheme != "bhavishya" || data.host != "subscription") return false
        intent.data = null // don't handle twice (rotation / recreate)

        val result = data.getQueryParameter("status")
        val pending = PremiumManager.getPendingCheckout()
        val subscriptionId = data.getQueryParameter("subscriptionId") ?: pending?.subscriptionId
        val kind = data.getQueryParameter("kind") ?: pending?.kind ?: "new"
        handlingReturn = true

        lifecycleScope.launch {
            try {
                if (!awaitSignedIn()) {
                    toast("Please sign in to finish your purchase.")
                    finish(); return@launch
                }
                if (plans.isEmpty()) {
                    plans = runCatching { PremiumManager.authed(this@PlansActivity) { api, _ -> api.getPlans() } }.getOrDefault(emptyList())
                }
                when {
                    result == "success" && subscriptionId != null -> {
                        setBusy(true, "Confirming your payment…")
                        val confirmed = PremiumManager.awaitConfirmation(this@PlansActivity, subscriptionId)
                        setBusy(false)
                        status = confirmed ?: PremiumManager.refresh(this@PlansActivity)
                        render()
                        if (confirmed != null) {
                            PremiumManager.clearPendingCheckout()
                            announceSuccess(confirmed, kind)
                        } else {
                            dialog(
                                "Payment received",
                                "We're still activating your plan. It will update here in a minute — no need to pay again."
                            )
                        }
                    }
                    result == "failed" -> {
                        PremiumManager.clearPendingCheckout()
                        status = PremiumManager.refresh(this@PlansActivity); render()
                        dialog("Payment not completed", "No money was taken for this attempt. You can try again.")
                    }
                    else -> { // cancelled
                        PremiumManager.clearPendingCheckout()
                        status = PremiumManager.refresh(this@PlansActivity); render()
                        toast("Checkout cancelled")
                    }
                }
            } finally {
                setBusy(false)
                handlingReturn = false
            }
        }
        return true
    }

    private fun announceSuccess(s: SubscriptionStatus, kind: String) {
        val title: String
        val text: String
        when (kind) {
            "downgrade" -> {
                val next = s.scheduled
                title = "Plan change scheduled"
                text = "You'll move to ${label(next?.plan)} on ${date(next?.startsAt)}. " +
                    "You keep ${label(s.plan)} until then."
            }
            "upgrade" -> {
                title = "Upgraded to ${label(s.plan)} 🎉"
                text = "Your new plan is active now. Unused days of your old plan are being refunded to your original payment method."
            }
            else -> {
                title = "Welcome to ${label(s.plan)} 🎉"
                text = "Your plan is active until ${date(s.expiresAt)}."
            }
        }
        SubscriptionNotifier.show(this, title, text)
        dialog(title, text)
    }

    // -------------------------------------------------------------------- actions

    private fun onPlanSelected(plan: Plan) {
        val s = status
        val currentPaid = s?.currentPaid
        val currentPlan = plans.find { it.id == currentPaid?.planId }
        val kind = when {
            currentPaid == null || currentPlan == null -> "new"
            plan.price > currentPlan.price -> "upgrade"
            else -> "downgrade"
        }
        when (kind) {
            "upgrade" -> confirm(
                "Upgrade to ${plan.displayName}?",
                "You'll pay ${plan.priceDisplay}${plan.periodDisplay} now and ${plan.displayName} starts immediately. " +
                    "The unused days of ${currentPlan?.displayName} are refunded automatically.",
                "Continue to payment"
            ) { startCheckout(plan) }
            "downgrade" -> confirm(
                "Switch to ${plan.displayName}?",
                "You keep ${currentPlan?.displayName} until ${date(currentPaid?.currentPeriodEnd)}. " +
                    "${plan.displayName} (${plan.priceDisplay}${plan.periodDisplay}) starts after that. " +
                    "You'll approve the payment method now; you're charged when it starts.",
                "Continue"
            ) { startCheckout(plan) }
            else -> startCheckout(plan)
        }
    }

    private fun startCheckout(plan: Plan) {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true, "Preparing checkout…")
            try {
                val checkout = PremiumManager.authed(this@PlansActivity) { api, token -> api.startCheckout(token, plan.id) }
                PremiumManager.setPendingCheckout(checkout.subscriptionId, checkout.kind)
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkout.checkoutUrl)).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (e: ActivityNotFoundException) {
                    PremiumManager.clearPendingCheckout()
                    dialog("No browser found", "Install or enable a web browser to complete payment.")
                }
            } catch (e: Exception) {
                XLog.e(TAG, "checkout failed", e)
                showError("Couldn't start checkout", e)
                status = PremiumManager.refresh(this@PlansActivity); render()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun onCancelClicked() {
        val s = status ?: return
        val paid = s.currentPaid
        val refund = paid?.refund
        val endText = date(paid?.currentPeriodEnd)

        if (s.refundOwed) {
            confirm("Retry refund?", "Your plan was cancelled but the refund didn't go through. Try again now?", "Retry refund") {
                cancel(refund = true)
            }
            return
        }
        if (paid == null) { // only a scheduled downgrade is left
            confirm("Cancel scheduled plan?", "Your scheduled ${label(s.scheduled?.plan)} plan won't start.", "Cancel it") {
                cancel(refund = false)
            }
            return
        }
        if (refund != null) {
            val options = buildList<CharSequence> {
                add("Cancel now and refund ${refund.display} (access ends now)")
                if (!paid.cancelAtPeriodEnd) add("Cancel at period end (keep access until $endText)")
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Cancel ${label(paid.plan)}?")
                .setItems(options) { _, which -> cancel(refund = which == 0) }
                .setNegativeButton("Keep my plan", null)
                .show()
        } else {
            confirm(
                "Cancel ${label(paid.plan)}?",
                "Your plan won't renew. You keep access until $endText." +
                    (if (s.scheduled != null) " Your scheduled ${label(s.scheduled.plan)} plan is cancelled too." else ""),
                "Cancel subscription"
            ) { cancel(refund = false) }
        }
    }

    private fun cancel(refund: Boolean) {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true, if (refund) "Cancelling and refunding…" else "Cancelling…")
            try {
                val fresh = PremiumManager.authed(this@PlansActivity) { api, token -> api.cancel(token, refund) }
                PremiumManager.cache(fresh)
                status = fresh
                render()
                val (title, text) = if (refund) {
                    "Subscription cancelled" to "Your refund has been started. It usually reaches your account in 5–7 working days."
                } else {
                    "Subscription cancelled" to (fresh.expiresAt?.let { "You keep premium access until ${date(it)}." }
                        ?: "Your plan won't renew.")
                }
                SubscriptionNotifier.show(this@PlansActivity, title, text)
                dialog(title, text)
            } catch (e: Exception) {
                XLog.e(TAG, "cancel failed", e)
                showError("Couldn't cancel", e)
                status = PremiumManager.refresh(this@PlansActivity); render()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun activateFreeTrial() {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true, "Starting your free trial…")
            try {
                val fresh = PremiumManager.authed(this@PlansActivity) { api, token -> api.activateFreeTrial(token) }
                PremiumManager.cache(fresh)
                status = fresh
                render()
                dialog("Free trial started 🎉", "Enjoy premium until ${date(fresh.expiresAt)}.")
            } catch (e: Exception) {
                XLog.e(TAG, "trial failed", e)
                showError("Couldn't start the free trial", e)
                status = PremiumManager.refresh(this@PlansActivity); render()
            } finally {
                setBusy(false)
            }
        }
    }

    // -------------------------------------------------------------------- render

    private fun render() {
        val container = plansContainer
        container.removeAllViews()
        val s = status

        s?.usage?.let { usage ->
            container.addView(usageCard(usage))
            container.addView(spacer(12))
        }

        if (s != null && (s.current != null || s.scheduled != null || s.refundOwed)) {
            container.addView(statusCard(s))
            container.addView(spacer(16))
        }

        val currentPaid = s?.currentPaid
        val currentPlan = plans.find { it.id == currentPaid?.planId }
        plans.filter { !it.isFree }.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 2f }
            pair.forEach { plan ->
                row.addView(planCard(plan, s, currentPlan), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(6); marginEnd = dp(6); bottomMargin = dp(12)
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            container.addView(row)
        }

        plans.find { it.isFree }?.let { free ->
            container.addView(spacer(8))
            container.addView(trialCard(free, s))
        }
    }

    private fun statusCard(s: SubscriptionStatus): View {
        val colors = ThemeManager.getColors()
        val card = vertical().apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(colors.toolbarBg, colors.accent, 1)
        }
        val current = s.current
        if (current != null) {
            card.addView(text("Current plan: ${label(current.plan)}${if (current.isTrial) " (trial)" else ""}", 17f, colors.textPrimary, bold = true))
            val line = when {
                current.isTrial -> "Trial ends ${date(current.currentPeriodEnd)}"
                current.status == "pending" -> "Payment retry in progress · access until ${date(current.currentPeriodEnd)}"
                current.cancelAtPeriodEnd -> "Cancelled · access until ${date(current.currentPeriodEnd)}"
                else -> "Renews on ${date(current.currentPeriodEnd)}"
            }
            card.addView(text(line, 14f, colors.textSecondary))
        } else {
            card.addView(text("No active plan", 17f, colors.textPrimary, bold = true))
        }
        s.scheduled?.let { next ->
            card.addView(text("Switching to ${label(next.plan)} on ${date(next.startsAt)}", 14f, colors.accent).apply { setPadding(0, dp(6), 0, 0) })
        }
        current?.refund?.takeIf { !current.isTrial }?.let { r ->
            card.addView(text("Full refund of ${r.display} available until ${date(r.until)}", 13f, colors.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        }
        if (s.refundOwed) {
            card.addView(text("Your refund didn't go through yet.", 13f, colors.accent).apply { setPadding(0, dp(6), 0, 0) })
        }

        val canCancel = s.refundOwed || s.scheduled != null ||
            (s.currentPaid != null && (!s.currentPaid!!.cancelAtPeriodEnd || s.currentPaid!!.refund != null))
        if (canCancel) {
            val label = when {
                s.refundOwed -> "Retry refund"
                s.currentPaid == null -> "Cancel scheduled plan"
                s.currentPaid!!.cancelAtPeriodEnd -> "Cancel now with refund"
                else -> "Cancel subscription"
            }
            card.addView(outlineButton(label) { onCancelClicked() }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) })
        }
        return card
    }

    /** ChatGPT/Claude-style daily usage meter. */
    private fun usageCard(usage: UsageInfo): View {
        val colors = ThemeManager.getColors()
        val card = vertical().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(colors.cardBg, null, 0)
        }
        card.addView(text("Today's AI usage", 15f, colors.textPrimary, bold = true))
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = usage.percentUsed
            progressTintList = android.content.res.ColorStateList.valueOf(if (usage.exhausted) 0xFFE5484D.toInt() else colors.accent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(colors.textSecondary)
        }
        card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(10); bottomMargin = dp(8) })
        val reset = usage.resetsAt?.let { "Resets at 12:00 AM (in ${untilText(it)})" } ?: "Resets daily at 12:00 AM"
        val line = if (usage.exhausted) "Limit reached · $reset" else "${usage.percentUsed}% used · $reset"
        card.addView(text(line, 13f, if (usage.exhausted) 0xFFE5484D.toInt() else colors.textSecondary))
        if (usage.exhausted && usage.tier != "diamond") {
            card.addView(text("Upgrade for a higher daily limit.", 13f, colors.accent).apply { setPadding(0, dp(4), 0, 0) })
        }
        return card
    }

    private fun untilText(atMs: Long): String {
        val mins = ((atMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
        return if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
    }

    private fun planCard(plan: Plan, s: SubscriptionStatus?, currentPlan: Plan?): View {
        val colors = ThemeManager.getColors()
        val isCurrent = currentPlan?.id == plan.id
        val isScheduled = s?.scheduled?.planId == plan.id
        val highlight = plan.name == "gold" || isCurrent
        val card = vertical().apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = rounded(if (plan.name == "gold") colors.toolbarBg else colors.cardBg, if (highlight) colors.accent else null, 2)
        }
        val badge = when {
            isCurrent -> "CURRENT"
            isScheduled -> "SCHEDULED"
            plan.name == "gold" -> "RECOMMENDED"
            else -> null
        }
        badge?.let {
            card.addView(text(it, 10f, colors.textOnAccent, bold = true).apply {
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = rounded(colors.accent, null, 0, 6)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        card.addView(text(plan.displayName.uppercase(), 17f, colors.textPrimary, bold = true))
        card.addView(text("${plan.priceDisplay}${plan.periodDisplay}", 22f, colors.textPrimary, bold = true))
        plan.features.forEach { card.addView(text("✓ $it", 12f, colors.textSecondary).apply { setPadding(0, dp(3), 0, dp(3)) }) }

        val (label, enabled) = when {
            isCurrent -> "Current plan" to false
            isScheduled -> "Starts ${date(s?.scheduled?.startsAt)}" to false
            currentPlan == null -> "Subscribe" to true
            plan.price > currentPlan.price -> "Upgrade" to true
            else -> "Switch" to true
        }
        card.addView(filledButton(label, enabled) { onPlanSelected(plan) }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return card
    }

    private fun trialCard(plan: Plan, s: SubscriptionStatus?): View {
        val colors = ThemeManager.getColors()
        val card = vertical().apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(colors.cardBg, colors.textSecondary, 1)
        }
        card.addView(text("🎁  Free Trial", 17f, colors.textPrimary, bold = true))
        plan.features.forEach { card.addView(text("• $it", 14f, colors.textSecondary).apply { setPadding(0, dp(3), 0, dp(3)) }) }
        val onTrial = s?.current?.isTrial == true
        val (label, enabled) = when {
            onTrial -> "Trial active" to false
            s?.currentPaid != null -> "Not available on a paid plan" to false
            s?.freeTrialUsed == true -> "Already used" to false
            else -> "Start Free Trial" to true
        }
        card.addView(filledButton(label, enabled) { activateFreeTrial() }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return card
    }

    // ------------------------------------------------------------------- helpers

    private fun setBusy(on: Boolean, label: String? = null) {
        busy = on
        progressBar.visibility = if (on) View.VISIBLE else View.GONE
        progressLabel.visibility = if (on && label != null) View.VISIBLE else View.GONE
        progressLabel.text = label.orEmpty()
        plansContainer.alpha = if (on) 0.4f else 1f
        plansContainer.isEnabled = !on
    }

    private fun showError(title: String, e: Exception) {
        val message = when (e) {
            is SubscriptionApiException -> e.message ?: "Please try again."
            else -> "Check your internet connection and try again."
        }
        dialog(title, message)
    }

    private fun confirm(title: String, message: String, action: String, onYes: () -> Unit) {
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton(action) { _, _ -> onYes() }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun dialog(title: String, message: String) {
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun label(plan: String?) = plan?.replaceFirstChar { it.uppercase() } ?: "your plan"

    private fun date(ms: Long?): String =
        ms?.let { SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(it)) } ?: "the end of the period"

    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun filledButton(label: String, enabled: Boolean, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label
            isAllCaps = false
            isEnabled = enabled
            setTextColor(if (enabled) colors.textOnAccent else colors.textSecondary)
            background = rounded(if (enabled) colors.accent else colors.cardBg, if (enabled) null else colors.textSecondary, 1, 10)
            setOnClickListener { if (!busy) onClick() }
        }
    }

    private fun outlineButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(colors.textPrimary)
            background = rounded(android.graphics.Color.TRANSPARENT, colors.textSecondary, 1, 10)
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { if (!busy) onClick() }
        }
    }

    private fun rounded(fill: Int, stroke: Int?, strokeDp: Int, radiusDp: Int = 12) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != null && strokeDp > 0) setStroke(dp(strokeDp), stroke)
    }

    private fun spacer(heightDp: Int) = View(this).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
