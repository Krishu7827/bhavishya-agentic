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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import site.bhavishya.agent.R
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
    onSendTask: (String) -> Unit,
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
    colors: BhavishyaColors = AbyssDark,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val dismissKeyboard = {
        keyboardController?.hide()
        focusManager.clearFocus()
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var prefillText by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<String?>(null) }
    var showMonitorSheet by remember { mutableStateOf(false) }
    var showSendSheet by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(initialPage = 0) { HomeTab.entries.size }
    val listState = rememberLazyListState()
    val name = MomoType.mascotName() // re-read: it can be renamed in Settings
    val goTo: (HomeTab) -> Unit = { tab -> scope.launch { pagerState.animateScrollToPage(tab.ordinal) } }
    // A light tick when a swipe lands on another tab.
    val tabHaptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var lastPage by remember { mutableStateOf(pagerState.currentPage) }
    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != lastPage) {
            tabHaptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            lastPage = pagerState.settledPage
        }
    }
    val imeVisible = WindowInsets.isImeVisible
    val context = androidx.compose.ui.platform.LocalContext.current
    // Momo lives on a stage over the whole screen; his seat is in the header tag.
    val brain = site.bhavishya.agent.ui.momo.rememberMomoBrain()
    var seat by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var floorTop by remember { mutableStateOf<Float?>(null) }
    var showTum by remember { mutableStateOf(false) }

    val latestStep = if (isTaskRunning) messages.lastOrNull { it.role == ChatMessage.Role.SYSTEM }?.content else null

    // Momo reacts: a happy hop when a task finishes, a worried shake when it fails,
    // and he watches the keyboard while you type.
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var userTyping by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf<MomoMood?>(null) }
    var wasRunning by remember { mutableStateOf(isTaskRunning) }
    // When *you* press stop, Momo shouldn't cheer "Ho gaya!" — he just acknowledges it.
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
    // Heat counts from the last progress: a new step (or a reply) resets it, with a "phew" if he was hot.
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
            MomoMood.Error -> site.bhavishya.agent.ui.momo.MomoSounds.play(site.bhavishya.agent.ui.momo.MomoSound.Error, jitter = false)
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

    brain.canSuggest = pagerState.currentPage == 0 && !drawerState.isOpen && !showTum && !showMonitorSheet && !showSendSheet &&
        !imeVisible && !userTyping && !isTaskRunning && !isAwaitingReply && !isDownloading && prefillText.isEmpty()
    brain.ideasSource = { site.bhavishya.agent.ui.momo.MomoIdeas.suggest(context, activeTasks.size) }

    // Back: close the drawer first, then return to Baat from Kaam, then leave.
    androidx.activity.compose.BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    androidx.activity.compose.BackHandler(enabled = !drawerState.isOpen && pagerState.currentPage != 0) { goTo(HomeTab.Baat) }

    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.merge(
            androidx.compose.ui.text.TextStyle(fontFamily = MomoType.Body)
        )
    ) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        // Horizontal swipes belong to the Baat/Kaam/Ideas pager; the drawer opens from ☰.
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = colors.background,
                drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                windowInsets = WindowInsets(0),
            ) {
                MoDrawer(
                    name = name,
                    conversations = conversations,
                    currentId = currentConversationId,
                    onNewChat = {
                        scope.launch { drawerState.close() }
                        goTo(HomeTab.Baat)
                        onNewChat()
                    },
                    onSelectConversation = {
                        scope.launch { drawerState.close() }
                        goTo(HomeTab.Baat)
                        onSelectConversation(it)
                    },
                    onDeleteConversation = onDeleteConversation,
                    onRenameConversation = onRenameConversation,
                    onSettings = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    },
                    colors = colors,
                    kaamCount = activeTasks.size + (if (isTaskRunning) 1 else 0),
                    onOpenKaam = {
                        scope.launch { drawerState.close() }
                        goTo(HomeTab.Kaam)
                    },
                )
            }
        }
    ) {
        Box(Modifier.fillMaxSize()) {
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
                MoHeader(
                    name = name,
                    status = status,
                    statusHot = brain.heat >= 3,
                    onTagClick = if (isTaskRunning || activeTasks.isNotEmpty()) ({ goTo(HomeTab.Kaam) }) else null,
                    onMenu = { dismissKeyboard(); scope.launch { drawerState.open() } },
                    userPictureUrl = userPictureUrl,
                    userName = userName,
                    usagePercent = usagePercent,
                    onOpenYou = { dismissKeyboard(); showTum = true },
                    onSeat = { seat = it },
                    colors = colors,
                )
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
                    androidx.compose.foundation.pager.HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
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
                                        BaatEmpty(name, userName, colors = colors)
                                    } else {
                                        MoMessageList(
                                            rows = rows,
                                            lastContentLength = messages.lastOrNull()?.content?.length ?: 0,
                                            listState = listState,
                                            colors = colors,
                                            onReply = { replyTo = it },
                                            onEdit = { prefillText = it },
                                            onBackgroundTap = dismissKeyboard,
                                        )
                                    }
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
                                    onSend = { onSendTask(it) },
                                    onStop = stopAll,
                                    onAttach = onAttach,
                                    onTypingChange = { userTyping = it },
                                    colors = colors,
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
        }
    }
    }

    // You: plan, today's use and the settings people change often
    if (showTum) {
        TumSheet(
            userName = userName,
            pictureUrl = userPictureUrl,
            usagePercent = usagePercent,
            planLine = usagePercent?.let { "${stringResource(R.string.usage_today)} · $it%" } ?: stringResource(R.string.usage_today),
            notchOn = notchOn,
            onNotch = { on ->
                if (on) site.bhavishya.agent.floating.FloatingCircleManager.turnOnByUser(context)
                else site.bhavishya.agent.floating.FloatingCircleManager.dismissByUser()
                site.bhavishya.agent.floating.FloatingCircleManager.refreshWanted()
            },
            onOpenPlans = { showTum = false; onOpenUsage() },
            onOpenSettings = onOpenSettings,
            onPickTheme = { showTum = false; onPickTheme(it) },
            onPickLanguage = { lang ->
                site.bhavishya.agent.utils.KVUtils.putString(site.bhavishya.agent.ui.momo.MomoIntroPrefs.KEY_LANG, lang)
                site.bhavishya.agent.ui.momo.MomoLocale.apply(lang)
            },
            onPlayMoods = { brain.playDemo() },
            onDismiss = { showTum = false },
            colors = colors,
        )
    }

    // Auto-reply setup sheet (from Kaam and Momo's ideas)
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
