// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.theme.Chrome
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.utils.KVUtils

/**
 * Momo as a guide (Q101): one help line the first time you open a screen, never again unless you
 * ask. Same rule everywhere (chat, Kaam, auto-reply setup, Plans, Settings pages).
 */
object ScreenGuide {
    fun seen(key: String): Boolean = KVUtils.getBoolean("guide_seen_$key", false)
    fun markSeen(key: String) = KVUtils.putBoolean("guide_seen_$key", true)

    /** True the very first time (and marks it seen). */
    fun firstTime(key: String): Boolean {
        if (seen(key)) return false
        markSeen(key)
        return true
    }
}

/** The help line as a small dark card with Momo's face; × or tap to close. Shown once per [key]. */
@Composable
fun GuideTip(key: String, text: String, modifier: Modifier = Modifier) {
    var show by remember { mutableStateOf(!ScreenGuide.seen(key)) }
    LaunchedEffect(Unit) { if (show) ScreenGuide.markSeen(key) }
    AnimatedVisibility(visible = show, exit = fadeOut(Chrome.motion()) + shrinkVertically(Chrome.motion()), modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF21E1A17))
                .border(1.dp, Color(0x8CFF8A1F), RoundedCornerShape(18.dp))
                .clickable { show = false }
                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Momo(mood = MomoMood.Asking, size = 34.dp, animate = false)
            Spacer(Modifier.width(8.dp))
            Text(text, fontSize = 13.5.sp, lineHeight = 18.sp, color = Color.White, modifier = Modifier.weight(1f))
            PhIcon(R.drawable.ph_x, tint = Color(0x99FFFFFF), size = 14.dp, description = stringResource(R.string.common_close))
        }
    }
}
