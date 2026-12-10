// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package site.bhavishya.agent.ui.files

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import site.bhavishya.agent.R
import site.bhavishya.agent.files.FileInspector
import site.bhavishya.agent.files.MiniApps
import site.bhavishya.agent.ui.chat.BhavishyaColors
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.ui.chat.ChatFiles.Entry
import site.bhavishya.agent.ui.chat.ChatFiles.Kind
import site.bhavishya.agent.ui.chat.ChatHistoryManager
import site.bhavishya.agent.ui.chat.FolderSheet
import site.bhavishya.agent.ui.chat.InsideCard
import site.bhavishya.agent.ui.chat.MiniAppIcon
import site.bhavishya.agent.ui.chat.ScreenGuide
import site.bhavishya.agent.ui.chat.cleanChatTitle
import site.bhavishya.agent.ui.chat.kindIcon
import site.bhavishya.agent.ui.chat.rememberFileActions
import site.bhavishya.agent.ui.chat.rememberThumb
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.theme.Chrome
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.ui.theme.RoundIconButton
import java.io.File

/**
 * Files (Q140–Q142, Q156–Q160): its own page that rises like Settings — never over the chat.
 * Everything that went into or out of a task: what you attached, what Momo made or sent, shared-in
 * files, zips and mini apps. Search, chips (All · Photos · PDFs · Mini apps · Other), two views
 * (Recent by day, or By chat), mini apps as an icon row on top, long-press to select several.
 */
class FilesActivity : ThemedActivity() {
    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, FilesActivity::class.java))
            rise(context)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { FilesScreen(colors, onBack = { finish() }) }
    }
}

private enum class Chip(val label: Int) { All(R.string.files_all), Photos(R.string.files_photos), Pdfs(R.string.files_pdfs), Apps(R.string.files_apps), Other(R.string.files_other) }

private fun Entry.fits(c: Chip): Boolean = when (c) {
    Chip.All -> kind != Kind.MiniApp
    Chip.Photos -> kind == Kind.Image
    Chip.Pdfs -> kind == Kind.Pdf
    Chip.Apps -> kind == Kind.MiniApp
    Chip.Other -> kind !in setOf(Kind.Image, Kind.Pdf, Kind.MiniApp)
}

@Composable
private fun FilesScreen(colors: BhavishyaColors, onBack: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var tick by remember { mutableIntStateOf(0) }
    val all by produceState<List<Entry>?>(null, tick) { value = withContext(Dispatchers.IO) { ChatFiles.entries(context) } }
    val apps = remember(tick) { MiniApps.all() }
    val chats by produceState<Map<String, String>>(emptyMap(), tick) {
        value = withContext(Dispatchers.IO) {
            runCatching { ChatHistoryManager.listConversations(context).associate { it.id to cleanChatTitle(it.title) } }.getOrDefault(emptyMap())
        }
    }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var chip by remember { mutableStateOf(Chip.All) }
    var byChat by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var confirmDelete by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Entry?>(null) }
    var tip by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (ScreenGuide.firstTime("files")) { tip = true; kotlinx.coroutines.delay(5_500); tip = false }
    }
    BackHandler(enabled = selected.isNotEmpty() || searching) {
        if (selected.isNotEmpty()) selected.clear() else { searching = false; query = "" }
    }

    // Tap: photos swipe as an album, zips/folders show what's inside, mini apps run, the rest opens here.
    val open: (Entry) -> Unit = { e ->
        when (e.kind) {
            Kind.MiniApp -> MiniApps.all().firstOrNull { it.dirPath == e.path }?.let { MiniAppActivity.start(context, it.id) }
            Kind.Zip, Kind.Folder, Kind.Apk -> opened = e
            Kind.Image -> {
                val album = all.orEmpty().filter { it.kind == Kind.Image && it.fits(chip) }.map { it.file }
                FileViewerActivity.start(context, album, album.indexOfFirst { it.absolutePath == e.path }.coerceAtLeast(0))
            }
            else -> ChatFiles.open(context, e.file)
        }
    }
    val shown = remember(all, chip, query) {
        all.orEmpty().filter { it.fits(chip) }.filter { e ->
            query.isBlank() || e.name.contains(query.trim(), true) || e.note.contains(query.trim(), true)
        }
    }

    Column(Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.systemBars)) {
        // Top bar: same height and round buttons as Settings
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(Chrome.TopBarHeight).padding(horizontal = 10.dp)) {
            if (selected.isNotEmpty()) {
                RoundIconButton(R.drawable.ph_x, stringResource(R.string.common_close), colors.textPrimary, colors.surface2, { selected.clear() })
                Text(stringResource(R.string.files_selected, selected.size), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                RoundIconButton(R.drawable.ph_share_network, stringResource(R.string.common_share), colors.textPrimary, colors.surface2, {
                    ChatFiles.share(context, all.orEmpty().filter { it.id in selected }.map { it.file })
                }, filled = false)
                RoundIconButton(R.drawable.ph_trash, stringResource(R.string.common_delete), site.bhavishya.agent.ui.theme.Chrome.Danger, colors.surface2, { confirmDelete = true }, filled = false)
            } else if (searching) {
                RoundIconButton(R.drawable.ph_arrow_left, stringResource(R.string.common_back), colors.textPrimary, colors.surface2, { searching = false; query = "" })
                SearchField(query, { query = it }, colors, Modifier.weight(1f).padding(start = 8.dp))
            } else {
                RoundIconButton(R.drawable.ph_arrow_left, stringResource(R.string.common_back), colors.textPrimary, colors.surface2, onBack)
                Text(stringResource(R.string.files_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                    modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                RoundIconButton(R.drawable.ph_magnifying_glass, stringResource(R.string.files_search), colors.textPrimary, colors.surface2, { searching = true })
            }
        }
        // Momo's one tip, the first time (Q156)
        AnimatedVisibility(tip, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Momo(mood = MomoMood.Waving, size = 40.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.files_tip), fontSize = 13.5.sp, color = Color.White, modifier = Modifier
                    .clip(RoundedCornerShape(16.dp)).background(Color(0xF21E1A17)).border(1.dp, Color(0x8CFF8A1F), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            // Mini apps on top (Q158)
            if (apps.isNotEmpty() && (chip == Chip.All || chip == Chip.Apps) && query.isBlank()) item(key = "apps") {
                Column {
                    SectionTitle(stringResource(R.string.files_apps), colors)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
                        apps.forEach { a -> MiniAppIcon(a, colors, onClick = { MiniAppActivity.start(context, a.id) }) }
                    }
                }
            }
            item(key = "controls") {
                Column(Modifier.padding(top = 6.dp)) {
                    // Recent | By chat (Q157)
                    Row(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(50)).background(colors.surface2).padding(3.dp)) {
                        Segment(stringResource(R.string.files_recent), !byChat, colors) { byChat = false }
                        Segment(stringResource(R.string.files_by_chat), byChat, colors) { byChat = true }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip.entries.forEach { c ->
                            val on = c == chip
                            Text(stringResource(c.label), fontSize = 13.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (on) colors.onAccent else colors.textPrimary,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) colors.accent else colors.aiBubble)
                                    .clickable { chip = c }.padding(horizontal = 14.dp, vertical = 7.dp))
                        }
                    }
                }
            }
            when {
                all == null -> item("loading") { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = colors.accent) } }
                shown.isEmpty() -> item("empty") { Empty(colors, query.isNotBlank()) }
                byChat -> {
                    val groups = shown.groupBy { it.chatId }.entries.sortedByDescending { g -> g.value.maxOf { it.at } }
                    groups.forEach { (chatId, list) ->
                        item(key = "chat-$chatId") {
                            ChatCard(chatId?.let { chats[it] }?.ifBlank { null } ?: stringResource(if (chatId == null) R.string.files_no_chat else R.string.drawer_new_chat),
                                list, colors, selected, onOpen = open,
                                onGoChat = chatId?.let { id -> { goToChat(context, id) } })
                        }
                    }
                }
                else -> {
                    val now = System.currentTimeMillis()
                    val week = 7 * DateUtils.DAY_IN_MILLIS
                    val groups = listOf(
                        R.string.files_today to shown.filter { DateUtils.isToday(it.at) },
                        R.string.files_week to shown.filter { !DateUtils.isToday(it.at) && now - it.at < week },
                        R.string.files_older to shown.filter { !DateUtils.isToday(it.at) && now - it.at >= week },
                    ).filter { it.second.isNotEmpty() }
                    groups.forEach { (label, list) -> group(label, list, colors, selected, open, haptics) }
                }
            }
        }
    }

    opened?.let { e -> InsideSheet(e, colors) { opened = null; tick++ } }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.files_delete_q, selected.size), color = colors.textPrimary) },
            text = { Text(stringResource(R.string.fv_delete_gallery), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val pick = all.orEmpty().filter { it.id in selected }
                    pick.filter { it.kind == Kind.MiniApp }.forEach { e -> MiniApps.all().firstOrNull { it.dirPath == e.path }?.let { MiniApps.delete(it.id) } }
                    ChatFiles.delete(context, pick)
                    selected.clear()
                    tick++
                }) { Text(stringResource(R.string.common_delete), color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
}

private fun goToChat(context: Context, id: String) {
    context.startActivity(Intent(context, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java)
        .putExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_CONVERSATION, id)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    (context as? android.app.Activity)?.finish()
}

/** A day group: photos in a 3-column grid, then everything else as rows. */
private fun LazyListScope.group(
    label: Int, list: List<Entry>, colors: BhavishyaColors, selected: MutableList<String>, onOpen: (Entry) -> Unit,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
) {
    item(key = "h-$label") { SectionTitle(stringResource(label), colors) }
    val photos = list.filter { it.kind == Kind.Image }
    photos.chunked(3).forEachIndexed { i, row ->
        item(key = "p-$label-$i") {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { e -> PhotoTile(e, colors, e.id in selected, Modifier.weight(1f), onTap = { if (selected.isNotEmpty()) toggle(selected, e.id) else onOpen(e) },
                    onHold = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); toggle(selected, e.id) }) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    items(list.filter { it.kind != Kind.Image }, key = { "r-" + it.id + it.path }) { e ->
        EntryRow(e, colors, e.id in selected, onTap = { if (selected.isNotEmpty()) toggle(selected, e.id) else onOpen(e) },
            onHold = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); toggle(selected, e.id) })
    }
}

private fun toggle(list: MutableList<String>, id: String) { if (!list.remove(id)) list.add(id) }

@Composable
private fun SectionTitle(text: String, colors: BhavishyaColors) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textTertiary, modifier = Modifier.padding(start = 18.dp, top = 14.dp, bottom = 6.dp))
}

@Composable
private fun RowScope.Segment(label: String, on: Boolean, colors: BhavishyaColors, onClick: () -> Unit) {
    Text(label, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) colors.textPrimary else colors.textSecondary,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).background(if (on) colors.aiBubble else Color.Transparent)
            .clickable(onClick = onClick).padding(vertical = 8.dp))
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, colors: BhavishyaColors, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(colors.surface2).padding(horizontal = 12.dp)) {
        PhIcon(R.drawable.ph_magnifying_glass, tint = colors.textTertiary, size = 17.dp)
        Spacer(Modifier.width(8.dp))
        BasicTextField(value = value, onValueChange = onChange, singleLine = true, textStyle = TextStyle(fontSize = 15.sp, color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accent), modifier = Modifier.weight(1f).focusRequester(focus),
            decorationBox = { inner -> Box { if (value.isEmpty()) Text(stringResource(R.string.files_search_hint), fontSize = 15.sp, color = colors.textTertiary); inner() } })
    }
}

@Composable
private fun PhotoTile(e: Entry, colors: BhavishyaColors, picked: Boolean, modifier: Modifier, onTap: () -> Unit, onHold: () -> Unit) {
    val thumb = rememberThumb(e.file, 120.dp)
    Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(colors.surface2).combinedClickable(onClick = onTap, onLongClick = onHold)) {
        thumb?.let { Image(it.asImageBitmap(), contentDescription = e.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (e.source == ChatFiles.Source.Sent || e.source == ChatFiles.Source.Made) {
            Box(Modifier.align(Alignment.BottomStart).padding(5.dp).size(20.dp).clip(CircleShape).background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
                PhIcon(if (e.source == ChatFiles.Source.Sent) R.drawable.ph_paper_plane_tilt else R.drawable.ph_sparkle, tint = Color.White, size = 11.dp)
            }
        }
        if (picked) Box(Modifier.fillMaxSize().background(colors.accent.copy(alpha = 0.35f)).border(2.dp, colors.accent, RoundedCornerShape(10.dp)), contentAlignment = Alignment.TopEnd) {
            Box(Modifier.padding(6.dp).size(20.dp).clip(CircleShape).background(colors.accent), contentAlignment = Alignment.Center) {
                PhIcon(R.drawable.ph_check, tint = colors.onAccent, size = 12.dp)
            }
        }
    }
}

@Composable
private fun EntryRow(e: Entry, colors: BhavishyaColors, picked: Boolean, onTap: () -> Unit, onHold: () -> Unit) {
    val thumb = rememberThumb(e.file, 44.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (picked) colors.accentSoft else colors.aiBubble)
            .combinedClickable(onClick = onTap, onLongClick = onHold)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(colors.accentSoft), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else PhIcon(kindIcon(e.kind), tint = colors.accent, size = 21.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(e.note.takeIf { it.isNotBlank() } ?: sourceLine(e), ChatFiles.sizeText(e.size)).joinToString(" · "),
                fontSize = 12.sp, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (picked) PhIcon(R.drawable.ph_check_circle, tint = colors.accent, size = 20.dp)
    }
}

@Composable
private fun sourceLine(e: Entry): String = stringResource(when (e.source) {
    ChatFiles.Source.You -> R.string.files_src_you
    ChatFiles.Source.Made -> R.string.files_src_made
    ChatFiles.Source.Sent -> R.string.files_src_sent
    ChatFiles.Source.Shared -> R.string.files_src_shared
    ChatFiles.Source.Unpacked -> R.string.files_src_unpacked
    ChatFiles.Source.Received -> R.string.files_src_received
})

@Composable
private fun ChatCard(title: String, list: List<Entry>, colors: BhavishyaColors, selected: MutableList<String>, onOpen: (Entry) -> Unit, onGoChat: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(20.dp)).background(colors.aiBubble).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = onGoChat != null) { onGoChat?.invoke() }) {
            PhIcon(R.drawable.ph_chat_circle, tint = colors.accent, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("${list.size}", fontSize = 12.sp, color = colors.textTertiary)
            if (onGoChat != null) PhIcon(R.drawable.ph_caret_right, tint = colors.textTertiary, size = 14.dp, modifier = Modifier.padding(start = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            list.take(12).forEach { e ->
                val thumb = rememberThumb(e.file, 72.dp)
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(if (e.id in selected) colors.accentSoft else colors.surface2)
                        .combinedClickable(onClick = { onOpen(e) }, onLongClick = { if (!selected.remove(e.id)) selected.add(e.id) }),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = e.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(4.dp)) {
                        PhIcon(kindIcon(e.kind), tint = colors.accent, size = 22.dp)
                        Text(e.name, fontSize = 9.5.sp, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun Empty(colors: BhavishyaColors, searching: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 60.dp, start = 32.dp, end = 32.dp)) {
        Momo(mood = if (searching) MomoMood.Thinking else MomoMood.Idle, size = 72.dp)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(if (searching) R.string.files_nothing_found else R.string.files_empty), fontSize = 15.sp, color = colors.textSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** A zip / folder / installer tapped in Files: its "What's inside" card in a sheet. */
@Composable
private fun InsideSheet(e: Entry, colors: BhavishyaColors, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.background) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
            InsideCard(e.file, colors, Modifier.fillMaxWidth(), rememberFileActions())
        }
    }
}
