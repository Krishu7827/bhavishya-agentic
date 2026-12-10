// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package site.bhavishya.agent.ui.chat

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import site.bhavishya.agent.R
import site.bhavishya.agent.files.FileInspector
import site.bhavishya.agent.files.FileInspector.Act
import site.bhavishya.agent.files.FileInspector.Inside
import site.bhavishya.agent.files.MiniApps
import site.bhavishya.agent.ui.chat.ChatFiles.Kind
import site.bhavishya.agent.ui.theme.PhIcon
import java.io.File

/*
 * Files in the chat (Q144, Q147, Q148): a real thumbnail for photos and PDFs, and for a zip or folder a
 * "What's inside" card with 1–3 buttons that run straight away (no AI in between).
 */

/** The Phosphor icon for a kind of file. */
internal fun kindIcon(k: Kind): Int = when (k) {
    Kind.Image -> R.drawable.ph_image
    Kind.Pdf -> R.drawable.ph_file_pdf
    Kind.Text -> R.drawable.ph_file_text
    Kind.Table -> R.drawable.ph_table
    Kind.Json -> R.drawable.ph_brackets_curly
    Kind.Video -> R.drawable.ph_film_strip
    Kind.Audio -> R.drawable.ph_music_notes
    Kind.Zip -> R.drawable.ph_file_zip
    Kind.Apk -> R.drawable.ph_android_logo
    Kind.Doc -> R.drawable.ph_file_doc
    Kind.Folder -> R.drawable.ph_folder_simple
    Kind.MiniApp -> R.drawable.ph_app_window
    Kind.Other -> R.drawable.ph_file
}

/** A picture of [f] (photo or PDF page 1) loaded off the main thread, or null. */
@Composable
internal fun rememberThumb(f: File, size: Dp): Bitmap? {
    val px = with(LocalDensity.current) { size.toPx() }.toInt().coerceAtLeast(64)
    val k = ChatFiles.kindOf(f)
    val bmp by produceState<Bitmap?>(null, f, px) {
        if (k == Kind.Image || k == Kind.Pdf) value = withContext(Dispatchers.IO) { ChatFiles.thumb(f, px) }
    }
    return bmp
}

/** A file inside a message: thumbnail for photos/PDFs, the inside card for zips and folders, a row otherwise. */
@Composable
internal fun FileInChat(f: File, colors: BhavishyaColors, modifier: Modifier = Modifier, actions: FileActions? = null) {
    val context = LocalContext.current
    if (!f.exists()) {
        FileRow(f, colors, modifier, gone = true) {}
        return
    }
    when (ChatFiles.kindOf(f)) {
        Kind.Image -> {
            val thumb = rememberThumb(f, 220.dp)
            Box(
                modifier
                    .widthIn(max = 220.dp)
                    .heightIn(min = 90.dp, max = 260.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.surface2)
                    .clickable { ChatFiles.open(context, f) },
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = ChatFiles.shownName(f), contentScale = ContentScale.Crop, modifier = Modifier.widthIn(max = 220.dp))
                else PhIcon(R.drawable.ph_image, tint = colors.textTertiary, size = 28.dp)
            }
        }
        Kind.Pdf -> PdfTile(f, colors, modifier) { ChatFiles.open(context, f) }
        Kind.Zip, Kind.Folder, Kind.Apk -> InsideCard(f, colors, modifier, actions ?: rememberFileActions())
        else -> {
            if (f.extension.lowercase() in setOf("html", "htm")) InsideCard(f, colors, modifier, actions ?: rememberFileActions())
            else FileRow(f, colors, modifier) { ChatFiles.open(context, f) }
        }
    }
}

@Composable
private fun PdfTile(f: File, colors: BhavishyaColors, modifier: Modifier, onClick: () -> Unit) {
    val thumb = rememberThumb(f, 200.dp)
    val pages = remember(f) { ChatFiles.pdfPageCount(f) }
    Column(
        modifier
            .width(200.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.aiBubble)
            .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().height(120.dp).background(Color.White), contentAlignment = Alignment.TopCenter) {
            if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
            else PhIcon(R.drawable.ph_file_pdf, tint = site.bhavishya.agent.ui.theme.Chrome.Danger, size = 30.dp, modifier = Modifier.align(Alignment.Center))
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            PhIcon(R.drawable.ph_file_pdf, tint = site.bhavishya.agent.ui.theme.Chrome.Danger, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(ChatFiles.shownName(f), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.files_pdf_pages, pages) + " · " + ChatFiles.sizeText(f.length()), fontSize = 11.5.sp, color = colors.textTertiary)
            }
        }
    }
}

@Composable
internal fun FileRow(f: File, colors: BhavishyaColors, modifier: Modifier = Modifier, gone: Boolean = false, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .widthIn(max = 280.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.aiBubble)
            .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(16.dp))
            .clickable(enabled = !gone, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(colors.accentSoft), contentAlignment = Alignment.Center) {
            PhIcon(kindIcon(ChatFiles.kindOf(f)), tint = colors.accent, size = 19.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(ChatFiles.shownName(f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (gone) stringResource(R.string.files_gone) else ChatFiles.sizeText(ChatFiles.sizeOf(f)), fontSize = 11.5.sp, color = colors.textTertiary)
        }
    }
}

// ======================== WHAT'S INSIDE ========================

/** What the buttons need from the screen they are on. */
internal class FileActions(
    val onSend: (FileInspector.Report) -> Unit,
    val onExplain: (FileInspector.Report) -> Unit,
    val onBrowse: (FileInspector.Report) -> Unit,
)

/** Defaults: Send/Explain go back to the chat with the file attached; Browse opens the folder sheet. */
@Composable
internal fun rememberFileActions(): FileActions {
    val context = LocalContext.current
    var browsing by remember { mutableStateOf<FileInspector.Report?>(null) }
    val actions = remember {
        FileActions(
            onSend = { r -> toChat(context, r.source, context.getString(R.string.fv_send_prefill)) },
            onExplain = { r -> toChat(context, r.source, context.getString(R.string.files_explain_prefill), send = true) },
            onBrowse = { r -> browsing = r },
        )
    }
    browsing?.let { r -> FolderSheet(r, ThemeManager.getColors().let { with(ThemeManager) { it.toComposeColors() } }) { browsing = null } }
    return actions
}

/** Back to the chat with [f] attached (and the box filled, or sent straight away). */
internal fun toChat(context: Context, f: File, text: String, send: Boolean = false) {
    context.startActivity(Intent(context, ComposeChatActivity::class.java)
        .putStringArrayListExtra(ComposeChatActivity.EXTRA_ATTACH, arrayListOf(f.absolutePath))
        .putExtra(if (send) ComposeChatActivity.EXTRA_SEND_TEXT else ComposeChatActivity.EXTRA_PREFILL, text)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * The "What's inside" card (Q147/Q148): the phone's code already looked inside; up to three
 * buttons that act directly. Mini apps run, photos save, an installer goes to Android's installer.
 */
@Composable
internal fun InsideCard(f: File, colors: BhavishyaColors, modifier: Modifier = Modifier, actions: FileActions, question: String? = null) {
    val context = LocalContext.current
    val report by produceState<FileInspector.Report?>(null, f) { value = withContext(Dispatchers.IO) { FileInspector.inspect(f) } }
    Column(
        modifier
            .widthIn(max = 300.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(colors.aiBubble)
            .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            .padding(14.dp),
    ) {
        val r = report
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(colors.accentSoft), contentAlignment = Alignment.Center) {
                PhIcon(insideIcon(r?.inside, f), tint = colors.accent, size = 22.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(r?.title ?: ChatFiles.shownName(f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        r == null -> stringResource(R.string.inside_looking)
                        r.inside == Inside.TooBig -> stringResource(R.string.inside_too_big)
                        r.inside == Inside.Locked -> stringResource(R.string.inside_locked)
                        r.inside == Inside.Broken -> stringResource(R.string.inside_broken)
                        r.inside == Inside.Empty -> stringResource(R.string.inside_empty)
                        else -> r.summary
                    },
                    fontSize = 12.5.sp, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (question != null) {
            Text(question, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, modifier = Modifier.padding(top = 10.dp))
        }
        if (r != null && r.actions.isNotEmpty()) {
            var installAsk by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                r.actions.take(3).forEachIndexed { i, a ->
                    ActButton(a, primary = i == 0, colors = colors, modifier = Modifier.weight(1f, fill = false)) {
                        if (a == Act.Install) installAsk = true else scope.launch { runAct(context, r, a, actions) }
                    }
                }
            }
            if (installAsk) {
                AlertDialog(
                    onDismissRequest = { installAsk = false },
                    containerColor = colors.aiBubble,
                    icon = { PhIcon(R.drawable.ph_warning, tint = Color(0xFFE0A030), size = 26.dp) },
                    title = { Text(stringResource(R.string.inside_install_q), color = colors.textPrimary) },
                    text = { Text(stringResource(R.string.inside_install_warn), color = colors.textSecondary) },
                    confirmButton = { TextButton(onClick = { installAsk = false; install(context, r) }) { Text(stringResource(R.string.inside_install), color = colors.accent) } },
                    dismissButton = { TextButton(onClick = { installAsk = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
                )
            }
        }
    }
}

private fun insideIcon(i: Inside?, f: File): Int = when (i) {
    Inside.WebApp -> R.drawable.ph_app_window
    Inside.Photos -> R.drawable.ph_images
    Inside.Docs -> R.drawable.ph_files
    Inside.Media -> R.drawable.ph_music_notes
    Inside.Installer -> R.drawable.ph_android_logo
    Inside.Code -> R.drawable.ph_code
    Inside.Mixed -> R.drawable.ph_folder_open
    Inside.TooBig, Inside.Broken, Inside.Locked -> R.drawable.ph_warning
    else -> kindIcon(ChatFiles.kindOf(f))
}

private fun actLabel(a: Act): Int = when (a) {
    Act.Run -> R.string.act_run
    Act.AddHome -> R.string.act_add_home
    Act.Album -> R.string.act_album
    Act.SaveGallery -> R.string.act_save_gallery
    Act.Send -> R.string.act_send
    Act.Files -> R.string.act_files
    Act.Open -> R.string.act_open
    Act.Play -> R.string.act_play
    Act.SavePhone -> R.string.act_save_phone
    Act.Install -> R.string.act_install
    Act.Browse -> R.string.act_browse
    Act.Explain -> R.string.act_explain
}

private fun actIcon(a: Act): Int = when (a) {
    Act.Run -> R.drawable.ph_play_fill
    Act.AddHome -> R.drawable.ph_house
    Act.Album -> R.drawable.ph_images
    Act.SaveGallery -> R.drawable.ph_download_simple
    Act.Send -> R.drawable.ph_paper_plane_tilt
    Act.Files, Act.Browse -> R.drawable.ph_folder_open
    Act.Open -> R.drawable.ph_eye
    Act.Play -> R.drawable.ph_play_fill
    Act.SavePhone -> R.drawable.ph_download_simple
    Act.Install -> R.drawable.ph_android_logo
    Act.Explain -> R.drawable.ph_sparkle
}

@Composable
private fun ActButton(a: Act, primary: Boolean, colors: BhavishyaColors, modifier: Modifier, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (primary) colors.accent else colors.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        PhIcon(actIcon(a), tint = if (primary) colors.onAccent else colors.textPrimary, size = 15.dp)
        Spacer(Modifier.width(6.dp))
        Text(stringResource(actLabel(a)), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (primary) colors.onAccent else colors.textPrimary, maxLines = 1)
    }
}

/** Runs one button. Everything except Send / Explain happens on the phone, without the AI. */
internal suspend fun runAct(context: Context, r: FileInspector.Report, a: Act, actions: FileActions) {
    val images = r.files.filter { ChatFiles.kindOf(it) == Kind.Image }
    val media = r.files.filter { ChatFiles.kindOf(it) == Kind.Video || ChatFiles.kindOf(it) == Kind.Audio }
    when (a) {
        Act.Run, Act.AddHome -> {
            val done = withContext(Dispatchers.IO) { MiniApps.install(r) }
            if (done == null) { Toast.makeText(context, R.string.mini_fail, Toast.LENGTH_SHORT).show(); return }
            val (app, updated) = done
            if (updated) Toast.makeText(context, context.getString(R.string.mini_updated, app.name), Toast.LENGTH_SHORT).show()
            if (a == Act.Run) site.bhavishya.agent.ui.files.MiniAppActivity.start(context, app.id)
            else if (!MiniApps.addToHome(context, app)) Toast.makeText(context, R.string.mini_home_na, Toast.LENGTH_SHORT).show()
        }
        Act.Album -> if (images.isNotEmpty()) site.bhavishya.agent.ui.files.FileViewerActivity.start(context, images, 0)
        Act.SaveGallery -> {
            val n = withContext(Dispatchers.IO) { ChatFiles.saveToGallery(context, images.ifEmpty { r.files.filter { ChatFiles.kindOf(it) == Kind.Image } }) }
            Toast.makeText(context, context.getString(R.string.files_saved_gallery, n), Toast.LENGTH_SHORT).show()
        }
        Act.SavePhone -> {
            val n = withContext(Dispatchers.IO) { ChatFiles.saveToDownloads(context, r.files.ifEmpty { listOf(r.source) }) }
            Toast.makeText(context, context.getString(R.string.files_saved_downloads, n), Toast.LENGTH_SHORT).show()
        }
        Act.Send -> actions.onSend(r)
        Act.Explain -> actions.onExplain(r)
        Act.Files, Act.Browse -> actions.onBrowse(r)
        Act.Open -> when {
            r.files.size <= 1 -> ChatFiles.open(context, r.files.firstOrNull() ?: r.source)
            else -> actions.onBrowse(r)
        }
        Act.Play -> (media.firstOrNull() ?: r.source).let { ChatFiles.openOutside(context, it) }
        Act.Install -> install(context, r)
    }
}

/** Hands an app installer to Android's own installer, which asks the user (Momo never installs). */
private fun install(context: Context, r: FileInspector.Report) {
    val apk = r.files.firstOrNull { ChatFiles.kindOf(it) == Kind.Apk } ?: r.source.takeIf { ChatFiles.kindOf(it) == Kind.Apk } ?: return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(ChatFiles.uri(context, apk), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(context, R.string.inside_install_fail, Toast.LENGTH_SHORT).show() }
}

// ======================== A FOLDER'S FILES ========================

/** Every file in a zip or folder, with its folder path; tap opens it (photos swipe as an album). */
@Composable
internal fun FolderSheet(r: FileInspector.Report, colors: BhavishyaColors, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.background) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
            Text(r.title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.summary, fontSize = 13.sp, color = colors.textTertiary, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
            LazyColumn(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(r.files, key = { it.absolutePath }) { f ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.aiBubble)
                            .clickable {
                                val imgs = r.files.filter { ChatFiles.kindOf(it) == Kind.Image }
                                if (ChatFiles.kindOf(f) == Kind.Image) site.bhavishya.agent.ui.files.FileViewerActivity.start(context, imgs, imgs.indexOf(f).coerceAtLeast(0))
                                else ChatFiles.open(context, f)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        val thumb = rememberThumb(f, 40.dp)
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(colors.accentSoft), contentAlignment = Alignment.Center) {
                            if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else PhIcon(kindIcon(ChatFiles.kindOf(f)), tint = colors.accent, size = 19.dp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, fontSize = 14.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val rel = f.parentFile?.relativeToOrNull(r.root)?.path.orEmpty()
                            Text(listOf(rel, ChatFiles.sizeText(f.length())).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.5.sp, color = colors.textTertiary, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** A small round mini app icon with its name (Files page row, Q158). */
@Composable
internal fun MiniAppIcon(app: MiniApps.App, colors: BhavishyaColors, onClick: () -> Unit, onLongClick: () -> Unit = {}) {
    val px = with(LocalDensity.current) { 52.dp.toPx() }.toInt()
    val bmp by produceState<Bitmap?>(null, app.id) { value = withContext(Dispatchers.IO) { MiniApps.iconBitmap(app, px) } }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(72.dp).clip(RoundedCornerShape(14.dp)).combinedClickableCompat(onClick, onLongClick).padding(vertical = 6.dp),
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(colors.surface2), contentAlignment = Alignment.Center) {
            bmp?.let { Image(it.asImageBitmap(), contentDescription = app.name, modifier = Modifier.fillMaxSize()) }
        }
        Text(app.name, fontSize = 11.5.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

private fun Modifier.combinedClickableCompat(onClick: () -> Unit, onLongClick: () -> Unit): Modifier =
    this.then(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick))

// ======================== ABOVE THE INPUT ========================

/**
 * What you are about to send (Q144/Q147): photos and PDFs as small pictures, zips/folders/installers
 * with their "What's inside" card, each with an ×. [question] is Momo's "Iska kya karun?" (Q162).
 */
@Composable
internal fun AttachmentTray(files: List<File>, colors: BhavishyaColors, question: String?, onRemove: (File) -> Unit, actions: FileActions) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val cards = files.filter { insideWorthy(it) }
        val small = files.filterNot { insideWorthy(it) }
        cards.forEachIndexed { i, f ->
            Box {
                InsideCard(f, colors, Modifier.fillMaxWidth(), actions, question = if (i == 0) question else null)
                RemoveDot(colors, Modifier.align(Alignment.TopEnd).padding(6.dp)) { onRemove(f) }
            }
        }
        if (small.isNotEmpty()) {
            if (cards.isEmpty() && question != null) {
                Text(question, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, modifier = Modifier.padding(start = 4.dp, bottom = 2.dp))
            }
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                small.forEach { f ->
                    Box {
                        val thumb = rememberThumb(f, 64.dp)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surface2)
                                .clickable { ChatFiles.open(context, f) }
                                .padding(end = 30.dp),
                        ) {
                            Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(colors.accentSoft), contentAlignment = Alignment.Center) {
                                if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                else PhIcon(kindIcon(ChatFiles.kindOf(f)), tint = colors.accent, size = 22.dp)
                            }
                            Column(Modifier.padding(start = 10.dp).widthIn(max = 150.dp)) {
                                Text(ChatFiles.shownName(f), fontSize = 13.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ChatFiles.sizeText(ChatFiles.sizeOf(f)), fontSize = 11.sp, color = colors.textTertiary)
                            }
                        }
                        RemoveDot(colors, Modifier.align(Alignment.TopEnd).padding(4.dp)) { onRemove(f) }
                    }
                }
            }
        }
    }
}

private fun insideWorthy(f: File): Boolean = when (ChatFiles.kindOf(f)) {
    Kind.Zip, Kind.Folder, Kind.Apk -> true
    else -> f.extension.lowercase() in setOf("html", "htm")
}

@Composable
private fun RemoveDot(colors: BhavishyaColors, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(24.dp).clip(CircleShape).background(colors.textPrimary.copy(alpha = 0.75f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { PhIcon(R.drawable.ph_x, tint = colors.background, size = 12.dp, description = stringResource(R.string.common_close)) }
}

@Composable
private fun Modifier.horizontalScrollCompat(): Modifier = this.then(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()))

/** A row in the 📎 sheet: file(s), a folder, or something already in Files. */
@Composable
internal fun AttachChoice(icon: Int, title: String, sub: String, colors: BhavishyaColors, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.aiBubble).clickable(onClick = onClick).padding(14.dp),
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(colors.accentSoft), contentAlignment = Alignment.Center) {
            PhIcon(icon, tint = colors.accent, size = 22.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Text(sub, fontSize = 12.5.sp, color = colors.textTertiary)
        }
    }
}
