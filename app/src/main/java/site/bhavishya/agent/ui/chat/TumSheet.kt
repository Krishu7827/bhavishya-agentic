// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class)

package site.bhavishya.agent.ui.chat

import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.ui.momo.MomoLevel
import site.bhavishya.agent.ui.momo.MomoPrefs
import site.bhavishya.agent.ui.momo.MomoSound
import site.bhavishya.agent.ui.momo.MomoSounds
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.ui.momo.MomoZone

/**
 * "Tum" — opened from your photo in the header. Plan and today's use on top, then the handful of
 * things people change often. Everything else stays in "Saari settings".
 */
@Composable
internal fun TumSheet(
    userName: String?,
    pictureUrl: String?,
    usagePercent: Int?,
    planLine: String,
    notchOn: Boolean,
    onNotch: (Boolean) -> Unit,
    onOpenPlans: () -> Unit,
    onOpenSettings: () -> Unit,
    onPickTheme: (String) -> Unit,
    onPickLanguage: (String) -> Unit,
    onPlayMoods: () -> Unit,
    onDismiss: () -> Unit,
    colors: BhavishyaColors,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tick by remember { mutableIntStateOf(0) }
    val level = remember(tick) { MomoPrefs.level }
    val custom = remember(tick) { MomoPrefs.isCustom }
    var customOpen by remember { mutableStateOf(false) }
    var posOpen by remember { mutableStateOf(false) }
    val name = MomoType.mascotName()
    LaunchedEffect(Unit) { MomoSounds.play(MomoSound.SheetOpen, jitter = false) }

    ModalBottomSheet(onDismissRequest = { MomoSounds.play(MomoSound.SheetClose, jitter = false); onDismiss() }, sheetState = sheet, containerColor = colors.aiBubble) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // You and your plan
            Row(verticalAlignment = Alignment.CenterVertically) {
                UsageAvatar(pictureUrl = pictureUrl, name = userName, percentUsed = usagePercent, colors = colors, onClick = onOpenPlans, avatarSize = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(userName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.tum_you), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(planLine, fontSize = 13.sp, color = colors.textSecondary, maxLines = 1)
                }
                Surface(onClick = onOpenPlans, shape = RoundedCornerShape(50), color = colors.accent) {
                    Text(stringResource(R.string.tum_change_plan), color = colors.onAccent, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                }
            }

            Label(stringResource(R.string.tum_level, name), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(MomoLevel.Calm to R.string.level_calm, MomoLevel.Normal to R.string.level_normal, MomoLevel.Playful to R.string.level_playful).forEach { (l, label) ->
                    val on = !custom && level == l
                    Surface(
                        onClick = { MomoPrefs.level = l; tick++; MomoSounds.play(MomoSound.Toggle, jitter = false) },
                        shape = RoundedCornerShape(50),
                        color = if (on) colors.textPrimary else colors.surface2,
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 11.dp)) {
                            Text(stringResource(label), fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = if (on) colors.background else colors.textPrimary, maxLines = 1)
                        }
                    }
                }
            }
            Text(
                when {
                    custom -> stringResource(R.string.level_custom_help)
                    level == MomoLevel.Calm -> stringResource(R.string.level_calm_help)
                    level == MomoLevel.Playful -> stringResource(R.string.level_playful_help)
                    else -> stringResource(R.string.level_normal_help)
                },
                fontSize = 13.5.sp, color = colors.textSecondary, modifier = Modifier.offset(y = (-6).dp),
            )

            Group(colors) {
                RowItem(stringResource(R.string.tum_custom), colors, trailing = { Chevron(customOpen, colors) }) { customOpen = !customOpen }
                if (customOpen) {
                    listOf(
                        MomoPrefs.Switch.Bubbles to R.string.sw_bubbles, MomoPrefs.Switch.Fun to R.string.sw_fun,
                        MomoPrefs.Switch.Sounds to R.string.sw_sounds, MomoPrefs.Switch.Ideas to R.string.sw_ideas,
                    ).forEach { (sw, label) ->
                        val v = remember(tick) { MomoPrefs.on(sw) }
                        RowItem(stringResource(label), colors, trailing = {
                            Switch(checked = v, onCheckedChange = { MomoPrefs.set(sw, it); tick++ }, colors = switchColors(colors))
                        }) { MomoPrefs.set(sw, !v); tick++ }
                    }
                }
                RowItem(stringResource(R.string.tum_position, name), colors, trailing = { Chevron(posOpen, colors) }) { posOpen = !posOpen }
                if (posOpen) ZonePicker(remember(tick) { MomoPrefs.zone }, colors) { MomoPrefs.zone = it; tick++ }
                RowItem(stringResource(R.string.tum_moods), colors, trailing = { Text(stringResource(R.string.tum_moods_play), color = colors.accent, fontWeight = FontWeight.SemiBold) }) {
                    onDismiss(); onPlayMoods()
                }
            }

            Label(stringResource(R.string.tum_app), colors)
            Group(colors) {
                RowItem(stringResource(R.string.tum_theme), colors, trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val current = ThemeManager.themeId()
                        ThemeManager.selectableThemes.forEach { id ->
                            val swatch = ThemeManager.swatch(id)
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(swatch))
                                    .border(3.dp, if (id == current) colors.textPrimary else colors.aiBubble, CircleShape)
                                    .clickable { if (id != current) onPickTheme(id) },
                            )
                        }
                    }
                }) {}
                RowItem(stringResource(R.string.tum_language), colors, trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val lang = remember(tick) { site.bhavishya.agent.utils.KVUtils.getString(site.bhavishya.agent.ui.momo.MomoIntroPrefs.KEY_LANG, "hinglish") }
                        listOf("hinglish" to R.string.lang_hinglish, "hi" to R.string.lang_hindi, "en" to R.string.lang_english).forEach { (id, label) ->
                            val on = id == lang
                            Text(
                                stringResource(label), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = if (on) colors.background else colors.textPrimary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (on) colors.textPrimary else colors.surface2)
                                    .clickable { if (!on) { onPickLanguage(id); tick++ } }
                                    .padding(horizontal = 11.dp, vertical = 7.dp),
                            )
                        }
                    }
                }) {}
                RowItem(stringResource(R.string.tum_notch), colors, trailing = {
                    Switch(checked = notchOn, onCheckedChange = onNotch, colors = switchColors(colors))
                }) { onNotch(!notchOn) }
            }
            Surface(onClick = { onDismiss(); onOpenSettings() }, shape = RoundedCornerShape(16.dp), color = colors.surface2) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.tum_all_settings), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun Label(text: String, colors: BhavishyaColors) {
    Text(text.uppercase(), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp, color = colors.textSecondary, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Group(colors: BhavishyaColors, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(18.dp)),
        content = content,
    )
}

@Composable
private fun RowItem(label: String, colors: BhavishyaColors, trailing: @Composable () -> Unit, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun Chevron(open: Boolean, colors: BhavishyaColors) =
    Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = colors.textSecondary)

@Composable
private fun switchColors(colors: BhavishyaColors) = SwitchDefaults.colors(
    checkedThumbColor = Color.White, checkedTrackColor = colors.accent,
    uncheckedThumbColor = Color.White, uncheckedTrackColor = colors.surface2, uncheckedBorderColor = colors.aiBubbleBorder,
)

/** A small phone: tap where Momo should sit while a task runs. */
@Composable
private fun ZonePicker(current: MomoZone, colors: BhavishyaColors, onPick: (MomoZone) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 84.dp, height = 150.dp)
                .border(2.dp, colors.textPrimary, RoundedCornerShape(16.dp)),
        ) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).size(28.dp, 8.dp).clip(RoundedCornerShape(6.dp)).background(colors.textPrimary))
            listOf(
                Triple(MomoZone.BottomRight, Alignment.BottomEnd, R.string.pos_br), Triple(MomoZone.BottomLeft, Alignment.BottomStart, R.string.pos_bl),
                Triple(MomoZone.MiddleRight, Alignment.CenterEnd, R.string.pos_mr), Triple(MomoZone.MiddleLeft, Alignment.CenterStart, R.string.pos_ml),
            ).forEach { (z, at, desc) ->
                val on = current == z
                val spot = stringResource(desc)
                Box(
                    Modifier
                        .align(at)
                        .semantics { contentDescription = spot; selected = on }
                        .padding(horizontal = 6.dp, vertical = 16.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (on) colors.accent else colors.aiBubble)
                        .border(2.dp, if (on) colors.accent else colors.textTertiary, CircleShape)
                        .clickable { onPick(z) },
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Text(stringResource(R.string.pos_help, MomoType.mascotName()), fontSize = 13.5.sp, color = colors.textSecondary)
    }
}
