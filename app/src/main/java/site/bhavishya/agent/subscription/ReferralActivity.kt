// Copyright 2026 Bhavishya. All rights reserved.
// Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.subscription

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
        fun start(context: Context) = context.startActivity(Intent(context, ReferralActivity::class.java))
    }

    private lateinit var progressBar: ProgressBar
    private lateinit var content: LinearLayout
    private var info: ReferralInfo? = null
    private var busy = false
    /** Code from a referral link, shown in the input box. */
    private var prefill: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.toolbarBg
        window.decorView.setBackgroundColor(colors.bg)
        prefill = codeFromLink(intent)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.bg) }
        root.addView(CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle("Refer & earn")
            setTitleColor(colors.textPrimary)
            showBackButton(true) { finish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        progressBar = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER; topMargin = dp(32) })

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        load()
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
                content.addView(outlineButton("Try again") { load() })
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
        content.addView(text("Invite friends, both get more AI", 20f, colors.textPrimary, bold = true))
        content.addView(spacer(6))
        content.addView(text(
            "When a friend signs up and enters your code, you both get about $tasks extra tasks a day " +
                "(${formatTokens(r.bonusTokensPerDay)} tokens) for ${r.bonusDays} days. Each friend adds ${r.bonusDays} more days.",
            14f, colors.textSecondary
        ))
        content.addView(spacer(16))

        // ---- your code
        val card = vertical().apply {
            background = rounded(colors.cardBg, colors.accent, 1, 14)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        card.addView(text("Your code", 13f, colors.textSecondary).apply { gravity = Gravity.CENTER })
        card.addView(text(r.code, 30f, colors.accent, bold = true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.15f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextIsSelectable(true)
            contentDescription = "Your referral code ${r.code.toCharArray().joinToString(" ")}"
        })
        card.addView(spacer(12))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(outlineButton("Copy") { copy(r.code) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        row.addView(filledButton("Share") { share(r) }, LinearLayout.LayoutParams(0, dp(46), 1f))
        card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(card)
        content.addView(spacer(16))

        // ---- stats
        content.addView(text(
            when (r.referredCount) { 0 -> "No friends have joined with your code yet."; 1 -> "1 friend joined with your code."; else -> "${r.referredCount} friends joined with your code." },
            15f, colors.textPrimary
        ))
        content.addView(spacer(4))
        content.addView(text(
            if (r.bonusActive) "Bonus active until ${date(r.bonusUntil)}: +${formatTokens(r.bonusTokensPerDay)} tokens every day."
            else "No bonus active right now.",
            14f, if (r.bonusActive) colors.accent else colors.textSecondary
        ))

        // ---- enter a friend's code
        if (r.canApply) {
            content.addView(spacer(24))
            content.addView(text("Got a friend's code?", 17f, colors.textPrimary, bold = true))
            content.addView(spacer(4))
            content.addView(text("Enter it by ${date(r.applyUntil)}. You can use one code.", 13f, colors.textSecondary))
            content.addView(spacer(8))
            val input = EditText(this).apply {
                hint = "e.g. ABC2345"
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
            val applyButton = filledButton("Apply code") { apply(input.text.toString()) }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) { apply(input.text.toString()); true } else false
            }
            content.addView(applyButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        } else if (r.usedCode) {
            content.addView(spacer(16))
            content.addView(text("You joined with a friend's code. ✓", 14f, colors.textSecondary))
        }
    }

    private fun apply(raw: String) {
        val code = raw.trim().uppercase().replace(Regex("[\\s-]"), "")
        if (code.isEmpty()) { toast("Enter your friend's code."); return }
        if (code == info?.code) { toast("That's your own code. Enter a friend's code."); return }
        if (busy) return
        lifecycleScope.launch {
            setBusy(true)
            try {
                info = PremiumManager.authed(this@ReferralActivity) { api, token -> api.applyReferral(token, code) }
                prefill = null
                render()
                val r = info!!
                dialog("Code applied 🎉", "You and your friend both get +${formatTokens(r.bonusTokensPerDay)} tokens a day until ${date(r.bonusUntil)}.")
            } catch (e: Exception) {
                XLog.w(TAG, "apply failed: ${e.javaClass.simpleName}")
                dialog("Couldn't apply code", errorText(e))
            } finally {
                setBusy(false)
            }
        }
    }

    private fun copy(code: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Bhavishya referral code", code))
        toast("Code copied")
    }

    private fun share(r: ReferralInfo) {
        val message = "I use Bhavishya to get things done on my phone just by asking. " +
            "Install it, sign in and enter my code ${r.code} in Refer & earn — we both get extra AI every day for ${r.bonusDays} days.\n$PLAY_URL"
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message) }
        startActivity(Intent.createChooser(send, "Share your code"))
    }

    private fun errorText(e: Exception): String = when (e) {
        is SubscriptionApiException -> e.message ?: "Please try again."
        else -> "Check your internet connection and try again."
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
        ms?.let { SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(it)) } ?: "soon"

    private fun dialog(title: String, message: String) {
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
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
            setTextColor(colors.textOnAccent)
            background = rounded(colors.accent, null, 0, 10)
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
