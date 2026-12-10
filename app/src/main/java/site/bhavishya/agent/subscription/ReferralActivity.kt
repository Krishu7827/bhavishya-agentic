// Copyright 2026 Bhavishya. All rights reserved.
// Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.subscription

import site.bhavishya.agent.R
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.utils.XLog
import site.bhavishya.agent.widget.CommonToolbar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Refer & earn. Shows the user's code (copy / share) and, for new accounts that haven't used
 * one yet, a box to enter a friend's code. Everything shown comes from the server.
 *
 * Also opens from bhavishya://referral?code=ABC1234 (the code is pre-filled, never auto-applied).
 */
class ReferralActivity : BaseActivity() {

    companion object {
        private const val TAG = "ReferralActivity"
        private const val PLAY_URL = "https://play.google.com/store/apps/details?id=site.bhavishya.agent"
        private const val EXTRA_WELCOME = "welcome"
        private const val EXTRA_FORWARD = "forward"
        fun start(context: Context) = context.startActivity(Intent(context, ReferralActivity::class.java))

        /**
         * Shown once right after a new account signs in: "Got a friend's code?" with Apply / Skip,
         * then the app continues to the splash screen ([forward] = extras the sign-in screen had).
         */
        fun welcomeIntent(context: Context, forward: Bundle?): Intent =
            Intent(context, ReferralActivity::class.java)
                .putExtra(EXTRA_WELCOME, true)
                .apply { if (forward != null) putExtra(EXTRA_FORWARD, forward) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    /** Opened from sign-up (see [welcomeIntent]) rather than from Settings. */
    private val welcome by lazy { intent?.getBooleanExtra(EXTRA_WELCOME, false) == true }

    private lateinit var progressBar: ProgressBar
    private lateinit var content: LinearLayout
    private var info: ReferralInfo? = null
    private var busy = false
    /** Code from a referral link, shown in the input box. */
    private var prefill: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.bg
        window.decorView.setBackgroundColor(colors.bg)
        prefill = codeFromLink(intent)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.bg) }
        root.addView(CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle(getString(if (welcome) R.string.ref_title_welcome else R.string.set_invite))
            setTitleColor(colors.textPrimary)
            showBackButton(true) { if (welcome) continueToApp() else finish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))

        progressBar = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER; topMargin = dp(32) })

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        if (welcome) {
            onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = continueToApp()
            })
            renderWelcome()
        } else {
            load()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        codeFromLink(intent)?.let { prefill = it; render() }
    }

    private fun codeFromLink(intent: Intent?): String? {
        val data: Uri = intent?.data ?: return null
        if (data.scheme != "bhavishya" || data.host != "referral") return null
        return data.getQueryParameter("code")?.trim()?.uppercase()?.takeIf { it.matches(Regex("[A-Z0-9]{4,12}")) }
    }

    private fun load() {
        lifecycleScope.launch {
            setBusy(true)
            try {
                info = PremiumManager.authed(this@ReferralActivity) { api, token -> api.getReferral(token) }
                render()
            } catch (e: Exception) {
                XLog.e(TAG, "load failed", e)
                content.removeAllViews()
                content.addView(text(errorText(e), 15f, ThemeManager.getColors().textSecondary))
                content.addView(spacer(12))
                content.addView(outlineButton(getString(R.string.common_retry)) { load() })
            } finally {
                setBusy(false)
            }
        }
    }

    private fun render() {
        val r = info ?: return
        val colors = ThemeManager.getColors()
        content.removeAllViews()

        val tasks = (r.bonusTokensPerDay / 40_000L).coerceAtLeast(1)
        content.addView(text(getString(R.string.ref_head), 20f, colors.textPrimary, bold = true))
        content.addView(spacer(6))
        content.addView(text(
            getString(R.string.ref_body, tasks, formatTokens(r.bonusTokensPerDay), r.bonusDays),
            14f, colors.textSecondary
        ))
        content.addView(spacer(16))

        // ---- your code
        val card = vertical().apply {
            background = rounded(colors.cardBg, colors.accent, 1, 14)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        card.addView(text(getString(R.string.ref_your_code), 13f, colors.textSecondary).apply { gravity = Gravity.CENTER })
        card.addView(text(r.code, 30f, colors.accent, bold = true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.15f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextIsSelectable(true)
            contentDescription = getString(R.string.ref_code_cd, r.code.toCharArray().joinToString(" "))
        })
        card.addView(spacer(12))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(outlineButton(getString(R.string.common_copy)) { copy(r.code) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        row.addView(filledButton(getString(R.string.common_share)) { share(r) }, LinearLayout.LayoutParams(0, dp(46), 1f))
        card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(card)
        content.addView(spacer(16))

        // ---- stats
        content.addView(text(
            when (r.referredCount) {
                0 -> getString(R.string.ref_joined_0)
                1 -> getString(R.string.ref_joined_1)
                else -> getString(R.string.ref_joined_n, r.referredCount)
            },
            15f, colors.textPrimary
        ))
        content.addView(spacer(4))
        content.addView(text(
            if (r.bonusActive) getString(R.string.ref_bonus, date(r.bonusUntil), formatTokens(r.bonusTokensPerDay))
            else getString(R.string.ref_no_bonus),
            14f, if (r.bonusActive) colors.accent else colors.textSecondary
        ))

        // ---- enter a friend's code
        if (r.canApply) {
            content.addView(spacer(24))
            content.addView(text(getString(R.string.ref_have_code), 17f, colors.textPrimary, bold = true))
            content.addView(spacer(4))
            content.addView(text(getString(R.string.ref_enter_by, date(r.applyUntil)), 13f, colors.textSecondary))
            content.addView(spacer(8))
            val input = EditText(this).apply {
                hint = getString(R.string.ref_hint)
                setText(prefill.orEmpty())
                setTextColor(colors.textPrimary)
                setHintTextColor(colors.textSecondary)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(14))
                imeOptions = EditorInfo.IME_ACTION_DONE
                setSingleLine(true)
                background = rounded(colors.cardBg, colors.textSecondary, 1, 10)
                setPadding(dp(14), 0, dp(14), 0)
            }
            content.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)))
            content.addView(spacer(10))
            val applyButton = filledButton(getString(R.string.ref_apply)) { apply(input.text.toString()) }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) { apply(input.text.toString()); true } else false
            }
            content.addView(applyButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        } else if (r.usedCode) {
            content.addView(spacer(16))
            content.addView(text(getString(R.string.ref_joined_self), 14f, colors.textSecondary))
        }
    }

    private fun apply(raw: String) {
        val code = raw.trim().uppercase().replace(Regex("[\\s-]"), "")
        if (code.isEmpty()) { toast(getString(R.string.ref_enter)); return }
        if (code == info?.code) { toast(getString(R.string.ref_own)); return }
        if (busy) return
        lifecycleScope.launch {
            setBusy(true)
            try {
                info = PremiumManager.authed(this@ReferralActivity) { api, token -> api.applyReferral(token, code) }
                prefill = null
                val r = info!!
                val text = getString(R.string.ref_applied_body, formatTokens(r.bonusTokensPerDay), date(r.bonusUntil))
                if (welcome) {
                    dialog(getString(R.string.ref_applied), text) { continueToApp() }
                } else {
                    render()
                    dialog(getString(R.string.ref_applied), text)
                }
            } catch (e: Exception) {
                XLog.w(TAG, "apply failed: ${e.javaClass.simpleName}")
                dialog(getString(R.string.ref_apply_fail), errorText(e))
            } finally {
                setBusy(false)
            }
        }
    }

    private fun copy(code: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Bhavishya referral code", code))
        toast(getString(R.string.common_copied))
    }

    private fun share(r: ReferralInfo) {
        val message = getString(R.string.ref_share_msg, r.code, r.bonusDays) + "\n$PLAY_URL"
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message) }
        startActivity(Intent.createChooser(send, getString(R.string.ref_share_title)))
    }

    private fun errorText(e: Exception): String = when (e) {
        is SubscriptionApiException -> e.message ?: getString(R.string.err_generic)
        else -> getString(R.string.err_network)
    }

    // ------------------------------------------------------------------ view helpers

    private fun setBusy(value: Boolean) {
        busy = value
        progressBar.visibility = if (value) View.VISIBLE else View.GONE
        content.alpha = if (value) 0.5f else 1f
    }

    private fun formatTokens(n: Long): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
        n >= 1_000 -> "${n / 1_000}k"
        else -> n.toString()
    }

    private fun date(ms: Long?): String =
        ms?.let { SimpleDateFormat("d MMM", site.bhavishya.agent.ui.momo.MomoLocale.dateLocale()).format(Date(it)) } ?: getString(R.string.ref_soon)

    private fun dialog(title: String, message: String, onOk: (() -> Unit)? = null) {
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton(getString(R.string.idea_ok)) { _, _ -> onOk?.invoke() }
            .apply { if (onOk != null) setOnCancelListener { onOk() } }
            .show()
    }

    // ------------------------------------------------------------------ sign-up step

    private fun renderWelcome() {
        val colors = ThemeManager.getColors()
        content.removeAllViews()
        content.addView(spacer(12))
        content.addView(text(getString(R.string.ref_have_code), 22f, colors.textPrimary, bold = true))
        content.addView(spacer(8))
        content.addView(text(
            getString(R.string.ref_w_body),
            15f, colors.textSecondary
        ))
        content.addView(spacer(20))
        val input = EditText(this).apply {
            hint = getString(R.string.ref_w_hint)
            setText(prefill.orEmpty())
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(14))
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            textSize = 18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            background = rounded(colors.cardBg, colors.accent, 1, 10)
            setPadding(dp(14), 0, dp(14), 0)
        }
        content.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54)))
        content.addView(spacer(12))
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { apply(input.text.toString()); true } else false
        }
        content.addView(filledButton(getString(R.string.ref_apply)) { apply(input.text.toString()) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)))
        content.addView(spacer(10))
        content.addView(outlineButton(getString(R.string.ref_skip)) { continueToApp() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
    }

    /** Sign-up step done (applied or skipped): carry on into the app like a normal sign-in. */
    private fun continueToApp() {
        if (isFinishing) return
        val next = Intent(this, site.bhavishya.agent.ui.splash.SplashActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        @Suppress("DEPRECATION")
        intent?.getBundleExtra(EXTRA_FORWARD)?.let { next.putExtras(it) }
        startActivity(next)
        finish()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun filledButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label; isAllCaps = false
            setTextColor(site.bhavishya.agent.widget.LuxeGoldDrawable.ON_GOLD)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = site.bhavishya.agent.widget.LuxeGoldDrawable.pressable(dp(10).toFloat(), resources.displayMetrics.density)
            stateListAnimator = null
            setOnClickListener { if (!busy) onClick() }
        }
    }

    private fun outlineButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label; isAllCaps = false
            setTextColor(colors.textPrimary)
            background = rounded(android.graphics.Color.TRANSPARENT, colors.textSecondary, 1, 10)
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
