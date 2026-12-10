// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import site.bhavishya.agent.ui.chat.ThemeManager

/** A button on Momo's card or menu. */
data class MomoChip(val label: String, val primary: Boolean = false, val onTap: () -> Unit)

/**
 * What Momo is showing next to him: a question, a notice, the payment card, the final answer, or
 * an auto-reply he just sent ([sent], drawn as the messaging app's own bubble).
 * At most 3 chips. [openChat] adds the "Open chat" link. [hint] is a small grey line at the bottom.
 */
data class MomoCard(
    val text: CharSequence,
    val chips: List<MomoChip> = emptyList(),
    val openChat: Boolean = false,
    val hint: String = "",
    val kind: Kind = Kind.Notice,
    val sent: Sent? = null,
) {
    enum class Kind { Question, Payment, Notice, Answer, Error, Sent }

    /** An auto-reply that went out: which app (for its bubble colour and real icon) and to whom. */
    data class Sent(val packageName: String, val to: String)
}

/** What the long-press menu (and the drag-away target) asks for. */
enum class MomoAction { Stop, OpenChat, Hide, DragAway }

private fun Context.px(dp: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

/**
 * Momo's own talk is always a dark card (Q106): readable on top of any app, light or dark.
 * Same colours everywhere — the card, his speech bubble, the menu and the "Next" pill.
 */
/**
 * Momo's card and bubble colours (Q129): they follow the app's theme — a warm light card on the light
 * themes, the warm near-black card on the dark one — always with a thin orange edge and a soft shadow.
 */
internal object MomoInk {
    private val dark: Boolean get() = runCatching { site.bhavishya.agent.ui.chat.ThemeManager.isDark() }.getOrDefault(true)
    val CARD: Int get() = if (dark) 0xF21E1A17.toInt() else 0xFAFFFCF8.toInt()
    val TEXT: Int get() = if (dark) 0xFFFFFFFF.toInt() else 0xFF231C17.toInt()
    val TEXT_SOFT: Int get() = if (dark) 0xB3FFFFFF.toInt() else 0x99231C17.toInt()
    val EDGE: Int get() = if (dark) 0x8CFF8A1F.toInt() else 0xA6FF8A1F.toInt()
    const val ORANGE = 0xFFFF8A1F.toInt()
    const val ON_ORANGE = 0xFF1E1A17.toInt()
    val OUTLINE: Int get() = if (dark) 0x66FFFFFF else 0x40231C17
    val SHADOW: Int get() = if (dark) 0x8C000000.toInt() else 0x47000000
}

/** A rounded card with a soft shadow inside its own bounds (overlay windows clip anything outside). */
internal class ShadowCard(private val radius: Float, private val inset: Float, private val fillColor: Int, private val edgeColor: Int, edgeWidth: Float) :
    android.graphics.drawable.Drawable() {
    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        setShadowLayer(inset * 0.8f, 0f, inset * 0.3f, MomoInk.SHADOW)
    }
    private val edge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = edgeWidth
        color = edgeColor
    }
    private val r = android.graphics.RectF()
    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        r.set(b.left + inset, b.top + inset * 0.7f, b.right - inset, b.bottom - inset * 1.3f)
        canvas.drawRoundRect(r, radius, radius, fill)
        canvas.drawRoundRect(r, radius, radius, edge)
    }
    override fun setAlpha(alpha: Int) { fill.alpha = alpha; edge.alpha = alpha }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { fill.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

private fun pill(c: Context, label: String, primary: Boolean, onTap: () -> Unit): TextView =
    TextView(c).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(if (primary) MomoInk.ON_ORANGE else MomoInk.TEXT)
        paint.isFakeBoldText = primary
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        minHeight = c.px(40f)
        setPadding(c.px(14f), c.px(9f), c.px(14f), c.px(9f))
        background = GradientDrawable().apply {
            cornerRadius = c.px(20f).toFloat()
            if (primary) setColor(MomoInk.ORANGE) else {
                setColor(0x00000000)
                setStroke(c.px(1.2f), MomoInk.OUTLINE)
            }
        }
        isClickable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onTap()
        }
    }

/** Momo's card: dark, rounded, white text, thin orange edge, opening toward the screen centre. */
@SuppressLint("ViewConstructor")
internal class MomoCardView(context: Context, card: MomoCard, onOpenChat: () -> Unit) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        if (card.kind == MomoCard.Kind.Sent && card.sent != null) {
            buildSent(context, card, card.sent)
        } else {
            buildMomo(context, card, onOpenChat)
        }
    }

    private fun buildMomo(context: Context, card: MomoCard, onOpenChat: () -> Unit) {
        // Q129: themed card, stronger shadow and a thin accent edge; the shadow lives inside the window.
        val shadow = context.px(12f)
        val pad = context.px(16f)
        setPadding(pad + shadow, context.px(14f) + (shadow * 0.7f).toInt(), pad + shadow, context.px(12f) + (shadow * 1.3f).toInt())
        background = ShadowCard(context.px(22f).toFloat(), shadow.toFloat(), MomoInk.CARD, MomoInk.EDGE, context.px(1.2f).toFloat())

        val body = TextView(context).apply {
            text = card.text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(MomoInk.TEXT)
            setLinkTextColor(MomoInk.ORANGE)
            setLineSpacing(0f, 1.15f)
            if (card.kind == MomoCard.Kind.Answer) {
                maxLines = 8 // Q166: line + 5 list rows + "+N more"
                ellipsize = TextUtils.TruncateAt.END
            }
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.3f).toInt()
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
            }
        }
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(body)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        card.chips.take(3).forEachIndexed { i, chip ->
            addView(pill(context, chip.label, chip.primary, chip.onTap),
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = if (i == 0) context.px(12f) else context.px(6f)
                })
        }
        if (card.openChat) {
            addView(TextView(context).apply {
                text = MomoLocale.text(context, site.bhavishya.agent.R.string.notch_open_chat)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(MomoInk.ORANGE)
                paint.isFakeBoldText = true
                setPadding(0, context.px(10f), 0, context.px(2f))
                isClickable = true
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onOpenChat()
                }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        if (card.hint.isNotBlank()) {
            addView(TextView(context).apply {
                text = card.hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(MomoInk.TEXT_SOFT)
                setPadding(0, context.px(8f), 0, 0)
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    /**
     * An auto-reply that went out, drawn like the app's own outgoing bubble: "To: Mom" with the
     * real app icon (read from the phone at runtime, never bundled), then the message.
     */
    private fun buildSent(context: Context, card: MomoCard, sent: MomoCard.Sent) {
        val style = AppBubble.of(sent.packageName)
        setPadding(context.px(12f), context.px(9f), context.px(12f), context.px(9f))
        background = GradientDrawable().apply {
            cornerRadii = floatArrayOf(
                context.px(18f).toFloat(), context.px(18f).toFloat(), context.px(18f).toFloat(), context.px(18f).toFloat(),
                context.px(4f).toFloat(), context.px(4f).toFloat(), context.px(18f).toFloat(), context.px(18f).toFloat(),
            )
            setColor(style.bubble)
        }
        elevation = context.px(8f).toFloat()
        val head = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = runCatching { context.packageManager.getApplicationIcon(sent.packageName) }.getOrNull()
        if (icon != null) {
            head.addView(ImageView(context).apply { setImageDrawable(icon) },
                LayoutParams(context.px(16f), context.px(16f)).apply { marginEnd = context.px(6f) })
        }
        head.addView(TextView(context).apply {
            text = MomoLocale.text(context, site.bhavishya.agent.R.string.momo_sent_to, sent.to)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(style.meta)
            paint.isFakeBoldText = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(head, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(TextView(context).apply {
            text = card.text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(style.text)
            setLineSpacing(0f, 1.12f)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, context.px(4f), 0, 0)
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(TextView(context).apply {
            text = "✓✓"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(style.tick)
            gravity = Gravity.END
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
}

/** Outgoing-bubble colours of the messaging apps auto-reply works with. */
internal data class AppBubble(val bubble: Int, val text: Int, val meta: Int, val tick: Int) {
    companion object {
        fun of(pkg: String): AppBubble = when {
            pkg.startsWith("com.whatsapp") -> AppBubble(0xFFD9FDD3.toInt(), 0xFF111B21.toInt(), 0xFF1F7A4D.toInt(), 0xFF53BDEB.toInt())
            pkg.startsWith("org.telegram") || pkg.contains("telegram") -> AppBubble(0xFFDCEEFF.toInt(), 0xFF0F1419.toInt(), 0xFF2B7FD0.toInt(), 0xFF2B9F5A.toInt())
            else -> AppBubble(0xFFE9E3F7.toInt(), 0xFF1C1B1F.toInt(), 0xFF5B4BA3.toInt(), 0xFF5B4BA3.toInt())
        }
    }
}

/** Long-press menu: a small column of pills beside Momo, on a dark backing. */
@SuppressLint("ViewConstructor")
internal class MomoMenuView(context: Context, items: List<MomoChip>) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        val p = context.px(8f)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            cornerRadius = context.px(24f).toFloat()
            setColor(MomoInk.CARD)
            setStroke(context.px(1f), MomoInk.EDGE)
        }
        elevation = context.px(10f).toFloat()
        items.forEachIndexed { i, item ->
            addView(pill(context, item.label, item.primary, item.onTap),
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) topMargin = context.px(6f)
                })
        }
    }
}

/** Round × — the badge on Momo's corner. */
@SuppressLint("ViewConstructor")
internal class MomoCrossView(context: Context, private val big: Boolean) : View(context) {
    private val col = ThemeManager.getColors()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (big) 0xCC2B1B2E.toInt() else MomoInk.CARD
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.px(2f).toFloat()
        color = 0x66FFFFFF
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        strokeWidth = context.px(if (big) 3f else 2.2f).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    var hot = false
        set(v) {
            if (field == v) return
            field = v
            animate().scaleX(if (v) 1.25f else 1f).scaleY(if (v) 1.25f else 1f).setDuration(120).start()
            if (v) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "Close"
    }

    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawCircle(cx, cy, r - ring.strokeWidth, fill)
        canvas.drawCircle(cx, cy, r - ring.strokeWidth, ring)
        val a = r * 0.36f
        canvas.drawLine(cx - a, cy - a, cx + a, cy + a, line)
        canvas.drawLine(cx + a, cy - a, cx - a, cy + a, line)
    }
}

internal fun matchWrap() = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
