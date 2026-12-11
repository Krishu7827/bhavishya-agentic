// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package site.bhavishya.agent.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.DateUtils
import android.widget.Toast
import site.bhavishya.agent.agent.ResponseStyle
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
import site.bhavishya.agent.ui.theme.Chrome
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.ui.theme.RoundIconButton
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/*
 * Momo v4 (Q118) — the conversation screen is back to the pre-8-Dec look people liked: the header
 * with Momo's seat in a hanging tag, real bubbles on both sides, the steps card, Baat/Kaam pages.
 * From v3 only these stay: the finished-task card, 📎 + Files, the ⋯ chat menu (Rename, Pin, Find,
 * Share, Delete) and Phosphor icons.
 *  • One place for each thing. Progress lines from a running task collapse into ONE live
 *    timeline card.
 *  • Gestures over buttons: swipe between Baat/Kaam, swipe a message right to reply,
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
 * The header people liked (Q118): a round ☰ on the left, your photo (Settings) on the right with ⋯
 * beside it when there is a chat, and in the middle a soft tag hanging from the top with Momo's seat
 * (~64 dp, Q119) and his name. While Momo is busy the tag opens a little and shows one short status
 * line. Momo himself is drawn by the stage (he can leave the seat), so the tag only reports where
 * the seat is ([onSeat]).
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
    /** Momo has left his seat (ideas, a drag): the seat shows a dashed ring, waiting for him. */
    seatEmpty: Boolean = false,
    /** Tap on the empty seat: call him back. */
    onCallBack: () -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(colors.headerTop, colors.background)))
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(if (status != null) 136.dp else 116.dp)
            .animateContentSize(Chrome.motion()),
    ) {
        // ☰
        Surface(
            onClick = onMenu,
            shape = CircleShape,
            color = colors.aiBubble,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.aiBubbleBorder),
            modifier = Modifier.padding(start = 14.dp, top = 10.dp).size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                PhIcon(R.drawable.ph_list, tint = colors.textPrimary, size = 21.dp, description = stringResource(R.string.header_menu))
            }
        }
        // The hanging tag
        val tagShape = RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(min = 112.dp, max = 200.dp)
                .shadow(10.dp, tagShape, ambientColor = colors.textPrimary.copy(alpha = 0.25f), spotColor = colors.textPrimary.copy(alpha = 0.25f))
                .clip(tagShape)
                .background(colors.aiBubble)
                .then(if (onTagClick != null) Modifier.clickable(onClick = onTagClick) else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
                .animateContentSize(Chrome.motion()),
        ) {
            // Momo's seat (he is drawn by the stage). Empty → a dashed ring; tap it to call him back.
            val seatAlpha by androidx.compose.animation.core.animateFloatAsState(if (seatEmpty) 1f else 0f, Chrome.motion(), label = "seat")
            val ring = colors.accent.copy(alpha = 0.5f)
            Box(
                Modifier
                    .size(64.dp)
                    .onGloballyPositioned { onSeat(it.positionInRoot()) }
                    .drawBehind {
                        if (seatAlpha > 0f) drawCircle(
                            color = ring.copy(alpha = ring.alpha * seatAlpha),
                            radius = size.minDimension / 2f - 6.dp.toPx(),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 1.6.dp.toPx(),
                                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                            ),
                        )
                    }
                    .then(if (seatEmpty) Modifier.clip(CircleShape).clickable(onClick = onCallBack) else Modifier),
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
        // ⋯ (this chat) and you: photo with today's use → Settings
        val youLabel = stringResource(R.string.header_profile)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 12.dp, top = 10.dp),
        ) {
            trailing()
            Box(Modifier.semantics(mergeDescendants = true) { contentDescription = youLabel }) {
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
}

// ======================== ROWS ========================

internal sealed interface ChatRow { val key: String }
internal data class MsgRow(val msg: ChatMessage, val isLastReply: Boolean, override val key: String) : ChatRow
internal data class StepsRow(val steps: List<String>, val live: Boolean, val at: Long, override val key: String) : ChatRow
internal data class NoticeRow(val text: String, override val key: String) : ChatRow
internal data class DayRow(val ms: Long, override val key: String) : ChatRow
/** The finished-task card: time, steps, tokens, internet (Q77/Q78). */
internal data class TaskDoneRow(val stats: TaskStats, val at: Long, override val key: String) : ChatRow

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
        if (m.role == ChatMessage.Role.SYSTEM && TaskStats.isStats(m.content)) {
            TaskStats.decode(m.content)?.let { rows += TaskDoneRow(it, m.timestamp, "done-$i-${m.timestamp}") }
            i++
            continue
        }
        if (m.role == ChatMessage.Role.SYSTEM || m.role == ChatMessage.Role.TOOL_GROUP) {
            val start = i
            val lines = ArrayList<String>()
            while (i < messages.size &&
                (messages[i].role == ChatMessage.Role.SYSTEM || messages[i].role == ChatMessage.Role.TOOL_GROUP) &&
                !TaskStats.isStats(messages[i].content)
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

/** The ⋯ menu of a chat (Q111): Rename, Pin, Find in chat, Share, Delete. */
@Composable
internal fun ChatMenu(
    expanded: Boolean,
    pinned: Boolean,
    colors: BhavishyaColors,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onPin: () -> Unit,
    onFind: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(18.dp),
        containerColor = colors.aiBubble,
        modifier = Modifier.widthIn(min = 200.dp),
    ) {
        @Composable
        fun item(icon: Int, label: String, tint: Color = colors.textPrimary, action: () -> Unit) {
            DropdownMenuItem(
                text = { Text(label, fontSize = 15.sp, color = tint) },
                leadingIcon = { PhIcon(icon, tint = tint, size = 19.dp) },
                onClick = { onDismiss(); action() },
            )
        }
        item(R.drawable.ph_pencil_simple, stringResource(R.string.common_rename), action = onRename)
        item(if (pinned) R.drawable.ph_push_pin_fill else R.drawable.ph_push_pin,
            stringResource(if (pinned) R.string.chat_unpin else R.string.chat_pin), action = onPin)
        item(R.drawable.ph_magnifying_glass, stringResource(R.string.chat_find), action = onFind)
        item(R.drawable.ph_export, stringResource(R.string.common_share), action = onShare)
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))
        item(R.drawable.ph_trash, stringResource(R.string.common_delete), tint = site.bhavishya.agent.ui.theme.Chrome.Danger, action = onDelete)
    }
}

/** "Find in chat": a search field that replaces the title, with ↑ ↓ between matches. */
@Composable
internal fun FindBar(
    query: String,
    onQuery: (String) -> Unit,
    position: String,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    colors: BhavishyaColors,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(Chrome.TopBarHeight)
            .padding(horizontal = 10.dp),
    ) {
        RoundIconButton(R.drawable.ph_x, stringResource(R.string.common_close), colors.textPrimary, colors.surface2, onClose)
        Spacer(Modifier.width(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(colors.surface2)
                .padding(horizontal = 12.dp),
        ) {
            PhIcon(R.drawable.ph_magnifying_glass, tint = colors.textTertiary, size = 17.dp)
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(fontFamily = MomoType.Body, fontSize = 15.sp, color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.weight(1f).focusRequester(focus),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) Text(stringResource(R.string.chat_find_hint), fontSize = 15.sp, color = colors.textTertiary)
                        inner()
                    }
                },
            )
            if (position.isNotEmpty()) Text(position, fontSize = 12.sp, color = colors.textTertiary)
        }
        RoundIconButton(R.drawable.ph_caret_up, stringResource(R.string.chat_find_prev), colors.textPrimary, colors.surface2, onPrev, filled = false)
        RoundIconButton(R.drawable.ph_caret_down, stringResource(R.string.chat_find_next), colors.textPrimary, colors.surface2, onNext, filled = false)
    }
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
    onRetry: (ChatMessage) -> Unit = {},
    /** Find in chat: matches get a soft highlight. */
    highlight: String = "",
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
        } else if (highlight.isEmpty()) {
            listState.animateScrollToItem(rows.size - 1)
            listState.scrollToItem(rows.size - 1, LIST_END)
        }
    }
    LaunchedEffect(lastContentLength) {
        if (rows.isNotEmpty() && nearBottom && highlight.isEmpty()) listState.scrollToItem(rows.size - 1, LIST_END)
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
                        is TaskDoneRow -> TaskDoneCard(row.stats, row.at, colors)
                        is MsgRow -> when (row.msg.role) {
                            ChatMessage.Role.USER -> UserBubbleV2(
                                msg = row.msg, colors = colors, highlight = highlight,
                                onLongPress = { sheetFor = row.msg },
                                onSwipeReply = { onReply(row.msg.content) },
                            )
                            else -> if (row.msg.content == "...") ThinkingBubble(colors) else MomoBubble(
                                msg = row.msg, showActions = row.isLastReply, colors = colors, highlight = highlight,
                                onRetry = { onRetry(row.msg) },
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
                    PhIcon(R.drawable.ph_arrow_down, tint = colors.textPrimary, size = 18.dp, description = stringResource(R.string.chat_scroll_down))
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
                PhIcon(
                    R.drawable.ph_caret_down,
                    tint = colors.textTertiary,
                    size = 16.dp,
                    description = if (open) stringResource(R.string.steps_hide) else stringResource(R.string.steps_show),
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

// ======================== FINISHED-TASK CARD ========================

/** Time taken, steps, tokens and the internet — only once the task is over (Q77/Q78). */
@Composable
private fun TaskDoneCard(stats: TaskStats, at: Long, colors: BhavishyaColors) {
    // Q144: what Momo made or sent in this task, as pictures you can tap.
    val made by produceState<List<ChatFiles.Entry>>(emptyList(), at) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ChatFiles.fromTask(ChatFiles.currentChatId, at, stats.ms) }
    }
    Column {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        PhIcon(
            if (stats.ok) R.drawable.ph_check_circle else R.drawable.ph_warning,
            tint = if (stats.ok) site.bhavishya.agent.ui.theme.Chrome.Success else site.bhavishya.agent.ui.theme.Chrome.Danger,
            size = 18.dp,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(if (stats.ok) R.string.done_card_ok else R.string.done_card_fail),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Spacer(Modifier.weight(1f))
        Metric(R.drawable.ph_timer, TaskStats.duration(stats.ms), colors)
        Metric(R.drawable.ph_footprints, stats.steps.toString(), colors)
        if (stats.tokens.isNotBlank()) Metric(R.drawable.ph_coins, stats.tokens, colors)
        Metric(
            when (stats.net) {
                TaskStats.Net.Wifi -> R.drawable.ph_wifi_high
                TaskStats.Net.Off -> R.drawable.ph_x_circle
                else -> R.drawable.ph_cell_signal_high
            },
            stringResource(
                when (stats.net) {
                    TaskStats.Net.Wifi -> R.string.net_wifi
                    TaskStats.Net.Good -> R.string.net_good
                    TaskStats.Net.Ok -> R.string.net_ok
                    TaskStats.Net.Weak -> R.string.net_weak
                    TaskStats.Net.Off -> R.string.net_off
                },
            ),
            colors,
        )
    }
    if (made.isNotEmpty()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            made.take(6).forEach { e ->
                Column(Modifier.width(132.dp)) {
                    FileInChat(e.file, colors)
                    if (e.note.isNotBlank()) Text(e.note, fontSize = 11.sp, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, top = 3.dp))
                }
            }
        }
    }
    }
}

@Composable
private fun Metric(icon: Int, value: String, colors: BhavishyaColors) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp)) {
        PhIcon(icon, tint = colors.textTertiary, size = 14.dp)
        Spacer(Modifier.width(3.dp))
        Text(value, fontSize = 12.sp, color = colors.textSecondary, maxLines = 1)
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
            PhIcon(R.drawable.ph_arrow_bend_up_left, tint = colors.accent, size = 17.dp)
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

/** Matches of [query] in [text] get a soft highlight (Find in chat). */
private fun withHighlight(text: androidx.compose.ui.text.AnnotatedString, query: String, color: Color): androidx.compose.ui.text.AnnotatedString {
    if (query.isBlank()) return text
    val b = androidx.compose.ui.text.AnnotatedString.Builder(text)
    var i = text.text.indexOf(query, ignoreCase = true)
    while (i >= 0) {
        b.addStyle(androidx.compose.ui.text.SpanStyle(background = color), i, i + query.length)
        i = text.text.indexOf(query, i + query.length, ignoreCase = true)
    }
    return b.toAnnotatedString()
}

@Composable
private fun UserBubbleV2(msg: ChatMessage, colors: BhavishyaColors, highlight: String, onLongPress: () -> Unit, onSwipeReply: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    // A 📎 file shows as its picture / first page, not as its path (Q144).
    val attached = remember(msg.content) { ChatFiles.attachedIn(msg.content) }
    val text = remember(msg.content) { ChatFiles.withoutTags(msg.content) }
    SwipeToReply(colors, onSwipeReply) { FreshPop(msg.timestamp, fromEnd = true) {
        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier.fillMaxWidth().padding(start = 64.dp, end = 12.dp, top = 3.dp, bottom = 3.dp),
        ) {
            attached.forEach { f -> FileInChat(f, colors, Modifier.padding(bottom = 4.dp)) }
            if (text.isNotEmpty()) Row(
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
                    withHighlight(androidx.compose.ui.text.AnnotatedString(text), highlight, colors.accent.copy(alpha = 0.35f)),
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
    highlight: String,
    onRetry: () -> Unit,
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
                            text = withHighlight(remember(block.text) { markdownText(block.text) }, highlight, colors.accent.copy(alpha = 0.35f)),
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
                    PhAction(R.drawable.ph_speaker_high, stringResource(R.string.msg_read_aloud), colors) {
                        site.bhavishya.agent.voice.VoiceTts.speak(copyableText(msg.content))
                    }
                    PhAction(R.drawable.ph_share_network, stringResource(R.string.common_share), colors) { shareText(context, copyableText(msg.content)) }
                    PhAction(R.drawable.ph_arrow_clockwise, stringResource(R.string.msg_retry), colors, onRetry)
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

@Composable
private fun PhAction(icon: Int, description: String, colors: BhavishyaColors, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        PhIcon(icon, tint = colors.textTertiary, size = 17.dp)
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
            SheetAction(R.drawable.ph_arrow_bend_up_left, stringResource(R.string.msg_reply), colors) { run(onReply) }
            if (onEdit != null) SheetAction(R.drawable.ph_pencil_simple, stringResource(R.string.msg_edit), colors) { run(onEdit) }
            SheetAction(R.drawable.ph_copy, stringResource(R.string.common_copy), colors) { run(onCopy) }
            SheetAction(R.drawable.ph_file_text, stringResource(R.string.msg_select), colors) { run(onSelect) }
            SheetAction(R.drawable.ph_share_network, stringResource(R.string.common_share), colors) { run(onShare) }
        }
    }
}

@Composable
private fun SheetAction(icon: Int, label: String, colors: BhavishyaColors, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        PhIcon(icon, tint = colors.textPrimary, size = 21.dp)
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
                    RoundIconButton(R.drawable.ph_x, stringResource(R.string.common_close), colors.textSecondary, colors.surface2, onClose, filled = false)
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

// ======================== ABOVE THE INPUT ========================

/**
 * A question from Momo with its options as a tappable list (Q113). Tap one, or tap the mic and
 * say it ("pehla"). Shown above the input while a task waits for you.
 */
@Composable
internal fun QuestionCard(
    question: String,
    options: List<String>,
    colors: BhavishyaColors,
    onAnswer: (String) -> Unit,
    onSpeak: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .shadow(8.dp, RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp))
            .background(colors.aiBubble)
            .border(1.dp, colors.accent.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(question, fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, modifier = Modifier.weight(1f))
            RoundIconButton(R.drawable.ph_microphone, stringResource(R.string.composer_voice), colors.accent, colors.accentSoft, onSpeak, size = 36.dp, iconSize = 18.dp)
        }
        Spacer(Modifier.height(10.dp))
        options.forEachIndexed { i, option ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (i == 0) 0.dp else 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (i == 0) colors.accentSoft else colors.surface2)
                    .clickable { onAnswer(option) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Text("${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.accent)
                Spacer(Modifier.width(12.dp))
                Text(option, fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
            }
        }
    }
}

/**
 * Reopening a finished chat (Q117): Momo just asks "Anything else, or shall I go?" — never
 * "repeat this?". A new task, or "Bas" and he says bye.
 */
@Composable
internal fun AnythingElseCard(colors: BhavishyaColors, onNewTask: () -> Unit, onBye: () -> Unit, onSpeak: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 70.dp, top = 4.dp, bottom = 6.dp)
            .shadow(6.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(colors.aiBubble)
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Text(stringResource(R.string.chat_anything_else), fontSize = 14.5.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        SmallChip(stringResource(R.string.chat_new_task), primary = true, colors = colors, onClick = onNewTask)
        Spacer(Modifier.width(6.dp))
        SmallChip(stringResource(R.string.chat_bye), primary = false, colors = colors, onClick = onBye)
        RoundIconButton(R.drawable.ph_microphone, stringResource(R.string.composer_voice), colors.textSecondary, colors.surface2, onSpeak, filled = false, size = 34.dp, iconSize = 17.dp)
    }
}

@Composable
internal fun SmallChip(label: String, primary: Boolean, colors: BhavishyaColors, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (primary) colors.onAccent else colors.textPrimary,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (primary) colors.accent else colors.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

// ======================== COMPOSER ========================

/**
 * One pill (Q104): [+] [text] [mic ↔ send ↔ stop]. The right button changes with what you can do:
 * mic when empty, send when typed, stop while a task runs. A reply chip sits on top when replying.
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
    onSend: (String, ResponseStyle) -> Unit,
    onStop: () -> Unit,
    onAttach: (() -> Unit)?,
    colors: BhavishyaColors,
    onTypingChange: (Boolean) -> Unit = {},
    /** Bumped from outside to open the mic (Q113/Q117 "say it"). */
    speakRequest: Int = 0,
    /** Bumped from outside to focus the text box ("New task"). */
    focusRequest: Int = 0,
    /** Spoken words go here instead of the text box (answering a question). */
    onSpoken: ((String) -> Unit)? = null,
) {
    var value by remember { mutableStateOf(TextFieldValue("")) }
    val typing = value.text.isNotBlank()
    LaunchedEffect(typing) { onTypingChange(typing) }
    var dictated by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val spokenTo by rememberUpdatedState(onSpoken)

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        site.bhavishya.agent.floating.FloatingCircleManager.chatMicOpen = false
        if (result.resultCode == Activity.RESULT_OK) {
            // Q135/Q139: 5 guesses → the best one, with known mishearings fixed.
            val guesses = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
            val spoken = site.bhavishya.agent.voice.VoiceWords.pick(guesses).takeIf { it.isNotBlank() }
            site.bhavishya.agent.utils.SessionTrace.event("voice", "where" to "chat", "guesses" to guesses, "used" to spoken)
            val target = spokenTo
            if (spoken != null && target != null) {
                target(spoken)
            } else if (spoken != null) {
                val t = value.text
                val joined = if (t.isBlank()) spoken else (if (t.endsWith(" ")) t else "$t ") + spoken
                value = TextFieldValue(joined, TextRange(joined.length))
                dictated = true
                XLog.d("MoComposer", "recognized draft: responseStyle=${ResponseStyle.SPOKEN}")
            } else {
                Toast.makeText(context, R.string.voice_input_error, Toast.LENGTH_SHORT).show()
            }
        }
    }
    fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            site.bhavishya.agent.voice.VoiceLang.configureRecognition(this)
            putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.voice_input_prompt))
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            site.bhavishya.agent.voice.VoiceWords.addHints(this)
        }
        site.bhavishya.agent.voice.VoiceWords.warm()
        try {
            site.bhavishya.agent.floating.FloatingCircleManager.chatMicOpen = true
            voice.launch(intent)
        } catch (e: ActivityNotFoundException) {
            site.bhavishya.agent.floating.FloatingCircleManager.chatMicOpen = false
            XLog.e("MoComposer", "no speech recognizer", e)
            Toast.makeText(context, R.string.voice_input_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(speakRequest) { if (speakRequest > 0) listen() }
    LaunchedEffect(focusRequest) {
        if (focusRequest > 0) { runCatching { focus.requestFocus() }; keyboard?.show() }
    }

    LaunchedEffect(prefillText) {
        if (prefillText.isNotEmpty()) {
            value = TextFieldValue(prefillText, TextRange(prefillText.length))
            dictated = false
            XLog.d("MoComposer", "prefilled draft: responseStyle=${ResponseStyle.TEXT}")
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
        // Testing: a message starting with "#" is a note for the test report, never sent to the AI.
        if (text.startsWith("#") && site.bhavishya.agent.utils.SessionTrace.enabled) {
            site.bhavishya.agent.utils.SessionTrace.note(text.removePrefix("#").trim())
            Toast.makeText(context, "Note saved for the test report", Toast.LENGTH_SHORT).show()
            value = TextFieldValue("")
            dictated = false
            return
        }
        if (text.isEmpty() || !enabled || isAwaitingReply) return
        val full = replyTo?.let { "[Is par: \"${it.take(160)}\"]\n$text" } ?: text
        site.bhavishya.agent.utils.SessionTrace.event("you_sent", "text" to full, "spoken" to dictated)
        if (dictated) site.bhavishya.agent.floating.FloatingCircleManager.markDictatedTask(full)
        else {
            // Q139: typed words teach the voice list; a retyped misheard voice task teaches a correction.
            site.bhavishya.agent.voice.VoiceWords.learnFromRetype(text)
            site.bhavishya.agent.voice.VoiceWords.learnTyped(text)
        }
        val responseStyle = if (dictated) ResponseStyle.SPOKEN else ResponseStyle.TEXT
        XLog.i("MoComposer", "send: responseStyle=$responseStyle")
        dictated = false
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onSend(full, responseStyle)
        onClearReply()
        value = TextFieldValue("")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 8.dp),
    ) {
        AnimatedVisibility(visible = replyTo != null, enter = expandVertically(Chrome.motion()) + fadeIn(), exit = shrinkVertically(Chrome.motion()) + fadeOut()) {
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
                RoundIconButton(R.drawable.ph_x, stringResource(R.string.composer_reply_remove), colors.textTertiary, colors.surface2, onClearReply, filled = false, size = 36.dp, iconSize = 16.dp)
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
                // Q201: a round "+" like the send arrow; it opens the "+" sheet (attach, Momo se karwao, this chat).
                RoundAction(R.drawable.ph_plus, stringResource(R.string.composer_plus), colors.accentSoft, colors.accent, enabled = true) { onAttach() }
            } else {
                Spacer(Modifier.width(12.dp))
            }
            BasicTextField(
                value = value,
                onValueChange = {
                    val replacingAll = value.text.isNotEmpty() && value.selection.length == value.text.length && it.text != value.text
                    if (dictated && (it.text.isBlank() || replacingAll)) {
                        dictated = false
                        XLog.d("MoComposer", "dictated draft cleared/replaced: responseStyle=${ResponseStyle.TEXT}")
                    }
                    value = it
                },
                enabled = enabled,
                textStyle = TextStyle(fontFamily = MomoType.Body, fontSize = 16.sp, lineHeight = 22.sp, color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                maxLines = 6,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .padding(top = 10.dp, bottom = 10.dp, start = 8.dp, end = 6.dp)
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
                transitionSpec = { (scaleIn(Chrome.motion(), initialScale = 0.6f) + fadeIn(Chrome.motion())) togetherWith (scaleOut(Chrome.motion(), targetScale = 0.6f) + fadeOut(Chrome.motion())) },
                label = "composerAction",
            ) { m ->
                when (m) {
                    2 -> RoundAction(R.drawable.ph_stop_fill, stringResource(R.string.composer_stop), site.bhavishya.agent.ui.theme.Chrome.Danger, Color.White, enabled = true) { onStop() }
                    1 -> RoundAction(R.drawable.ph_arrow_up, stringResource(R.string.composer_send), colors.accent, colors.onAccent, enabled = enabled && !isAwaitingReply) { send() }
                    else -> RoundAction(R.drawable.ph_microphone, stringResource(R.string.composer_voice), colors.accentSoft, colors.accent, enabled = enabled) { listen() }
                }
            }
        }
    }
}

@Composable
private fun RoundAction(icon: Int, description: String, bg: Color, tint: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(42.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        PhIcon(icon, tint = tint, size = 20.dp)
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
internal fun BaatEmpty(name: String, userName: String?, colors: BhavishyaColors, @Suppress("UNUSED_PARAMETER") onSuggestion: (String) -> Unit = {}) {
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
