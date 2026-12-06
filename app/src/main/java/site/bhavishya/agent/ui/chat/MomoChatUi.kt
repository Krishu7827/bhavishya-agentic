// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package site.bhavishya.agent.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.utils.XLog
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/*
 * Momo redesign v0.9 — the conversation screen, rebuilt around a few rules:
 *  • One place for each thing. Progress lines from a running task collapse into ONE live
 *    timeline card; tool chips and quick tasks live in Ideas, not above the keyboard.
 *  • Gestures over buttons: swipe between Baat/Kaam/Ideas, swipe a message right to reply,
 *    long-press a message for its actions, tap Momo to say hi.
 *  • Momo is the status: the header line says what he is doing, the face matches.
 */

// ======================== MOMO (tappable) ========================

/** Momo that squishes and bounces when tapped (with a light haptic). */
@Composable
internal fun TappableMomo(mood: MomoMood, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale.value; scaleY = 2f - scale.value }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Image,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch {
                    scale.snapTo(1.12f)
                    scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
                }
            },
    ) {
        Momo(mood = mood, size = size)
    }
}

// ======================== HEADER ========================

/**
 * Muse-style header: a round ☰ on the left, your photo (plan + settings) on the right, and in the
 * middle a soft tag hanging from the top of the screen with Momo's seat and name. While Momo is
 * busy the tag opens a little and shows one short status line. Momo himself is drawn by the stage
 * (he can leave the seat), so the tag only reports where the seat is ([onSeat]).
 */
@Composable
internal fun MoHeader(
    name: String,
    status: String?,
    statusHot: Boolean,
    onTagClick: (() -> Unit)?,
    onMenu: () -> Unit,
    userPictureUrl: String?,
    userName: String?,
    usagePercent: Int?,
    onOpenYou: () -> Unit,
    onSeat: (Offset) -> Unit,
    colors: BhavishyaColors,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(colors.headerTop, colors.background)))
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(if (status != null) 132.dp else 112.dp)
            .animateContentSize(),
    ) {
        // ☰
        Surface(
            onClick = onMenu,
            shape = CircleShape,
            color = colors.aiBubble,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.aiBubbleBorder),
            modifier = Modifier.padding(start = 14.dp, top = 10.dp).size(46.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.header_menu), tint = colors.textPrimary) }
        }
        // The hanging tag
        val tagShape = RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(min = 116.dp, max = 240.dp)
                .shadow(10.dp, tagShape, ambientColor = colors.textPrimary.copy(alpha = 0.25f), spotColor = colors.textPrimary.copy(alpha = 0.25f))
                .clip(tagShape)
                .background(colors.aiBubble)
                .then(if (onTagClick != null) Modifier.clickable(onClick = onTagClick) else Modifier)
                .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 12.dp)
                .animateContentSize(),
        ) {
            // Momo's seat
            Spacer(
                Modifier
                    .size(60.dp)
                    .onGloballyPositioned { onSeat(it.positionInRoot()) },
            )
            Text(name, fontFamily = MomoType.Display, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 18.sp, color = colors.textPrimary, maxLines = 1)
            AnimatedContent(
                targetState = status,
                transitionSpec = { (fadeIn(tween(220)) togetherWith fadeOut(tween(160))) },
                label = "status",
            ) { s ->
                if (s != null) {
                    Text(
                        s,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        color = if (statusHot) colors.accent else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        // You: photo with today's use → plan and settings
        val youLabel = stringResource(R.string.header_profile)
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = 14.dp, top = 10.dp)
                .semantics(mergeDescendants = true) { contentDescription = youLabel },
        ) {
            UsageAvatar(
                pictureUrl = userPictureUrl,
                name = userName,
                percentUsed = usagePercent,
                colors = colors,
                onClick = onOpenYou,
                avatarSize = 40.dp,
            )
        }
    }
}

@Composable
private fun StatusDot(busy: Boolean, colors: BhavishyaColors) {
    val t = rememberInfiniteTransition(label = "dot")
    val a by t.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dotAlpha",
    )
    Box(
        Modifier
            .size(7.dp)
            .alpha(if (busy) a else 1f)
            .clip(CircleShape)
            .background(if (busy) colors.accent else Color(0xFF2E9E62)),
    )
}

// ======================== ROWS ========================

internal sealed interface ChatRow { val key: String }
internal data class MsgRow(val msg: ChatMessage, val isLastReply: Boolean, override val key: String) : ChatRow
internal data class StepsRow(val steps: List<String>, val live: Boolean, val at: Long, override val key: String) : ChatRow
internal data class NoticeRow(val text: String, override val key: String) : ChatRow
internal data class DayRow(val ms: Long, override val key: String) : ChatRow

private fun dayKey(ms: Long): Int {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
}

@Composable
private fun dayLabel(ms: Long): String = when {
    DateUtils.isToday(ms) -> stringResource(R.string.day_today)
    DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.day_yesterday)
    else -> java.text.SimpleDateFormat("EEE, d MMM", site.bhavishya.agent.ui.momo.MomoLocale.dateLocale()).format(java.util.Date(ms))
}

/**
 * Turns the raw message list into what the user should see: a day chip when the date changes,
 * and every run of progress lines folded into one steps card (live while the task runs).
 */
internal fun buildChatRows(messages: List<ChatMessage>, isTaskRunning: Boolean): List<ChatRow> {
    val rows = ArrayList<ChatRow>(messages.size)
    val lastReply = messages.indexOfLast { it.role == ChatMessage.Role.ASSISTANT && it.content != "..." }
    var lastDay = -1
    var i = 0
    while (i < messages.size) {
        val m = messages[i]
        val d = dayKey(m.timestamp)
        if (d != lastDay) {
            rows += DayRow(m.timestamp, "day-$d-$i")
            lastDay = d
        }
        if (m.role == ChatMessage.Role.SYSTEM || m.role == ChatMessage.Role.TOOL_GROUP) {
            val start = i
            val lines = ArrayList<String>()
            while (i < messages.size &&
                (messages[i].role == ChatMessage.Role.SYSTEM || messages[i].role == ChatMessage.Role.TOOL_GROUP)
            ) {
                val s = messages[i]
                if (s.role == ChatMessage.Role.SYSTEM) {
                    val t = s.content.trim()
                    if (t.isNotEmpty() && lines.lastOrNull() != t) lines.add(t)
                } else {
                    s.toolSteps.orEmpty().forEach { step -> lines.add("${step.toolName} → ${step.summary}") }
                }
                i++
            }
            val trailing = messages.subList(i, messages.size)
            val atEnd = trailing.all { it.role == ChatMessage.Role.ASSISTANT && it.content == "..." }
            val live = isTaskRunning && atEnd
            if (lines.size >= 2 || live) {
                rows += StepsRow(lines, live, messages[start].timestamp, "steps-$start-${messages[start].timestamp}")
            } else if (lines.size == 1) {
                rows += NoticeRow(lines[0], "note-$start-${messages[start].timestamp}")
            }
            continue
        }
        rows += MsgRow(m, isLastReply = i == lastReply, key = "m-$i-${m.timestamp}")
        i++
    }
    return rows
}

// ======================== MESSAGE LIST ========================

private const val LIST_END = 100_000

@Composable
internal fun MoMessageList(
    rows: List<ChatRow>,
    lastContentLength: Int,
    listState: LazyListState,
    colors: BhavishyaColors,
    onReply: (String) -> Unit,
    onEdit: (String) -> Unit,
    onBackgroundTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sheetFor by remember { mutableStateOf<ChatMessage?>(null) }
    var selectText by remember { mutableStateOf<String?>(null) }

    val slackPx = with(LocalDensity.current) { 140.dp.toPx() }
    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            last == null || (last.index >= info.totalItemsCount - 1 &&
                last.offset + last.size - info.viewportEndOffset <= slackPx)
        }
    }
    // First open: jump to the newest message without a long scroll animation; later: glide.
    var firstScroll by remember { mutableStateOf(true) }
    LaunchedEffect(rows.size) {
        if (rows.isEmpty()) return@LaunchedEffect
        if (firstScroll) {
            listState.scrollToItem(rows.size - 1, LIST_END)
            firstScroll = false
        } else {
            listState.animateScrollToItem(rows.size - 1)
            listState.scrollToItem(rows.size - 1, LIST_END)
        }
    }
    LaunchedEffect(lastContentLength) {
        if (rows.isNotEmpty() && nearBottom) listState.scrollToItem(rows.size - 1, LIST_END)
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapAnywhere(onBackgroundTap) },
            contentPadding = PaddingValues(top = 6.dp, bottom = 14.dp),
        ) {
            items(rows, key = { it.key }) { row ->
                Box(Modifier.animateItem(fadeInSpec = tween(220), placementSpec = spring(stiffness = Spring.StiffnessMediumLow), fadeOutSpec = tween(120))) {
                    when (row) {
                        is DayRow -> DayChip(dayLabel(row.ms), colors)
                        is NoticeRow -> NoticeChip(row.text, colors)
                        is StepsRow -> StepsCard(row, colors)
                        is MsgRow -> when (row.msg.role) {
                            ChatMessage.Role.USER -> UserBubbleV2(
                                msg = row.msg, colors = colors,
                                onLongPress = { sheetFor = row.msg },
                                onSwipeReply = { onReply(row.msg.content) },
                            )
                            else -> if (row.msg.content == "...") ThinkingBubble(colors) else MomoBubble(
                                msg = row.msg, showActions = row.isLastReply, colors = colors,
                                onLongPress = { sheetFor = row.msg },
                                onSwipeReply = { onReply(copyableText(row.msg.content)) },
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !nearBottom && rows.isNotEmpty(),
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp),
        ) {
            Surface(
                onClick = { scope.launch { listState.animateScrollToItem(rows.size - 1); listState.scrollToItem(rows.size - 1, LIST_END) } },
                shape = CircleShape,
                color = colors.aiBubble,
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.aiBubbleBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = stringResource(R.string.chat_scroll_down), tint = colors.textPrimary)
                }
            }
        }
    }

    sheetFor?.let { msg ->
        MessageActionsSheet(
            msg = msg,
            colors = colors,
            onDismiss = { sheetFor = null },
            onCopy = { copyToClipboard(context, copyableText(msg.content)) },
            onShare = { shareText(context, copyableText(msg.content)) },
            onSelect = { selectText = copyableText(msg.content) },
            onReply = { onReply(copyableText(msg.content)) },
            onEdit = if (msg.role == ChatMessage.Role.USER) ({ onEdit(msg.content) }) else null,
        )
    }
    selectText?.let { text -> SelectTextDialog(text, colors) { selectText = null } }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectTapAnywhere(onTap: () -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = true)
        val up = waitForUpOrCancellation()
        if (up != null && !up.isConsumed) onTap()
    }
}

@Composable
private fun DayChip(label: String, colors: BhavishyaColors) {
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textTertiary,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(colors.surface2)
                .padding(horizontal = 12.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun NoticeChip(text: String, colors: BhavishyaColors) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface2)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

// ======================== STEPS (task timeline) ========================

/**
 * Everything Momo did for one task, as one card. While the task runs it shows the newest step
 * live; afterwards it folds to "N kadam" and opens into a little timeline on tap.
 */
@Composable
private fun StepsCard(row: StepsRow, colors: BhavishyaColors) {
    var open by remember(row.key) { mutableStateOf(false) }
    val latest = row.steps.lastOrNull().orEmpty()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 40.dp, top = 6.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.aiBubble)
            .border(1.dp, if (row.live) colors.accent.copy(alpha = 0.45f) else colors.aiBubbleBorder, RoundedCornerShape(18.dp))
            .clickable(enabled = row.steps.isNotEmpty()) { open = !open }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Momo(mood = if (row.live) MomoMood.Working else MomoMood.Done, size = 30.dp, animate = row.live)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (row.live) stringResource(R.string.steps_running) else stringResource(R.string.steps_done, row.steps.size),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                if (!open) {
                    AnimatedContent(
                        targetState = latest,
                        transitionSpec = { (fadeIn(tween(200)) togetherWith fadeOut(tween(120))) },
                        label = "latestStep",
                    ) { s ->
                        Text(
                            s.ifEmpty { stringResource(R.string.steps_starting) },
                            fontSize = 12.5.sp,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (row.steps.isNotEmpty()) {
                val rot by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, tween(200), label = "chev")
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = if (open) stringResource(R.string.steps_hide) else stringResource(R.string.steps_show),
                    tint = colors.textTertiary,
                    modifier = Modifier.graphicsLayer { rotationZ = rot },
                )
            }
        }
        AnimatedVisibility(visible = open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(top = 10.dp, start = 4.dp)) {
                row.steps.forEachIndexed { i, step ->
                    val isLast = i == row.steps.lastIndex
                    Row {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(14.dp)) {
                            Box(
                                Modifier
                                    .padding(top = 5.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isLast && row.live) colors.accent else colors.accent2Ink.copy(alpha = 0.55f)),
                            )
                            if (!isLast) Box(Modifier.width(1.5.dp).height(20.dp).background(colors.divider))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            step,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = if (isLast) colors.textPrimary else colors.textSecondary,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

// ======================== BUBBLES ========================

/** Swipe a bubble to the right to reply to it (like WhatsApp). Left swipes go to the pager. */
@Composable
private fun SwipeToReply(colors: BhavishyaColors, onReply: () -> Unit, content: @Composable () -> Unit) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val latestOnReply by rememberUpdatedState(onReply)
    val thresholdPx = with(LocalDensity.current) { 64.dp.toPx() }
    val maxPx = with(LocalDensity.current) { 96.dp.toPx() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var accepted = false
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        if (over > 0f) { change.consume(); accepted = true }
                    }
                    if (drag != null && accepted) {
                        var crossed = false
                        var current = 0f
                        horizontalDrag(drag.id) { ch ->
                            current = (current + ch.positionChange().x).coerceIn(0f, maxPx)
                            val target = current
                            scope.launch { offset.snapTo(target) }
                            if (!crossed && current >= thresholdPx) {
                                crossed = true
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            ch.consume()
                        }
                        if (current >= thresholdPx) latestOnReply()
                        scope.launch { offset.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
                    }
                }
            },
    ) {
        val progress = (offset.value / thresholdPx).coerceIn(0f, 1f)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 18.dp)
                .size(30.dp)
                .graphicsLayer { alpha = progress; scaleX = 0.6f + 0.4f * progress; scaleY = 0.6f + 0.4f * progress }
                .clip(CircleShape)
                .background(colors.surface2),
        ) {
            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
        }
        Box(Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }) { content() }
    }
}

/** A message that just arrived pops in from its side; older ones (scrolling back) don't animate. */
@Composable
private fun FreshPop(timestamp: Long, fromEnd: Boolean, content: @Composable () -> Unit) {
    val fresh = remember { System.currentTimeMillis() - timestamp < 2500 }
    val p = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (fresh) p.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
    }
    Box(
        Modifier.graphicsLayer {
            val v = p.value
            alpha = v.coerceIn(0f, 1f)
            scaleX = 0.9f + 0.1f * v
            scaleY = 0.9f + 0.1f * v
            translationY = (1f - v) * 18f * density
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (fromEnd) 1f else 0f, 1f)
        },
    ) { content() }
}

@Composable
private fun BubbleTime(ms: Long, color: Color) {
    Text(
        formatBubbleTimestamp(ms).let { if (DateUtils.isToday(ms)) it else it.substringAfter(", ") },
        fontSize = 10.5.sp,
        color = color,
        modifier = Modifier.padding(start = 8.dp),
    )
}

@Composable
private fun UserBubbleV2(msg: ChatMessage, colors: BhavishyaColors, onLongPress: () -> Unit, onSwipeReply: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    SwipeToReply(colors, onSwipeReply) { FreshPop(msg.timestamp, fromEnd = true) {
        Row(
            horizontalArrangement = Arrangement.End,
            modifier = Modifier.fillMaxWidth().padding(start = 64.dp, end = 12.dp, top = 3.dp, bottom = 3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                    .background(colors.userBubble)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLongPress() },
                    )
                    .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 7.dp),
            ) {
                Text(
                    msg.content,
                    color = colors.userText,
                    fontSize = 15.5.sp,
                    lineHeight = 22.sp,
                    modifier = Modifier.weight(1f, fill = false),
                )
                BubbleTime(msg.timestamp, colors.userText.copy(alpha = 0.55f))
            }
        }
    } }
}

@Composable
private fun MomoBubble(
    msg: ChatMessage,
    showActions: Boolean,
    colors: BhavishyaColors,
    onLongPress: () -> Unit,
    onSwipeReply: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val blocks = remember(msg.content) { splitMarkdownBlocks(msg.content) }
    SwipeToReply(colors, onSwipeReply) { FreshPop(msg.timestamp, fromEnd = false) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 40.dp, top = 3.dp, bottom = 3.dp)) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp))
                    .background(colors.aiBubble)
                    .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp))
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLongPress() },
                    )
                    .padding(start = 14.dp, end = 12.dp, top = 9.dp, bottom = 7.dp),
            ) {
                blocks.forEach { block ->
                    when (block) {
                        is MdBlock.Prose -> Text(
                            text = remember(block.text) { markdownText(block.text) },
                            color = colors.aiText,
                            fontSize = 15.5.sp,
                            lineHeight = 23.sp,
                        )
                        is MdBlock.Code -> CodeBlockCard(block.language, block.code, colors)
                    }
                }
                Box(Modifier.align(Alignment.End)) { BubbleTime(msg.timestamp, colors.textTertiary) }
            }
            if (showActions) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 2.dp, top = 2.dp)) {
                    CopyActionButton(text = { copyableText(msg.content) }, colors = colors)
                    SmallActionIcon(Icons.Outlined.Share, stringResource(R.string.common_share), colors) { shareText(context, copyableText(msg.content)) }
                }
            }
        }
    } }
}

@Composable
private fun ThinkingBubble(colors: BhavishyaColors) {
    Row(
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 3.dp, bottom = 3.dp),
    ) {
        Momo(mood = MomoMood.Thinking, size = 30.dp)
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp))
                .background(colors.aiBubble)
                .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp))
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            TypingIndicator(color = colors.textTertiary)
        }
    }
}

// ======================== ACTIONS SHEET ========================

@Composable
private fun MessageActionsSheet(
    msg: ChatMessage,
    colors: BhavishyaColors,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSelect: () -> Unit,
    onReply: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun run(action: () -> Unit) {
        action()
        scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = colors.aiBubble,
        contentColor = colors.textPrimary,
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Text(
                copyableText(msg.content),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface2)
                    .padding(12.dp),
            )
            Text(
                formatBubbleTimestamp(msg.timestamp),
                fontSize = 12.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 10.dp),
            )
            SheetAction(Icons.AutoMirrored.Filled.Reply, stringResource(R.string.msg_reply), colors) { run(onReply) }
            if (onEdit != null) SheetAction(Icons.Outlined.Edit, stringResource(R.string.msg_edit), colors) { run(onEdit) }
            SheetAction(Icons.Outlined.ContentCopy, stringResource(R.string.common_copy), colors) { run(onCopy) }
            SheetAction(Icons.Outlined.TextFields, stringResource(R.string.msg_select), colors) { run(onSelect) }
            SheetAction(Icons.Outlined.Share, stringResource(R.string.common_share), colors) { run(onShare) }
        }
    }
}

@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, colors: BhavishyaColors, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, fontSize = 16.sp, color = colors.textPrimary)
    }
}

@Composable
private fun SelectTextDialog(text: String, colors: BhavishyaColors, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(24.dp), color = colors.aiBubble, modifier = Modifier.fillMaxWidth(0.92f)) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.select_title), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close), tint = colors.textSecondary) }
                }
                SelectionContainer {
                    Text(
                        text,
                        fontSize = 15.5.sp,
                        lineHeight = 23.sp,
                        color = colors.textPrimary,
                        modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
}

// ======================== COMPOSER ========================

/**
 * One soft pill: [+] [text] [mic ↔ send ↔ stop]. The right button changes with what you can do:
 * mic when empty, send when typed, stop while Momo works. A reply chip sits on top when replying.
 */
@Composable
internal fun MoComposer(
    name: String,
    isTaskRunning: Boolean,
    isAwaitingReply: Boolean,
    enabled: Boolean,
    replyTo: String?,
    onClearReply: () -> Unit,
    prefillText: String,
    onPrefillConsumed: () -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onAttach: (() -> Unit)?,
    colors: BhavishyaColors,
    onTypingChange: (Boolean) -> Unit = {},
) {
    var value by remember { mutableStateOf(TextFieldValue("")) }
    val typing = value.text.isNotBlank()
    LaunchedEffect(typing) { onTypingChange(typing) }
    var dictated by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }
            if (spoken != null) {
                val t = value.text
                val joined = if (t.isBlank()) spoken else (if (t.endsWith(" ")) t else "$t ") + spoken
                value = TextFieldValue(joined, TextRange(joined.length))
                dictated = true
            } else {
                Toast.makeText(context, R.string.voice_input_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(prefillText) {
        if (prefillText.isNotEmpty()) {
            value = TextFieldValue(prefillText, TextRange(prefillText.length))
            onPrefillConsumed()
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    LaunchedEffect(replyTo) {
        if (replyTo != null) {
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }

    fun send() {
        val text = value.text.trim()
        if (text.isEmpty() || !enabled || isAwaitingReply) return
        val full = replyTo?.let { "[Is par: \"${it.take(160)}\"]\n$text" } ?: text
        if (dictated) site.bhavishya.agent.floating.FloatingCircleManager.markDictatedTask(full)
        dictated = false
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onSend(full)
        onClearReply()
        value = TextFieldValue("")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 8.dp),
    ) {
        AnimatedVisibility(visible = replyTo != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface2)
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Box(Modifier.width(3.dp).height(30.dp).clip(RoundedCornerShape(2.dp)).background(colors.accent))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.composer_replying), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
                    Text(replyTo.orEmpty(), fontSize = 13.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onClearReply) { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.composer_reply_remove), tint = colors.textTertiary) }
            }
        }
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(colors.aiBubble)
                .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(26.dp))
                .padding(4.dp),
        ) {
            if (onAttach != null) {
                IconButton(onClick = onAttach, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.AddCircleOutline, contentDescription = "Photo ya file jodo", tint = colors.textSecondary)
                }
            } else {
                Spacer(Modifier.width(14.dp))
            }
            BasicTextField(
                value = value,
                onValueChange = { value = it },
                enabled = enabled,
                textStyle = TextStyle(fontFamily = MomoType.Body, fontSize = 16.sp, lineHeight = 22.sp, color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                maxLines = 6,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .padding(top = 11.dp, bottom = 11.dp, start = 2.dp, end = 6.dp)
                    .focusRequester(focus),
                decorationBox = { inner ->
                    Box {
                        if (value.text.isEmpty()) {
                            Text(
                                if (enabled) stringResource(R.string.composer_hint, name) else stringResource(R.string.status_pick_model),
                                fontSize = 16.sp,
                                color = colors.textTertiary,
                                maxLines = 1,
                            )
                        }
                        inner()
                    }
                },
            )
            val mode = when {
                isTaskRunning -> 2
                value.text.isNotBlank() -> 1
                else -> 0
            }
            AnimatedContent(
                targetState = mode,
                transitionSpec = { (scaleIn(initialScale = 0.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut()) },
                label = "composerAction",
            ) { m ->
                when (m) {
                    2 -> RoundAction(Icons.Default.Stop, stringResource(R.string.composer_stop), Color(0xFFE0675F), Color.White, enabled = true) { onStop() }
                    1 -> RoundAction(
                        Icons.Default.ArrowUpward, stringResource(R.string.composer_send), colors.accent, colors.onAccent,
                        enabled = enabled && !isAwaitingReply,
                    ) { send() }
                    else -> RoundAction(
                        Icons.Default.Mic, stringResource(R.string.composer_voice), colors.accentSoft, colors.accent,
                        enabled = enabled,
                    ) {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (site.bhavishya.agent.ui.momo.MomoLocale.saved() == "hi") "hi-IN" else "en-IN")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.voice_input_prompt))
                        }
                        try {
                            voice.launch(intent)
                        } catch (e: ActivityNotFoundException) {
                            XLog.e("MoComposer", "no speech recognizer", e)
                            Toast.makeText(context, R.string.voice_input_unavailable, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoundAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    bg: Color,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

// ======================== EMPTY BAAT ========================

private fun greetingRes(hour: Int): Int = when (hour) {
    in 5..11 -> R.string.greet_morning
    in 12..16 -> R.string.greet_day
    in 17..21 -> R.string.greet_evening
    else -> R.string.greet_night
}

/** A fresh chat: Momo says hi. One way forward to Ideas, nothing repeated from it here. */
@Composable
internal fun BaatEmpty(name: String, userName: String?, colors: BhavishyaColors) {
    // Momo is already in the header (and walks down himself with ideas), so no second Momo here.
    val first = userName?.trim()?.split(" ")?.firstOrNull()?.takeIf { it.isNotBlank() }
    val hello = stringResource(remember { greetingRes(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) })
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Text(
            if (first != null && !hello.endsWith("?")) "$hello, $first" else hello,
            fontFamily = MomoType.Display,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            lineHeight = 30.sp,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.chat_empty_body),
            fontSize = 15.5.sp,
            lineHeight = 22.sp,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}
