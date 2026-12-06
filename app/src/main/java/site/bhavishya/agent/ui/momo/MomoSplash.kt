// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import site.bhavishya.agent.ui.chat.BhavishyaColors

/**
 * Splash: Momo is asleep (zZ), wakes up and waves, then the name fades in —
 * all inside the time we already wait for the sign-in check.
 */
@Composable
fun MomoSplash(colors: BhavishyaColors) {
    var stage by remember { mutableIntStateOf(0) } // 0 asleep, 1 awake/waving
    LaunchedEffect(Unit) {
        delay(520)
        stage = 1
    }
    val words by animateFloatAsState(if (stage == 1) 1f else 0f, tween(450), label = "splashWords")
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.headerTop, colors.background))),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Momo(mood = if (stage == 0) MomoMood.Sleeping else MomoMood.Waving, size = 150.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                "Bhavishya",
                fontFamily = MomoType.Display,
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                color = colors.textPrimary,
                modifier = Modifier
                    .alpha(words)
                    .graphicsLayer { translationY = (1f - words) * 12f * density },
            )
            Text(
                androidx.compose.ui.res.stringResource(site.bhavishya.agent.R.string.splash_tagline),
                fontFamily = MomoType.Body,
                fontSize = 16.sp,
                color = colors.textSecondary,
                modifier = Modifier.alpha(words),
            )
        }
    }
}
