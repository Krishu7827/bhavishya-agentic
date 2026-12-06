// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package site.bhavishya.agent.ui.chat

import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * The drawer: your past conversations with Momo, and the way to Settings. Nothing else —
 * scheduled tasks live in Kaam, plan/usage behind your photo in the header.
 * Swipe a chat left to delete it, long-press to rename.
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
private fun chatTitle(raw: String): String = cleanChatTitle(raw).ifEmpty { stringResource(R.string.drawer_new_chat) }

private fun bucketOf(ms: Long): Bucket {
    val now = System.currentTimeMillis()
    return when {
        DateUtils.isToday(ms) -> Bucket.Today
        DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS) -> Bucket.Yesterday
        now - ms < 7 * DateUtils.DAY_IN_MILLIS -> Bucket.Week
        else -> Bucket.Older
    }
}

private fun shortWhen(ms: Long): String = when {
    DateUtils.isToday(ms) -> SimpleDateFormat("h:mm a", site.bhavishya.agent.ui.momo.MomoLocale.dateLocale()).format(Date(ms))
    else -> SimpleDateFormat("d MMM", site.bhavishya.agent.ui.momo.MomoLocale.dateLocale()).format(Date(ms))
}

@Composable
internal fun MoDrawer(
    name: String,
    conversations: List<ChatHistoryManager.ConversationSummary>,
    currentId: String? = null,
    onNewChat: () -> Unit,
    onSelectConversation: (ChatHistoryManager.ConversationSummary) -> Unit,
    onDeleteConversation: (ChatHistoryManager.ConversationSummary) -> Unit,
    onRenameConversation: (ChatHistoryManager.ConversationSummary, String) -> Unit,
    onSettings: () -> Unit,
    colors: BhavishyaColors,
    kaamCount: Int = 0,
    onOpenKaam: () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<ChatHistoryManager.ConversationSummary?>(null) }
    var deleteFor by remember { mutableStateOf<ChatHistoryManager.ConversationSummary?>(null) }
    var renameFor by remember { mutableStateOf<ChatHistoryManager.ConversationSummary?>(null) }
    var renameText by remember { mutableStateOf("") }

    val grouped = remember(conversations, query) {
        conversations
            .filter { query.isBlank() || cleanChatTitle(it.title).contains(query.trim(), ignoreCase = true) }
            .sortedByDescending { it.created }
            .groupBy { bucketOf(it.created) }
            .toSortedMap(compareBy { it.ordinal })
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp),
        ) {
            Momo(mood = MomoMood.Idle, size = 42.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(name, fontFamily = MomoType.Display, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = colors.textPrimary)
                Text("Bhavishya", fontSize = 12.5.sp, color = colors.textTertiary)
            }
        }

        Surface(
            onClick = onNewChat,
            shape = RoundedCornerShape(16.dp),
            color = colors.accent,
            modifier = Modifier
                .padding(horizontal = 14.dp)
                .fillMaxWidth()
                .heightIn(min = 50.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(vertical = 13.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.drawer_new_chat), fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp, color = colors.onAccent)
            }
        }

        // Kaam: what is running and what keeps running (the tab bar is gone)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(start = 14.dp, end = 14.dp, top = 10.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface2)
                .clickable(onClick = onOpenKaam)
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Text(
                if (kaamCount > 0) stringResource(R.string.drawer_tasks, kaamCount) else stringResource(R.string.kaam_title),
                fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp, color = colors.textPrimary, modifier = Modifier.weight(1f),
            )
            if (kaamCount > 0) {
                Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(colors.accent))
            }
        }

        if (conversations.size > 4) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(start = 14.dp, end = 14.dp, top = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface2)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = MomoType.Body, fontSize = 15.sp, color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text(stringResource(R.string.drawer_search), fontSize = 15.sp, color = colors.textTertiary)
                            inner()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.drawer_search_clear),
                        tint = colors.textTertiary,
                        modifier = Modifier.size(18.dp).clickable { query = "" },
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).padding(top = 6.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            if (grouped.isEmpty()) {
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                    ) {
                        Momo(mood = MomoMood.Sleeping, size = 72.dp, animate = false)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (query.isBlank()) stringResource(R.string.drawer_empty) else stringResource(R.string.drawer_no_match, query.trim()),
                            fontSize = 14.sp,
                            color = colors.textTertiary,
                        )
                    }
                }
            }
            grouped.forEach { (bucket, list) ->
                item(key = "h-${bucket.name}") {
                    Text(
                        stringResource(bucket.label),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(start = 22.dp, top = 14.dp, bottom = 4.dp),
                    )
                }
                items(list, key = { it.id }) { conv ->
                    ChatRowSwipe(
                        conv = conv,
                        current = conv.id == currentId,
                        colors = colors,
                        onOpen = { onSelectConversation(conv) },
                        onMenu = { menuFor = conv },
                        onSwipeDelete = { deleteFor = conv },
                    )
                }
            }
        }

        // Settings now live behind your photo in the header (Tum sheet).
    }

    menuFor?.let { conv ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            containerColor = colors.aiBubble,
            title = { Text(chatTitle(conv.title), color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    DialogRow(Icons.Outlined.Edit, stringResource(R.string.common_rename), colors.textPrimary) {
                        renameText = cleanChatTitle(conv.title); renameFor = conv; menuFor = null
                    }
                    DialogRow(Icons.Outlined.Delete, stringResource(R.string.common_delete), Color(0xFFD4483B)) { deleteFor = conv; menuFor = null }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
    deleteFor?.let { conv ->
        AlertDialog(
            onDismissRequest = { deleteFor = null },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.drawer_delete_title), color = colors.textPrimary) },
            text = { Text(stringResource(R.string.drawer_delete_body, chatTitle(conv.title)), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { onDeleteConversation(conv); deleteFor = null }) { Text(stringResource(R.string.common_delete), color = Color(0xFFD4483B)) }
            },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
    renameFor?.let { conv ->
        AlertDialog(
            onDismissRequest = { renameFor = null },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.drawer_rename_field), color = colors.textPrimary) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(60) },
                    singleLine = true,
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
            confirmButton = {
                TextButton(onClick = {
                    renameText.trim().takeIf { it.isNotEmpty() }?.let { onRenameConversation(conv, it) }
                    renameFor = null
                }) { Text(stringResource(R.string.common_save), color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { renameFor = null }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
}

@Composable
private fun DialogRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, fontSize = 15.5.sp)
    }
}

/** One chat row: tap opens, long-press for rename/delete, swipe left to delete (asks first). */
@Composable
private fun ChatRowSwipe(
    conv: ChatHistoryManager.ConversationSummary,
    current: Boolean,
    colors: BhavishyaColors,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
    onSwipeDelete: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) onSwipeDelete()
            false // the row stays until the user confirms in the dialog
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFD4483B))
                    .padding(end = 18.dp),
            ) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.common_delete), tint = Color.White)
            }
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 1.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (current) colors.surface2 else colors.background)
                .combinedClickable(
                    onClick = onOpen,
                    onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onMenu() },
                )
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            if (current) {
                Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(colors.accent))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                chatTitle(conv.title),
                fontSize = 15.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            Text(shortWhen(conv.created), fontSize = 12.sp, color = colors.textTertiary)
        }
    }
}
