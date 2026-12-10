// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.files

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.ui.chat.ChatFiles.Kind
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.ui.theme.RoundIconButton
import java.io.File

/**
 * Opening a file inside Bhavishya (Q143): photos (pinch to zoom, swipe to the next one), PDFs page
 * by page (Android's own PDF tool), and text / CSV (as a table) / JSON. Buttons: Share · Send with
 * Momo · Delete · Go to chat. Video and music go to the phone's player instead.
 */
class FileViewerActivity : ThemedActivity() {
    companion object {
        private const val EXTRA_PATHS = "paths"
        private const val EXTRA_AT = "at"

        fun start(context: Context, file: File) = start(context, listOf(file), 0)

        /** [files] swipe left/right (an album); [at] is the one shown first. */
        fun start(context: Context, files: List<File>, at: Int) {
            context.startActivity(Intent(context, FileViewerActivity::class.java)
                .putStringArrayListExtra(EXTRA_PATHS, ArrayList(files.map { it.absolutePath }))
                .putExtra(EXTRA_AT, at)
                .apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            rise(context)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val files = intent.getStringArrayListExtra(EXTRA_PATHS).orEmpty().map { File(it) }.filter { it.exists() }
        if (files.isEmpty()) { finish(); return }
        val at = intent.getIntExtra(EXTRA_AT, 0).coerceIn(0, files.lastIndex)
        setContent { Viewer(files, at) }
    }

    @Composable
    private fun Viewer(files: List<File>, start: Int) {
        val pager = rememberPagerState(initialPage = start) { files.size }
        val current = files[pager.currentPage.coerceIn(0, files.lastIndex)]
        var confirmDelete by remember { mutableStateOf(false) }
        val entry = remember(current) { ChatFiles.entryOf(current) }
        val dark = ChatFiles.kindOf(current) == Kind.Image
        val bg = if (dark) Color(0xFF0E0C0A) else colors.background
        val ink = if (dark) Color.White else colors.textPrimary
        Column(Modifier.fillMaxSize().background(bg).windowInsetsPadding(WindowInsets.systemBars)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 10.dp)) {
                RoundIconButton(R.drawable.ph_arrow_left, stringResource(R.string.common_back), ink, if (dark) Color(0x33FFFFFF) else colors.surface2, { finish() })
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(entry?.name ?: ChatFiles.shownName(current), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = listOfNotNull(entry?.note?.takeIf { it.isNotBlank() }, ChatFiles.sizeText(ChatFiles.sizeOf(current)),
                        if (files.size > 1) "${pager.currentPage + 1}/${files.size}" else null).joinToString(" · ")
                    Text(sub, fontSize = 12.sp, color = ink.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { i ->
                val f = files[i]
                when (ChatFiles.kindOf(f)) {
                    Kind.Image -> ZoomImage(f)
                    Kind.Pdf -> PdfPages(f)
                    Kind.Table -> TableView(f)
                    Kind.Text, Kind.Json -> TextView(f)
                    else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Button(onClick = { ChatFiles.openOutside(this@FileViewerActivity, f) }, colors = ButtonDefaults.buttonColors(containerColor = colors.accent)) {
                            Text(stringResource(R.string.fv_open_with), color = colors.onAccent)
                        }
                    }
                }
            }
            // Share · Send with Momo · Delete · Go to chat
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            ) {
                Action(R.drawable.ph_share_network, R.string.common_share, ink) { ChatFiles.share(this@FileViewerActivity, listOf(current)) }
                Action(R.drawable.ph_paper_plane_tilt, R.string.fv_send_momo, ink) { sendWithMomo(current) }
                Action(R.drawable.ph_trash, R.string.common_delete, ink) { confirmDelete = true }
                if (entry?.chatId != null) Action(R.drawable.ph_chat_circle, R.string.fv_go_chat, ink) { goToChat(entry.chatId) }
            }
        }
        if (confirmDelete) {
            val inGallery = entry?.source == ChatFiles.Source.Made || entry?.source == ChatFiles.Source.Sent
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                containerColor = colors.aiBubble,
                title = { Text(stringResource(R.string.fv_delete_q), color = colors.textPrimary) },
                text = { Text(stringResource(if (inGallery) R.string.fv_delete_gallery else R.string.fv_delete_sub), color = colors.textSecondary) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        entry?.let { ChatFiles.delete(this@FileViewerActivity, listOf(it)) } ?: current.delete()
                        finish()
                    }) { Text(stringResource(R.string.common_delete), color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
            )
        }
    }

    @Composable
    private fun Action(icon: Int, label: Int, ink: Color, onClick: () -> Unit) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.clip(RoundedCornerShape(14.dp)).pointerInput(Unit) { detectTapGestures { onClick() } }.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            PhIcon(icon, tint = ink, size = 22.dp)
            Spacer(Modifier.height(3.dp))
            Text(stringResource(label), fontSize = 11.5.sp, color = ink.copy(alpha = 0.8f))
        }
    }

    @Composable
    private fun ZoomImage(f: File) {
        val px = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }.toInt() * 2
        val bmp by produceState<Bitmap?>(null, f) { value = withContext(Dispatchers.IO) { ChatFiles.thumb(f, px.coerceIn(800, 2400)) } }
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(f) {
                    // Two fingers (or already zoomed) → zoom/pan; one finger at normal size → the pager swipes.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.size > 1 || scale > 1f) {
                                scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                                offset = if (scale <= 1f) androidx.compose.ui.geometry.Offset.Zero else offset + event.calculatePan()
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(f) { detectTapGestures(onDoubleTap = { scale = if (scale > 1f) 1f else 2.5f; if (scale == 1f) offset = androidx.compose.ui.geometry.Offset.Zero }) },
            contentAlignment = Alignment.Center,
        ) {
            bmp?.let {
                Image(it.asImageBitmap(), contentDescription = ChatFiles.shownName(f), contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
            } ?: CircularProgressIndicator(color = colors.accent)
        }
    }

    @Composable
    private fun PdfPages(f: File) {
        var count by remember(f) { mutableIntStateOf(ChatFiles.pdfPageCount(f)) }
        val width = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }.toInt()
        // Q179: an Aadhaar file that opened with the password built from Mere details — Momo says so, once.
        LaunchedEffect(f) {
            if (count > 0 && site.bhavishya.agent.files.PdfLock.isAadhaar(f) && site.bhavishya.agent.files.PdfLock.savedPassword(f) != null) {
                momoSays(getString(R.string.pdf_aadhaar_opened))
            }
        }
        if (count == 0) {
            if (remember(f) { site.bhavishya.agent.files.PdfLock.state(f) } == site.bhavishya.agent.files.PdfLock.State.Locked) {
                LockedPdf(f) { count = ChatFiles.pdfPageCount(f) }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.fv_pdf_fail), color = colors.textSecondary) }
            }
            return
        }
        LazyColumn(Modifier.fillMaxSize().background(colors.surface2), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(count) { i ->
                val page by produceState<Bitmap?>(null, f, i) { value = withContext(Dispatchers.IO) { ChatFiles.pdfPage(f, i, (width * 1.6f).toInt()) } }
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                    page?.let { Image(it.asImageBitmap(), contentDescription = stringResource(R.string.fv_page, i + 1), contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth()) }
                        ?: Box(Modifier.fillMaxWidth().aspectRatio(0.707f))
                }
            }
        }
    }

    /** Momo's one short line inside our own screens (the overlay Momo isn't drawn in the app). */
    private fun momoSays(line: String) {
        android.widget.Toast.makeText(this, line, android.widget.Toast.LENGTH_SHORT).show()
        site.bhavishya.agent.utils.SessionTrace.event("momo_line", "where" to "file_viewer", "text" to line)
    }

    /**
     * Q174/Q179: "This PDF is locked" + password box (Android 15+). Aadhaar: Momo asks the name and birth year once
     * (saved in Mere details) and opens it himself. Older Android: "Open with another app".
     */
    @Composable
    private fun LockedPdf(f: File, onOpened: () -> Unit) {
        val aadhaar = remember(f) { site.bhavishya.agent.files.PdfLock.isAadhaar(f) }
        val details = site.bhavishya.agent.profile.MyDetails
        var password by remember { mutableStateOf("") }
        var name by remember { mutableStateOf(details.get(site.bhavishya.agent.profile.MyDetails.Field.Name)) }
        var year by remember { mutableStateOf(details.get(site.bhavishya.agent.profile.MyDetails.Field.BirthYear)) }
        var wrong by remember { mutableStateOf(false) }
        LaunchedEffect(f) { momoSays(getString(if (aadhaar) R.string.pdf_locked_aadhaar_line else R.string.pdf_locked_line)) }
        fun opened() { momoSays(getString(if (aadhaar) R.string.pdf_aadhaar_opened else R.string.pdf_opened)); onOpened() }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            PhIcon(R.drawable.ph_lock, tint = colors.accent, size = 40.dp)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.pdf_locked_title), color = colors.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (!site.bhavishya.agent.files.PdfLock.canUnlock) {
                Text(stringResource(R.string.pdf_locked_old_android), color = colors.textSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { ChatFiles.openOutside(this@FileViewerActivity, f) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)) {
                    Text(stringResource(R.string.pdf_open_other_app))
                }
                return@Column
            }
            if (aadhaar) {
                Text(stringResource(R.string.pdf_aadhaar_hint), color = colors.textSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(name, { name = it; wrong = false }, label = { Text(stringResource(R.string.me_name)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(year, { year = it.filter { c -> c.isDigit() }.take(4); wrong = false }, label = { Text(stringResource(R.string.me_birth_year)) },
                    singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            } else {
                Text(stringResource(R.string.pdf_locked_body), color = colors.textSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
            }
            OutlinedTextField(password, { password = it; wrong = false },
                label = { Text(stringResource(if (aadhaar) R.string.pdf_password_or else R.string.pdf_password)) }, singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth())
            if (wrong) {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.pdf_wrong_password), color = colors.accent, fontSize = 13.sp)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = {
                if (aadhaar && password.isBlank()) {
                    details.set(site.bhavishya.agent.profile.MyDetails.Field.Name, name)
                    if (details.validYear(year)) details.set(site.bhavishya.agent.profile.MyDetails.Field.BirthYear, year)
                    if (site.bhavishya.agent.files.PdfLock.autoUnlock(f)) opened() else wrong = true
                } else if (site.bhavishya.agent.files.PdfLock.tryPassword(f, password.trim())) opened() else wrong = true
            }, colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(stringResource(R.string.pdf_unlock), fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { ChatFiles.openOutside(this@FileViewerActivity, f) }) {
                Text(stringResource(R.string.pdf_open_other_app), color = colors.textSecondary)
            }
        }
    }

    @Composable
    private fun TextView(f: File) {
        val text by produceState("", f) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = f.bufferedReader().use { r -> CharArray(400_000).let { buf -> String(buf, 0, r.read(buf).coerceAtLeast(0)) } }
                    if (ChatFiles.kindOf(f) == Kind.Json) runCatching {
                        val t = raw.trim()
                        if (t.startsWith("[")) org.json.JSONArray(t).toString(2) else org.json.JSONObject(t).toString(2)
                    }.getOrDefault(raw) else raw
                }.getOrDefault("")
            }
        }
        SelectionContainer {
            Text(
                text,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                fontFamily = if (ChatFiles.kindOf(f) == Kind.Json || f.extension in setOf("js", "kt", "py", "java", "css", "html")) FontFamily.Monospace else FontFamily.Default,
                color = colors.textPrimary,
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            )
        }
    }

    @Composable
    private fun TableView(f: File) {
        val rows by produceState<List<List<String>>>(emptyList(), f) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val sep = if (f.extension.equals("tsv", true)) '\t' else ','
                    f.bufferedReader().useLines { lines -> lines.take(500).map { parseRow(it, sep) }.toList() }
                }.getOrDefault(emptyList())
            }
        }
        val h = rememberScrollState()
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(h).padding(8.dp)) {
            itemsIndexed(rows) { i, row ->
                Row(Modifier.background(if (i == 0) colors.accentSoft else if (i % 2 == 0) colors.surface2 else Color.Transparent)) {
                    row.forEach { cell ->
                        Text(cell, fontSize = 13.sp, fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal, color = colors.textPrimary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(140.dp).padding(horizontal = 8.dp, vertical = 7.dp))
                    }
                }
            }
        }
    }

    /** A CSV line with quotes ("a, b" stays one cell). */
    private fun parseRow(line: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == sep && !quoted -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    /** "Send with Momo": back to the chat with this file attached and the box ready to type who. */
    private fun sendWithMomo(f: File) {
        startActivity(Intent(this, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java)
            .putStringArrayListExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_ATTACH, arrayListOf(f.absolutePath))
            .putExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_PREFILL, getString(R.string.fv_send_prefill))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        finish()
    }

    private fun goToChat(chatId: String) {
        startActivity(Intent(this, site.bhavishya.agent.ui.chat.ComposeChatActivity::class.java)
            .putExtra(site.bhavishya.agent.ui.chat.ComposeChatActivity.EXTRA_CONVERSATION, chatId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        finish()
    }
}
