// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class)

package site.bhavishya.agent.ui.settings

import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.ServiceBindingState
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.labs.Labs
import site.bhavishya.agent.shake.ShakeSettingsActivity
import site.bhavishya.agent.shake.ShakeToTalk
import site.bhavishya.agent.subscription.PlansActivity
import site.bhavishya.agent.subscription.ReferralActivity
import site.bhavishya.agent.subscription.SubscriptionStatus
import site.bhavishya.agent.ui.chat.BhavishyaColors
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.ui.chat.UsageAvatar
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoIntroPrefs
import site.bhavishya.agent.ui.momo.MomoLocale
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.voice.VoiceSettingsActivity
import site.bhavishya.agent.voice.VoiceTts
import site.bhavishya.agent.wakeword.HeyBhavishya
import site.bhavishya.agent.wakeword.HeyBhavishyaActivity

/*
 * Settings, regrouped around the person instead of the code:
 *   You (account, plan, invite) → Momo (name, language, look, voice) → What Momo may use
 *   (permissions) → Connections → Labs → About.
 * Removed duplicates: scheduled tasks (Kaam tab), Subscription row (account card), a second
 * Telegram row, theme on its own screen (inline now), and "coming soon" placeholders.
 */

/** Things only the Activity can do (dialogs built on Views, launchers, sign-out). */
class SettingsActions(
    val back: () -> Unit,
    val signOut: () -> Unit,
    val openBudget: () -> Unit,
    val toggleExternalAutomation: () -> Unit,
    val telegram: () -> Unit,
    val discord: () -> Unit,
    val wechat: () -> Unit,
    val lan: () -> Unit,
    val applyTheme: (String) -> Unit,
    val applyLanguage: (String) -> Unit,
)

class SettingsData(
    val tick: Int,
    val status: SubscriptionStatus?,
    val telegramBound: Boolean,
    val discordBound: Boolean,
    val wechatBound: Boolean,
    val lanLabel: String?,
    val budgetLabel: String,
)

@Composable
fun MomoSettingsScreen(data: SettingsData, actions: SettingsActions, colors: BhavishyaColors) {
    val context = LocalContext.current
    val tick = data.tick
    var renameOpen by remember { mutableStateOf(false) }
    var promptOpen by remember { mutableStateOf(false) }
    var signOutOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)) {
            IconButton(onClick = actions.back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = colors.textPrimary)
            }
            Text(stringResource(R.string.set_title), fontFamily = MomoType.Display, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = colors.textPrimary)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            AccountCard(data, colors, onClick = { context.startActivity(Intent(context, PlansActivity::class.java)) })

            // ---------- Momo ----------
            Section("$mascot", colors) {
                val name = remember(tick, renameOpen) { MomoType.mascotName() }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)) {
                    Momo(mood = MomoMood.Idle, size = 52.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, fontFamily = MomoType.Display, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = colors.textPrimary)
                        Text(stringResource(R.string.set_assistant), fontSize = 13.sp, color = colors.textSecondary)
                    }
                    SmallPill(stringResource(R.string.common_rename), colors) { renameOpen = true }
                }
                Divider(colors)
                Label(stringResource(R.string.tum_language), colors)
                val lang = remember(tick) { KVUtils.getString(MomoIntroPrefs.KEY_LANG, "hinglish") }
                ChoiceRow(
                    options = listOf(
                        "hinglish" to stringResource(R.string.lang_hinglish), "hi" to stringResource(R.string.lang_hindi),
                        "en" to stringResource(R.string.lang_english),
                    ),
                    selected = lang,
                    colors = colors,
                    onPick = actions.applyLanguage,
                )
                Label(stringResource(R.string.tum_theme), colors)
                ThemePicker(ThemeManager.themeId(), colors, actions.applyTheme)
                Spacer(Modifier.height(6.dp))
                Divider(colors)
                NavRow(Icons.Outlined.RecordVoiceOver, stringResource(R.string.set_voice), VoiceTts.activeLabel() ?: stringResource(R.string.set_voice_value), colors) {
                    VoiceSettingsActivity.start(context)
                }
                NavRow(Icons.Outlined.Mic, stringResource(R.string.set_hey), stringResource(if (HeyBhavishya.isEnabled) R.string.common_on else R.string.common_off), colors) {
                    HeyBhavishyaActivity.start(context)
                }
                NavRow(
                    Icons.Outlined.Vibration, stringResource(R.string.set_shake),
                    stringResource(
                        when { !ShakeToTalk.isAvailable -> R.string.set_shake_na; ShakeToTalk.isEnabled -> R.string.common_on; else -> R.string.common_off },
                    ),
                    colors,
                ) { ShakeSettingsActivity.start(context) }
                val notchOn = remember(tick) { FloatingCircleManager.wanted.value }
                SwitchRow(Icons.Outlined.PictureInPictureAlt, stringResource(R.string.set_notch), stringResource(R.string.set_notch_sub), notchOn, colors) { on ->
                    if (on) FloatingCircleManager.turnOnByUser(context) else FloatingCircleManager.dismissByUser()
                    FloatingCircleManager.refreshWanted()
                }
            }

            // ---------- How Momo works ----------
            Section(stringResource(R.string.set_work), colors) {
                val prompt = remember(tick, promptOpen) { KVUtils.getGlobalPrompt() }
                NavRow(
                    Icons.Outlined.EditNote, stringResource(R.string.set_instructions),
                    if (prompt.isBlank()) stringResource(R.string.set_instructions_empty) else prompt.take(40) + if (prompt.length > 40) "…" else "",
                    colors,
                ) { promptOpen = true }
                NavRow(Icons.Outlined.Speed, stringResource(R.string.set_budget), data.budgetLabel, colors, onClick = actions.openBudget)
            }

            // ---------- Permissions ----------
            PermissionsSection(tick, colors)

            // ---------- Connections ----------
            Section(stringResource(R.string.set_connections), colors) {
                NavRow(Icons.AutoMirrored.Outlined.Send, stringResource(R.string.set_telegram), linked(data.telegramBound), colors, onClick = actions.telegram)
                NavRow(Icons.Outlined.Forum, "Discord", linked(data.discordBound), colors, onClick = actions.discord)
                NavRow(Icons.Outlined.Chat, "WeChat", linked(data.wechatBound), colors, onClick = actions.wechat)
                NavRow(Icons.Outlined.Lan, stringResource(R.string.set_lan), data.lanLabel ?: stringResource(R.string.common_off), colors, onClick = actions.lan)
                val ext = remember(tick) { KVUtils.isExternalAutomationEnabled() }
                SwitchRow(Icons.Outlined.SettingsRemote, stringResource(R.string.set_automation), stringResource(R.string.set_automation_sub), ext, colors) {
                    actions.toggleExternalAutomation()
                }
            }

            // ---------- Labs ----------
            Section(stringResource(R.string.set_labs), colors) {
                var ask by remember(tick) { mutableStateOf(Labs.alwaysAsk()) }
                var auto by remember(tick) { mutableStateOf(Labs.autopilot()) }
                var undo by remember(tick) { mutableStateOf(Labs.undo()) }
                SwitchRow(Icons.Outlined.VerifiedUser, stringResource(R.string.labs_ask), stringResource(R.string.labs_ask_sub), ask, colors) {
                    Labs.setAlwaysAsk(it); ask = it
                }
                SwitchRow(Icons.Outlined.AutoMode, stringResource(R.string.labs_autopilot), stringResource(R.string.labs_autopilot_sub), auto, colors) {
                    Labs.setAutopilot(it); auto = it
                }
                SwitchRow(Icons.Outlined.Undo, stringResource(R.string.labs_undo), stringResource(R.string.labs_undo_sub), undo, colors) {
                    Labs.setUndo(it); undo = it
                }
            }

            // ---------- About ----------
            Section(stringResource(R.string.set_more), colors) {
                NavRow(Icons.Outlined.CardGiftcard, stringResource(R.string.set_invite), stringResource(R.string.set_invite_sub), colors) { ReferralActivity.start(context) }
                NavRow(Icons.Outlined.HelpOutline, stringResource(R.string.set_help), "bhavishya.site", colors) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://bhavishya.site/"))) }
                        .onFailure {
                            android.widget.Toast.makeText(context, context.getString(R.string.set_help_fail, "bhavishya.site"), android.widget.Toast.LENGTH_LONG).show()
                        }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { signOutOpen = true }
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, tint = Color(0xFFD4483B), modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(R.string.set_signout), fontSize = 15.5.sp, color = Color(0xFFD4483B), fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                stringResource(R.string.set_version, site.bhavishya.agent.BuildConfig.VERSION_NAME),
                fontSize = 12.sp,
                color = colors.textTertiary,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 24.dp),
            )
        }
    }

    if (renameOpen) {
        TextDialog(
            title = stringResource(R.string.set_name_title, MomoType.mascotName()),
            initial = MomoType.mascotName(),
            maxLength = 20,
            singleLine = true,
            colors = colors,
            onDismiss = { renameOpen = false },
            onSave = { KVUtils.putString("MOMO_NAME", it.trim().ifBlank { "Momo" }); renameOpen = false },
        )
    }
    if (promptOpen) {
        TextDialog(
            title = stringResource(R.string.set_instructions),
            hint = stringResource(R.string.set_instructions_hint),
            initial = KVUtils.getGlobalPrompt(),
            maxLength = 2000,
            singleLine = false,
            colors = colors,
            onDismiss = { promptOpen = false },
            onSave = { KVUtils.setGlobalPrompt(it.trim()); promptOpen = false },
        )
    }
    if (signOutOpen) {
        AlertDialog(
            onDismissRequest = { signOutOpen = false },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.set_signout_title), color = colors.textPrimary) },
            text = { Text(stringResource(R.string.set_signout_body), color = colors.textSecondary) },
            confirmButton = { TextButton(onClick = { signOutOpen = false; actions.signOut() }) { Text(stringResource(R.string.set_signout), color = Color(0xFFD4483B)) } },
            dismissButton = { TextButton(onClick = { signOutOpen = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
}

private val mascot: String get() = MomoType.mascotName()

@Composable
private fun linked(on: Boolean): String = stringResource(if (on) R.string.set_connected else R.string.set_connect)

// ======================== ACCOUNT ========================

@Composable
private fun AccountCard(data: SettingsData, colors: BhavishyaColors, onClick: () -> Unit) {
    val context = LocalContext.current
    val user = (AuthSession.getInstance(context).state.value as? AuthSession.State.Available)?.user
    val s = data.status
    val plan = s?.plan?.takeIf { s.isPremium }?.replaceFirstChar { it.uppercase() } ?: "Free"
    val usage = s?.usage?.percentUsed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.verticalGradient(listOf(colors.accentSoft, colors.aiBubble)))
            .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            UsageAvatar(pictureUrl = user?.picture, name = user?.name, percentUsed = usage, colors = colors, onClick = onClick, avatarSize = 52.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(user?.name ?: stringResource(R.string.set_not_signed_in), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (user != null) Text(user.email, fontSize = 13.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                plan.uppercase(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = colors.onAccent,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.accent).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
        if (usage != null) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.usage_today), fontSize = 13.sp, color = colors.textSecondary, modifier = Modifier.weight(1f))
                Text("$usage%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { (usage / 100f).coerceIn(0f, 1f) },
                color = if (usage >= 90) Color(0xFFD4483B) else colors.accent,
                trackColor = colors.surface2,
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (s?.isPremium == true) R.string.set_plans else R.string.plans_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
        }
    }
}

// ======================== PERMISSIONS ========================

private data class Perm(val icon: ImageVector, val title: String, val why: String, val on: Boolean, val req: AppRequirement)

@Composable
private fun PermissionsSection(tick: Int, colors: BhavishyaColors) {
    val context = LocalContext.current
    val snap = remember(tick) { AppCapabilityCoordinator.snapshot(context) }
    val perms = listOf(
        Perm(Icons.Outlined.TouchApp, stringResource(R.string.perm_access), stringResource(R.string.perm_access_desc),
            snap.accessibilityState == ServiceBindingState.READY, AppRequirement.ACCESSIBILITY),
        Perm(Icons.Outlined.MarkChatUnread, stringResource(R.string.perm_listener), stringResource(R.string.perm_listener_desc),
            snap.notificationAccessState == ServiceBindingState.READY, AppRequirement.NOTIFICATION_ACCESS),
        Perm(Icons.Outlined.Notifications, stringResource(R.string.perm_notif), stringResource(R.string.perm_notif_desc),
            snap.notificationPermissionGranted, AppRequirement.NOTIFICATION_PERMISSION),
        Perm(Icons.Outlined.PictureInPictureAlt, stringResource(R.string.perm_overlay), stringResource(R.string.perm_overlay_desc, MomoType.mascotName()),
            snap.overlayGranted, AppRequirement.OVERLAY),
        Perm(Icons.Outlined.BatteryChargingFull, stringResource(R.string.perm_bg), stringResource(R.string.perm_bg_desc),
            snap.batteryOptimizationIgnored, AppRequirement.BATTERY_OPTIMIZATION),
        Perm(Icons.Outlined.Folder, stringResource(R.string.perm_files), stringResource(R.string.perm_files_desc),
            snap.storageAccessGranted, AppRequirement.STORAGE),
    )
    val on = perms.count { it.on }
    Section(stringResource(R.string.set_perms), colors, trailing = stringResource(R.string.settings_perm_count, on, perms.size)) {
        perms.forEach { p ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !p.on) { runCatching { AppCapabilityCoordinator.openSystemSettings(context, p.req) } }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Icon(p.icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, fontSize = 15.sp, color = colors.textPrimary)
                    Text(p.why, fontSize = 12.5.sp, color = colors.textTertiary)
                }
                if (p.on) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(26.dp).clip(CircleShape).background(Color(0x262E9E62)),
                    ) {
                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.common_allowed), tint = Color(0xFF2E9E62), modifier = Modifier.size(16.dp))
                    }
                } else {
                    Text(
                        stringResource(R.string.common_allow),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onAccent,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.accent).padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

// ======================== BUILDING BLOCKS ========================

@Composable
private fun Section(title: String, colors: BhavishyaColors, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp)) {
            Text(title.uppercase(), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp, color = colors.textSecondary, modifier = Modifier.weight(1f))
            if (trailing != null) Text(trailing, fontSize = 12.sp, color = colors.textTertiary)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(colors.aiBubble)
                .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(20.dp)),
            content = content,
        )
    }
}

@Composable
private fun Divider(colors: BhavishyaColors) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(colors.divider))
}

@Composable
private fun Label(text: String, colors: BhavishyaColors) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp))
}

@Composable
private fun NavRow(icon: ImageVector, title: String, value: String?, colors: BhavishyaColors, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(title, fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        if (value != null) {
            Text(value, fontSize = 13.sp, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, colors: BhavishyaColors, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = colors.textPrimary)
            if (subtitle != null) Text(subtitle, fontSize = 12.5.sp, color = colors.textTertiary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textTertiary,
                uncheckedTrackColor = colors.surface2,
                uncheckedBorderColor = colors.aiBubbleBorder,
            ),
        )
    }
}

@Composable
private fun SmallPill(label: String, colors: BhavishyaColors, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = colors.textPrimary,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun ChoiceRow(options: List<Pair<String, String>>, selected: String, colors: BhavishyaColors, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        options.forEach { (id, label) ->
            val on = id == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on) colors.textPrimary else colors.surface2)
                    .clickable(enabled = !on) { onPick(id) },
            ) {
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) colors.background else colors.textPrimary)
            }
        }
    }
}

private data class ThemeSwatch(val id: String, val label: String, val bg: Color, val primary: Color, val second: Color)

private val SWATCHES = listOf(
    ThemeSwatch("sunrise_light", "Sunrise", Color(0xFFFFF8F2), Color(0xFFD4502F), Color(0xFFEEE9FF)),
    ThemeSwatch("sage_light", "Sage", Color(0xFFF6F3EC), Color(0xFFB4532F), Color(0xFFE1EBDC)),
    ThemeSwatch("lavender_light", "Lavender", Color(0xFFFBFAFF), Color(0xFF6550DD), Color(0xFFFFF2BF)),
    ThemeSwatch("ember_dark", "Noir", Color(0xFF0B0906), Color(0xFFE2AD5E), Color(0xFF2A2112)),
)

@Composable
private fun ThemePicker(current: String, colors: BhavishyaColors, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        SWATCHES.forEach { sw ->
            val on = sw.id == current
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !on) { onPick(sw.id) }
                    .padding(vertical = 6.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(sw.bg)
                        .border(if (on) 3.dp else 1.dp, if (on) colors.accent else colors.aiBubbleBorder, CircleShape),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(sw.primary))
                        Box(Modifier.size(20.dp).clip(CircleShape).background(sw.second).border(1.dp, sw.bg, CircleShape))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(sw.label, fontSize = 12.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = colors.textPrimary)
            }
        }
    }
}

@Composable
private fun TextDialog(
    title: String,
    initial: String,
    maxLength: Int,
    singleLine: Boolean,
    colors: BhavishyaColors,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    hint: String? = null,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.aiBubble,
        title = { Text(title, color = colors.textPrimary) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(maxLength) },
                singleLine = singleLine,
                minLines = if (singleLine) 1 else 4,
                placeholder = if (hint != null) ({ Text(hint, color = colors.textTertiary) }) else null,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.aiBubbleBorder,
                    cursorColor = colors.accent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.common_save), color = colors.accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
    )
}
