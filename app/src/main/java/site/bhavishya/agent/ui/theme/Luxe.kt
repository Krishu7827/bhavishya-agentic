// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bhavishya "Luxe" design tokens — one gold, used everywhere.
 *
 * Gold is never a flat fill: it is the brand gradient (same as the website CTA)
 *   linear-gradient(112deg, #9C642D 0%, #E2AD5E 30%, #F4DAA0 52%, #C47A36 100%)
 * with a 1px champagne hairline (#FFF3CA @ 42%) and a soft bronze glow.
 * The black is the notch-island black (warm ink, never cool grey).
 */
object Luxe {
    val GoldDeep = Color(0xFF9C642D)
    val Gold = Color(0xFFE2AD5E)
    val GoldLight = Color(0xFFF4DAA0)
    val Copper = Color(0xFFC47A36)

    /** Text / icons that sit ON the gold gradient. */
    val OnGold = Color(0xFF1A1006)

    /** Hairline rim on gold (CSS #fff3ca6b). */
    val Hairline = Color(0x6BFFF3CA)
    /** Hairline rim on black surfaces. */
    val GoldRim = Color(0x59E2AD5E)
    val Glow = Color(0x668B5726)

    // Notch-island blacks
    val Ink = Color(0xFF0B0906)
    val InkRaised = Color(0xFF1C1810)
    val InkMid = Color(0xFF0E0C08)
    val InkDeep = Color(0xFF050403)
    val InkCard = Color(0xFF15110B)

    val Pearl = Color(0xFFF4F0E4)
    val Taupe = Color(0xFFB5AA90)
    val TaupeDim = Color(0xFF7D725C)
    val Garnet = Color(0xFFE0675F)

    val goldColors = listOf(GoldDeep, Gold, GoldLight, Copper)
    val goldStops = listOf(0f, 0.30f, 0.52f, 1f)

    /** The brand gold gradient at the CSS angle (112°). */
    val goldBrush: Brush = AngledGradientBrush(112f, goldColors, goldStops)

    /** The accent for quiet buttons/text: gold on Noir, the theme's primary on light themes. */
    fun primaryTint(): Color = if (site.bhavishya.agent.ui.chat.ThemeManager.isDark()) Gold
        else Color(site.bhavishya.agent.ui.chat.ThemeManager.getColors().accent)

    /** Notch-island glass: warm black top → deeper black bottom. */
    val inkBrush: Brush = Brush.verticalGradient(listOf(InkRaised, InkMid, InkDeep))
}

/**
 * CSS-style `linear-gradient(<angle>deg, …)`: 0° points up, angles go clockwise, and the
 * gradient line is long enough that the first/last stop land exactly on the corners.
 */
class AngledGradientBrush(
    private val angleDeg: Float,
    private val colors: List<Color>,
    private val stops: List<Float>,
) : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = sin(rad).toFloat()
        val dy = (-cos(rad)).toFloat()
        val len = abs(size.width * dx) + abs(size.height * dy)
        val center = Offset(size.width / 2f, size.height / 2f)
        val half = Offset(dx * len / 2f, dy * len / 2f)
        return LinearGradientShader(center - half, center + half, colors, stops)
    }

    override fun equals(other: Any?): Boolean =
        other is AngledGradientBrush && other.angleDeg == angleDeg && other.colors == colors && other.stops == stops

    override fun hashCode(): Int = (angleDeg.hashCode() * 31 + colors.hashCode()) * 31 + stops.hashCode()
}

/** A slow light sweep across gold — the "expensive" glint. Cheap: one rect per frame, only while visible. */
fun Modifier.luxeSheen(enabled: Boolean = true, periodMs: Int = 3600): Modifier =
    if (!enabled) this else this.composed {
        val transition = rememberInfiniteTransition(label = "luxeSheen")
        val progress by transition.animateFloat(
            initialValue = -0.6f,
            targetValue = 1.6f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = periodMs
                    -0.6f at 0
                    -0.6f at (periodMs * 0.55f).toInt() using FastOutSlowInEasing
                    1.6f at periodMs
                },
                repeatMode = RepeatMode.Restart,
            ),
            label = "sheenProgress",
        )
        Modifier.drawWithContent {
            drawContent()
            val w = size.width
            val x = w * progress
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.38f), Color.Transparent),
                    start = Offset(x - w * 0.22f, 0f),
                    end = Offset(x + w * 0.22f, size.height),
                ),
            )
        }
    }

/** 1px inner top highlight (CSS `inset 0 1px #ffffff80`). */
fun Modifier.innerTopHighlight(alpha: Float = 0.5f): Modifier = drawWithContent {
    drawContent()
    val inset = size.height * 0.35f
    drawLine(
        brush = Brush.horizontalGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = alpha), Color.White.copy(alpha = alpha), Color.Transparent),
            startX = 0f, endX = size.width,
        ),
        start = Offset(inset, 1.2f),
        end = Offset(size.width - inset, 1.2f),
        strokeWidth = 1.4f,
    )
}

/** Gold-gradient fill + champagne hairline + bronze glow, in [shape]. */
fun Modifier.luxeGold(shape: Shape, glow: Dp = 10.dp): Modifier = this
    .shadow(glow, shape, clip = false, ambientColor = Luxe.Glow, spotColor = Luxe.Glow)
    .clip(shape)
    .background(Luxe.goldBrush)
    .border(1.dp, Luxe.Hairline, shape)
    .innerTopHighlight()

/** Notch-island black card with a thin gold rim. */
fun Modifier.luxeInk(shape: Shape, rim: Color = Luxe.GoldRim): Modifier = this
    .clip(shape)
    .background(Luxe.inkBrush)
    .border(1.dp, Brush.verticalGradient(listOf(rim, rim.copy(alpha = rim.alpha * 0.25f))), shape)

/**
 * The one primary button of the app: brand gold gradient, hairline, glow, slow sheen,
 * and a soft press-in. Content colour is [Luxe.OnGold].
 */
@Composable
fun LuxeGoldButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(14.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    sheen: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.965f else 1f, tween(140), label = "goldPress")
    // Light themes (Sunrise, Sage, Lavender): the primary button is the theme's own colour,
    // not brand gold — gold on cream looked muddy and off-theme. Noir keeps the gold.
    val light = remember { !site.bhavishya.agent.ui.chat.ThemeManager.isDark() }
    val themed = remember { site.bhavishya.agent.ui.chat.ThemeManager.getColors() }
    val fill = Color(themed.accent)
    val onFill = Color(themed.textOnAccent)
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .then(
                if (light) Modifier
                    .shadow(if (enabled) 6.dp else 0.dp, shape, clip = false, ambientColor = fill.copy(alpha = 0.35f), spotColor = fill.copy(alpha = 0.35f))
                    .clip(shape)
                    .background(fill)
                else Modifier
                    .luxeGold(shape, glow = if (enabled) 10.dp else 0.dp)
                    .luxeSheen(enabled && sheen)
            )
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = Color.White),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .defaultMinSize(minHeight = 44.dp)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (light) onFill else Luxe.OnGold) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                content = content,
            )
        }
    }
}

/** Quiet secondary button on black: gold rim, gold text. */
@Composable
fun LuxeGhostButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Luxe.primaryTint(),
    shape: Shape = RoundedCornerShape(12.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(120), label = "ghostPress")
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(tint.copy(alpha = 0.08f))
            .border(1.dp, tint.copy(alpha = 0.38f), shape)
            .clickable(interactionSource = interaction, indication = ripple(color = tint), role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}
