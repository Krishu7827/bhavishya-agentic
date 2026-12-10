// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class)

package site.bhavishya.agent.ui.chat

import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.LocalTaxi
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import site.bhavishya.agent.schedule.Repeat
import site.bhavishya.agent.schedule.ScheduledTask
import site.bhavishya.agent.schedule.Schedules
import site.bhavishya.agent.shake.ShakeSettingsActivity
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.ui.schedule.ScheduledTasksSheet
import site.bhavishya.agent.utils.XLog
import site.bhavishya.agent.wakeword.HeyBhavishyaActivity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/*
 * Kaam (Tasks): what Momo is doing now + what he keeps doing for you. Swipe a goal left to stop it.
 * Pure UI over what already exists (the agent task, AutoReplyManager monitors, Schedules), so
 * nothing about how tasks run changes. Ideas now come from Momo himself (MomoIdeas + MomoStage).
 */

private const val TAG = "HomeTabs"

// ======================== SHARED BITS ========================

@Composable
private fun SectionLabel(text: String, colors: BhavishyaColors, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) {
        Text(
            text.uppercase(),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) Text(trailing, fontSize = 12.sp, color = colors.textTertiary)
    }
}

@Composable
private fun IconTile(icon: ImageVector, bg: Color, tint: Color, size: Int = 38) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size * 0.52f).dp))
    }
}

@Composable
private fun MomoCard(colors: BhavishyaColors, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.aiBubble)
            .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(20.dp))
            .then(modifier),
        content = content,
    )
}

@Composable
private fun PillButton(
    label: String,
    colors: BhavishyaColors,
    primary: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (primary) colors.accent else colors.surface2,
        modifier = Modifier.heightIn(min = 40.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = if (primary) colors.onAccent else colors.textPrimary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (primary) colors.onAccent else colors.textPrimary)
        }
    }
}

private fun Context.asActivity(): Activity? = this as? Activity

// ======================== KAAM ========================

@Composable
fun KaamTab(
    isTaskRunning: Boolean,
    currentTaskText: String?,
    latestStep: String?,
    monitors: List<String>,
    onStopTask: (String) -> Unit,
    onStopAll: () -> Unit,
    onAddAutoReply: () -> Unit,
    onOpenChat: () -> Unit,
    snackbar: SnackbarHostState,
    colors: BhavishyaColors,
    /** "New task" button (ChatGPT Scheduled style): back to the chat, input focused. */
    onNewTask: () -> Unit = {},
    /** A recommended task was tapped: put it in the chat box. */
    onTry: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var schedules by remember { mutableStateOf(emptyList<ScheduledTask>()) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var done by remember { mutableStateOf(emptyList<site.bhavishya.agent.ui.momo.MomoLog.Entry>()) }
    LaunchedEffect(reloadKey) {
        while (true) {
            schedules = runCatching { Schedules.list() }.getOrElse {
                XLog.e(TAG, "schedules load failed", it); emptyList()
            }
            done = site.bhavishya.agent.ui.momo.MomoLog.recent(30)
            delay(15_000)
        }
    }
    var adding by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<ScheduledTask?>(null) }

    fun removeSchedule(task: ScheduledTask) {
        ScheduledTasksSheet.remove(task.id)
        reloadKey++
        scope.launch {
            val r = snackbar.showSnackbar(
                context.getString(R.string.kaam_removed, task.prompt.take(40)),
                actionLabel = context.getString(R.string.common_undo),
                duration = SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed) {
                runCatching {
                    Schedules.add(task.prompt, Instant.ofEpochMilli(task.nextRunAt).atZone(ZoneId.systemDefault()), task.repeat)
                }.onFailure { XLog.e(TAG, "undo schedule failed", it) }
                reloadKey++
            }
        }
    }
    fun stopMonitor(contact: String) {
        onStopTask(contact)
        scope.launch { snackbar.showSnackbar(context.getString(R.string.kaam_autoreply_off, contact), duration = SnackbarDuration.Short) }
    }

    // ChatGPT "Scheduled" layout (Q108): tabs, what's on, recommended, and a floating New task.
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 Active · 1 Done
    var recommend by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tab) { if (tab == 1) done = site.bhavishya.agent.ui.momo.MomoLog.recent(30) }
    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Tabs
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(R.string.kaam_tab_active, R.string.kaam_tab_done).forEachIndexed { i, label ->
                Text(
                    stringResource(label),
                    fontSize = 14.5.sp,
                    fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (tab == i) colors.textPrimary else colors.textTertiary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (tab == i) colors.surface2 else Color.Transparent)
                        .clickable { tab = i }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        if (tab == 0) {
        GuideTip("kaam", stringResource(R.string.guide_kaam))
        // ---- Now ----
        Column {
            SectionLabel(stringResource(R.string.kaam_now), colors)
            if (isTaskRunning) {
                MomoCard(colors) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                        Momo(mood = MomoMood.Working, size = 46.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                currentTaskText?.takeIf { it.isNotBlank() } ?: stringResource(R.string.kaam_running),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            AnimatedContent(
                                targetState = latestStep?.lineSequence()?.firstOrNull() ?: stringResource(R.string.status_working),
                                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                                label = "kaamStep",
                            ) { s ->
                                Text(s, fontSize = 13.sp, color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    LinearProgressIndicator(
                        color = colors.accent,
                        trackColor = colors.surface2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .clip(RoundedCornerShape(50)),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    ) {
                        PillButton(stringResource(R.string.kaam_open_chat), colors, primary = false, onClick = onOpenChat)
                        PillButton(stringResource(R.string.common_stop), colors, primary = false, onClick = onStopAll, icon = Icons.Outlined.PauseCircleOutline)
                    }
                }
            } else {
                MomoCard(colors) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                        Momo(mood = MomoMood.Idle, size = 46.dp, animate = false)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.kaam_idle),
                            fontSize = 14.5.sp,
                            lineHeight = 20.sp,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }

        // ---- Auto-reply: always on top, easy to find (Momo v2) ----
        MomoCard(colors) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onAddAutoReply)
                    .padding(12.dp),
            ) {
                Momo(mood = MomoMood.Reading, size = 46.dp, animate = monitors.isNotEmpty())
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.kaam_ar_title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                    Text(
                        if (monitors.isEmpty()) stringResource(R.string.kaam_ar_off)
                        else stringResource(R.string.kaam_ar_on, monitors.take(3).joinToString(", ")),
                        fontSize = 13.sp,
                        color = if (monitors.isEmpty()) colors.textSecondary else colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                PillButton(
                    stringResource(if (monitors.isEmpty()) R.string.kaam_ar_setup else R.string.kaam_ar_change),
                    colors,
                    primary = monitors.isEmpty(),
                    onClick = onAddAutoReply,
                )
            }
        }

        // ---- Keeps doing ----
        Column {
            val total = monitors.size + schedules.size
            SectionLabel(
                stringResource(R.string.kaam_ongoing),
                colors,
                trailing = if (total > 0) "$total" else null,
            )
            if (total == 0) {
                MomoCard(colors) {
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Momo(mood = MomoMood.Sleeping, size = 64.dp, animate = false)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.kaam_ongoing_empty),
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else {
                MomoCard(colors) {
                    monitors.forEachIndexed { i, contact ->
                        SwipeAwayRow(rowKey = "mon-$contact", colors = colors, onSwiped = { stopMonitor(contact) }) {
                            GoalRow(
                                icon = Icons.AutoMirrored.Outlined.Chat,
                                title = stringResource(R.string.kaam_reply_to, contact),
                                subtitle = stringResource(R.string.kaam_add_autoreply),
                                autopilot = true,
                                colors = colors,
                                divider = i < monitors.size - 1 || schedules.isNotEmpty(),
                                onClick = null,
                            )
                        }
                    }
                    schedules.forEachIndexed { i, task ->
                        SwipeAwayRow(rowKey = "sch-${task.id}", colors = colors, onSwiped = { removeSchedule(task) }) {
                            GoalRow(
                                icon = Icons.Outlined.Schedule,
                                title = task.prompt,
                                subtitle = scheduleLabel(context, task),
                                autopilot = false,
                                colors = colors,
                                divider = i < schedules.size - 1,
                                onClick = { detail = task },
                            )
                        }
                    }
                }
                Text(
                    stringResource(R.string.kaam_swipe_hint),
                    fontSize = 12.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(start = 6.dp, top = 8.dp),
                )
            }
        }


        // ---- Recommended (Phosphor duotone icons, soft colours, no emojis) ----
        Column {
            SectionLabel(stringResource(R.string.kaam_recommended), colors)
            MomoCard(colors) {
                RECOMMENDED.forEachIndexed { i, (icon, tint, text) ->
                    val label = stringResource(text)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { recommend = label; adding = true }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(tint).copy(alpha = 0.14f)),
                        ) {
                            site.bhavishya.agent.ui.theme.PhIcon(icon, tint = Color(tint), size = 20.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(label, fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    }
                    if (i < RECOMMENDED.size - 1) Box(Modifier.fillMaxWidth().padding(start = 60.dp).height(0.5.dp).background(colors.divider))
                }
            }
        }
        } else {
        // ---- Recently done: what Momo did on his own (auto-replies)
        if (done.isEmpty()) {
            Text(stringResource(R.string.kaam_done_empty), fontSize = 14.sp, color = colors.textTertiary, modifier = Modifier.padding(6.dp))
        }
        if (done.isNotEmpty()) {
            Column {
                SectionLabel(stringResource(R.string.kaam_log), colors)
                MomoCard(colors) {
                    done.forEachIndexed { i, e ->
                        GoalRow(
                            icon = Icons.AutoMirrored.Outlined.Chat,
                            title = stringResource(R.string.kaam_log_reply, e.contact),
                            subtitle = "“${e.text.take(48)}${if (e.text.length > 48) "…" else ""}” · " +
                                android.text.format.DateUtils.getRelativeTimeSpanString(e.at).toString(),
                            autopilot = false,
                            colors = colors,
                            divider = i < done.size - 1,
                            onClick = null,
                        )
                    }
                }
            }
        }

        }
        Spacer(Modifier.height(72.dp))
    }
    // Floating "New task" (ChatGPT Scheduled): a task that runs on its own, daily or once.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 18.dp, bottom = 18.dp)
            .shadow(8.dp, RoundedCornerShape(50))
            .clip(RoundedCornerShape(50))
            .background(colors.accent)
            .clickable { recommend = null; adding = true }
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        site.bhavishya.agent.ui.theme.PhIcon(R.drawable.ph_plus, tint = colors.onAccent, size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.kaam_new_task), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onAccent)
    }
    }

    if (adding) {
        AddScheduleSheet(colors = colors, initialPrompt = recommend.orEmpty(), onDismiss = { adding = false }) { prompt, hour, minute, repeat ->
            runCatching { ScheduledTasksSheet.add(prompt, hour, minute, repeat) }
                .onSuccess {
                    reloadKey++
                    scope.launch { snackbar.showSnackbar(context.getString(R.string.kaam_added, scheduleLabel(context, it)), duration = SnackbarDuration.Short) }
                }
                .onFailure { XLog.e(TAG, "add schedule failed", it) }
            adding = false
        }
    }
    detail?.let { task ->
        ScheduleDetailSheet(
            task = task,
            colors = colors,
            onDismiss = { detail = null },
            onRunNow = {
                site.bhavishya.agent.schedule.ScheduledRunner.runByUser(task.id)
                detail = null
                onOpenChat()
            },
            onRemove = { detail = null; removeSchedule(task) },
        )
    }
}

/** Recommended tasks for Kaam: Phosphor duotone icon, its soft colour, the task. */
private val RECOMMENDED = listOf(
    Triple(R.drawable.ph_newspaper_duo, 0xFF4C8DF6, R.string.rec_news),
    Triple(R.drawable.ph_sun_duo, 0xFFE8A33A, R.string.rec_weather),
    Triple(R.drawable.ph_wallet_duo, 0xFF2EAD6B, R.string.rec_budget),
    Triple(R.drawable.ph_film_strip_duo, 0xFFB45CE0, R.string.rec_watch),
    Triple(R.drawable.ph_book_open_duo, 0xFFE0565B, R.string.rec_book),
    Triple(R.drawable.ph_heartbeat_duo, 0xFF1FA7A0, R.string.rec_water),
)

// ======================== SCHEDULE SHEETS (theme-coloured) ========================

private val REPEATS = listOf(
    Repeat.DAILY to R.string.sched_daily, Repeat.WEEKDAYS to R.string.sched_weekdays,
    Repeat.WEEKLY to R.string.sched_weekly, Repeat.ONCE to R.string.sched_once,
)

/** Add a daily task without leaving the theme: what, when, how often. */
@Composable
private fun AddScheduleSheet(
    colors: BhavishyaColors,
    initialPrompt: String = "",
    onDismiss: () -> Unit,
    onSave: (prompt: String, hour: Int, minute: Int, repeat: Repeat) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var prompt by remember { mutableStateOf(initialPrompt) }
    var repeat by remember { mutableStateOf(Repeat.DAILY) }
    val time = rememberTimePickerState(initialHour = 8, initialMinute = 0, is24Hour = false)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.aiBubble) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Momo(mood = MomoMood.Asking, size = 44.dp)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.sched_title), fontFamily = MomoType.Display, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = colors.textPrimary)
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it.take(300) },
                label = { Text(stringResource(R.string.sched_what)) },
                placeholder = { Text(stringResource(R.string.sched_what_hint), color = colors.textTertiary) },
                minLines = 2,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.aiBubbleBorder,
                    focusedLabelColor = colors.accent,
                    unfocusedLabelColor = colors.textSecondary,
                    cursorColor = colors.accent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.sched_when), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary)
            TimeInput(
                state = time,
                colors = TimePickerDefaults.colors(
                    timeSelectorSelectedContainerColor = colors.accentSoft,
                    timeSelectorSelectedContentColor = colors.textPrimary,
                    timeSelectorUnselectedContainerColor = colors.surface2,
                    timeSelectorUnselectedContentColor = colors.textPrimary,
                    periodSelectorSelectedContainerColor = colors.accentSoft,
                    periodSelectorSelectedContentColor = colors.textPrimary,
                    periodSelectorUnselectedContentColor = colors.textSecondary,
                    periodSelectorBorderColor = colors.aiBubbleBorder,
                ),
            )
            Text(stringResource(R.string.sched_repeat), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                REPEATS.forEach { (r, label) ->
                    val on = r == repeat
                    Text(
                        stringResource(label),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on) colors.background else colors.textPrimary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (on) colors.textPrimary else colors.surface2)
                            .clickable { repeat = r }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
            val ok = prompt.isNotBlank()
            Surface(
                onClick = { if (ok) onSave(prompt.trim(), time.hour, time.minute, repeat) },
                enabled = ok,
                shape = RoundedCornerShape(50),
                color = if (ok) colors.accent else colors.surface2,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 14.dp)) {
                    Text(stringResource(R.string.sched_add), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (ok) colors.onAccent else colors.textTertiary)
                }
            }
        }
    }
}

@Composable
private fun ScheduleDetailSheet(
    task: ScheduledTask,
    colors: BhavishyaColors,
    onDismiss: () -> Unit,
    onRunNow: () -> Unit,
    onRemove: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.aiBubble) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(task.prompt, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = colors.accent2Ink, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(scheduleLabel(LocalContext.current, task), fontSize = 14.sp, color = colors.textSecondary)
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(onClick = onRunNow, shape = RoundedCornerShape(50), color = colors.accent, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 13.dp)) {
                        Text(stringResource(R.string.sched_run_now), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = colors.onAccent)
                    }
                }
                Surface(onClick = onRemove, shape = RoundedCornerShape(50), color = colors.surface2, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 13.dp)) {
                        Text(stringResource(R.string.common_delete), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = site.bhavishya.agent.ui.theme.Chrome.Danger)
                    }
                }
            }
        }
    }
}

/** Swipe left to remove; the row snaps back and the action decides what happens next. */
@Composable
private fun SwipeAwayRow(rowKey: String, colors: BhavishyaColors, onSwiped: () -> Unit, content: @Composable () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val state = key(rowKey) {
        rememberSwipeToDismissBoxState(
            confirmValueChange = { v ->
                if (v == SwipeToDismissBoxValue.EndToStart) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSwiped()
                }
                false
            },
        )
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier.fillMaxSize().background(site.bhavishya.agent.ui.theme.Chrome.Danger).padding(end = 20.dp),
            ) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.common_stop), tint = Color.White)
            }
        },
    ) {
        Box(Modifier.background(colors.aiBubble)) { content() }
    }
}

@Composable
private fun GoalRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    autopilot: Boolean,
    colors: BhavishyaColors,
    divider: Boolean,
    onClick: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp)) {
            IconTile(icon, colors.accent2, colors.accent2Ink)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(subtitle, fontSize = 12.5.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (autopilot) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.common_on),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            color = colors.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(colors.accentSoft)
                                .padding(horizontal = 7.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            if (onClick != null) Icon(Icons.Default.ChevronRight, contentDescription = null, tint = colors.textTertiary)
        }
        if (divider) Box(Modifier.fillMaxWidth().padding(start = 62.dp).height(1.dp).background(colors.divider))
    }
}

/** "Every day · 8:00 AM", in the app's language. */
private fun scheduleLabel(context: Context, task: ScheduledTask): String {
    val loc = site.bhavishya.agent.ui.momo.MomoLocale.dateLocale()
    val at = Instant.ofEpochMilli(task.nextRunAt).atZone(ZoneId.systemDefault())
    val time = at.format(DateTimeFormatter.ofPattern("h:mm a", loc))
    return when (task.repeat) {
        Repeat.ONCE -> context.getString(R.string.sched_once) + " · " + at.format(DateTimeFormatter.ofPattern("d MMM, h:mm a", loc))
        Repeat.DAILY -> context.getString(R.string.sched_daily) + " · " + time
        Repeat.WEEKDAYS -> context.getString(R.string.sched_weekdays) + " · " + time
        Repeat.WEEKLY -> context.getString(R.string.sched_weekly) + " · " + at.dayOfWeek.getDisplayName(TextStyle.SHORT, loc) + ", " + time
    }
}
