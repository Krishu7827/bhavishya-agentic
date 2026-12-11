// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import site.bhavishya.agent.R
import android.content.Context
import android.content.res.ColorStateList
import android.media.AudioManager
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.utils.XLog
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.voice.VoiceTts.Provider
import site.bhavishya.agent.widget.CommonToolbar

/**
 * Settings → Voice replies. Direct Chirp voices use the carousel; Other voices retains Gemini/ElevenLabs
 * and Android controls. The user picks Gemini or ElevenLabs and pastes their own
 * API key; it is tested right away (auto, as soon as it looks complete) and saved only if the
 * streamed playback completed. A key that fails is never stored.
 */
class VoiceSettingsActivity : BaseActivity() {

    companion object {
        private const val AUTO_TEST_DELAY_MS = 700L
        fun start(context: Context) = context.startActivity(Intent(context, VoiceSettingsActivity::class.java))
    }

    private lateinit var content: LinearLayout
    private lateinit var otherVoices: Button
    private var otherVoicesExpanded = false
    private val handler = Handler(Looper.getMainLooper())
    private var pendingAutoTest: Runnable? = null
    private var testing = false
    private var previewJob: Job? = null
    private var previewGeneration: Int? = null
    /** Last key we tested, so the same pasted text isn't tested twice. */
    private var lastTested: String? = null
    /** What's in the key box, kept across re-renders so a failed key isn't wiped. */
    private var draft = ""
    /** Provider shown in the "add a key" section. */
    private var selected: Provider = VoiceTts.settings()?.provider ?: Provider.GEMINI

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        otherVoicesExpanded = savedInstanceState?.getBoolean("otherVoicesExpanded") ?: false
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.bg
        window.decorView.setBackgroundColor(colors.bg)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.bg) }
        root.addView(CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle(getString(R.string.set_voice))
            setTitleColor(colors.textPrimary)
            showBackButton(true) { finish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))
        val scroll = ScrollView(this)
        val sections = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        sections.addView(ComposeView(this).apply {
            id = R.id.bhavishya_voice_carousel
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent { BhavishyaVoiceCard() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        sections.addView(spacer(12))
        otherVoices = outlineButton(getString(R.string.bv_other)) {
            otherVoicesExpanded = !otherVoicesExpanded
            pendingAutoTest?.let(handler::removeCallbacks)
            XLog.i("BhavishyaVoice", "other voices expanded=$otherVoicesExpanded")
            render()
        }.apply {
            textSize = 15.5f
            typeface = ResourcesCompat.getFont(this@VoiceSettingsActivity, R.font.mukta_semibold)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minHeight = dp(52)
            backgroundTintList = null
            background = rounded(colors.aiBubble, null, 0, 20)
            stateListAnimator = null
            elevation = 0f
        }
        sections.addView(otherVoices, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        sections.addView(content)
        scroll.addView(sections)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("otherVoicesExpanded", otherVoicesExpanded)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        pendingAutoTest?.let(handler::removeCallbacks)
        super.onDestroy()
    }

    private fun render(status: String? = null, statusIsError: Boolean = false) {
        val colors = ThemeManager.getColors()
        content.removeAllViews()
        otherVoices.text = getString(if (otherVoicesExpanded) R.string.bv_hide_other else R.string.bv_other)
        otherVoices.isEnabled = !testing
        val chevron = getDrawable(if (otherVoicesExpanded) R.drawable.ph_caret_up else R.drawable.ph_caret_down)?.mutate()
        chevron?.setTint(colors.textSecondary)
        chevron?.setBounds(0, 0, dp(18), dp(18))
        otherVoices.setCompoundDrawablesRelative(null, null, chevron, null)
        if (!otherVoicesExpanded) return

        content.addView(outlineButton(getString(R.string.vs_test_phone)) { preview(nativeOnly = true) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(spacer(12))

        addLanguageCard()

        val saved = VoiceTts.settings()
        VoiceTts.settingsProblem()?.let { message ->
            content.addView(text(message, 13f, 0xFFE5484D.toInt()))
            content.addView(outlineButton(getString(R.string.vs_remove_key)) { confirmRemove() })
            content.addView(spacer(12))
        }
        if (saved != null) {
            val card = card()
            card.addView(text(getString(R.string.bv_saved_provider, saved.provider.label), 16f, colors.textPrimary, bold = true))
            card.addView(spacer(4))
            card.addView(text(getString(R.string.vs_key_line, VoiceTts.maskedKey(), VoiceTts.voiceLabel(saved)), 13f, colors.textSecondary))
            card.addView(spacer(10))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(outlineButton(getString(R.string.bv_play_active)) { preview() },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            row.addView(outlineButton(getString(R.string.vs_remove_key)) { confirmRemove() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row)
            if (saved.provider == Provider.ELEVENLABS) addElevenVoice(card)
            content.addView(card)
            content.addView(spacer(12))
        }

        val keyCard = card()
        keyCard.addView(text(getString(if (saved != null) R.string.vs_other_key else R.string.vs_head), 16f, colors.textPrimary, bold = true))
        keyCard.addView(spacer(4))
        keyCard.addView(text(getString(R.string.vs_body), 12.5f, colors.textSecondary))
        if (saved != null) {
            keyCard.addView(spacer(4))
            keyCard.addView(text(getString(R.string.vs_other_key_sub), 12.5f, colors.textSecondary))
        }
        keyCard.addView(spacer(12))

        // ---- provider choice
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Provider.values().forEachIndexed { i, p ->
            val on = p == selected
            val choose = {
                if (selected != p) {
                    selected = p
                    draft = ""
                    lastTested = null
                    pendingAutoTest?.let(handler::removeCallbacks)
                    XLog.i("BhavishyaVoice", "other provider selected=${p.label}")
                    render()
                }
            }
            val chip = if (on) filledButton(p.label, choose) else outlineButton(p.label, choose)
            chip.isEnabled = !testing
            chip.isSelected = on
            chips.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i == 0) marginEnd = dp(8) })
        }
        keyCard.addView(chips)
        keyCard.addView(spacer(12))

        // ---- key box
        val input = EditText(this).apply {
            hint = selected.keyHint
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = ResourcesCompat.getFont(this@VoiceSettingsActivity, R.font.mukta_regular)
            textSize = 15f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = rounded(colors.surface2, null, 0, 16)
            backgroundTintList = null
            minHeight = dp(52)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            isEnabled = !testing
            setText(draft)
            setSelection(draft.length)
        }
        keyCard.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        keyCard.addView(spacer(8))

        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (testing) {
            statusRow.addView(ProgressBar(this).apply { isIndeterminate = true },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        }
        statusRow.addView(text(
            status ?: if (testing) getString(R.string.vs_checking, selected.label) else getString(R.string.vs_check_hint),
            13f, if (statusIsError) 0xFFE5484D.toInt() else colors.textSecondary
        ))
        keyCard.addView(statusRow)
        if (testing) keyCard.addView(outlineButton(getString(R.string.bv_stop)) {
            previewGeneration?.let(VoiceTts::cancelPreview)
            previewJob?.cancel()
        }.apply { isEnabled = true })
        keyCard.addView(spacer(12))

        keyCard.addView(filledButton(getString(R.string.vs_test_save)) { testNow(input.text.toString()) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        keyCard.addView(spacer(8))
        keyCard.addView(outlineButton(selected.keyPageLabel) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(selected.keyPage))) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(keyCard)

        // Auto-test as soon as the text looks like a complete key (usually right after paste).
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                pendingAutoTest?.let(handler::removeCallbacks)
                val value = s?.toString().orEmpty().trim()
                draft = value
                if (!VoiceTts.looksLikeKey(selected, value) || value == lastTested) return
                pendingAutoTest = Runnable { testNow(value) }.also { handler.postDelayed(it, AUTO_TEST_DELAY_MS) }
            }
        })
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { testNow(input.text.toString()); true } else false
        }
    }

    override fun onStop() {
        pendingAutoTest?.let(handler::removeCallbacks)
        previewGeneration?.let(VoiceTts::cancelPreview)
        previewJob?.cancel()
        super.onStop()
    }

    private fun preview(nativeOnly: Boolean = false) = runPreview { gen ->
        VoiceTts.playPreview(VoiceTts.TEST_PHRASE, gen, nativeOnly = nativeOnly)
        null
    }

    private fun runPreview(block: suspend (Int) -> String?) {
        if (testing) return
        pendingAutoTest?.let(handler::removeCallbacks)
        testing = true
        render()
        previewJob = lifecycleScope.launch {
            var status: String? = null
            var failed = false
            try {
                val gen = VoiceTts.interruptSpeech()
                previewGeneration = gen
                status = block(gen)
            } catch (e: CancellationException) {
                XLog.i("VoiceTts", "Settings preview cancelled")
                status = getString(R.string.vs_preview_cancelled)
                throw e
            } catch (e: Exception) {
                XLog.e("VoiceTts", "Settings preview failed", e)
                status = getString(R.string.vs_key_bad, e.message ?: e.javaClass.simpleName)
                failed = true
            } finally {
                previewGeneration?.let(VoiceTts::cancelPreview)
                previewGeneration = null
                testing = false
                render(status, failed)
            }
        }
    }

    private fun testNow(raw: String) {
        val key = raw.trim()
        if (testing) return
        pendingAutoTest?.let(handler::removeCallbacks)
        if (key.isEmpty()) { render(getString(R.string.vs_paste_first), statusIsError = true); return }
        val provider = selected
        lastTested = key
        runPreview { gen ->
            when (val result = VoiceTts.testKey(provider, key, gen)) {
                is VoiceTts.TestResult.Ok -> {
                    VoiceTts.save(provider, key, result.model, gen)
                    draft = ""
                    getString(R.string.vs_key_ok, provider.label)
                }
                is VoiceTts.TestResult.Failed -> error(result.message)
            }
        }
    }

    private fun card(selected: Boolean = false) = LinearLayout(this).apply {
        val colors = ThemeManager.getColors()
        orientation = LinearLayout.VERTICAL
        background = rounded(colors.aiBubble, if (selected) colors.sendColor else null, 1, 20)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    /** Output voice language; microphone recognition is independent. */
    private fun addLanguageCard() {
        val colors = ThemeManager.getColors()
        val lang = VoiceLang.current()
        val c = card()
        c.addView(text(getString(R.string.vs_lang_title), 16f, colors.textPrimary, bold = true))
        c.addView(spacer(4))
        c.addView(text(if (lang == VoiceLang.AUTO) lang.english else "${lang.english} · ${lang.native}", 15f, colors.sendColor, bold = true))
        c.addView(text(getString(R.string.vs_lang_sub), 12.5f, colors.textSecondary))
        c.addView(spacer(10))
        c.addView(outlineButton(getString(R.string.vs_lang_change)) { pickLanguage() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(c)
        content.addView(spacer(12))
    }

    private fun pickLanguage() {
        val all = VoiceLang.ALL
        val labels = all.map { if (it == VoiceLang.AUTO) it.english else "${it.english} · ${it.native}" }.toTypedArray()
        val now = all.indexOf(VoiceLang.current()).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.vs_lang_title))
            .setSingleChoiceItems(labels, now) { d, which ->
                VoiceLang.set(all[which])
                d.dismiss()
                render()
            }
            .setNegativeButton(getString(R.string.common_cancel), null)
            .show()
    }

    /** Q235: any ElevenLabs voice by its ID (the user's own cloned voice too), tried before it is kept. */
    private fun addElevenVoice(card: LinearLayout) {
        val colors = ThemeManager.getColors()
        card.addView(spacer(14))
        card.addView(text(getString(R.string.vs_voice_id_title), 15f, colors.textPrimary, bold = true))
        card.addView(text(getString(R.string.vs_voice_id_sub), 12f, colors.textSecondary))
        card.addView(spacer(8))
        val idBox = EditText(this).apply {
            hint = getString(R.string.vs_voice_id_hint)
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = ResourcesCompat.getFont(this@VoiceSettingsActivity, R.font.mukta_regular)
            textSize = 15f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = rounded(colors.surface2, null, 0, 16)
            backgroundTintList = null
            minHeight = dp(52)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            isEnabled = !testing
            setText(voiceDraft ?: VoiceTts.elevenVoiceId())
        }
        card.addView(idBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(spacer(8))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(outlineButton(getString(R.string.vs_voice_id_use)) { tryVoice(idBox.text.toString()) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        row.addView(outlineButton(getString(R.string.vs_voice_id_default)) { tryVoice("") },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
    }

    /** What was typed in the voice-ID box, kept across re-renders until it is saved. */
    private var voiceDraft: String? = null

    private fun tryVoice(raw: String) {
        if (testing) return
        voiceDraft = raw.trim()
        runPreview { gen ->
            when (val result = VoiceTts.setElevenVoice(raw, gen)) {
                is VoiceTts.TestResult.Ok -> { voiceDraft = null; getString(R.string.vs_voice_id_ok) }
                is VoiceTts.TestResult.Failed -> error(result.message)
            }
        }
    }

    private fun confirmRemove() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.vs_remove_q))
            .setMessage(getString(R.string.vs_remove_body))
            .setPositiveButton(getString(R.string.common_delete)) { _, _ ->
                try {
                    VoiceTts.remove()
                    lastTested = null
                    render(getString(R.string.vs_removed))
                } catch (e: Exception) {
                    XLog.e("VoiceTts", "Could not remove voice key", e)
                    render(getString(R.string.vs_key_bad, e.message ?: e.javaClass.simpleName), statusIsError = true)
                }
            }
            .setNegativeButton(getString(R.string.vs_keep), null)
            .show()
    }

    // ------------------------------------------------------------------ view helpers

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        typeface = ResourcesCompat.getFont(this@VoiceSettingsActivity, if (bold) R.font.mukta_semibold else R.font.mukta_regular)
        setLineSpacing(dp(2).toFloat(), 1f)
    }

    private fun filledButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return outlineButton(label, onClick).apply {
            setTextColor(colors.textOnAccent)
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(colors.textOnAccent, 40)),
                rounded(colors.sendColor, null, 0, 24), null)
            isEnabled = !testing
            alpha = if (testing) 0.5f else 1f
        }
    }

    private fun outlineButton(label: String, onClick: () -> Unit): Button {
        val colors = ThemeManager.getColors()
        return Button(this).apply {
            text = label; isAllCaps = false
            textSize = 15f
            typeface = ResourcesCompat.getFont(this@VoiceSettingsActivity, R.font.mukta_semibold)
            setTextColor(colors.textPrimary)
            backgroundTintList = null
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(colors.textPrimary, 24)),
                rounded(colors.surface2, null, 0, 24), null)
            stateListAnimator = null
            elevation = 0f
            minHeight = dp(48)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isEnabled = !testing
            setOnClickListener { onClick() }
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
