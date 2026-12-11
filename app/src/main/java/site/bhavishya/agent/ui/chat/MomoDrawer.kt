// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package site.bhavishya.agent.ui.chat

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.ui.theme.RoundIconButton
import site.bhavishya.agent.utils.KVUtils
import java.util.Locale

/*
 * The sidebar (Q110, redesigned in Q191–Q195): Momo's own header on top (live Momo, his name, a status pill,
 * search; Settings = your photo at the bottom); one card with the real features (Kaam, Auto-reply, Files); only the chats scroll;
 * the "What's new" card and the "Chat" pill + your photo stay at the bottom.
 * It sits under the chat, which slides aside as a rounded card when it opens (see ChatScreen).
 * Long-press a chat for Rename · Pin · Delete.
 */

private val DATE_PREFIX = Regex("^\\d{4}-\\d{2}-\\d{2}[-_ T]*(\\d{2}[-:]\\d{2}([-:]\\d{2})?[-_ ]*)?")

/** "2026-12-05-dubara-cigarette-wala" → "Dubara cigarette wala". */
internal fun cleanChatTitle(raw: String): String {
    var t = raw.trim().removeSuffix(".md")
    t = DATE_PREFIX.replace(t, "")
    if (!t.contains(' ') && (t.contains('-') || t.contains('_'))) t = t.replace('-', ' ').replace('_', ' ')
    t = t.replace(Regex("\\s+"), " ").trim()
    if (t.isEmpty()) return ""
    return t.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
}

private enum class Bucket(@androidx.annotation.StringRes val label: Int) {
    Today(R.string.drawer_today), Yesterday(R.string.drawer_yesterday), Week(R.string.drawer_week), Older(R.string.drawer_older),
}

/** The chat's title as shown; an untitled chat reads "New chat" in the app's language. */
@Composable
internal fun chatTitle(raw: String): String = cleanChatTitle(raw).ifEmpty { stringResource(R.string.drawer_new_chat) }

private fun bucketOf(ms: Long): Bucket {
    val now = System.currentTimeMillis()
    return when {
        DateUtils.isToday(ms) -> Bucket.Today
        DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS) -> Bucket.Yesterday
        now - ms < 7 * DateUtils.DAY_IN_MILLIS -> Bucket.Week
        else -> Bucket.Older
    }
}

/** A chat changed since you last looked at it (the blue dot). */
internal object ChatSeen {
    private fun key(id: String) = "chat_seen_$id"
    fun mark(id: String?) { if (id != null) KVUtils.putLong(key(id), System.currentTimeMillis()) }
    fun isNew(c: ChatHistoryManager.ConversationSummary, currentId: String?): Boolean {
        if (c.id == currentId) return false
        val seen = KVUtils.getLong(key(c.id), 0L)
        return seen > 0L && runCatching { c.file.lastModified() }.getOrDefault(0L) > seen + 2_000L
    }
}

@Composable
internal fun MoSidebar(
    conversations: List<ChatHistoryManager.ConversationSummary>,
    currentId: String?,
    pinned: Set<String>,
    onNewChat: () -> Unit,
    onSelectConversation: (ChatHistoryManager.ConversationSummary) -> Unit,
    onDeleteConversation: (ChatHistoryManager.ConversationSummary) -> Unit,
    onRenameConversation: (ChatHistoryManager.ConversationSummary, String) -> Unit,
    onTogglePin: (ChatHistoryManager.ConversationSummary) -> Unit,
    kaamCount: Int,
    onOpenKaam: () -> Unit,
    autoReplyOn: Boolean,
    onOpenAutoReply: () -> Unit,
    onOpenFiles: () -> Unit,
    /** Sidebar → Skills (teach once, run many times). */
    onOpenSkills: () -> Unit = {},
    userName: String?,
    userPictureUrl: String?,
    usagePercent: Int?,
    onOpenSettings: () -> Unit,
    colors: BhavishyaColors,
    modifier: Modifier = Modifier,
    isTaskRunning: Boolean = false,
    /** The sidebar is open (its status is only re-checked then). */
    visible: Boolean = true,
    /** Close the sidebar before leaving for another screen. */
    onLeave: () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var status by remember { mutableStateOf(SideStatus.Online) }
    LaunchedEffect(visible, isTaskRunning) {
        while (true) {
            status = sideStatus(context, isTaskRunning)
            if (!visible) break
            kotlinx.coroutines.delay(4_000)
        }
    }
    val release = remember { site.bhavishya.agent.ui.momo.WhatsNew.current(context) }
    var cardShown by remember { mutableStateOf(site.bhavishya.agent.ui.momo.WhatsNew.cardDue()) }
    LaunchedEffect(visible) { if (visible) cardShown = site.bhavishya.agent.ui.momo.WhatsNew.cardDue() }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<ChatHistoryManager.ConversationSummary?>(null) }
    var deleteFor by remember { mutableStateOf<ChatHistoryManager.ConversationSummary?>(null) }
    var renameFor by remember { mutableStateOf<ChatHistoryManager.ConversationSummary?>(null) }
    var renameText by remember { mutableStateOf("") }
    val haptics = LocalHapticFeedback.current

    val shown = remember(conversations, query) {
        conversations
            .filter { query.isBlank() || cleanChatTitle(it.title).contains(query.trim(), ignoreCase = true) }
            .distinctBy { it.id }
            .sortedByDescending { it.created }
    }
    val pinnedChats = shown.filter { it.id in pinned }
    val grouped = shown.filter { it.id !in pinned }.groupBy { bucketOf(it.created) }

    Column(
        modifier
            .fillMaxHeight()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        // Top: Momo's header (Q191, Q192)
        SidebarHeader(
            status = status,
            searching = searching,
            colors = colors,
            onSearch = { searching = !searching; if (!searching) query = "" },
            onPill = {
                when (status) {
                    SideStatus.Busy -> onOpenKaam()
                    SideStatus.Setup -> {
                        onLeave()
                        site.bhavishya.agent.ui.settings.SettingsActivity.start(context, site.bhavishya.agent.ui.settings.SettingsPage.Permissions)
                    }
                    else -> {
                        onLeave()
                        site.bhavishya.agent.ui.settings.SettingsActivity.start(context, site.bhavishya.agent.ui.settings.SettingsPage.Momo)
                    }
                }
            },
        )
        if (searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .background(colors.surface2)
                    .padding(horizontal = 14.dp),
            ) {
                PhIcon(R.drawable.ph_magnifying_glass, tint = colors.textTertiary, size = 17.dp)
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = MomoType.Body, fontSize = 15.sp, color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text(stringResource(R.string.drawer_search), fontSize = 15.sp, color = colors.textTertiary)
                            inner()
                        }
                    },
                )
            }
        }

        // The real features only (Q193): one rounded card, fixed above the chats (Q194).
        Column(
            Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colors.aiBubble)
                .padding(vertical = 4.dp),
        ) {
            FeatureRow(R.drawable.ph_list_checks, stringResource(R.string.drawer_kaam), colors, onOpenKaam) {
                if (kaamCount > 0) CountBadge(kaamCount, colors)
            }
            CardDivider(colors)
            FeatureRow(R.drawable.ph_chat_teardrop_dots, stringResource(R.string.drawer_auto_reply), colors, onOpenAutoReply) {
                if (autoReplyOn) Box(Modifier.size(8.dp).clip(CircleShape).background(site.bhavishya.agent.ui.theme.Chrome.Success))
            }
            CardDivider(colors)
            FeatureRow(R.drawable.ph_folder_simple, stringResource(R.string.drawer_files), colors, onOpenFiles)
            CardDivider(colors)
            FeatureRow(R.drawable.ph_magic_wand, stringResource(R.string.drawer_skills), colors, onOpenSkills)
        }
        Spacer(Modifier.height(4.dp))

        // Chats
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
            if (pinnedChats.isNotEmpty()) {
                item(key = "h-pinned") { SectionLabel(stringResource(R.string.drawer_pinned), colors) }
                items(pinnedChats, key = { "p-" + it.id }) { c ->
                    ChatLine(c, c.id == currentId, ChatSeen.isNew(c, currentId), pinned = true, colors = colors,
                        onClick = { onSelectConversation(c) },
                        onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menuFor = c })
                }
            }
            Bucket.entries.forEach { b ->
                val list = grouped[b].orEmpty()
                if (list.isNotEmpty()) {
                    item(key = "h-${b.name}") { SectionLabel(stringResource(b.label), colors) }
                    items(list, key = { it.id }) { c ->
                        ChatLine(c, c.id == currentId, ChatSeen.isNew(c, currentId), pinned = false, colors = colors,
                            onClick = { onSelectConversation(c) },
                            onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menuFor = c })
                    }
                }
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        if (query.isBlank()) stringResource(R.string.drawer_no_chats) else stringResource(R.string.drawer_no_match, query.trim()),
                        fontSize = 14.sp,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    )
                }
            }
        }

        // What's new (Q195, Q196): until closed for this version; closing gives the space to the chats.
        if (cardShown && release != null && release.highlights.isNotEmpty() && !searching) {
            WhatsNewCard(
                release = release,
                colors = colors,
                onOpen = {
                    onLeave()
                    site.bhavishya.agent.ui.settings.SettingsActivity.start(context, site.bhavishya.agent.ui.settings.SettingsPage.WhatsNew)
                },
                onClose = { site.bhavishya.agent.ui.momo.WhatsNew.closeCard(); cardShown = false },
            )
        }

        // Bottom: small "Chat" pill + your photo (→ Settings)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.accent)
                    .clickable(onClick = onNewChat)
                    .padding(start = 14.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
            ) {
                PhIcon(R.drawable.ph_note_pencil, tint = colors.onAccent, size = 18.dp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.drawer_chat_pill), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onAccent)
            }
            Spacer(Modifier.weight(1f))
            // Your photo is the one way into Settings (Q223), so it wears a small gear badge.
            Box {
                UsageAvatar(
                    pictureUrl = userPictureUrl,
                    name = userName,
                    percentUsed = usagePercent,
                    colors = colors,
                    onClick = onOpenSettings,
                    avatarSize = 38.dp,
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.background)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(colors.surface2),
                ) {
                    PhIcon(R.drawable.ph_gear, tint = colors.textPrimary, size = 11.dp)
                }
            }
        }
    }

    menuFor?.let { c ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            containerColor = colors.aiBubble,
            title = { Text(chatTitle(c.title), color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    MenuLine(R.drawable.ph_pencil_simple, stringResource(R.string.common_rename), colors.textPrimary) {
                        renameText = cleanChatTitle(c.title); renameFor = c; menuFor = null
                    }
                    MenuLine(if (c.id in pinned) R.drawable.ph_push_pin_fill else R.drawable.ph_push_pin,
                        stringResource(if (c.id in pinned) R.string.chat_unpin else R.string.chat_pin), colors.textPrimary) {
                        onTogglePin(c); menuFor = null
                    }
                    MenuLine(R.drawable.ph_trash, stringResource(R.string.common_delete), site.bhavishya.agent.ui.theme.Chrome.Danger) {
                        deleteFor = c; menuFor = null
                    }
                }
            },
            confirmButton = {},
        )
    }
    renameFor?.let { c ->
        AlertDialog(
            onDismissRequest = { renameFor = null },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.common_rename), color = colors.textPrimary) },
            text = {
                OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) onRenameConversation(c, renameText.trim())
                    renameFor = null
                }) { Text(stringResource(R.string.common_save), color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { renameFor = null }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
    deleteFor?.let { c ->
        AlertDialog(
            onDismissRequest = { deleteFor = null },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.chat_delete_q), color = colors.textPrimary) },
            text = { Text(chatTitle(c.title), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { onDeleteConversation(c); deleteFor = null }) { Text(stringResource(R.string.common_delete), color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
            },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
}

@Composable
private fun FeatureRow(icon: Int, label: String, colors: BhavishyaColors, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        PhIcon(icon, tint = colors.textPrimary, size = 21.dp)
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.5.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun CountBadge(n: Int, colors: BhavishyaColors) {
    Text(
        n.toString(),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = colors.onAccent,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.accent).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

@Composable
private fun SectionLabel(text: String, colors: BhavishyaColors) {
    Text(
        text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        color = colors.textTertiary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
    )
}

@Composable
private fun ChatLine(
    c: ChatHistoryManager.ConversationSummary,
    selected: Boolean,
    isNew: Boolean,
    pinned: Boolean,
    colors: BhavishyaColors,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.surface2 else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            chatTitle(c.title),
            fontSize = 15.sp,
            color = colors.textPrimary,
            fontWeight = if (isNew) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (pinned) PhIcon(R.drawable.ph_push_pin_fill, tint = colors.textTertiary, size = 13.dp, modifier = Modifier.padding(start = 6.dp))
        if (isNew) Box(Modifier.padding(start = 8.dp).size(8.dp).clip(CircleShape).background(colors.accent))   // theme colour, not a stray blue (Q224)
    }
}

@Composable
private fun MenuLine(icon: Int, label: String, tint: Color, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
    ) {
        PhIcon(icon, tint = tint, size = 20.dp)
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.5.sp, color = tint)
    }
}

@Composable
private fun CardDivider(colors: BhavishyaColors) {
    Box(Modifier.fillMaxWidth().padding(start = 49.dp).height(0.5.dp).background(colors.divider))
}

/** What the status pill says (Q192). */
private enum class SideStatus { Online, Busy, Setup, Offline }

private fun sideStatus(context: android.content.Context, taskRunning: Boolean): SideStatus = runCatching {
    when {
        taskRunning -> SideStatus.Busy
        site.bhavishya.agent.AppCapabilityCoordinator.accessibilityState(context) != site.bhavishya.agent.ServiceBindingState.READY ||
            !android.provider.Settings.canDrawOverlays(context) -> SideStatus.Setup
        TaskStats.network(context) == TaskStats.Net.Off -> SideStatus.Offline
        else -> SideStatus.Online
    }
}.getOrDefault(SideStatus.Online)

/**
 * Momo's header (Q191): live Momo whose face follows the status, his name, "Aapka phone agent", the status
 * pill; a small round Search button in the top-right corner (Settings = your photo at the bottom, Q223).
 * Our own design, not a copy (Q193).
 */
@Composable
private fun SidebarHeader(
    status: SideStatus,
    searching: Boolean,
    colors: BhavishyaColors,
    onSearch: () -> Unit,
    onPill: () -> Unit,
) {
    val mood = when (status) {
        SideStatus.Busy -> site.bhavishya.agent.ui.momo.MomoMood.Working
        SideStatus.Setup -> site.bhavishya.agent.ui.momo.MomoMood.Asking
        SideStatus.Offline -> site.bhavishya.agent.ui.momo.MomoMood.Sleeping
        SideStatus.Online -> site.bhavishya.agent.ui.momo.MomoMood.Idle
    }
    Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 44.dp, top = 4.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(68.dp).clip(CircleShape).background(colors.accentSoft),
            ) {
                site.bhavishya.agent.ui.momo.Momo(mood = mood, size = 56.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    site.bhavishya.agent.ui.momo.MomoType.mascotName(),
                    fontFamily = MomoType.Display,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(stringResource(R.string.drawer_tagline), fontSize = 13.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                StatusPill(status, onPill)
            }
        }
        Row(Modifier.align(Alignment.TopEnd)) {
            RoundIconButton(
                if (searching) R.drawable.ph_x else R.drawable.ph_magnifying_glass,
                stringResource(R.string.drawer_search), colors.textPrimary, colors.surface2,
                onClick = onSearch, size = 38.dp, iconSize = 19.dp,
            )
        }
    }
}

@Composable
private fun StatusPill(status: SideStatus, onClick: () -> Unit) {
    val (tint, label) = when (status) {
        SideStatus.Online -> site.bhavishya.agent.ui.theme.Chrome.Success to stringResource(R.string.drawer_pill_online)
        SideStatus.Busy -> site.bhavishya.agent.ui.theme.Chrome.Warning to stringResource(R.string.drawer_pill_busy)
        SideStatus.Setup -> site.bhavishya.agent.ui.theme.Chrome.Danger to stringResource(R.string.drawer_pill_setup)
        SideStatus.Offline -> Color(0xFF8A8F98) to stringResource(R.string.drawer_st_offline)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(start = 9.dp, end = 7.dp, top = 3.dp, bottom = 3.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
        PhIcon(R.drawable.ph_caret_right, tint = tint, size = 12.dp, modifier = Modifier.padding(start = 2.dp))
    }
}

/**
 * "What's new" (Q195): NEW badge, "v0.8.0 mein naya", up to 4 highlights with icons and ticks, a happy Momo,
 * × to close. Tap → the full What's new page.
 */
@Composable
private fun WhatsNewCard(
    release: site.bhavishya.agent.ui.momo.WhatsNew.Release,
    colors: BhavishyaColors,
    onOpen: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        Modifier
            .padding(start = 12.dp, end = 12.dp, top = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.accentSoft)
            .clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.whatsnew_new),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onAccent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.accent).padding(horizontal = 7.dp, vertical = 1.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.whatsnew_title, release.version),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                RoundIconButton(R.drawable.ph_x, stringResource(R.string.whatsnew_close), colors.textTertiary, colors.surface2,
                    onClick = onClose, filled = false, size = 30.dp, iconSize = 15.dp)
            }
            Spacer(Modifier.height(4.dp))
            release.highlights.take(4).forEach { line ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 46.dp, top = 3.dp, bottom = 3.dp)) {
                    PhIcon(line.icon, tint = colors.accent, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(line.text, fontSize = 12.5.sp, lineHeight = 16.sp, color = colors.textSecondary, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    PhIcon(R.drawable.ph_check, tint = site.bhavishya.agent.ui.theme.Chrome.Success, size = 13.dp, modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
        site.bhavishya.agent.ui.momo.Momo(
            mood = site.bhavishya.agent.ui.momo.MomoMood.Done,
            size = 44.dp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 8.dp),
        )
    }
}

