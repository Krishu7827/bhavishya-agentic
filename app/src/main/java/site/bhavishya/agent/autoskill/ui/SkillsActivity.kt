// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package site.bhavishya.agent.autoskill.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import site.bhavishya.agent.R
import site.bhavishya.agent.autoskill.AiRows
import site.bhavishya.agent.autoskill.RowsParser
import site.bhavishya.agent.autoskill.SkillAlarms
import site.bhavishya.agent.autoskill.SkillLaunch
import site.bhavishya.agent.autoskill.SkillNotices
import site.bhavishya.agent.autoskill.SkillRecorder
import site.bhavishya.agent.autoskill.SkillRunner
import site.bhavishya.agent.autoskill.SkillStep
import site.bhavishya.agent.autoskill.SkillStore
import site.bhavishya.agent.autoskill.SkillTrigger
import site.bhavishya.agent.autoskill.StepAction
import site.bhavishya.agent.autoskill.TaughtSkill
import site.bhavishya.agent.autoskill.TextMatch
import site.bhavishya.agent.schedule.Schedules
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.ui.chat.BhavishyaColors
import site.bhavishya.agent.ui.files.ThemedActivity
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.theme.Chrome
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.ui.theme.RoundIconButton
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.Locale

/**
 * Skills: its own section. Teach a skill by doing it once, check and edit the steps, give it a time
 * or a voice phrase, and run it (with data rows when it has blanks to fill).
 */
class SkillsActivity : ThemedActivity() {
    companion object {
        private const val TAG = "SkillsActivity"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_ID = "skill_id"
        private const val EXTRA_FRESH = "fresh"
        private const val EXTRA_ROWS = "rows_text"

        fun listIntent(context: Context): Intent =
            Intent(context, SkillsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun editIntent(context: Context, id: String, fresh: Boolean = false): Intent =
            listIntent(context).putExtra(EXTRA_MODE, "edit").putExtra(EXTRA_ID, id).putExtra(EXTRA_FRESH, fresh)

        fun runIntent(context: Context, id: String, rowsText: String): Intent =
            listIntent(context).putExtra(EXTRA_MODE, "run").putExtra(EXTRA_ID, id).putExtra(EXTRA_ROWS, rowsText)

        /** From the sidebar. */
        fun start(context: Context) {
            context.startActivity(Intent(context, SkillsActivity::class.java))
            rise(context)
        }
    }

    private val route = mutableStateOf<Route>(Route.List)
    private val resumes = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        route.value = routeOf(intent)
        XLog.i(TAG, "open ${route.value}")
        setContent {
            SkillsApp(colors, route.value, resumes.intValue, go = { route.value = it }, close = { finish() })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        route.value = routeOf(intent)
        XLog.i(TAG, "new intent ${route.value}")
    }

    override fun onResume() {
        super.onResume()
        resumes.intValue++
    }

    private fun routeOf(i: Intent?): Route {
        val id = i?.getStringExtra(EXTRA_ID)
        return when (i?.getStringExtra(EXTRA_MODE)) {
            "edit" -> if (id != null) Route.Edit(id, i.getBooleanExtra(EXTRA_FRESH, false)) else Route.List
            "run" -> if (id != null) Route.Run(id, i.getStringExtra(EXTRA_ROWS) ?: "") else Route.List
            else -> Route.List
        }
    }
}

sealed class Route {
    object List : Route()
    data class Edit(val id: String, val fresh: Boolean) : Route()
    data class Run(val id: String, val rowsText: String) : Route()
}

@Composable
private fun SkillsApp(colors: BhavishyaColors, route: Route, resumes: Int, go: (Route) -> Unit, close: () -> Unit) {
    BackHandler(enabled = route !is Route.List) { go(Route.List) }
    Box(Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.systemBars)) {
        when (route) {
            is Route.List -> ListScreen(colors, resumes, go, close)
            is Route.Edit -> EditScreen(colors, route.id, route.fresh, resumes, go)
            is Route.Run -> RunScreen(colors, route.id, route.rowsText, go)
        }
    }
}

// ======================================================================= List

@Composable
private fun ListScreen(colors: BhavishyaColors, resumes: Int, go: (Route) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val skills = remember(resumes) { SkillStore.all() }
    val a11yOn = remember(resumes) { BhavishyaAccessibilityService.getInstance() != null }
    var teach by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBar(colors, stringResource(R.string.sk_title), onBack = close)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            if (!a11yOn) item("a11y") { A11yBanner(colors) }
            if (skills.isEmpty()) {
                item("intro") { Intro(colors) }
            } else {
                items(skills, key = { it.id }) { s ->
                    SkillCard(
                        s, colors,
                        onRun = { runOrAsk(context, s, go) },
                        onEdit = { go(Route.Edit(s.id, false)) },
                    )
                }
            }
        }
        PrimaryButton(colors, stringResource(R.string.sk_teach_new), R.drawable.ph_plus, Modifier.padding(16.dp)) { teach = true }
    }
    if (teach) TeachDialog(colors, onDismiss = { teach = false })
}

/** Plain skills start at once; skills with data rows or a submit step open the run page first. */
private fun runOrAsk(context: Context, s: TaughtSkill, go: (Route) -> Unit) {
    if (s.vars.isNotEmpty() || s.hasRisk) {
        go(Route.Run(s.id, ""))
        return
    }
    val reason = SkillUiRun.launch(context, s, emptyList(), SkillRunner.Source.MANUAL)
    if (reason != null) Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
}

@Composable
private fun Intro(colors: BhavishyaColors) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Momo(mood = MomoMood.Waving, size = 84.dp)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.sk_intro_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        listOf(
            R.drawable.ph_hand_tap to R.string.sk_intro_1,
            R.drawable.ph_lightning to R.string.sk_intro_2,
            R.drawable.ph_alarm to R.string.sk_intro_3,
            R.drawable.ph_shield_check to R.string.sk_intro_4,
        ).forEach { (icon, text) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                    .background(colors.aiBubble).padding(12.dp),
            ) {
                PhIcon(icon, tint = colors.accent, size = 22.dp)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(text), fontSize = 14.sp, color = colors.textPrimary)
            }
        }
    }
}

@Composable
private fun A11yBanner(colors: BhavishyaColors) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(14.dp))
            .background(Chrome.Warning.copy(alpha = 0.15f)).padding(12.dp),
    ) {
        PhIcon(R.drawable.ph_warning, tint = Chrome.Warning, size = 22.dp)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.sk_a11y_off), fontSize = 13.5.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        SmallButton(colors, stringResource(R.string.common_turn_on)) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

@Composable
private fun SkillCard(s: TaughtSkill, colors: BhavishyaColors, onRun: () -> Unit, onEdit: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(18.dp)).background(colors.aiBubble)
            .clickable(onClick = onEdit).padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.sk_card_sub, s.appLabel, s.steps.count { it.action != StepAction.OPEN_APP }),
                    fontSize = 12.5.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            RoundIconButton(R.drawable.ph_play_fill, stringResource(R.string.sk_run), colors.onAccent, colors.accent, onRun)
        }
        val chips = buildList {
            if (s.vars.isNotEmpty()) add(stringResource(R.string.sk_chip_rows, s.vars.size))
            s.trigger?.takeIf { it.enabled }?.let { add("⏰ " + timeText(it.hour, it.minute) + " · " + stringResource(repeatLabel(it.repeat))) }
            if (s.voice.isNotEmpty()) add("🎙 " + s.voice.first())
        }
        if (chips.isNotEmpty()) {
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chips.forEach { Chip(it, colors) }
            }
        }
        if (s.lastResult.isNotBlank()) {
            Text(
                (if (s.lastRunAt > 0) DateUtils.getRelativeTimeSpanString(s.lastRunAt).toString() + " · " else "") + s.lastResult,
                fontSize = 12.sp, color = colors.textTertiary, modifier = Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ======================================================================= Teach

private class AppRow(val pkg: String, val label: String, val icon: ImageBitmap?)

@Composable
private fun TeachDialog(colors: BhavishyaColors, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<AppRow?>(null) }
    val apps by produceState<List<AppRow>?>(null) {
        value = withContext(Dispatchers.IO) {
            SkillLaunch.launchable(context).map { AppRow(it.pkg, it.label, appIcon(context, it.pkg)) }
        }
    }
    val shown = remember(apps, query) {
        apps.orEmpty().filter { query.isBlank() || it.label.contains(query.trim(), true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(stringResource(R.string.sk_teach_title), color = colors.textPrimary) },
        text = {
            Column {
                Text(stringResource(R.string.sk_teach_help), fontSize = 13.sp, color = colors.textSecondary)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(60) }, singleLine = true,
                    label = { Text(stringResource(R.string.sk_name_hint)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.sk_pick_app)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(260.dp)) {
                    if (apps == null) {
                        CircularProgressIndicator(color = colors.accent, modifier = Modifier.align(Alignment.Center))
                    } else {
                        LazyColumn {
                            items(shown, key = { it.pkg }) { a ->
                                val on = picked?.pkg == a.pkg
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .background(if (on) colors.accentSoft else Color.Transparent)
                                        .clickable { picked = a }.padding(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    if (a.icon != null) Image(a.icon, contentDescription = null, modifier = Modifier.size(30.dp))
                                    else Box(Modifier.size(30.dp).clip(CircleShape).background(colors.surface2))
                                    Spacer(Modifier.width(10.dp))
                                    Text(a.label, color = colors.textPrimary, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = picked != null, onClick = {
                val app = picked ?: return@TextButton
                val reason = SkillRecorder.start(context, name, app.pkg, app.label)
                if (reason != null) Toast.makeText(context, reason, Toast.LENGTH_LONG).show() else onDismiss()
            }) { Text(stringResource(R.string.sk_teach_start), color = if (picked != null) colors.accent else colors.textTertiary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) }
        },
    )
}

private fun appIcon(context: Context, pkg: String): ImageBitmap? = try {
    val d = context.packageManager.getApplicationIcon(pkg)
    val size = (40 * context.resources.displayMetrics.density).toInt().coerceAtLeast(24)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    d.setBounds(0, 0, size, size)
    d.draw(canvas)
    bmp.asImageBitmap()
} catch (e: Exception) {
    null
}

// ======================================================================= Edit

@Composable
private fun EditScreen(colors: BhavishyaColors, id: String, fresh: Boolean, resumes: Int, go: (Route) -> Unit) {
    val context = LocalContext.current
    val loaded = remember(id, resumes) { SkillStore.get(id) }
    if (loaded == null) {
        LaunchedEffect(id) { go(Route.List) }
        return
    }
    var s by remember(id) { mutableStateOf(loaded) }
    var voiceText by remember(id) { mutableStateOf(loaded.voice.joinToString(", ")) }
    var successText by remember(id) { mutableStateOf(loaded.success.joinToString(", ")) }
    var dirty by remember(id) { mutableStateOf(fresh) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val history = remember(id, resumes) { SkillStore.history(id, 5) }

    fun update(next: TaughtSkill) {
        s = next
        dirty = true
    }

    fun save(): TaughtSkill {
        val cleaned = s.copy(
            name = s.name.trim().ifEmpty { s.appLabel },
            voice = voiceText.split(',', '\n').map { it.trim() }.filter { it.length >= 3 }.distinct(),
            success = successText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        )
        val saved = SkillStore.save(cleaned)
        SkillAlarms.arm(saved)
        s = saved
        dirty = false
        Toast.makeText(context, context.getString(R.string.sk_saved), Toast.LENGTH_SHORT).show()
        return saved
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(colors, s.name, onBack = { if (dirty) save(); go(Route.List) }) {
            RoundIconButton(R.drawable.ph_trash, stringResource(R.string.common_delete), Chrome.Danger, colors.surface2, { confirmDelete = true }, filled = false)
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            if (fresh) item("fresh") { Note(colors, R.drawable.ph_sparkle, stringResource(R.string.sk_review_help)) }
            item("name") {
                Section(colors, stringResource(R.string.sk_sec_name))
                OutlinedTextField(
                    value = s.name, onValueChange = { update(s.copy(name = it.take(60))) }, singleLine = true,
                    label = { Text(stringResource(R.string.sk_name_hint)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = voiceText, onValueChange = { voiceText = it.take(200); dirty = true },
                    label = { Text(stringResource(R.string.sk_voice_hint)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.sk_voice_help, s.name), fontSize = 12.sp, color = colors.textTertiary, modifier = Modifier.padding(top = 4.dp))
            }
            item("steps-h") { Section(colors, stringResource(R.string.sk_sec_steps, s.steps.size)) }
            itemsIndexed(s.steps, key = { _, st -> st.id }) { index, st ->
                StepCard(
                    colors, s, index, st,
                    onChange = { next -> update(s.copy(steps = s.steps.toMutableList().also { it[index] = next })) },
                    onMove = { delta ->
                        val j = index + delta
                        if (j in s.steps.indices) {
                            val list = s.steps.toMutableList()
                            val tmp = list[index]; list[index] = list[j]; list[j] = tmp
                            update(s.copy(steps = list))
                        }
                    },
                    onDelete = { update(s.copy(steps = s.steps.toMutableList().also { it.removeAt(index) })) },
                )
            }
            item("add") {
                FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(colors, stringResource(R.string.sk_add_wait)) {
                        update(s.copy(steps = s.steps + SkillStep(id = newStepId(s), action = StepAction.WAIT_USER, note = context.getString(R.string.sk_wait_default))))
                    }
                    SmallButton(colors, stringResource(R.string.sk_add_back)) {
                        update(s.copy(steps = s.steps + SkillStep(id = newStepId(s), action = StepAction.BACK)))
                    }
                }
            }
            item("success") {
                Section(colors, stringResource(R.string.sk_sec_check))
                OutlinedTextField(
                    value = successText, onValueChange = { successText = it.take(200); dirty = true },
                    label = { Text(stringResource(R.string.sk_success_hint)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.sk_success_help), fontSize = 12.sp, color = colors.textTertiary, modifier = Modifier.padding(top = 4.dp))
            }
            item("when") {
                Section(colors, stringResource(R.string.sk_sec_when))
                val tr = s.trigger
                ToggleRow(colors, stringResource(R.string.sk_remind_toggle), tr?.enabled == true) { on ->
                    update(s.copy(trigger = if (on) (tr ?: SkillTrigger(9, 0)).copy(enabled = true) else tr?.copy(enabled = false)))
                }
                if (tr != null && tr.enabled) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                        SmallButton(colors, "⏰ " + timeText(tr.hour, tr.minute)) { pickTime = true }
                        Spacer(Modifier.width(8.dp))
                        listOf(SkillTrigger.REPEAT_DAILY, SkillTrigger.REPEAT_WEEKDAYS, SkillTrigger.REPEAT_ONCE).forEach { r ->
                            val on = tr.repeat == r
                            Text(
                                stringResource(repeatLabel(r)), fontSize = 13.sp,
                                color = if (on) colors.onAccent else colors.textPrimary,
                                modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(50))
                                    .background(if (on) colors.accent else colors.surface2)
                                    .clickable { update(s.copy(trigger = tr.copy(repeat = r))) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                    Text(stringResource(R.string.sk_remind_help), fontSize = 12.sp, color = colors.textTertiary)
                    if (!Schedules.canBeExact()) Text(stringResource(R.string.sk_remind_inexact), fontSize = 12.sp, color = Chrome.Warning)
                    if (!SkillNotices.canNotify()) Text(stringResource(R.string.sk_notify_off), fontSize = 12.sp, color = Chrome.Warning)
                }
                ToggleRow(colors, stringResource(R.string.sk_ai_toggle), s.aiHeal) { update(s.copy(aiHeal = it)) }
                Text(stringResource(R.string.sk_ai_help), fontSize = 12.sp, color = colors.textTertiary)
            }
            if (history.isNotEmpty()) {
                item("hist-h") { Section(colors, stringResource(R.string.sk_sec_history)) }
                items(history) { h ->
                    val ok = h.optBoolean("allOk")
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(if (ok) "✓" else "⚠", color = if (ok) Chrome.Success else Chrome.Warning, fontSize = 13.sp, modifier = Modifier.width(20.dp))
                        Text(
                            DateUtils.getRelativeTimeSpanString(h.optLong("start")).toString() + " · " + h.optString("summary") +
                                " · " + String.format(Locale.ROOT, "%.1fs", h.optLong("ms") / 1000.0),
                            fontSize = 12.5.sp, color = colors.textSecondary,
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { save() }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(50)) {
                Text(stringResource(R.string.common_save), color = colors.textPrimary)
            }
            Button(
                onClick = { val saved = if (dirty) save() else s; go(Route.Run(saved.id, "")) },
                modifier = Modifier.weight(1f), shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            ) { Text(stringResource(R.string.sk_run)) }
        }
    }

    if (pickTime) {
        val tr = s.trigger ?: SkillTrigger(9, 0)
        val state = rememberTimePickerState(initialHour = tr.hour, initialMinute = tr.minute, is24Hour = false)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            containerColor = colors.surface,
            confirmButton = {
                TextButton(onClick = {
                    update(s.copy(trigger = tr.copy(hour = state.hour, minute = state.minute, enabled = true)))
                    pickTime = false
                }) { Text(stringResource(R.string.common_done), color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
            text = { TimePicker(state = state) },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = colors.surface,
            title = { Text(stringResource(R.string.sk_delete_title, s.name), color = colors.textPrimary) },
            confirmButton = {
                TextButton(onClick = {
                    SkillAlarms.disarm(s.id)
                    SkillStore.delete(s.id)
                    confirmDelete = false
                    go(Route.List)
                }) { Text(stringResource(R.string.common_delete), color = Chrome.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
}

private fun newStepId(s: TaughtSkill): String {
    var n = s.steps.size + 1
    while (s.steps.any { it.id == "s$n" }) n++
    return "s$n"
}

@Composable
private fun StepCard(
    colors: BhavishyaColors,
    skill: TaughtSkill,
    index: Int,
    st: SkillStep,
    onChange: (SkillStep) -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    val icon = when (st.action) {
        StepAction.OPEN_APP -> R.drawable.ph_app_window
        StepAction.TAP, StepAction.LONG_TAP -> R.drawable.ph_hand_tap
        StepAction.SET_TEXT -> R.drawable.ph_text_aa
        StepAction.WAIT_USER -> R.drawable.ph_hourglass
        StepAction.BACK -> R.drawable.ph_arrow_u_up_left
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(colors.aiBubble)
            .then(if (st.risk) Modifier.border(1.dp, Chrome.Warning.copy(alpha = 0.6f), RoundedCornerShape(16.dp)) else Modifier)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}", color = colors.textTertiary, fontSize = 13.sp, modifier = Modifier.width(22.dp))
            PhIcon(icon, tint = colors.accent, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                SkillRunner.stepName(skill, st), color = colors.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            RoundIconButton(R.drawable.ph_arrow_up, stringResource(R.string.sk_move_up), colors.textSecondary, colors.surface2, { onMove(-1) }, filled = false, size = 32.dp, iconSize = 17.dp)
            RoundIconButton(R.drawable.ph_arrow_down, stringResource(R.string.sk_move_down), colors.textSecondary, colors.surface2, { onMove(1) }, filled = false, size = 32.dp, iconSize = 17.dp)
            RoundIconButton(R.drawable.ph_x, stringResource(R.string.common_delete), colors.textSecondary, colors.surface2, onDelete, filled = false, size = 32.dp, iconSize = 17.dp)
        }
        when (st.action) {
            StepAction.SET_TEXT -> {
                val isVar = TextMatch.hasVars(st.value)
                ToggleRow(colors, stringResource(R.string.sk_var_toggle), isVar) { on ->
                    val name = uniqueVar(skill, st, TextMatch.varName(st.find?.label ?: st.find?.desc ?: st.find?.id?.substringAfter(":id/"), "value"))
                    onChange(if (on) st.copy(value = "{$name}", note = st.value) else st.copy(value = st.note ?: "", note = null))
                }
                if (isVar) {
                    OutlinedTextField(
                        value = TextMatch.varsIn(st.value).firstOrNull() ?: "", singleLine = true,
                        onValueChange = { onChange(st.copy(value = "{" + TextMatch.varName(it) + "}")) },
                        label = { Text(stringResource(R.string.sk_var_name)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = st.value ?: "", onValueChange = { onChange(st.copy(value = it)) },
                        label = { Text(stringResource(R.string.sk_text_value)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                    )
                }
                ToggleRow(colors, stringResource(R.string.sk_submit_toggle), st.submit) { onChange(st.copy(submit = it)) }
            }
            StepAction.TAP, StepAction.LONG_TAP -> {
                // A tapped name (a shop in a list) can come from the data rows instead.
                val text = st.find?.text ?: st.find?.label
                if (text != null) {
                    val isVar = TextMatch.hasVars(text)
                    ToggleRow(colors, stringResource(R.string.sk_pick_var_toggle), isVar) { on ->
                        val f = st.find ?: return@ToggleRow
                        val name = uniqueVar(skill, st, "item")
                        onChange(
                            if (on) st.copy(find = f.copy(text = "{$name}", label = null), note = text)
                            else st.copy(find = f.copy(text = st.note?.takeIf { it.isNotBlank() }), note = null)
                        )
                    }
                    if (isVar) {
                        OutlinedTextField(
                            value = TextMatch.varsIn(text).firstOrNull() ?: "", singleLine = true,
                            onValueChange = { st.find?.let { f -> onChange(st.copy(find = f.copy(text = "{" + TextMatch.varName(it) + "}"))) } },
                            label = { Text(stringResource(R.string.sk_var_name)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                ToggleRow(colors, stringResource(R.string.sk_risk_toggle), st.risk) { onChange(st.copy(risk = it)) }
                ToggleRow(colors, stringResource(R.string.sk_optional_toggle), st.optional) { onChange(st.copy(optional = it)) }
            }
            StepAction.WAIT_USER -> {
                OutlinedTextField(
                    value = st.note ?: "", onValueChange = { onChange(st.copy(note = it.take(120))) },
                    label = { Text(stringResource(R.string.sk_wait_note)) }, colors = fieldColors(colors), modifier = Modifier.fillMaxWidth(),
                )
            }
            StepAction.OPEN_APP, StepAction.BACK -> Unit
        }
    }
}

/** [base], or base_2, base_3 … when another step already uses it. */
private fun uniqueVar(skill: TaughtSkill, self: SkillStep, base: String): String {
    val used = skill.steps.filter { it.id != self.id }
        .flatMap { TextMatch.varsIn(it.value) + TextMatch.varsIn(it.find?.text) }.toSet()
    if (base !in used) return base
    var n = 2
    while ("${base}_$n" in used) n++
    return "${base}_$n"
}

// ======================================================================= Run

@Composable
private fun RunScreen(colors: BhavishyaColors, id: String, rowsText: String, go: (Route) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val skill = remember(id) { SkillStore.get(id) }
    if (skill == null) {
        LaunchedEffect(id) { go(Route.List) }
        return
    }
    val vars = skill.vars
    var input by remember(id) { mutableStateOf(rowsText) }
    var rows by remember(id) { mutableStateOf<List<Map<String, String>>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val doneToday = remember(id) { SkillStore.doneKeys(id) }

    fun read(text: String) {
        if (text.isBlank()) { rows = emptyList(); return }
        val local = RowsParser.parse(text, vars)
        if (local != null) {
            rows = local
            error = null
            return
        }
        busy = true
        error = null
        scope.launch {
            val ai = withContext(Dispatchers.IO) { AiRows.fromText(text, vars) }
            busy = false
            if (ai == null) error = AiRows.lastError() ?: context.getString(R.string.sk_rows_unread) else rows = ai
        }
    }

    LaunchedEffect(id) { if (rowsText.isNotBlank() && vars.isNotEmpty()) read(rowsText) }

    val photo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        scope.launch {
            val got = withContext(Dispatchers.IO) {
                shrinkImage(context, uri)?.let { path -> AiRows.fromImage(path, vars, input).also { File(path).delete() } }
            }
            busy = false
            if (got == null) error = AiRows.lastError() ?: context.getString(R.string.sk_rows_unread) else rows = got
        }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(200_000).toByteArray().toString(Charsets.UTF_8) }
                }.getOrNull()
            }
            if (text == null) error = context.getString(R.string.sk_rows_unread) else { input = text; read(text) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(colors, skill.name, onBack = { go(Route.List) })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            if (vars.isNotEmpty()) {
                item("data") {
                    Section(colors, stringResource(R.string.sk_sec_data))
                    Text(stringResource(R.string.sk_data_help, vars.joinToString(", ")), fontSize = 13.sp, color = colors.textSecondary)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = input, onValueChange = { input = it },
                        label = { Text(vars.joinToString(", ")) }, colors = fieldColors(colors),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
                    )
                    FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton(colors, stringResource(R.string.sk_read_rows)) { read(input) }
                        SmallButton(colors, stringResource(R.string.sk_from_photo)) { photo.launch("image/*") }
                        SmallButton(colors, stringResource(R.string.sk_from_file)) { file.launch("text/*") }
                    }
                    if (busy) LinearProgressIndicator(color = colors.accent, modifier = Modifier.fillMaxWidth())
                    error?.let { Text(it, color = Chrome.Danger, fontSize = 13.sp) }
                }
                if (rows.isNotEmpty()) {
                    item("rows-h") { Section(colors, stringResource(R.string.sk_rows_count, rows.size)) }
                    itemsIndexed(rows) { i, row ->
                        val done = SkillStore.rowKey(row, vars) in doneToday
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
                                .background(colors.aiBubble).padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("${i + 1}", color = colors.textTertiary, fontSize = 12.sp, modifier = Modifier.width(24.dp))
                            Text(
                                vars.joinToString("  ·  ") { row[it].orEmpty() }, color = colors.textPrimary, fontSize = 14.sp,
                                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            if (done) Text(stringResource(R.string.sk_row_done), color = Chrome.Success, fontSize = 11.5.sp)
                            RoundIconButton(R.drawable.ph_x, stringResource(R.string.common_delete), colors.textSecondary, colors.surface2,
                                { rows = rows.toMutableList().also { it.removeAt(i) } }, filled = false, size = 30.dp, iconSize = 15.dp)
                        }
                    }
                    if (doneToday.isNotEmpty()) item("dup") {
                        Text(stringResource(R.string.sk_dup_help), fontSize = 12.sp, color = colors.textTertiary, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            item("consent") {
                Section(colors, stringResource(R.string.sk_sec_before))
                val risky = skill.steps.filter { it.risk }
                if (risky.isNotEmpty()) {
                    Note(colors, R.drawable.ph_shield_warning, stringResource(R.string.sk_consent, risky.joinToString(", ") { SkillRunner.stepName(skill, it) }))
                }
                Note(colors, R.drawable.ph_info, stringResource(R.string.sk_run_help))
            }
        }
        val canRun = !busy && (vars.isEmpty() || rows.isNotEmpty())
        Button(
            enabled = canRun,
            onClick = {
                val reason = SkillUiRun.launch(context, skill, rows, SkillRunner.Source.MANUAL)
                if (reason != null) Toast.makeText(context, reason, Toast.LENGTH_LONG).show() else go(Route.List)
            },
            modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp), shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        ) {
            Text(if (vars.isEmpty()) stringResource(R.string.sk_run_now) else stringResource(R.string.sk_run_rows, rows.size), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** A photo small enough for one AI call (long side ≤ 1600 px, JPEG). Null when unreadable. */
private fun shrinkImage(context: Context, uri: Uri): String? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    if (bmp == null) null else {
        val out = File(context.cacheDir, "skill_rows_${System.currentTimeMillis()}.jpg")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        bmp.recycle()
        out.absolutePath
    }
} catch (e: Exception) {
    XLog.e("SkillsActivity", "photo unreadable", e)
    null
}

// ======================================================================= Pieces

@Composable
private fun TopBar(colors: BhavishyaColors, title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(Chrome.TopBarHeight).padding(horizontal = 10.dp),
    ) {
        RoundIconButton(R.drawable.ph_arrow_left, stringResource(R.string.common_back), colors.textPrimary, colors.surface2, onBack)
        Text(
            title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Box(Modifier.widthIn(min = Chrome.RoundButton)) { actions() }
    }
}

@Composable
private fun Section(colors: BhavishyaColors, title: String) {
    Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
}

@Composable
private fun Note(colors: BhavishyaColors, icon: Int, text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(colors.accentSoft).padding(12.dp),
    ) {
        PhIcon(icon, tint = colors.accent, size = 20.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 13.5.sp, color = colors.textPrimary)
    }
}

@Composable
private fun ToggleRow(colors: BhavishyaColors, label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
    ) {
        Text(label, fontSize = 13.5.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = colors.onAccent, checkedTrackColor = colors.accent),
        )
    }
}

@Composable
private fun Chip(text: String, colors: BhavishyaColors) {
    Text(
        text, fontSize = 12.sp, color = colors.textPrimary, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.surface2).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun SmallButton(colors: BhavishyaColors, text: String, onClick: () -> Unit) {
    Text(
        text, fontSize = 13.sp, color = colors.textPrimary, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.surface2).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun PrimaryButton(colors: BhavishyaColors, text: String, icon: Int, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
    ) {
        PhIcon(icon, tint = colors.onAccent, size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun fieldColors(c: BhavishyaColors) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = c.textPrimary,
    unfocusedTextColor = c.textPrimary,
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    cursorColor = c.accent,
    focusedBorderColor = c.accent,
    unfocusedBorderColor = c.divider,
    focusedLabelColor = c.accent,
    unfocusedLabelColor = c.textSecondary,
)

private fun timeText(hour: Int, minute: Int): String {
    val h12 = if (hour % 12 == 0) 12 else hour % 12
    return String.format(Locale.ROOT, "%d:%02d %s", h12, minute, if (hour < 12) "AM" else "PM")
}

private fun repeatLabel(repeat: String): Int = when (repeat) {
    SkillTrigger.REPEAT_WEEKDAYS -> R.string.sk_rep_weekdays
    SkillTrigger.REPEAT_ONCE -> R.string.sk_rep_once
    else -> R.string.sk_rep_daily
}
