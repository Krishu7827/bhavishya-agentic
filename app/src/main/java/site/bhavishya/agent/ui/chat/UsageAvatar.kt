// Copyright 2026 Bhavishya. All rights reserved.

package site.bhavishya.agent.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Colour of the usage ring: accent while there's room, amber near the limit, red when used up. */
fun usageRingColor(percent: Int, accent: Color): Color = when {
    percent >= 100 -> site.bhavishya.agent.ui.theme.Chrome.Danger
    percent >= 80 -> Color(0xFFC47A36)
    else -> accent
}

/**
 * The user's profile picture with today's AI usage drawn as a ring around it
 * (like ChatGPT/Claude usage meters). Tapping opens the subscription screen.
 */
@Composable
fun UsageAvatar(
    pictureUrl: String?,
    name: String?,
    percentUsed: Int?,
    colors: BhavishyaColors,
    onClick: () -> Unit,
    avatarSize: Dp = 30.dp,
) {
    val context = LocalContext.current
    val picture: ImageBitmap? by produceState<ImageBitmap?>(initialValue = null, pictureUrl) {
        value = pictureUrl?.takeIf { it.isNotBlank() }?.let { url ->
            withContext(Dispatchers.IO) {
                runCatching {
                    Glide.with(context.applicationContext).asBitmap().load(url).circleCrop()
                        .submit(128, 128).get().asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val pct = (percentUsed ?: 0).coerceIn(0, 100)
    val ring = usageRingColor(pct, colors.accent)
    val track = colors.textTertiary.copy(alpha = 0.25f)
    val label = if (percentUsed == null) "Account and plan" else "Today's AI usage $pct percent. Open plan"

    Box(
        modifier = Modifier
            .size(avatarSize + 10.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(avatarSize + 8.dp)) {
            val stroke = 3.dp.toPx()
            val topLeft = Offset(stroke / 2, stroke / 2)
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            if (percentUsed != null && pct > 0) {
                drawArc(ring, -90f, 360f * pct / 100f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        val img = picture
        if (img != null) {
            Image(img, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(avatarSize).clip(CircleShape))
        } else {
            Box(
                Modifier.size(avatarSize).clip(CircleShape).background(colors.accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "B",
                    color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
