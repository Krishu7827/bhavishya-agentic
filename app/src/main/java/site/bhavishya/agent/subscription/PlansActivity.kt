// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.subscription

import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.R
import android.content.ActivityNotFoundException
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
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
 * Play Store build (IN_APP_PURCHASES = false): plans are bought on bhavishya.site, so this
 * screen only shows the current plan, today's usage, the free trial and cancel/refund — no
 * prices, buy buttons or links to outside payment (Google Play payments policy).
 * With IN_APP_PURCHASES = true it sells through Google Play Billing; the server checks every
 * purchase token with Google and activates the plan.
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
    /** Google Play's details (price, offer) per Play product id. */
    private var productDetails: Map<String, ProductDetails> = emptyMap()
    /** new | upgrade — for the success message after Google Play returns. */
    private var pendingKind = "new"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.bg
        window.decorView.setBackgroundColor(colors.bg)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bg)
        }
        val toolbar = CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle(getString(R.string.plans_title))
            setTitleColor(colors.textPrimary)
            showBackButton(true) { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))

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
        // Momo as a guide (Q101): one help line the first time Plans opens.
        if (site.bhavishya.agent.ui.chat.ScreenGuide.firstTime("plans")) {
            root.addView(TextView(this).apply {
                text = site.bhavishya.agent.ui.momo.MomoLocale.text(this@PlansActivity, R.string.guide_plans)
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 13.5f
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(0xF21E1A17.toInt())
                    setStroke(dp(1), 0x8CFF8A1F.toInt())
                }
                setOnClickListener { visibility = View.GONE }
            }, 1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16), dp(8), dp(16), 0)
            })
        }
        setContentView(root)

        if (BuildConfig.IN_APP_PURCHASES) lifecycleScope.launch { PlayBilling.updates.collect { onBillingUpdate(it) } }
        load()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!busy) load()
    }

    override fun onResume() {
        super.onResume()
        // A purchase paid but never confirmed (app killed, network drop): finish it now.
        if (busy || !BuildConfig.IN_APP_PURCHASES) return
        lifecycleScope.launch {
            val fresh = PlayBilling.confirmUnacknowledged(this@PlansActivity) ?: return@launch
            status = fresh
            if (plans.isNotEmpty()) render()
        }
    }

    // ------------------------------------------------------------------ loading

    private fun load() {
        lifecycleScope.launch {
            setBusy(true, getString(R.string.plans_loading))
            try {
                if (!awaitSignedIn()) {
                    toast(getString(R.string.plans_sign_in))
                    finish(); return@launch
                }
                plans = PremiumManager.authed(this@PlansActivity) { api, _ -> api.getPlans() }
                status = PremiumManager.authed(this@PlansActivity) { api, token -> api.getStatus(token) }
                    .also(PremiumManager::cache)
                render()
                // Play's own prices load in the background; the page doesn't wait for the Play Store.
                if (BuildConfig.IN_APP_PURCHASES) lifecycleScope.launch {
                    val details = PlayBilling.productDetails(this@PlansActivity, plans.mapNotNull { it.playProductId })
                    if (details.isNotEmpty()) { productDetails = details; render() }
                }
            } catch (e: Exception) {
                XLog.e(TAG, "load failed", e)
                showError(getString(R.string.plans_load_fail), e)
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

    // ------------------------------------------------------------ Google Play

    private fun onBillingUpdate(update: PlayBilling.Update) {
        when (update) {
            is PlayBilling.Update.Purchased -> confirmPurchases(update.purchases)
            is PlayBilling.Update.Pending -> dialog(getString(R.string.plans_play_pending), getString(R.string.plans_play_pending_body))
            PlayBilling.Update.Cancelled -> toast(getString(R.string.plans_checkout_cancelled))
            is PlayBilling.Update.Failed -> {
                if (update.code == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
                    // Paid earlier but not confirmed: confirm it instead of asking to pay again.
                    lifecycleScope.launch {
                        val fresh = PlayBilling.confirmUnacknowledged(this@PlansActivity)
                            ?: PremiumManager.refresh(this@PlansActivity)
                        status = fresh ?: status
                        render()
                    }
                } else {
                    dialog(getString(R.string.plans_checkout_fail), update.message.ifBlank { getString(R.string.err_generic) })
                }
            }
        }
    }

    /** Google Play says paid: the server verifies with Google, acknowledges and activates. */
    private fun confirmPurchases(purchases: List<Purchase>) {
        lifecycleScope.launch {
            setBusy(true, getString(R.string.plans_confirming))
            try {
                var fresh: SubscriptionStatus? = null
                for (purchase in purchases) {
                    val productId = purchase.products.firstOrNull() ?: continue
                    fresh = PremiumManager.authed(this@PlansActivity) { api, token ->
                        api.verifyPlayPurchase(token, purchase.purchaseToken, productId)
                    }
                }
                if (fresh != null) {
                    PremiumManager.cache(fresh)
                    status = fresh
                    render()
                    announceSuccess(fresh, pendingKind)
                }
            } catch (e: Exception) {
                XLog.e(TAG, "confirm failed", e)
                dialog(getString(R.string.plans_play_confirm_fail), getString(R.string.plans_play_confirm_fail_body))
                status = PremiumManager.refresh(this@PlansActivity) ?: status
                render()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun announceSuccess(s: SubscriptionStatus, kind: String) {
        val title: String
        val text: String
        when (kind) {
            "upgrade" -> {
                title = getString(R.string.plans_upgraded, label(s.plan))
                text = getString(R.string.plans_upgraded_body, label(s.plan))
            }
            else -> {
                title = getString(R.string.plans_welcome, label(s.plan))
                text = getString(R.string.plans_welcome_body, date(s.expiresAt))
            }
        }
        SubscriptionNotifier.show(this, title, text)
        dialog(title, text)
    }

    // -------------------------------------------------------------------- actions

    private fun onPlanSelected(plan: Plan) {
        val currentPaid = status?.currentPaid
        val currentPlan = plans.find { it.id == currentPaid?.planId }
        when {
            currentPaid == null || currentPlan == null -> buy(plan)
            plan.price > currentPlan.price -> confirm(
                getString(R.string.plans_upgrade_q, plan.displayName),
                getString(R.string.plans_upgrade_body, plan.priceDisplay, plan.periodDisplay, plan.displayName, currentPlan.displayName),
                getString(R.string.plans_continue_pay)
            ) { buy(plan) }
            // No downgrades: a lower plan can be bought once the current one ends.
            else -> dialog(
                getString(R.string.plans_on_plan, currentPlan.displayName),
                getString(R.string.plans_switch_after, plan.displayName, date(currentPaid.currentPeriodEnd))
            )
        }
    }

    /** Opens Google Play's purchase sheet for [plan] (an upgrade replaces the current Play plan). */
    private fun buy(plan: Plan) {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true, getString(R.string.plans_preparing))
            try {
                val productId = plan.playProductId
                val details = productId?.let { id ->
                    productDetails[id] ?: PlayBilling.productDetails(this@PlansActivity, listOf(id))[id]
                        ?.also { productDetails = productDetails + (id to it) }
                }
                if (details == null) {
                    dialog(getString(R.string.plans_play_unavailable), getString(R.string.plans_play_unavailable_body))
                    return@launch
                }
                val s = status ?: PremiumManager.refresh(this@PlansActivity)
                val oldToken = s?.currentPaid?.takeIf { it.provider == "play" }?.playPurchaseToken
                pendingKind = if (oldToken != null) "upgrade" else "new"
                val result = PlayBilling.launch(this@PlansActivity, details, s?.playAccountId, oldToken)
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    XLog.w(TAG, "launchBillingFlow: ${result.responseCode} ${result.debugMessage}")
                    dialog(getString(R.string.plans_checkout_fail), result.debugMessage.ifBlank { getString(R.string.err_generic) })
                }
            } catch (e: Exception) {
                XLog.e(TAG, "buy failed", e)
                showError(getString(R.string.plans_checkout_fail), e)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun openPlayManage(productId: String?) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PlayBilling.manageUrl(this, productId))))
        } catch (e: ActivityNotFoundException) {
            dialog(getString(R.string.plans_play_unavailable), getString(R.string.plans_play_unavailable_body))
        }
    }

    private fun onCancelClicked() {
        val s = status ?: return
        val paid = s.currentPaid
        val refund = paid?.refund
        val endText = date(paid?.currentPeriodEnd)

        if (s.refundOwed) {
            confirm(getString(R.string.plans_retry_refund_q), getString(R.string.plans_retry_refund_body), getString(R.string.plans_retry_refund)) {
                cancel(refund = true)
            }
            return
        }
        if (paid == null) return
        if (refund != null) {
            val options = buildList<CharSequence> {
                add(getString(R.string.plans_cancel_refund_opt, refund.display))
                if (!paid.cancelAtPeriodEnd) add(getString(R.string.plans_cancel_end_opt, endText))
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.plans_cancel_q, label(paid.plan)))
                .setItems(options) { _, which -> cancel(refund = which == 0) }
                .setNegativeButton(getString(R.string.plans_keep), null)
                .show()
        } else {
            confirm(
                getString(R.string.plans_cancel_q, label(paid.plan)),
                getString(R.string.plans_cancel_body, endText),
                getString(R.string.plans_cancel_sub)
            ) { cancel(refund = false) }
        }
    }

    private fun cancel(refund: Boolean) {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true, getString(if (refund) R.string.plans_cancelling_refund else R.string.plans_cancelling))
            try {
                val fresh = PremiumManager.authed(this@PlansActivity) { api, token -> api.cancel(token, refund) }
                PremiumManager.cache(fresh)
                status = fresh
                render()
                val (title, text) = if (refund) {
                    getString(R.string.plans_cancelled) to getString(R.string.plans_refund_started)
                } else {
                    getString(R.string.plans_cancelled) to (fresh.expiresAt?.let { getString(R.string.plans_access_until, date(it)) }
                        ?: getString(R.string.plans_wont_renew))
                }
                SubscriptionNotifier.show(this@PlansActivity, title, text)
                dialog(title, text)
            } catch (e: Exception) {
                XLog.e(TAG, "cancel failed", e)
                showError(getString(R.string.plans_cancel_fail), e)
                status = PremiumManager.refresh(this@PlansActivity); render()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun activateFreeTrial() {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true, getString(R.string.plans_trial_starting))
            try {
                val fresh = PremiumManager.authed(this@PlansActivity) { api, token -> api.activateFreeTrial(token) }
                PremiumManager.cache(fresh)
                status = fresh
                render()
                dialog(getString(R.string.plans_trial_started), getString(R.string.plans_trial_until, date(fresh.expiresAt)))
            } catch (e: Exception) {
                XLog.e(TAG, "trial failed", e)
                showError(getString(R.string.plans_trial_fail), e)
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
        val colors = ThemeManager.getColors()

        container.addView(hero())
        container.addView(spacer(18))

        s?.usage?.let { usage ->
            container.addView(usageCard(usage))
            container.addView(spacer(12))
        }

        if (s != null && (s.current != null || s.refundOwed)) {
            container.addView(statusCard(s))
            container.addView(spacer(12))
        }

        val currentPaid = s?.currentPaid
        val currentPlan = plans.find { it.id == currentPaid?.planId }
        // Your plan is already shown (with its features) in the status card above, and lower plans
        // can't be chosen until it ends — so only plans you can actually move to are listed.
        val paidPlans = if (!BuildConfig.IN_APP_PURCHASES) emptyList<Plan>() else plans.filter { !it.isFree }
            .filter { currentPlan == null || (it.id != currentPlan.id && it.price > currentPlan.price) }
        if (BuildConfig.IN_APP_PURCHASES && currentPlan != null && paidPlans.isEmpty()) {
            container.addView(spacer(6))
            container.addView(text(getString(R.string.plans_top), 14f, colors.textSecondary).apply {
                gravity = Gravity.CENTER
            })
        }
        if (paidPlans.isNotEmpty()) {
            container.addView(spacer(8))
            container.addView(sectionTitle(getString(if (currentPlan == null) R.string.plans_choose else R.string.plans_more)))
            container.addView(spacer(10))
            // One plan per row, full width: prices and features never get squeezed on a phone.
            paidPlans.forEach { plan ->
                container.addView(planCard(plan, s, currentPlan), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) })
            }
        }

        plans.find { it.isFree }?.let { free ->
            if (s?.currentPaid == null) {
                container.addView(spacer(4))
                container.addView(trialCard(free, s))
            }
        }

        container.addView(spacer(18))
        container.addView(text(
            getString(R.string.plans_trust).replace(" · ", "  ·  "),
            12f, colors.textSecondary
        ).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) })
        container.addView(spacer(12))
    }

    /** Logo + promise, so the page reads as Bhavishya Premium rather than a price list. */
    private fun hero(): View {
        val colors = ThemeManager.getColors()
        val box = vertical().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(4), 0, 0) }
        box.addView(android.widget.ImageView(this).apply {
            setImageResource(site.bhavishya.agent.R.drawable.ic_momo)
            contentDescription = null
        }, LinearLayout.LayoutParams(dp(92), dp(92)))
        box.addView(spacer(6))
        box.addView(text(getString(R.string.plans_hero), 26f, colors.textPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            typeface = displayFont
        })
        box.addView(spacer(4))
        box.addView(text(getString(R.string.plans_hero_sub), 15f, colors.textSecondary).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.15f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(12); marginEnd = dp(12)
        })
        return box
    }

    private fun sectionTitle(value: String): View {
        val colors = ThemeManager.getColors()
        return text(value.uppercase(Locale.getDefault()), 12f, colors.textSecondary, bold = true).apply {
            letterSpacing = 0.12f
            setPadding(dp(4), 0, 0, 0)
        }
    }

    private fun statusCard(s: SubscriptionStatus): View {
        val colors = ThemeManager.getColors()
        val card = vertical().apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(colors.cardBg, colors.accent, 1, 16)
        }
        val current = s.current
        if (current != null) {
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(text(label(current.plan), 18f, colors.textPrimary, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(chip(getString(if (current.isTrial) R.string.plans_chip_trial else R.string.plans_chip_active), filled = true))
            card.addView(head)
            card.addView(spacer(4))
            val line = when {
                current.isTrial -> getString(R.string.plans_trial_ends, date(current.currentPeriodEnd))
                current.status == "pending" -> getString(R.string.plans_retrying, date(current.currentPeriodEnd))
                current.cancelAtPeriodEnd -> getString(R.string.plans_no_renew, date(current.currentPeriodEnd))
                else -> getString(R.string.plans_renews, date(current.currentPeriodEnd))
            }
            card.addView(text(line, 14f, colors.textSecondary))
            plans.find { it.id == s.currentPaid?.planId }?.features?.takeIf { it.isNotEmpty() }?.let { features ->
                card.addView(View(this).apply { setBackgroundColor(colors.divider) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(8) })
                features.forEach { card.addView(featureRow(it)) }
            }
        } else {
            card.addView(text(getString(R.string.plans_none), 18f, colors.textPrimary, bold = true))
        }
        current?.refund?.takeIf { !current.isTrial }?.let { r ->
            card.addView(text(getString(R.string.plans_refund_avail, r.display, date(r.until)), 13f, colors.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        }
        if (s.refundOwed) {
            card.addView(text(getString(R.string.plans_refund_pending), 13f, colors.accent).apply { setPadding(0, dp(6), 0, 0) })
        }

        val paid = s.currentPaid
        val canCancel = s.refundOwed || (paid != null && (!paid.cancelAtPeriodEnd || paid.refund != null))
        if (canCancel) {
            val label = when {
                s.refundOwed -> getString(R.string.plans_retry_refund)
                paid!!.cancelAtPeriodEnd -> getString(R.string.plans_cancel_with_refund)
                else -> getString(R.string.plans_cancel_sub)
            }
            card.addView(outlineButton(label) { onCancelClicked() }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
            ).apply { topMargin = dp(14) })
        }
        // Google Play requires an easy way to manage the subscription in Play itself.
        if (paid?.provider == "play") {
            card.addView(outlineButton(getString(R.string.plans_manage_play)) { openPlayManage(paid.playProductId) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(10) })
        }
        return card
    }

    /** ChatGPT/Claude-style daily usage meter. */
    private fun usageCard(usage: UsageInfo): View {
        val colors = ThemeManager.getColors()
        val danger = 0xFFE5484D.toInt()
        val card = vertical().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(colors.cardBg, colors.divider, 1, 16)
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(getString(R.string.usage_today), 15f, colors.textPrimary, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(text("${usage.percentUsed}%", 15f, if (usage.exhausted) danger else colors.accent, bold = true))
        card.addView(head)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = usage.percentUsed
            progressTintList = android.content.res.ColorStateList.valueOf(if (usage.exhausted) danger else colors.accent)
            // A soft track that is visible on both Noir and Ivory.
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(colors.divider)
        }
        card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(10); bottomMargin = dp(8) })
        val reset = usage.resetsAt?.let { getString(R.string.plans_reset_in, untilText(it)) } ?: getString(R.string.plans_reset)
        card.addView(text(if (usage.exhausted) getString(R.string.plans_limit_hit, reset) else reset, 13f, if (usage.exhausted) danger else colors.textSecondary))
        if (BuildConfig.IN_APP_PURCHASES && usage.exhausted && usage.tier != "diamond") {
            card.addView(text(getString(R.string.plans_bigger), 13f, colors.accent, bold = true).apply { setPadding(0, dp(4), 0, 0) })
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
        val popular = plan.name == "gold"
        val lower = currentPlan != null && !isCurrent && plan.price <= currentPlan.price
        val emphasised = isCurrent || (popular && currentPlan == null)

        val card = vertical().apply {
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = if (emphasised) {
                // A whisper of gold at the top: premium without hurting contrast on either theme.
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
                    androidx.core.graphics.ColorUtils.blendARGB(colors.cardBg, colors.accent, 0.12f), colors.cardBg
                )).apply {
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(2), colors.accent)
                }
            } else rounded(colors.cardBg, colors.divider, 1, 18)
            alpha = if (lower) 0.75f else 1f
        }

        // name + badge | price
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        val left = vertical()
        left.addView(text(plan.displayName, 22f, colors.textPrimary, bold = true).apply {
            typeface = displayFont
        })
        val badge = when {
            isCurrent -> getString(R.string.plans_badge_yours)
            popular -> getString(R.string.plans_badge_popular)
            else -> null
        }
        badge?.let {
            left.addView(chip(it, filled = true), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })
        }
        top.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val right = vertical().apply { gravity = Gravity.END }
        val playPrice = PlayBilling.formattedPrice(plan.playProductId?.let { productDetails[it] })?.removeSuffix(".00")
        right.addView(text(playPrice ?: plan.priceDisplay, 26f, colors.textPrimary, bold = true).apply { gravity = Gravity.END })
        right.addView(text(plan.periodDisplay.removePrefix("/").let { if (it.isEmpty()) "" else getString(R.string.plans_per, it) }, 12f, colors.textSecondary).apply { gravity = Gravity.END })
        perMonth(plan)?.let { right.addView(text(it, 12f, colors.accent, bold = true).apply { gravity = Gravity.END }) }
        top.addView(right, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
        card.addView(top)

        if (plan.features.isNotEmpty()) {
            card.addView(View(this).apply { setBackgroundColor(colors.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(14); bottomMargin = dp(10) })
            plan.features.forEach { card.addView(featureRow(it)) }
        }

        val (label, enabled) = when {
            isCurrent -> getString(R.string.plans_current) to false
            lower -> getString(R.string.plans_after_end) to false
            currentPlan == null -> getString(R.string.plans_get, plan.displayName) to true
            else -> getString(R.string.plans_switch, plan.displayName) to true
        }
        val button = if (enabled && (popular || currentPlan != null)) filledButton(label, true) { onPlanSelected(plan) }
            else if (enabled) goldOutlineButton(label) { onPlanSelected(plan) }
            else filledButton(label, false) { }
        card.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply { topMargin = dp(14) })
        return card
    }

    /** "≈ ₹83/month" for longer plans, so they compare fairly with monthly. */
    private fun perMonth(plan: Plan): String? {
        val months = when (plan.period) { "biannually" -> 6; "annually" -> 12; else -> return null }
        if (plan.price <= 0) return null
        return getString(R.string.plans_monthly_eq, "₹${(plan.price + months - 1) / months}")
    }

    private fun featureRow(value: String): View {
        val colors = ThemeManager.getColors()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(4)) }
        row.addView(text("✓", 14f, colors.accent, bold = true), LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(text(value, 14f, colors.textPrimary).apply { setLineSpacing(0f, 1.1f) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun chip(value: String, filled: Boolean): TextView {
        val colors = ThemeManager.getColors()
        return text(value, 10f, if (filled) colors.textOnAccent else colors.accent, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = rounded(if (filled) colors.accent else android.graphics.Color.TRANSPARENT, if (filled) null else colors.accent, 1, 8)
        }
    }

    private fun trialCard(plan: Plan, s: SubscriptionStatus?): View {
        val colors = ThemeManager.getColors()
        val card = vertical().apply {
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = rounded(colors.cardBg, colors.divider, 1, 18)
        }
        card.addView(text(getString(R.string.plans_try_free), 18f, colors.textPrimary, bold = true))
        card.addView(text(plan.periodDisplay, 13f, colors.textSecondary).apply { setPadding(0, dp(2), 0, dp(6)) })
        plan.features.forEach { card.addView(featureRow(it)) }
        val onTrial = s?.current?.isTrial == true
        val (label, enabled) = when {
            onTrial -> getString(R.string.plans_trial_active) to false
            s?.freeTrialUsed == true -> getString(R.string.plans_trial_used) to false
            else -> getString(R.string.plans_start_trial) to true
        }
        val button = if (enabled) goldOutlineButton(label) { activateFreeTrial() } else filledButton(label, false) { }
        card.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(12) })
        return card
    }

    private fun goldOutlineButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            typeface = bodyBold
            setTextColor(colors.accent)
            background = rounded(android.graphics.Color.TRANSPARENT, colors.accent, 2, 14)
            setOnClickListener { if (!busy) onClick() }
        }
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
            is SubscriptionApiException -> e.message ?: getString(R.string.err_generic)
            else -> getString(R.string.err_network)
        }
        dialog(title, message)
    }

    private fun confirm(title: String, message: String, action: String, onYes: () -> Unit) {
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton(action) { _, _ -> onYes() }
            .setNegativeButton(getString(R.string.common_not_now), null)
            .show()
    }

    private fun dialog(title: String, message: String) {
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton(getString(R.string.idea_ok), null).show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun label(plan: String?) = plan?.replaceFirstChar { it.uppercase() } ?: getString(R.string.plans_your_plan)

    private fun date(ms: Long?): String =
        ms?.let { SimpleDateFormat("d MMM yyyy", site.bhavishya.agent.ui.momo.MomoLocale.dateLocale()).format(Date(it)) }
            ?: getString(R.string.plans_period_end)

    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private val bodyFont: Typeface by lazy {
        androidx.core.content.res.ResourcesCompat.getFont(this, site.bhavishya.agent.R.font.mukta_regular) ?: Typeface.DEFAULT
    }
    private val bodyBold: Typeface by lazy {
        androidx.core.content.res.ResourcesCompat.getFont(this, site.bhavishya.agent.R.font.mukta_bold) ?: Typeface.DEFAULT_BOLD
    }
    private val displayFont: Typeface by lazy {
        androidx.core.content.res.ResourcesCompat.getFont(this, site.bhavishya.agent.R.font.baloo2_bold) ?: Typeface.DEFAULT_BOLD
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        typeface = if (bold) bodyBold else bodyFont
    }

    private fun filledButton(label: String, enabled: Boolean, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label
            isAllCaps = false
            isEnabled = enabled
            textSize = 15f
            // Disabled stays readable on both themes: secondary text on a divider-tinted fill.
            typeface = bodyBold
            // Light themes use their own primary colour; Noir keeps the brand gold.
            val light = !ThemeManager.isDark()
            setTextColor(when {
                !enabled -> colors.textSecondary
                light -> colors.textOnAccent
                else -> site.bhavishya.agent.widget.LuxeGoldDrawable.ON_GOLD
            })
            background = when {
                !enabled -> rounded(colors.divider, null, 0, 14)
                light -> rounded(colors.accent, null, 0, 14)
                else -> site.bhavishya.agent.widget.LuxeGoldDrawable.pressable(dp(12).toFloat(), resources.displayMetrics.density)
            }
            stateListAnimator = null
            setOnClickListener { if (!busy) onClick() }
        }
    }

    private fun outlineButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(colors.textPrimary)
            background = rounded(android.graphics.Color.TRANSPARENT, colors.textSecondary, 1, 12)
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { if (!busy) onClick() }
        }
    }

    /**
     * Same soft surfaces as the Compose screens (Q224): cards are a filled soft panel with no grey border,
     * grey-outlined buttons become soft filled pills; an accent border still marks "selected / important".
     */
    private fun rounded(fill: Int, stroke: Int?, strokeDp: Int, radiusDp: Int = 12) = GradientDrawable().apply {
        val c = ThemeManager.getColors()
        val greyLine = stroke != null && (stroke == c.textSecondary || stroke == c.divider)
        val outlineButton = fill == android.graphics.Color.TRANSPARENT && greyLine
        setColor(when { outlineButton -> c.surface2; fill == c.cardBg -> c.aiBubble; else -> fill })
        cornerRadius = dp(if (outlineButton) 22 else if (fill == c.cardBg) maxOf(radiusDp, 16) else radiusDp).toFloat()
        if (stroke != null && strokeDp > 0 && !greyLine) setStroke(dp(strokeDp), stroke)
    }

    private fun spacer(heightDp: Int) = View(this).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
