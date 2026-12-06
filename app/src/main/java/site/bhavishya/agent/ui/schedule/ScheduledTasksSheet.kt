// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.schedule

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentDialog
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import site.bhavishya.agent.R
import site.bhavishya.agent.schedule.PendingRun
import site.bhavishya.agent.schedule.Repeat
import site.bhavishya.agent.schedule.ScheduleNotices
import site.bhavishya.agent.schedule.ScheduledRunner
import site.bhavishya.agent.schedule.ScheduledTask
import site.bhavishya.agent.schedule.Schedules
import site.bhavishya.agent.ui.theme.Luxe
import site.bhavishya.agent.ui.theme.LuxeGhostButton
import site.bhavishya.agent.ui.theme.LuxeGoldButton
import site.bhavishya.agent.ui.theme.innerTopHighlight
import site.bhavishya.agent.ui.theme.luxeGold
import site.bhavishya.agent.ui.theme.luxeInk
import site.bhavishya.agent.utils.XLog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.util.Locale

/**
 * The Scheduled tasks popup: every schedule with its time, repeat and prompt; Run now, Remove
 * (with an inline confirm) and Add a task (prompt + time + repeat) — all by hand, no agent needed.
 * Uses the same [Schedules] store/alarms as the agent's schedule tool, so both stay in sync.
 * Always in the notch-island noir (black + brand gold gradient), whatever the app theme.
 */
object ScheduledTasksSheet {
    private const val TAG = "ScheduledSheet"

    /** [context] must be an Activity. [onDismiss] runs when the popup closes (e.g. to refresh a count). */
    fun show(context: Context, onDismiss: (() -> Unit)? = null) {
        XLog.i(TAG, "show: tasks=${Schedules.list().size}, pending=${Schedules.pending().size}")
        val dialog = ComponentDialog(context, R.style.DialogStyle)
        val view = ComposeView(context).apply {
            setContent {
                ScheduledTasksPopup(
                    onClose = { dialog.dismiss() },
                    onRunNow = { id ->
                        XLog.i(TAG, "runNow #$id")
                        ScheduledRunner.runByUser(id)
                        Toast.makeText(context, "Starting now…", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    },
                )
            }
        }
        dialog.setContentView(view)
        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            setGravity(Gravity.CENTER)
            setLayout((context.resources.displayMetrics.widthPixels * 0.94f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.72f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
    }

    internal fun remove(id: Int) {
        val ok = Schedules.cancel(id)
        ScheduleNotices.clear(id)
        XLog.i(TAG, "remove #$id ok=$ok")
    }

    internal fun add(prompt: String, hour: Int, minute: Int, repeat: Repeat): ScheduledTask {
        val first = Schedules.firstRun(hour, minute, null, repeat, ZonedDateTime.now())
        val saved = Schedules.add(prompt, first, repeat)
        XLog.i(TAG, "add ${Schedules.describe(saved)} exact=${Schedules.canBeExact()}")
        return saved
    }
}

// ───────────────────────────── formatting ─────────────────────────────

private val clockFmt = DateTimeFormatter.ofPattern("h:mm", Locale.ENGLISH)
private val ampmFmt = DateTimeFormatter.ofPattern("a", Locale.ENGLISH)
private val dayFmt = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)

private fun zoned(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

private fun dayLabel(at: ZonedDateTime): String {
    val today = LocalDate.now(at.zone)
    return when (at.toLocalDate()) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> at.format(dayFmt)
    }
}

private fun repeatLabel(repeat: Repeat, at: ZonedDateTime): String = when (repeat) {
    Repeat.ONCE -> "Once"
    Repeat.DAILY -> "Every day"
    Repeat.WEEKDAYS -> "Mon – Fri"
    Repeat.WEEKLY -> "Every " + at.dayOfWeek.getDisplayName(JTextStyle.SHORT, Locale.ENGLISH)
}

private fun relative(ms: Long): String {
    val mins = ((ms - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
    return when {
        mins < 1 -> "now"
        mins < 60 -> "in ${mins}m"
        mins < 24 * 60 -> "in ${mins / 60}h ${mins % 60}m"
        else -> "in ${mins / (24 * 60)}d"
    }
}

private val brandFont = FontFamily(Font(R.font.syncopate_bold, FontWeight.Bold))
private val goldText = TextStyle(brush = Luxe.goldBrush)

// ───────────────────────────── popup ─────────────────────────────

@Composable
private fun ScheduledTasksPopup(onClose: () -> Unit, onRunNow: (Int) -> Unit) {
    var tasks by remember { mutableStateOf(Schedules.list()) }
    var waiting by remember { mutableStateOf(emptyList<PendingRun>()) }
    var adding by remember { mutableStateOf(false) }
    var justAdded by remember { mutableIntStateOf(-1) }
    var tick by remember { mutableIntStateOf(0) }

    fun reload() {
        tasks = Schedules.list()
        waiting = Schedules.pending().filter { p -> tasks.none { it.id == p.id } }
        tick++
    }
    // Picks up schedules the agent adds while this is open and keeps "in 2h" fresh.
    LaunchedEffect(Unit) { while (true) { reload(); delay(20_000) } }

    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 340f)) }
    val density = LocalDensity.current
    val shape = RoundedCornerShape(30.dp)

    Column(
        modifier = Modifier
            .graphicsLayer {
                val p = appear.value
                alpha = p.coerceIn(0f, 1f)
                val s = 0.92f + 0.08f * p
                scaleX = s; scaleY = s
                translationY = (1f - p) * with(density) { 36.dp.toPx() }
            }
            .fillMaxWidth()
            .heightIn(max = 700.dp)
            .luxeInk(shape)
            .drawBehind {
                // warm gold aura behind the header
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Luxe.Gold.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(size.width * 0.18f, 0f),
                        radius = size.width * 0.75f,
                    ),
                    radius = size.width * 0.75f,
                    center = Offset(size.width * 0.18f, 0f),
                )
            }
            .padding(horizontal = 20.dp, vertical = 20.dp)
            .animateContentSize(spring(stiffness = 400f)),
    ) {
        Header(
            count = tasks.size,
            next = tasks.firstOrNull()?.nextRunAt,
            tick = tick,
            adding = adding,
            onClose = onClose,
        )
        Spacer(Modifier.height(16.dp))
        GoldDivider()
        Spacer(Modifier.height(14.dp))

        AnimatedContent(
            targetState = adding,
            transitionSpec = {
                (fadeIn(tween(260)) + slideInVertically(tween(320)) { it / 8 }) togetherWith
                    (fadeOut(tween(180)) + slideOutVertically(tween(220)) { -it / 10 })
            },
            modifier = Modifier.weight(1f, fill = false),
            label = "scheduleMode",
        ) { isAdding ->
            if (isAdding) {
                AddTaskForm(
                    onCancel = { adding = false },
                    onSave = { prompt, h, m, repeat ->
                        val saved = ScheduledTasksSheet.add(prompt, h, m, repeat)
                        justAdded = saved.id
                        adding = false
                        reload()
                    },
                )
            } else if (tasks.isEmpty() && waiting.isEmpty()) {
                EmptyState()
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (waiting.isNotEmpty()) {
                        item(key = "h-wait") { SectionLabel("Waiting for you") }
                        items(waiting, key = { "w${it.id}" }) { run ->
                            ScheduleCard(
                                modifier = Modifier.animateItem(),
                                at = zoned(run.dueAt),
                                badge = "Due " + relativePast(run.dueAt),
                                prompt = run.prompt,
                                highlight = false,
                                onRunNow = { onRunNow(run.id) },
                                onRemove = { ScheduledTasksSheet.remove(run.id); reload() },
                            )
                        }
                        item(key = "h-up") { Column { Spacer(Modifier.height(4.dp)); SectionLabel("Upcoming") } }
                    }
                    items(tasks, key = { "t${it.id}" }) { task ->
                        val at = zoned(task.nextRunAt)
                        ScheduleCard(
                            modifier = Modifier.animateItem(),
                            at = at,
                            badge = repeatLabel(task.repeat, at),
                            prompt = task.prompt,
                            highlight = task.id == justAdded,
                            onRunNow = { onRunNow(task.id) },
                            onRemove = { ScheduledTasksSheet.remove(task.id); reload() },
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !adding,
            enter = fadeIn(tween(220)) + expandVertically(),
            exit = fadeOut(tween(120)) + shrinkVertically(),
        ) {
            Column {
                Spacer(Modifier.height(18.dp))
                LuxeGoldButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add a task", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp)
                }
                if (!Schedules.canBeExact()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Exact alarms are off on this phone — tasks may start a few minutes late.",
                        color = Luxe.TaupeDim, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private fun relativePast(ms: Long): String {
    val mins = ((System.currentTimeMillis() - ms) / 60_000L).coerceAtLeast(0)
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "${mins}m ago"
        else -> "${mins / 60}h ago"
    }
}

@Composable
@Suppress("UNUSED_PARAMETER") // tick: forces a refresh of "next in …"
private fun Header(count: Int, next: Long?, tick: Int, adding: Boolean, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlowLogo(size = 44)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("BHAVISHYA", style = goldText, fontFamily = brandFont, fontSize = 9.sp, letterSpacing = 3.sp)
            Spacer(Modifier.height(3.dp))
            Text(
                if (adding) "New schedule" else "Scheduled tasks",
                color = Luxe.Pearl, fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
            )
            val sub = when {
                adding -> "Bhavishya will do it on its own, on time"
                count == 0 -> "Nothing planned yet"
                next != null -> "$count active · next ${relative(next)}"
                else -> "$count active"
            }
            Text(sub, color = Luxe.Taupe, fontSize = 12.sp)
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, Luxe.GoldRim, CircleShape)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Close, contentDescription = "Close", tint = Luxe.Taupe, modifier = Modifier.size(18.dp))
        }
    }
}

/** Logo with a slowly turning gold halo. */
@Composable
private fun GlowLogo(size: Int) {
    val turn = rememberInfiniteTransition(label = "halo")
    val angle by turn.animateFloat(0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart), label = "haloAngle")
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size.dp)) {
        Box(
            Modifier
                .size(size.dp)
                .graphicsLayer { rotationZ = angle }
                .drawBehind {
                    drawCircle(
                        brush = Brush.sweepGradient(listOf(Luxe.GoldDeep, Luxe.GoldLight, Luxe.Copper, Color.Transparent, Luxe.GoldDeep)),
                        style = Stroke(width = 1.6.dp.toPx()),
                        radius = this.size.minDimension / 2f - 1.dp.toPx(),
                    )
                },
        )
        Image(
            painter = painterResource(R.drawable.ic_brand_logo),
            contentDescription = null,
            modifier = Modifier.size((size - 8).dp).clip(CircleShape),
        )
    }
}

@Composable
private fun GoldDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Brush.horizontalGradient(listOf(Color.Transparent, Luxe.Gold.copy(alpha = 0.55f), Color.Transparent))),
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(Locale.ENGLISH), color = Luxe.TaupeDim, fontSize = 10.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp, modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
    )
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .luxeInk(CircleShape, rim = Luxe.Gold.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Schedule, contentDescription = null, tint = Luxe.Gold, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("Your day, on autopilot", color = Luxe.Pearl, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Add a task here, or just say:\n“रोज़ सुबह 8 बजे आज का मौसम बताना”",
            color = Luxe.Taupe, fontSize = 13.sp, lineHeight = 19.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

// ───────────────────────────── card ─────────────────────────────

@Composable
private fun ScheduleCard(
    modifier: Modifier,
    at: ZonedDateTime,
    badge: String,
    prompt: String,
    highlight: Boolean,
    onRunNow: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val rim by animateColorAsState(
        when {
            confirming -> Luxe.Gold.copy(alpha = 0.75f)
            highlight -> Luxe.Gold.copy(alpha = 0.9f)
            else -> Luxe.Gold.copy(alpha = 0.18f)
        },
        tween(400), label = "cardRim",
    )
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF1A150D), Luxe.InkCard)))
            .border(1.dp, rim, shape)
            .padding(14.dp)
            .animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            // Time column
            Column(Modifier.width(78.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(at.format(clockFmt), style = goldText, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                    Spacer(Modifier.width(3.dp))
                    Text(at.format(ampmFmt), color = Luxe.Gold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text(dayLabel(at), color = Luxe.Taupe, fontSize = 11.sp)
            }
            Box(
                Modifier
                    .padding(horizontal = 10.dp)
                    .width(1.dp)
                    .height(46.dp)
                    .background(Brush.verticalGradient(listOf(Luxe.Gold.copy(alpha = 0.5f), Color.Transparent))),
            )
            Column(Modifier.weight(1f)) {
                Badge(badge)
                Spacer(Modifier.height(6.dp))
                Text(prompt, color = Luxe.Pearl, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(12.dp))
        AnimatedContent(
            targetState = confirming,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(140)) },
            label = "cardActions",
        ) { isConfirming ->
            if (isConfirming) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Remove this schedule?", color = Luxe.Pearl, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    LuxeGhostButton(onClick = { confirming = false }, tint = Luxe.Taupe) {
                        Text("Keep", fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    LuxeGoldButton(
                        onClick = { confirming = false; onRemove() },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        sheen = false,
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Text("Remove", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    LuxeGhostButton(onClick = onRunNow) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Run now", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.weight(1f))
                    LuxeGhostButton(onClick = { confirming = true }, tint = Luxe.Taupe) {
                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Remove", fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String) {
    val shape = RoundedCornerShape(50)
    Text(
        text.uppercase(Locale.ENGLISH),
        color = Luxe.Gold, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
        modifier = Modifier
            .clip(shape)
            .background(Luxe.Gold.copy(alpha = 0.10f))
            .border(1.dp, Luxe.Gold.copy(alpha = 0.35f), shape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

// ───────────────────────────── add form ─────────────────────────────

private val suggestions = listOf(
    "आज का मौसम बताओ",
    "Good morning status लगाओ",
    "आज की top news सुनाओ",
    "दवाई का reminder दो",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTaskForm(onCancel: () -> Unit, onSave: (String, Int, Int, Repeat) -> Unit) {
    val now = remember { ZonedDateTime.now() }
    var prompt by remember { mutableStateOf("") }
    var hour by remember { mutableIntStateOf(if (now.hour < 8) 8 else (now.hour + 1) % 24) }
    var minute by remember { mutableIntStateOf(0) }
    var repeat by remember { mutableStateOf(Repeat.DAILY) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val first = Schedules.firstRun(hour, minute, null, repeat, ZonedDateTime.now())

    Column(Modifier.fillMaxWidth()) {
        FieldLabel("What should Bhavishya do?")
        val fieldShape = RoundedCornerShape(16.dp)
        var focused by remember { mutableStateOf(false) }
        val fieldRim by animateColorAsState(
            if (error != null) Luxe.Garnet.copy(alpha = 0.8f) else if (focused) Luxe.Gold.copy(alpha = 0.85f) else Luxe.Gold.copy(alpha = 0.22f),
            tween(220), label = "fieldRim",
        )
        Box(
            Modifier
                .fillMaxWidth()
                .clip(fieldShape)
                .background(Color.White.copy(alpha = 0.035f))
                .border(1.dp, fieldRim, fieldShape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (prompt.isEmpty()) {
                Text("e.g. Send a good-morning status on WhatsApp", color = Luxe.TaupeDim, fontSize = 14.sp)
            }
            BasicTextField(
                value = prompt,
                onValueChange = { prompt = it; error = null },
                textStyle = TextStyle(color = Luxe.Pearl, fontSize = 14.sp, lineHeight = 20.sp),
                cursorBrush = SolidColor(Luxe.Gold),
                minLines = 2,
                maxLines = 5,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        AnimatedVisibility(visible = error != null) {
            Text(error.orEmpty(), color = Luxe.Garnet, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.forEach { s ->
                val shape = RoundedCornerShape(50)
                Text(
                    s, color = Luxe.Taupe, fontSize = 12.sp,
                    modifier = Modifier
                        .clip(shape)
                        .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
                        .clickable { prompt = s; error = null }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        FieldLabel("When")
        Row(verticalAlignment = Alignment.CenterVertically) {
            val timeShape = RoundedCornerShape(18.dp)
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .clip(timeShape)
                    .background(Color.White.copy(alpha = 0.035f))
                    .border(1.dp, Luxe.Gold.copy(alpha = 0.45f), timeShape)
                    .clickable { picking = true }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                val t = first.withHour(hour).withMinute(minute)
                Text(t.format(clockFmt), style = goldText, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(4.dp))
                Text(t.format(ampmFmt), color = Luxe.Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 5.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Starts ${dayLabel(first).lowercaseIfRelative()}", color = Luxe.Pearl, fontSize = 13.sp)
                Text(repeatLabel(repeat, first), color = Luxe.Taupe, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(16.dp))
        FieldLabel("Repeat")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(Repeat.ONCE to "Once", Repeat.DAILY to "Daily", Repeat.WEEKDAYS to "Weekdays", Repeat.WEEKLY to "Weekly")
                .forEach { (r, label) -> RepeatChip(label, selected = r == repeat, modifier = Modifier.weight(1f)) { repeat = r } }
        }

        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LuxeGhostButton(
                onClick = onCancel, tint = Luxe.Taupe,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            ) { Text("Cancel", fontSize = 14.sp) }
            Spacer(Modifier.width(10.dp))
            LuxeGoldButton(
                onClick = {
                    val text = prompt.trim()
                    if (text.isEmpty()) error = "Tell Bhavishya what to do" else onSave(text, hour, minute, repeat)
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Schedule", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (picking) {
        val state = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = false)
        Dialog(onDismissRequest = { picking = false }) {
            Column(
                Modifier
                    .luxeInk(RoundedCornerShape(28.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Pick a time", color = Luxe.Pearl, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                TimePicker(
                    state = state,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = Color.White.copy(alpha = 0.05f),
                        clockDialSelectedContentColor = Luxe.OnGold,
                        clockDialUnselectedContentColor = Luxe.Pearl,
                        selectorColor = Luxe.Gold,
                        containerColor = Luxe.Ink,
                        periodSelectorBorderColor = Luxe.Gold.copy(alpha = 0.5f),
                        periodSelectorSelectedContainerColor = Luxe.Gold.copy(alpha = 0.22f),
                        periodSelectorUnselectedContainerColor = Color.Transparent,
                        periodSelectorSelectedContentColor = Luxe.GoldLight,
                        periodSelectorUnselectedContentColor = Luxe.Taupe,
                        timeSelectorSelectedContainerColor = Luxe.Gold.copy(alpha = 0.22f),
                        timeSelectorUnselectedContainerColor = Color.White.copy(alpha = 0.05f),
                        timeSelectorSelectedContentColor = Luxe.GoldLight,
                        timeSelectorUnselectedContentColor = Luxe.Pearl,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LuxeGhostButton(onClick = { picking = false }, tint = Luxe.Taupe) { Text("Cancel", fontSize = 14.sp) }
                    Spacer(Modifier.width(10.dp))
                    LuxeGoldButton(
                        onClick = { hour = state.hour; minute = state.minute; picking = false },
                        sheen = false,
                    ) { Text("Set time", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

private fun String.lowercaseIfRelative(): String =
    if (this == "Today" || this == "Tomorrow") lowercase(Locale.ENGLISH) else "on $this"

@Composable
private fun FieldLabel(text: String) {
    Text(
        text, color = Luxe.Taupe, fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp,
        modifier = Modifier.padding(start = 2.dp, bottom = 8.dp),
    )
}

@Composable
private fun RepeatChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val base = modifier.height(38.dp)
    val styled = if (selected) base.luxeGold(shape, glow = 6.dp) else base
        .clip(shape)
        .background(Color.White.copy(alpha = 0.035f))
        .border(1.dp, Color.White.copy(alpha = 0.09f), shape)
    Box(
        modifier = styled.clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Luxe.OnGold else Luxe.Taupe,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
