// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.widget

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView
import site.bhavishya.agent.R
import androidx.core.content.withStyledAttributes

/**
 * Basic button
 * Text-only button with customizable background color, corner radius, and border color
 *
 * XML usage:
 *   <site.bhavishya.agent.widget.KButton
 *       android:layout_width="match_parent"
 *       android:layout_height="48dp"
 *       android:layout_marginHorizontal="16dp"
 *       android:text="Confirm" />
 *
 * Code usage:
 *   KButton(context).apply {
 *       text = "Confirm"
 *       setBgColor(Color.RED)
 *       setBorderColor(Color.GRAY)
 *       setCornerRadius(12f)
 *   }
 */
class KButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private var bgColor: Int = context.getColor(R.color.colorBrandPrimary)
    private var borderColor: Int = 0x00000000 // transparent
    private var cornerRadiusPx: Float = pt(12f)

    /** Default: the brand gold gradient (same as every primary button in the app). A solid colour turns it off. */
    private var gold: Boolean = true

    init {
        gravity = Gravity.CENTER
        setTextColor(LuxeGoldDrawable.ON_GOLD)
        letterSpacing = 0.02f
        paint.isFakeBoldText = false
        typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        if (attrs?.getAttributeValue("http://schemas.android.com/apk/res/android", "textSize") == null) {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        isClickable = true
        isFocusable = true

        attrs?.let {
            context.withStyledAttributes(it, R.styleable.KButton) {
                if (hasValue(R.styleable.KButton_btnBackground)) gold = false
                bgColor = getColor(R.styleable.KButton_btnBackground, bgColor)
                setTextColor(getColor(R.styleable.KButton_btnTextColor, currentTextColor))
                cornerRadiusPx = getDimension(R.styleable.KButton_btnCornerRadius, cornerRadiusPx)
                borderColor = getColor(R.styleable.KButton_btnBorderColor, borderColor)
            }
        }

        applyBackground()
    }

    fun setBgColor(color: Int) {
        bgColor = color
        gold = false
        applyBackground()
    }

    /** Back to the brand gold gradient (with on-gold ink text). */
    fun setGold() {
        gold = true
        setTextColor(LuxeGoldDrawable.ON_GOLD)
        applyBackground()
    }

    fun setBorderColor(color: Int) {
        borderColor = color
        applyBackground()
    }

    fun setCornerRadius(radiusPt: Float) {
        cornerRadiusPx = pt(radiusPt)
        applyBackground()
    }

    private fun applyBackground() {
        if (gold) {
            background = LuxeGoldDrawable.pressable(cornerRadiusPx, resources.displayMetrics.density)
            return
        }
        val shape = android.graphics.drawable.GradientDrawable().apply {
            setColor(bgColor)
            setCornerRadius(cornerRadiusPx)
            setStroke(pt(1f).toInt(), borderColor)
        }
        background = shape
    }

    private fun pt(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_PT, value, resources.displayMetrics)
}
