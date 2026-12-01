// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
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
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.widget.CommonToolbar

/**
 * Settings → Gemini voice (optional). The user pastes their own Google AI Studio key; it is
 * tested right away (auto, as soon as it looks complete) and saved only if Gemini actually
 * returned audio. A key that fails is never stored.
 */
class GeminiVoiceActivity : BaseActivity() {

    companion object {
        private const val KEY_PAGE = "https://aistudio.google.com/apikey"
        private const val AUTO_TEST_DELAY_MS = 700L
        fun start(context: Context) = context.startActivity(Intent(context, GeminiVoiceActivity::class.java))
    }

    private lateinit var content: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var pendingAutoTest: Runnable? = null
    private var testing = false
    /** Last key we tested, so the same pasted text isn't tested twice. */
    private var lastTested: String? = null
    /** What's in the key box, kept across re-renders so a failed key isn't wiped. */
    private var draft = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.toolbarBg
        window.decorView.setBackgroundColor(colors.bg)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.bg) }
        root.addView(CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle("Gemini voice")
            setTitleColor(colors.textPrimary)
            showBackButton(true) { finish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        render()
    }

    override fun onDestroy() {
        pendingAutoTest?.let(handler::removeCallbacks)
        super.onDestroy()
    }

    private fun render(status: String? = null, statusIsError: Boolean = false) {
        val colors = ThemeManager.getColors()
        content.removeAllViews()

        content.addView(text("Natural voice replies (optional)", 19f, colors.textPrimary, bold = true))
        content.addView(spacer(6))
        content.addView(text(
            "Add your own Google AI Studio API key and Bhavishya will speak its answers with Gemini's voice " +
                "when you give a task by voice. Your key stays encrypted on this phone and is sent only to Google; " +
                "usage counts against your own AI Studio quota (it has a free tier). Without a key nothing changes.",
            14f, colors.textSecondary
        ))
        content.addView(spacer(16))

        val saved = GeminiTts.settings()
        if (saved != null) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(colors.cardBg, colors.accent, 1, 12)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            card.addView(text("Voice is on ✓", 16f, colors.accent, bold = true))
            card.addView(spacer(4))
            card.addView(text("Key ${GeminiTts.maskedKey()} · ${saved.voice} voice", 13f, colors.textSecondary))
            card.addView(spacer(10))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(outlineButton("Play sample") { GeminiTts.speak(GeminiTts.TEST_PHRASE) },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            row.addView(outlineButton("Remove key") { confirmRemove() }, LinearLayout.LayoutParams(0, dp(44), 1f))
            card.addView(row)
            content.addView(card)
            content.addView(spacer(20))
            content.addView(text("Use a different key", 15f, colors.textPrimary, bold = true))
            content.addView(spacer(6))
        }

        val input = EditText(this).apply {
            hint = "Paste key (starts with AIza…)"
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = rounded(colors.cardBg, colors.textSecondary, 1, 10)
            setPadding(dp(14), 0, dp(14), 0)
            isEnabled = !testing
            setText(draft)
            setSelection(draft.length)
        }
        content.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)))
        content.addView(spacer(8))

        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (testing) statusRow.addView(ProgressBar(this).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        val statusView = text(status ?: if (testing) "Checking key with Gemini…" else "The key is checked as soon as you paste it.", 13f,
            if (statusIsError) 0xFFE5484D.toInt() else colors.textSecondary)
        statusRow.addView(statusView)
        content.addView(statusRow)
        content.addView(spacer(12))

        val testButton = filledButton("Test & save") { testNow(input.text.toString()) }
        content.addView(testButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        content.addView(spacer(8))
        content.addView(outlineButton("Get a free key from Google AI Studio") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KEY_PAGE))) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)))

        // Auto-test: as soon as the text looks like a complete key (usually right after paste).
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                pendingAutoTest?.let(handler::removeCallbacks)
                val value = s?.toString().orEmpty().trim()
                draft = value
                if (!GeminiTts.looksLikeKey(value) || value == lastTested) return
                pendingAutoTest = Runnable { testNow(value) }.also { handler.postDelayed(it, AUTO_TEST_DELAY_MS) }
            }
        })
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { testNow(input.text.toString()); true } else false
        }
    }

    private fun testNow(raw: String) {
        val key = raw.trim()
        if (testing) return
        pendingAutoTest?.let(handler::removeCallbacks)
        if (key.isEmpty()) { render("Paste your key first.", statusIsError = true); return }
        if (!GeminiTts.looksLikeKey(key)) {
            render("This doesn't look like a Google AI Studio key (it starts with \"AIza\").", statusIsError = true); return
        }
        lastTested = key
        testing = true
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { GeminiTts.testKey(key) }
            testing = false
            when (result) {
                is GeminiTts.TestResult.Ok -> {
                    withContext(Dispatchers.IO) { GeminiTts.save(key, result.model) }
                    GeminiTts.playPcm(result.pcm)
                    draft = ""
                    render("Key works and is saved. You should hear Bhavishya now.")
                }
                is GeminiTts.TestResult.Failed -> render("${result.message} The key was not saved.", statusIsError = true)
            }
        }
    }

    private fun confirmRemove() {
        AlertDialog.Builder(this)
            .setTitle("Remove Gemini voice?")
            .setMessage("Your key is deleted from this phone and replies won't be spoken.")
            .setPositiveButton("Remove") { _, _ -> GeminiTts.remove(); lastTested = null; render("Key removed.") }
            .setNegativeButton("Keep", null)
            .show()
    }

    // ------------------------------------------------------------------ view helpers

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
            isEnabled = !testing
            setOnClickListener { onClick() }
        }
    }

    private fun outlineButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label; isAllCaps = false
            setTextColor(colors.textPrimary)
            background = rounded(android.graphics.Color.TRANSPARENT, colors.textSecondary, 1, 10)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { onClick() }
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
