// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The few things every screen shares (Q103, Q107, Q116), so the app feels like one thing:
 * one top-bar height, one round icon button, Phosphor icons, one motion curve and duration.
 */
object Chrome {
    /** Every top bar in the app: chat, Kaam, Settings and its pages. */
    val TopBarHeight: Dp = 56.dp
    /** Round buttons in top bars (back, close, menu, ⋯). */
    val RoundButton: Dp = 40.dp
    /** Side padding of screens. */
    val Gutter: Dp = 16.dp

    /** One easing curve for every transition (ChatGPT-like: quick start, soft landing). */
    val Ease = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val MOTION_MS = 280

    fun <T> motion(ms: Int = MOTION_MS): FiniteAnimationSpec<T> = tween(ms, easing = Ease)

    /** One red for delete / sign out / errors, one green for "on / done", one amber for "busy / near limit" (Q224). */
    val Danger = Color(0xFFE0565B)
    val Success = Color(0xFF2EAA5E)
    val Warning = Color(0xFFE38A1E)
}

/** A Phosphor icon (res/drawable/ph_*.xml) tinted like Material icons. */
@Composable
fun PhIcon(@DrawableRes res: Int, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp, description: String? = null) {
    Icon(painterResource(res), contentDescription = description, tint = tint, modifier = modifier.size(size))
}

/** Round icon button used in every top bar. [filled] draws a soft disc behind the icon. */
@Composable
fun RoundIconButton(
    @DrawableRes icon: Int,
    description: String,
    tint: Color,
    background: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    size: Dp = Chrome.RoundButton,
    iconSize: Dp = 21.dp,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(if (filled) Modifier.background(background) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        PhIcon(icon, tint = tint, size = iconSize)
    }
}
