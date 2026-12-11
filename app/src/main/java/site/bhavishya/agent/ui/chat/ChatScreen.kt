// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.ui.chat

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import site.bhavishya.agent.ui.theme.Chrome
import site.bhavishya.agent.ui.theme.RoundIconButton
import site.bhavishya.agent.ui.theme.PhIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import site.bhavishya.agent.R
import site.bhavishya.agent.agent.ResponseStyle
import site.bhavishya.agent.ui.theme.Luxe
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.ui.theme.LuxeGoldButton
import site.bhavishya.agent.ui.theme.innerTopHighlight
import site.bhavishya.agent.agent.skill.Skill
import site.bhavishya.agent.agent.skill.SkillCategory
import site.bhavishya.agent.agent.skill.SkillRegistry
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import site.bhavishya.agent.utils.XLog
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bhavishya Chat Screen — Jetpack Compose
 * Inspired by WhatsApp/Telegram/Slack dark theme
 */

// ======================== THEME COLORS ========================

data class BhavishyaColors(
    val background: Color,
    val surface: Color,
    val userBubble: Color,
    val userText: Color,
    val aiBubble: Color,
    val aiBubbleBorder: Color,
    val aiText: Color,
    val avatar: Color,
    val accent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val divider: Color,
    val inputBorder: Color,
    // Momo redesign (v0.8). Defaults = Noir so older call sites keep compiling.
    val surface2: Color = Color(0xFF231C11),
    val accentSoft: Color = Color(0xFF2A2112),
    val accent2: Color = Color(0xFF221B10),
    val accent2Ink: Color = Color(0xFFE2AD5E),
    val headerTop: Color = Color(0xFF1A140C),
    val onAccent: Color = Color(0xFF15110A),
    val isDark: Boolean = true,
)

/** Default palette = Bhavishya Noir (logo gold on warm black). Kept under the old name. */
val AbyssDark = BhavishyaColors(
    background = Color(0xFF0B0906),
    surface = Color(0xFF14100A),
    userBubble = Color(0xFFE2AD5E),
    userText = Color(0xFF15110A),
    aiBubble = Color(0xFF1A150D),
    aiBubbleBorder = Color(0xFF2C2416),
    aiText = Color(0xFFEDE6D3),
    avatar = Color(0xFFE2AD5E),
    accent = Color(0xFFE2AD5E),
    textPrimary = Color(0xFFF4F0E4),
    textSecondary = Color(0xFFB5AA90),
    textTertiary = Color(0xFF7D725C),
    divider = Color(0xFF201A10),
    inputBorder = Color(0xFF2C2416),
)

private fun Modifier.dismissKeyboardOnBackgroundTap(onDismissKeyboard: () -> Unit): Modifier =
    pointerInput(onDismissKeyboard) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val up = waitForUpOrCancellation()
            if (up != null) {
                onDismissKeyboard()
            }
        }
    }

// ======================== MAIN SCREEN ========================

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    modelStatus: String,
    needsPermission: Boolean,
    isAwaitingReply: Boolean,
    isTaskRunning: Boolean,
    isDownloading: Boolean = false,
    downloadProgress: Int = 0,
    isLocalModel: Boolean = true,
    sessionTokens: Int = 0,
    sessionCost: Double = 0.0,
    onSendChat: (String) -> Unit,
    onSendTask: (String, ResponseStyle) -> Unit,
    onStartMonitor: (MonitorTargetSpec) -> Unit = {},
    onSendDirectMessage: (contact: String, app: String, message: String) -> Unit = { _, _, _ -> },
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModels: () -> Unit,
    onFixPermissions: () -> Unit,
    onAttach: (() -> Unit)? = null,
    conversations: List<ChatHistoryManager.ConversationSummary>,
    currentConversationId: String? = null,
    onSelectConversation: (ChatHistoryManager.ConversationSummary) -> Unit,
    onDeleteConversation: (ChatHistoryManager.ConversationSummary) -> Unit = {},
    onRenameConversation: (ChatHistoryManager.ConversationSummary, String) -> Unit = { _, _ -> },
    activeTasks: List<String> = emptyList(),
    onStopTask: (String) -> Unit = {},
    onStopAllTasks: () -> Unit = {},
    inputEnabled: Boolean = true,
    onModelSwitch: (modelId: String, displayName: String) -> Unit = { _, _ -> },
    userPictureUrl: String? = null,
    userName: String? = null,
    /** Today's AI usage 0–100 (null = unknown yet). */
    usagePercent: Int? = null,
    onOpenUsage: () -> Unit = {},
    notchOn: Boolean = true,
    onTurnOnNotch: () -> Unit = {},
    onPickTheme: (String) -> Unit = {},
    /** Momo's menu asked for the auto-reply picker. */
    openAutoReply: Boolean = false,
    onAutoReplyOpened: () -> Unit = {},
    /** Sidebar → Files: its own page (Q142/Q156). */
    onOpenFiles: () -> Unit = {},
    /** Sidebar → Skills: its own page. */
    onOpenSkills: () -> Unit = {},
    /** Files arriving from outside (shared in, Files → Send with Momo); taken once. */
    incoming: ComposeChatActivity.Incoming? = null,
    onIncomingTaken: () -> Unit = {},
    colors: BhavishyaColors = AbyssDark,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val dismissKeyboard = {
        keyboardController?.hide()
        focusManager.clearFocus()
    }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var prefillText by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<String?>(null) }
    var showMonitorSheet by remember { mutableStateOf(false) }
    LaunchedEffect(openAutoReply) {
        if (openAutoReply) {
            showMonitorSheet = true
            onAutoReplyOpened()
        }
    }
    var showSendSheet by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(initialPage = 0) { HomeTab.entries.size }
    val listState = rememberLazyListState()
    val name = MomoType.mascotName() // re-read: it can be renamed in Settings
    val goTo: (HomeTab) -> Unit = { tab -> scope.launch { pagerState.animateScrollToPage(tab.ordinal, animationSpec = Chrome.motion()) } }
    val imeVisible = WindowInsets.isImeVisible
    // Momo lives on a stage over the whole screen; his seat is in the header tag (Q118/Q119).
    val brain = site.bhavishya.agent.ui.momo.rememberMomoBrain()
    var seat by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var floorTop by remember { mutableStateOf<Float?>(null) }
    val density = androidx.compose.ui.platform.LocalDensity.current

    // ---- Sidebar that pushes the chat aside as a rounded card (Q110, Q116)
    val drawerWidth = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.82f).dp.coerceAtMost(360.dp)
    val drawerPx = with(density) { drawerWidth.toPx() }
    val drawer = remember { Animatable(0f) }
    val drawerOpen = drawer.targetValue > 0.5f
    fun openDrawer() { dismissKeyboard(); scope.launch { drawer.animateTo(1f, Chrome.motion()) } }
    fun closeDrawer() { scope.launch { drawer.animateTo(0f, Chrome.motion()) } }

    val latestStep = if (isTaskRunning) messages.lastOrNull { it.role == ChatMessage.Role.SYSTEM && !TaskStats.isStats(it.content) }?.content else null

    // Momo reacts: a happy hop when a task finishes, a worried shake when it fails,
    // and he watches the keyboard while you type.
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var userTyping by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf<MomoMood?>(null) }
    var wasRunning by remember { mutableStateOf(isTaskRunning) }
    var stoppedNote by remember { mutableStateOf(false) }
    val stopAll: () -> Unit = {
        stoppedNote = true
        onStopAllTasks()
        scope.launch { kotlinx.coroutines.delay(2600); stoppedNote = false }
    }
    LaunchedEffect(isTaskRunning) {
        val ended = wasRunning && !isTaskRunning
        wasRunning = isTaskRunning
        if (isTaskRunning) flash = null
        if (ended && !stoppedNote) {
            val last = messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }?.content.orEmpty()
            val failed = last.startsWith("Error", ignoreCase = true) || last.startsWith("Blocked", ignoreCase = true)
            flash = if (failed) MomoMood.Error else MomoMood.Done
            if (!failed) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            kotlinx.coroutines.delay(2800)
            flash = null
        }
    }
    LaunchedEffect(isAwaitingReply, isTaskRunning) {
        brain.waitingSince = if (isAwaitingReply && !isTaskRunning) System.currentTimeMillis() else null
        if (!isTaskRunning) brain.stepSince = null
    }
    LaunchedEffect(latestStep, isTaskRunning) {
        if (isTaskRunning) {
            if (brain.heat > 0) brain.phew()
            brain.stepSince = System.currentTimeMillis()
        }
    }
    LaunchedEffect(flash) {
        when (flash) {
            MomoMood.Done -> brain.celebrate()
            MomoMood.Error -> brain.event(site.bhavishya.agent.ui.momo.MomoEvent.Error)
            else -> Unit
        }
    }
    val momoMood = when {
        isTaskRunning -> MomoMood.Working
        isAwaitingReply -> MomoMood.Thinking
        flash != null -> flash!!
        userTyping -> MomoMood.Reading
        else -> MomoMood.Idle
    }
    // The tag shows a line only when there is something to say; at rest it is just Momo and his name.
    val hot = brain.heat
    val status: String? = when {
        isLocalModel -> stringResource(R.string.status_pick_model)
        (isTaskRunning || isAwaitingReply) && hot >= 3 -> stringResource(R.string.status_hot)
        (isTaskRunning || isAwaitingReply) && hot == 2 -> stringResource(R.string.status_slow)
        isTaskRunning -> latestStep?.lineSequence()?.firstOrNull()?.take(40) ?: stringResource(R.string.status_working)
        isAwaitingReply -> stringResource(R.string.status_thinking)
        stoppedNote -> stringResource(R.string.status_stopped)
        flash == MomoMood.Done -> stringResource(R.string.status_done)
        flash == MomoMood.Error -> stringResource(R.string.status_error)
        else -> null
    }
    val rows = remember(messages, isTaskRunning) { buildChatRows(messages, isTaskRunning) }
    val hasChat = messages.any { it.role == ChatMessage.Role.USER || it.role == ChatMessage.Role.ASSISTANT }

    // ---- This chat: title, pin, find, rename, delete, share (Q111)
    val currentConv = conversations.firstOrNull { it.id == currentConversationId }
    var pinVersion by remember { mutableIntStateOf(0) }
    val pins = remember(pinVersion, conversations) { ChatPins.all() }
    var renameOpen by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var deleteOpen by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findAt by remember { mutableIntStateOf(0) }
    val matches = remember(rows, findQuery) {
        if (findQuery.isBlank()) emptyList() else rows.mapIndexedNotNull { i, r ->
            (r as? MsgRow)?.takeIf { it.msg.content.contains(findQuery.trim(), ignoreCase = true) }?.let { i }
        }
    }
    LaunchedEffect(matches, findAt) {
        if (matches.isNotEmpty()) listState.animateScrollToItem(matches[findAt.coerceIn(0, matches.lastIndex)])
    }
    val isPremium = remember(hasChat) { runCatching { site.bhavishya.agent.subscription.PremiumManager.isPremium() }.getOrDefault(true) }

    // ---- Files and 📎 (any file, or a whole folder — Q145/Q149)
    LaunchedEffect(currentConversationId) { ChatFiles.currentChatId = currentConversationId }
    val attachments = remember { mutableStateListOf<java.io.File>() }
    // Q204: something attached → Momo leans in ("Kya hai ye?").
    var attachSeen by remember { mutableIntStateOf(0) }
    LaunchedEffect(attachments.size) {
        if (attachments.size > attachSeen) brain.event(site.bhavishya.agent.ui.momo.MomoEvent.Attached)
        attachSeen = attachments.size
    }
    var browsing by remember { mutableStateOf<site.bhavishya.agent.files.FileInspector.Report?>(null) }
    var attachMenu by remember { mutableStateOf(false) }
    var askWhat by remember { mutableStateOf(false) }
    val pickFiles = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { uris.take(10).mapNotNull { ChatFiles.import(context, it) } }
            if (got.isEmpty()) Toast.makeText(context, R.string.files_import_fail, Toast.LENGTH_SHORT).show()
            attachments.addAll(got.filter { it !in attachments })
        }
    }
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            Toast.makeText(context, R.string.share_in_copying, Toast.LENGTH_SHORT).show()
            val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ChatFiles.importFolder(context, uri) }
            if (f != null) attachments.add(f) else Toast.makeText(context, R.string.files_import_fail, Toast.LENGTH_SHORT).show()
        }
    }
    val attach: () -> Unit = { attachMenu = true }
    val sendWithAttachment: (String, ResponseStyle) -> Unit = { text, style ->
        val tags = attachments.joinToString("\n") { ChatFiles.tag(it) }
        onSendTask(if (tags.isNotEmpty()) tags + "\n" + text else text, style)
        attachments.clear()
        askWhat = false
    }
    // Shared in from another app / Files → "Send with Momo" / "Explain" (Q162)
    LaunchedEffect(incoming) {
        val inc = incoming ?: return@LaunchedEffect
        onIncomingTaken()
        goTo(HomeTab.Baat)
        inc.paths.map { java.io.File(it) }.filter { it.exists() && it !in attachments }.forEach { attachments.add(it) }
        if (inc.sendText.isNotBlank()) { sendWithAttachment(inc.sendText, ResponseStyle.TEXT); return@LaunchedEffect }
        if (inc.prefill.isNotBlank()) prefillText = inc.prefill
        if (inc.askWhat && inc.paths.isNotEmpty()) {
            askWhat = true
            brain.speak(context.getString(R.string.share_in_ask), 4_000L)
        }
    }

    // ---- Above the input: Momo's question (Q113) or "anything else?" (Q117)
    val question by site.bhavishya.agent.floating.FloatingCircleManager.question.collectAsState()
    // Q204: a money question (the pay-confirm card) → Momo holds up his shield.
    LaunchedEffect(question) {
        val q = question ?: return@LaunchedEffect
        val money = Regex("₹|\\bpay\\b|payment|cash on delivery|भुगतान|पैसे|paise", RegexOption.IGNORE_CASE)
        if (money.containsMatchIn(q.text) || q.options.any { money.containsMatchIn(it) }) {
            site.bhavishya.agent.ui.momo.MomoEvents.emit(site.bhavishya.agent.ui.momo.MomoEvent.MoneyAsked)
        }
    }
    var speakRequest by remember { mutableIntStateOf(0) }
    var focusRequest by remember { mutableIntStateOf(0) }
    var reopened by remember { mutableStateOf(false) }
    var showAnythingElse by remember { mutableStateOf(false) }
    LaunchedEffect(reopened, currentConversationId) {
        if (reopened && hasChat && !isTaskRunning) {
            showAnythingElse = true
            kotlinx.coroutines.delay(6_000)
            showAnythingElse = false
        }
        reopened = false
    }
    LaunchedEffect(userTyping, isTaskRunning) { if (userTyping || isTaskRunning) showAnythingElse = false }
    // Q125: "Hey Bhavishya" inside the app opens this mic.
    val wakeMic by site.bhavishya.agent.floating.FloatingCircleManager.chatMic.collectAsState()
    LaunchedEffect(wakeMic) {
        if (wakeMic) {
            site.bhavishya.agent.floating.FloatingCircleManager.consumeChatMic()
            goTo(HomeTab.Baat)
            speakRequest++
        }
    }

    // Q205: a new version → once, Momo points at the sidebar's "What's new" card himself.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(6_500)
        val rel = site.bhavishya.agent.ui.momo.WhatsNew.current(context)
        if (rel != null && site.bhavishya.agent.ui.momo.WhatsNew.momoShouldPoint() && !isTaskRunning) {
            brain.speak(context.getString(R.string.momo_whatsnew_point, rel.version), 4_500L)
            site.bhavishya.agent.ui.momo.WhatsNew.momoPointed()
        }
    }
    // Q205/Q206: in an empty, quiet chat he stretches now and then (not in Calm).
    LaunchedEffect(hasChat, isTaskRunning) {
        while (!hasChat && !isTaskRunning) {
            kotlinx.coroutines.delay(45_000L + (0..45_000).random())
            if (!site.bhavishya.agent.ui.momo.MomoEvents.calm) brain.stretch()
        }
    }

    // Momo as a guide: one help line the first time the chat opens (Q101).
    LaunchedEffect(Unit) {
        if (ScreenGuide.firstTime("chat")) {
            kotlinx.coroutines.delay(1_800)
            brain.speak(context.getString(R.string.guide_chat), 4_500L)
        }
    }

    // Momo walks over with ideas only when the chat is calm.
    brain.canSuggest = pagerState.currentPage == 0 && !drawerOpen && !showMonitorSheet && !showSendSheet &&
        !imeVisible && !userTyping && !isTaskRunning && !isAwaitingReply && !isDownloading && prefillText.isEmpty() &&
        question == null && !showAnythingElse
    brain.ideasSource = { site.bhavishya.agent.ui.momo.MomoIdeas.suggest(context, activeTasks.size) }

    // Back: close find, then the sidebar, then return to the chat from Kaam, then leave.
    androidx.activity.compose.BackHandler(enabled = finding) { finding = false; findQuery = "" }
    androidx.activity.compose.BackHandler(enabled = !finding && drawerOpen) { closeDrawer() }
    androidx.activity.compose.BackHandler(enabled = !finding && !drawerOpen && pagerState.currentPage != 0) { goTo(HomeTab.Baat) }

    val retry: (ChatMessage) -> Unit = { reply ->
        val idx = messages.indexOf(reply)
        val ask = (if (idx >= 0) messages.subList(0, idx) else messages).lastOrNull { it.role == ChatMessage.Role.USER }?.content
        if (ask != null && !isTaskRunning) onSendTask(ask, ResponseStyle.TEXT)
    }
    val autoReplyOn = remember(drawerOpen, activeTasks) {
        runCatching {
            val arm = site.bhavishya.agent.service.AutoReplyManager.getInstance()
            arm.isEnabled && arm.monitoredTargets.isNotEmpty()
        }.getOrDefault(false)
    }

    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.merge(
            androidx.compose.ui.text.TextStyle(fontFamily = MomoType.Body)
        )
    ) {
    Box(Modifier.fillMaxSize().background(colors.background)) {
        // The sidebar, under the chat
        MoSidebar(
            conversations = conversations,
            currentId = currentConversationId,
            pinned = pins,
            onNewChat = { closeDrawer(); goTo(HomeTab.Baat); onNewChat() },
            onSelectConversation = {
                closeDrawer(); goTo(HomeTab.Baat)
                ChatSeen.mark(it.id)
                onSelectConversation(it)
                reopened = true
            },
            onDeleteConversation = onDeleteConversation,
            onRenameConversation = onRenameConversation,
            onTogglePin = { ChatPins.toggle(it.id); pinVersion++ },
            kaamCount = activeTasks.size + (if (isTaskRunning) 1 else 0),
            onOpenKaam = { closeDrawer(); goTo(HomeTab.Kaam) },
            autoReplyOn = autoReplyOn,
            onOpenAutoReply = { closeDrawer(); showMonitorSheet = true },
            onOpenFiles = { closeDrawer(); onOpenFiles() },
            onOpenSkills = { closeDrawer(); onOpenSkills() },
            userName = userName,
            userPictureUrl = userPictureUrl,
            usagePercent = usagePercent,
            onOpenSettings = { closeDrawer(); onOpenSettings() },
            colors = colors,
            modifier = Modifier.width(drawerWidth),
            isTaskRunning = isTaskRunning,
            visible = drawerOpen,
            onLeave = { closeDrawer() },
        )

        // The chat itself: slides right and becomes a rounded card while the sidebar is open.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = drawer.value
                    translationX = p * drawerPx
                    val s = 1f - 0.06f * p
                    scaleX = s
                    scaleY = s
                    shape = RoundedCornerShape(28.dp * p)
                    clip = p > 0f
                    shadowElevation = 18f * p
                }
                .background(colors.background),
        ) {
        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0),
            snackbarHost = {
                SnackbarHost(snackbar) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = colors.textPrimary,
                        contentColor = colors.background,
                        actionColor = colors.accentSoft,
                        shape = RoundedCornerShape(16.dp),
                    )
                }
            },
            topBar = {
                if (finding) {
                    FindBar(
                        query = findQuery,
                        onQuery = { findQuery = it; findAt = 0 },
                        position = if (findQuery.isBlank()) "" else if (matches.isEmpty()) "0" else "${findAt + 1}/${matches.size}",
                        onPrev = { if (matches.isNotEmpty()) findAt = (findAt - 1 + matches.size) % matches.size },
                        onNext = { if (matches.isNotEmpty()) findAt = (findAt + 1) % matches.size },
                        onClose = { finding = false; findQuery = "" },
                        colors = colors,
                    )
                } else {
                    // Q118: the old header — ☰, Momo's seat in the hanging tag, ⋯ and your photo.
                    MoHeader(
                        name = name,
                        status = status,
                        statusHot = brain.heat >= 3,
                        onTagClick = if (isTaskRunning || activeTasks.isNotEmpty()) ({ goTo(HomeTab.Kaam) }) else null,
                        onMenu = { openDrawer() },
                        userPictureUrl = userPictureUrl,
                        userName = userName,
                        usagePercent = usagePercent,
                        onOpenYou = { dismissKeyboard(); onOpenSettings() },
                        onSeat = { seat = it },
                        colors = colors,
                        seatEmpty = !brain.isAtHome,
                        onCallBack = { if (brain.idea != null) brain.endIdea(false) else brain.hopHome() },
                    ) {
                        // Q201: the ⋯ menu moved into the "+" sheet next to the message box.
                        Spacer(Modifier.width(8.dp))
                    }
                }
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                if (isDownloading) {
                    DownloadOverlay(progress = downloadProgress, colors = colors)
                } else {
                    // Q118: swipe between Baat and Kaam again, like before.
                    androidx.compose.foundation.pager.HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        userScrollEnabled = !drawerOpen && !finding,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        when (HomeTab.entries[page]) {
                            HomeTab.Baat -> Column(Modifier.fillMaxSize().imePadding()) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .dismissKeyboardOnBackgroundTap(dismissKeyboard)
                                ) {
                                    if (!hasChat && rows.none { it is StepsRow }) {
                                        BaatEmpty(name, userName, colors = colors, onSuggestion = { prefillText = it })
                                    } else {
                                        MoMessageList(
                                            rows = rows,
                                            lastContentLength = messages.lastOrNull()?.content?.length ?: 0,
                                            listState = listState,
                                            colors = colors,
                                            onReply = { replyTo = it },
                                            onEdit = { prefillText = it },
                                            onBackgroundTap = dismissKeyboard,
                                            onRetry = retry,
                                            highlight = if (finding) findQuery.trim() else "",
                                        )
                                    }
                                }
                                val q = question
                                AnimatedVisibility(visible = q != null, enter = expandVertically(Chrome.motion()) + fadeIn(), exit = shrinkVertically(Chrome.motion()) + fadeOut()) {
                                    if (q != null) QuestionCard(
                                        question = q.text,
                                        options = q.options,
                                        colors = colors,
                                        onAnswer = { site.bhavishya.agent.floating.FloatingCircleManager.answerFromApp(it) },
                                        onSpeak = { speakRequest++ },
                                    )
                                }
                                AnimatedVisibility(visible = attachments.isNotEmpty(), enter = expandVertically(Chrome.motion()) + fadeIn(), exit = shrinkVertically(Chrome.motion()) + fadeOut()) {
                                    AttachmentTray(
                                        files = attachments.toList(),
                                        colors = colors,
                                        question = if (askWhat) stringResource(R.string.share_in_ask) else null,
                                        onRemove = { attachments.remove(it); if (attachments.isEmpty()) askWhat = false },
                                        actions = remember {
                                            FileActions(
                                                onSend = { prefillText = context.getString(R.string.fv_send_prefill) },
                                                onExplain = { sendWithAttachment(context.getString(R.string.files_explain_prefill), ResponseStyle.TEXT) },
                                                onBrowse = { browsing = it },
                                            )
                                        },
                                    )
                                }
                                AnimatedVisibility(visible = showAnythingElse && q == null, enter = fadeIn(Chrome.motion()) + expandVertically(Chrome.motion()), exit = fadeOut() + shrinkVertically()) {
                                    AnythingElseCard(
                                        colors = colors,
                                        onNewTask = { showAnythingElse = false; focusRequest++ },
                                        onBye = {
                                            showAnythingElse = false
                                            brain.speak(context.getString(R.string.momo_bye_line))
                                        },
                                        onSpeak = { showAnythingElse = false; speakRequest++ },
                                    )
                                }
                                Box(Modifier.onGloballyPositioned { floorTop = it.positionInRoot().y }) {
                                MoComposer(
                                    name = name,
                                    isTaskRunning = isTaskRunning,
                                    isAwaitingReply = isAwaitingReply,
                                    enabled = inputEnabled && !isLocalModel,
                                    replyTo = replyTo,
                                    onClearReply = { replyTo = null },
                                    prefillText = prefillText,
                                    onPrefillConsumed = { prefillText = "" },
                                    onSend = sendWithAttachment,
                                    onStop = stopAll,
                                    onAttach = attach,
                                    onTypingChange = { userTyping = it },
                                    colors = colors,
                                    speakRequest = speakRequest,
                                    focusRequest = focusRequest,
                                    onSpoken = if (question != null) ({ spoken -> site.bhavishya.agent.floating.FloatingCircleManager.answerFromApp(spoken) }) else null,
                                )
                                }
                            }
                            HomeTab.Kaam -> KaamTab(
                                isTaskRunning = isTaskRunning,
                                currentTaskText = messages.lastOrNull { it.role == ChatMessage.Role.USER }?.content,
                                latestStep = latestStep,
                                monitors = activeTasks,
                                onStopTask = onStopTask,
                                onStopAll = stopAll,
                                onAddAutoReply = { showMonitorSheet = true },
                                onOpenChat = { goTo(HomeTab.Baat) },
                                snackbar = snackbar,
                                colors = colors,
                                onNewTask = { goTo(HomeTab.Baat); focusRequest++ },
                                onTry = { goTo(HomeTab.Baat); prefillText = it },
                            )
                        }
                    }
                }
            }
        }
        if (!isDownloading) {
            site.bhavishya.agent.ui.momo.MomoStage(
                brain = brain,
                mood = momoMood,
                homeInRoot = seat,
                floorInRoot = if (pagerState.currentPage == 0) floorTop else null,
                colors = colors,
                onIdea = { idea ->
                    when {
                        idea.prefill != null -> { goTo(HomeTab.Baat); prefillText = idea.prefill }
                        idea.action == "autoreply" -> showMonitorSheet = true
                        idea.action == "daily" -> goTo(HomeTab.Kaam)
                        idea.action == "notch" -> onTurnOnNotch()
                        idea.action == "hey" -> site.bhavishya.agent.wakeword.HeyBhavishyaActivity.start(context)
                        idea.action == "shake" -> site.bhavishya.agent.shake.ShakeSettingsActivity.start(context)
                    }
                },
            )
        }
        // Left-edge swipe opens the sidebar (the pager no longer swipes).
        if (!drawerOpen) Box(
            Modifier
                .fillMaxHeight()
                .width(18.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scope.launch { drawer.animateTo(if (drawer.value > 0.35f) 1f else 0f, Chrome.motion()) } },
                        onDragCancel = { scope.launch { drawer.animateTo(0f, Chrome.motion()) } },
                    ) { change, dx ->
                        change.consume()
                        scope.launch { drawer.snapTo((drawer.value + dx / drawerPx).coerceIn(0f, 1f)) }
                    }
                },
        )
        // While open, the chat card is a dim scrim: tap or swipe it back.
        if (drawer.value > 0f) Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.18f * drawer.value))
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scope.launch { drawer.animateTo(if (drawer.value > 0.65f) 1f else 0f, Chrome.motion()) } },
                    ) { change, dx ->
                        change.consume()
                        scope.launch { drawer.snapTo((drawer.value + dx / drawerPx).coerceIn(0f, 1f)) }
                    }
                }
                .pointerInput(Unit) { detectTapGestures { closeDrawer() } },
        )
        }
    }
    }

    if (renameOpen && currentConv != null) {
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.common_rename), color = colors.textPrimary) },
            text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) onRenameConversation(currentConv, renameText.trim())
                    renameOpen = false
                }) { Text(stringResource(R.string.common_save), color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { renameOpen = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
    if (deleteOpen && currentConv != null) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.chat_delete_q), color = colors.textPrimary) },
            text = { Text(chatTitle(currentConv.title), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    deleteOpen = false
                    onDeleteConversation(currentConv)
                    onNewChat()
                }) { Text(stringResource(R.string.common_delete), color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
            },
            dismissButton = { TextButton(onClick = { deleteOpen = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }

    browsing?.let { r -> FolderSheet(r, colors) { browsing = null } }
    // Q201: "+" next to the message box — Jodo (attach), Momo se karwao (starters), Yeh chat (the old ⋯ menu).
    if (attachMenu) {
        val starter: (Int) -> Unit = { id ->
            attachMenu = false
            prefillText = context.getString(id)
            focusRequest++
        }
        ModalBottomSheet(onDismissRequest = { attachMenu = false }, containerColor = colors.background) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlusLabel(stringResource(R.string.plus_attach), colors)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PlusTile(R.drawable.ph_files, stringResource(R.string.plus_photo_file), colors, Modifier.weight(1f)) {
                        attachMenu = false; runCatching { pickFiles.launch(arrayOf("*/*")) }
                    }
                    PlusTile(R.drawable.ph_camera, stringResource(R.string.plus_camera), colors, Modifier.weight(1f)) {
                        attachMenu = false
                        scope.launch {
                            val shot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                site.bhavishya.agent.ui.camera.PhotoActivity.capture({ context.startActivity(it) }, context, front = false)
                            }
                            shot.path?.let { java.io.File(it) }?.takeIf { it.exists() && it !in attachments }?.let { attachments.add(it) }
                        }
                    }
                    PlusTile(R.drawable.ph_folder_open, stringResource(R.string.attach_folder), colors, Modifier.weight(1f)) {
                        attachMenu = false; runCatching { pickFolder.launch(null) }
                    }
                }
                PlusLabel(stringResource(R.string.plus_momo_do), colors)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PlusTile(R.drawable.ph_camera, stringResource(R.string.plus_take_photo), colors, Modifier.weight(1f)) { starter(R.string.plus_starter_photo) }
                    PlusTile(R.drawable.ph_music_notes, stringResource(R.string.plus_play_music), colors, Modifier.weight(1f)) { starter(R.string.plus_starter_music) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PlusTile(R.drawable.ph_chat_teardrop_dots, stringResource(R.string.drawer_auto_reply), colors, Modifier.weight(1f)) { starter(R.string.plus_starter_autoreply) }
                    PlusTile(R.drawable.ph_folder_simple, stringResource(R.string.drawer_files), colors, Modifier.weight(1f)) {
                        attachMenu = false; onOpenFiles()
                    }
                }
                if (hasChat) {
                    PlusLabel(stringResource(R.string.plus_this_chat), colors)
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.aiBubble)) {
                        PlusRow(R.drawable.ph_magnifying_glass, stringResource(R.string.plus_find), colors.textPrimary) {
                            attachMenu = false; finding = true; findQuery = ""
                        }
                        PlusRow(R.drawable.ph_pencil_simple, stringResource(R.string.common_rename), colors.textPrimary) {
                            attachMenu = false; currentConv?.let { renameText = cleanChatTitle(it.title); renameOpen = true }
                        }
                        val isPinned = ChatPins.isPinned(currentConversationId) && pinVersion >= 0
                        PlusRow(if (isPinned) R.drawable.ph_push_pin_fill else R.drawable.ph_push_pin,
                            stringResource(if (isPinned) R.string.chat_unpin else R.string.chat_pin), colors.textPrimary) {
                            attachMenu = false; currentConversationId?.let { ChatPins.toggle(it); pinVersion++ }
                        }
                        PlusRow(R.drawable.ph_share_network, stringResource(R.string.plus_share), colors.textPrimary) {
                            attachMenu = false; shareText(context, chatTranscript(messages, name))
                        }
                        PlusRow(R.drawable.ph_trash, stringResource(R.string.common_delete), site.bhavishya.agent.ui.theme.Chrome.Danger) {
                            attachMenu = false; deleteOpen = true
                        }
                    }
                }
            }
        }
    }

    // Auto-reply setup sheet (from Kaam, the sidebar and Momo's ideas)
    if (showMonitorSheet) {
        AutoReplySheet(
            onDismiss = { showMonitorSheet = false },
            onStart = { target ->
                showMonitorSheet = false
                onStartMonitor(target)
            },
            colors = colors,
        )
    }

    // Send-a-message sheet (from Ideas)
    if (showSendSheet) {
        SendMessageSheet(
            onDismiss = { showSendSheet = false },
            onSend = { contact, app, message ->
                showSendSheet = false
                onSendDirectMessage(contact, app, message)
            },
            colors = colors,
        )
    }
}

/** The whole chat as plain text, for "Share" in the ⋯ menu. */
internal fun chatTranscript(messages: List<ChatMessage>, momoName: String): String = buildString {
    messages.forEach { m ->
        when (m.role) {
            ChatMessage.Role.USER -> append("You: ").append(m.content.trim()).append("\n\n")
            ChatMessage.Role.ASSISTANT -> if (m.content != "...") append("$momoName: ").append(copyableText(m.content)).append("\n\n")
            else -> Unit
        }
    }
}.trim()

// ======================== HOME TABS ========================

enum class HomeTab(val label: String) { Baat("Baat"), Kaam("Kaam") }

// Conversation UI lives in MomoChatUi.kt; the shared helpers below are used there.

// ======================== CLIPBOARD / SHARE ========================

internal fun copyToClipboard(context: android.content.Context, text: String, label: String = "Bhavishya") {
    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
    cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    // Android 13+ shows its own clipboard confirmation; avoid a double toast.
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, context.getString(R.string.common_copied), Toast.LENGTH_SHORT).show()
    }
}

internal fun shareText(context: android.content.Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.common_no_share_app), Toast.LENGTH_SHORT).show()
    }
}

/** Plain text for clipboard/share: markdown symbols stripped, code kept verbatim. */
internal fun copyableText(source: String): String =
    site.bhavishya.agent.utils.MarkdownLite.plain(source).trim()

/** Icon button that flips to a check mark for ~1.5s after copying. */
@Composable
internal fun CopyActionButton(
    text: () -> String,
    colors: BhavishyaColors,
    label: String = stringResource(R.string.common_copy),
    showLabel: Boolean = false,
) {
    val context = LocalContext.current
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { kotlinx.coroutines.delay(1500); copied = false }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                copyToClipboard(context, text())
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                copied = true
            }
            .padding(horizontal = 7.dp, vertical = 6.dp),
    ) {
        Icon(
            if (copied) Icons.Filled.Check else Icons.Outlined.ContentCopy,
            contentDescription = if (copied) stringResource(R.string.common_copied) else label,
            tint = if (copied) colors.accent else colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
        if (showLabel) {
            Spacer(Modifier.width(5.dp))
            Text(
                if (copied) stringResource(R.string.common_copied) else label,
                fontSize = 12.sp,
                color = if (copied) colors.accent else colors.textSecondary,
            )
        }
    }
}

@Composable
internal fun SmallActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    colors: BhavishyaColors,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = description, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
    }
}

// ======================== MARKDOWN / CODE ========================

@Composable
internal fun CodeBlockCard(language: String, code: String, colors: BhavishyaColors) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.background)
            .border(1.dp, colors.aiBubbleBorder, shape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.aiBubble)
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        ) {
            Text(
                language.ifBlank { "code" },
                fontSize = 12.sp,
                color = colors.textTertiary,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                modifier = Modifier.weight(1f),
            )
            CopyActionButton(text = { code }, colors = colors, label = stringResource(R.string.code_copy), showLabel = true)
        }
        Text(
            text = code,
            color = colors.aiText,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            softWrap = false,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

internal sealed interface MdBlock {
    data class Prose(val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
}

/** Splits a reply into prose and ``` fenced code blocks (unclosed fence = code, for streaming). */
internal fun splitMarkdownBlocks(source: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val prose = StringBuilder()
    val code = StringBuilder()
    var lang = ""
    var inCode = false
    fun flushProse() {
        val t = prose.toString().trim('\n')
        if (t.isNotBlank()) out.add(MdBlock.Prose(t))
        prose.clear()
    }
    for (line in source.lines()) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushProse()
                lang = trimmed.removePrefix("```").trim()
                inCode = true
            } else {
                out.add(MdBlock.Code(lang, code.toString().trimEnd('\n')))
                code.clear()
                inCode = false
            }
            continue
        }
        if (inCode) code.append(line).append('\n') else prose.append(line).append('\n')
    }
    if (inCode) out.add(MdBlock.Code(lang, code.toString().trimEnd('\n')))
    flushProse()
    if (out.isEmpty()) out.add(MdBlock.Prose(source))
    return out
}

internal fun markdownText(source: String): androidx.compose.ui.text.AnnotatedString {
    val parsed = site.bhavishya.agent.utils.MarkdownLite.parse(source)
    val builder = androidx.compose.ui.text.AnnotatedString.Builder(parsed.text)
    parsed.spans.forEach {
        val style = when (it.style) {
            site.bhavishya.agent.utils.MarkdownLite.Style.BOLD ->
                androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold)
            site.bhavishya.agent.utils.MarkdownLite.Style.ITALIC ->
                androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            site.bhavishya.agent.utils.MarkdownLite.Style.CODE ->
                androidx.compose.ui.text.SpanStyle(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontSize = 13.5.sp,
                    background = Color(0x22E2AD5E),
                )
        }
        builder.addStyle(style, it.start, it.end)
    }
    return builder.toAnnotatedString()
}

internal fun formatBubbleTimestamp(timestamp: Long): String {
    val pattern = if (DateUtils.isToday(timestamp)) "h:mm a" else "MMM d, h:mm a"
    return SimpleDateFormat(pattern, site.bhavishya.agent.ui.momo.MomoLocale.dateLocale()).format(Date(timestamp))
}

@Composable
internal fun TypingIndicator(color: Color, modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "typing")
    val dots = listOf(0, 1, 2)

    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        dots.forEach { index ->
            val alpha by infiniteTransition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(600, delayMillis = index * 200),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot$index",
            )
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = alpha)),
            )
        }
    }
}

// ======================== DOWNLOAD OVERLAY ========================

@Composable
private fun DownloadOverlay(progress: Int, colors: BhavishyaColors) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background.copy(alpha = 0.95f)),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 40.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(
                modifier = Modifier.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                androidx.compose.foundation.Image(
                    painter = painterResource(R.drawable.ic_brand_logo),
                    contentDescription = "Bhavishya",
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp)),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.download_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.download_once),
                    fontSize = 13.sp,
                    color = colors.textTertiary,
                )
                Spacer(Modifier.height(24.dp))
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = colors.accent,
                    trackColor = colors.inputBorder,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "$progress%",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.accent,
                )
            }
        }
    }
}

@Composable
private fun PlusLabel(text: String, colors: BhavishyaColors) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.textTertiary, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
}

/** One square-ish tile in the "+" sheet: icon in a soft square, label under it. */
@Composable
private fun PlusTile(icon: Int, label: String, colors: BhavishyaColors, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.aiBubble)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(colors.accentSoft), contentAlignment = Alignment.Center) {
            PhIcon(icon, tint = colors.accent, size = 21.dp)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun PlusRow(icon: Int, label: String, tint: Color, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        PhIcon(icon, tint = tint, size = 20.dp)
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.sp, color = tint)
    }
}

