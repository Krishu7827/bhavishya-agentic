// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import site.bhavishya.agent.R
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
import java.io.ByteArrayOutputStream
import site.bhavishya.agent.BuildConfig
import site.bhavishya.agent.base.BaseActivity
import site.bhavishya.agent.utils.XLog
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.voice.VoiceTts.Provider
import site.bhavishya.agent.widget.CommonToolbar

/**
 * Settings → Voice replies (optional). The user picks Gemini or ElevenLabs and pastes their own
 * API key; it is tested right away (auto, as soon as it looks complete) and saved only if the
 * provider actually returned audio. A key that fails is never stored.
 */
class VoiceSettingsActivity : BaseActivity() {

    companion object {
        private const val AUTO_TEST_DELAY_MS = 700L
        fun start(context: Context) = context.startActivity(Intent(context, VoiceSettingsActivity::class.java))
    }

    private lateinit var content: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var pendingAutoTest: Runnable? = null
    private var testing = false
    /** Last key we tested, so the same pasted text isn't tested twice. */
    private var lastTested: String? = null
    /** What's in the key box, kept across re-renders so a failed key isn't wiped. */
    private var draft = ""
    /** Provider shown in the "add a key" section. */
    private var selected: Provider = VoiceTts.settings()?.provider ?: Provider.GEMINI

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = ThemeManager.getColors()
        window.statusBarColor = colors.toolbarBg
        window.decorView.setBackgroundColor(colors.bg)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.bg) }
        root.addView(CommonToolbar(this).apply {
            setBackgroundColor(colors.toolbarBg)
            setTitle(getString(R.string.set_voice))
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

        content.addView(text(getString(R.string.vs_head), 19f, colors.textPrimary, bold = true))
        content.addView(spacer(6))
        content.addView(text(
            getString(R.string.vs_body),
            14f, colors.textSecondary
        ))
        content.addView(spacer(10))
        content.addView(outlineButton(getString(R.string.vs_test_phone)) { VoiceTts.testPhoneVoice() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        content.addView(spacer(16))

        if (BuildConfig.DHVAANI_ENABLED) addDhVaaniCard()

        val saved = VoiceTts.settings()
        if (saved != null) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(colors.cardBg, colors.accent, 1, 12)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            card.addView(text(getString(R.string.vs_on, saved.provider.label), 16f, colors.accent, bold = true))
            card.addView(spacer(4))
            card.addView(text(getString(R.string.vs_key_line, VoiceTts.maskedKey(), VoiceTts.voiceLabel(saved)), 13f, colors.textSecondary))
            card.addView(spacer(10))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(outlineButton(getString(R.string.vs_play)) { VoiceTts.speak(VoiceTts.TEST_PHRASE) },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            row.addView(outlineButton(getString(R.string.vs_remove_key)) { confirmRemove() }, LinearLayout.LayoutParams(0, dp(44), 1f))
            card.addView(row)
            content.addView(card)
            content.addView(spacer(20))
            content.addView(text(getString(R.string.vs_other_key), 15f, colors.textPrimary, bold = true))
            content.addView(text(getString(R.string.vs_other_key_sub), 12f, colors.textSecondary))
            content.addView(spacer(8))
        }

        // ---- provider choice
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Provider.values().forEachIndexed { i, p ->
            val on = p == selected
            chips.addView(Button(this).apply {
                text = p.label; isAllCaps = false
                setTextColor(if (on) colors.textOnAccent else colors.textPrimary)
                background = rounded(if (on) colors.accent else android.graphics.Color.TRANSPARENT, if (on) null else colors.textSecondary, 1, 20)
                isEnabled = !testing
                setOnClickListener {
                    if (selected != p) {
                        selected = p
                        draft = ""
                        lastTested = null
                        pendingAutoTest?.let(handler::removeCallbacks)
                        render()
                    }
                }
            }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { if (i == 0) marginEnd = dp(8) })
        }
        content.addView(chips)
        content.addView(spacer(12))

        // ---- key box
        val input = EditText(this).apply {
            hint = selected.keyHint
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
        if (testing) {
            statusRow.addView(ProgressBar(this).apply { isIndeterminate = true },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        }
        statusRow.addView(text(
            status ?: if (testing) getString(R.string.vs_checking, selected.label) else getString(R.string.vs_check_hint),
            13f, if (statusIsError) 0xFFE5484D.toInt() else colors.textSecondary
        ))
        content.addView(statusRow)
        content.addView(spacer(12))

        content.addView(filledButton(getString(R.string.vs_test_save)) { testNow(input.text.toString()) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        content.addView(spacer(8))
        content.addView(outlineButton(selected.keyPageLabel) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(selected.keyPage))) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)))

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

    // ------------------------------------------------------------------ DhVaani

    private var dhStatus: String? = null
    private var dhBusy = false
    @Volatile private var recording = false

    private fun addDhVaaniCard() {
        val colors = ThemeManager.getColors()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(colors.cardBg, if (DhVaani.isSelected()) colors.accent else colors.textSecondary, 1, 12)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        card.addView(text(getString(R.string.vs_dh_title), 16f, colors.textPrimary, bold = true))
        card.addView(spacer(4))
        card.addView(text(
            if (DhVaani.isSelected()) getString(R.string.vs_dh_in_use)
            else getString(R.string.vs_dh_about),
            13f, colors.textSecondary))
        fun button(label: String, onClick: () -> Unit) {
            card.addView(spacer(8))
            card.addView(outlineButton(label, onClick), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        }
        when {
            !DhVaani.modelReady() -> button(getString(if (dhBusy) R.string.vs_dh_downloading else R.string.vs_dh_download)) { downloadDhVaani() }
            recording -> {
                card.addView(spacer(8))
                card.addView(text(DhVaani.REFERENCE_TEXT, 17f, colors.textPrimary, bold = true))
                button(getString(R.string.vs_dh_stop_rec)) { recording = false }
            }
            else -> {
                button(getString(if (DhVaani.hasReference()) R.string.vs_dh_rec_again else R.string.vs_dh_rec)) { recordReference() }
                if (DhVaani.hasReference()) {
                    if (DhVaani.isSelected()) {
                        button(getString(R.string.vs_play)) { VoiceTts.speak(VoiceTts.TEST_PHRASE) }
                        button(getString(R.string.vs_dh_use_phone)) { DhVaani.select(false); VoiceTts.stop(); render() }
                    } else {
                        button(getString(R.string.vs_dh_use)) { DhVaani.select(true); render() }
                    }
                }
                button(getString(R.string.vs_dh_delete)) { VoiceTts.stop(); DhVaani.delete(); dhStatus = null; render() }
            }
        }
        dhStatus?.let { card.addView(spacer(8)); card.addView(text(it, 13f, colors.textSecondary)) }
        content.addView(card)
        content.addView(spacer(20))
    }

    private fun downloadDhVaani() {
        if (dhBusy) return
        dhBusy = true
        dhStatus = getString(R.string.vs_dh_starting)
        render()
        lifecycleScope.launch {
            var lastRender = 0L
            val error = withContext(Dispatchers.IO) {
                DhVaani.download { progress ->
                    val now = System.currentTimeMillis()
                    if (now - lastRender > 1000) {
                        lastRender = now
                        handler.post { if (dhBusy) { dhStatus = progress; render() } }
                    }
                }
            }
            dhBusy = false
            dhStatus = error ?: getString(R.string.vs_dh_downloaded)
            render()
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordReference() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            dhStatus = getString(R.string.vs_dh_need_mic)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 41)
            render()
            return
        }
        VoiceTts.stop()
        recording = true
        dhStatus = getString(R.string.vs_dh_recording)
        render()
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    val rate = DhVaaniDsp.SAMPLE_RATE
                    val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 8192))
                    val out = ByteArrayOutputStream()
                    try {
                        recorder.startRecording()
                        val buffer = ByteArray(4096)
                        while (recording && out.size() < rate * 2 * 10) {
                            val n = recorder.read(buffer, 0, buffer.size)
                            if (n <= 0) break
                            out.write(buffer, 0, n)
                        }
                    } finally {
                        runCatching { recorder.stop() }
                        recorder.release()
                    }
                    DhVaani.saveReference(out.toByteArray())
                }.getOrElse {
                    XLog.e("DhVaani", "recording failed", it)
                    getString(R.string.vs_dh_rec_fail, "${it.javaClass.simpleName}: ${it.message.orEmpty().take(120)}")
                }
            }
            recording = false
            dhStatus = error ?: getString(R.string.vs_dh_saved)
            render()
        }
    }

    override fun onStop() {
        recording = false
        super.onStop()
    }

    private fun testNow(raw: String) {
        val key = raw.trim()
        if (testing) return
        pendingAutoTest?.let(handler::removeCallbacks)
        if (key.isEmpty()) { render(getString(R.string.vs_paste_first), statusIsError = true); return }
        val provider = selected
        lastTested = key
        testing = true
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { VoiceTts.testKey(provider, key) }
            testing = false
            when (result) {
                is VoiceTts.TestResult.Ok -> {
                    withContext(Dispatchers.IO) { VoiceTts.save(provider, key, result.model) }
                    VoiceTts.play(result.audio)
                    draft = ""
                    render(getString(R.string.vs_key_ok, provider.label))
                }
                is VoiceTts.TestResult.Failed -> render(getString(R.string.vs_key_bad, result.message), statusIsError = true)
            }
        }
    }

    private fun confirmRemove() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.vs_remove_q))
            .setMessage(getString(R.string.vs_remove_body))
            .setPositiveButton(getString(R.string.common_delete)) { _, _ -> VoiceTts.remove(); lastTested = null; render(getString(R.string.vs_removed)) }
            .setNegativeButton(getString(R.string.vs_keep), null)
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
            setTextColor(site.bhavishya.agent.widget.LuxeGoldDrawable.ON_GOLD)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = site.bhavishya.agent.widget.LuxeGoldDrawable.pressable(dp(10).toFloat(), resources.displayMetrics.density)
            stateListAnimator = null
            isEnabled = !testing
            alpha = if (testing) 0.5f else 1f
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
