// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class)

package site.bhavishya.agent.ui.chat

import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import site.bhavishya.agent.service.AutoReplyManager
import site.bhavishya.agent.tool.impl.ContactResolver
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.utils.KVUtils

// Tones keep their stored English keys (the auto-reply prompt reads them); only the labels are ours.
// The key is what the agent gets ("Casual" …); the label is what the user reads.
private val TONES = listOf("Casual" to R.string.ar_tone_casual, "Formal" to R.string.ar_tone_formal, "Funny" to R.string.ar_tone_funny)

@Composable
private fun toneLabel(key: String): String = TONES.firstOrNull { it.first == key }?.let { stringResource(it.second) } ?: key
private fun toneKey(name: String) = "auto_reply_tone_" + name.lowercase()

/**
 * "Mere badle jawab do" — set up auto-reply in one sheet: app, people, tone.
 * Same data and the same [MonitorTargetSpec] as before; only the look and words changed.
 */
@Composable
internal fun AutoReplySheet(
    onDismiss: () -> Unit,
    onStart: (MonitorTargetSpec) -> Unit,
    colors: BhavishyaColors,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    val name = MomoType.mascotName()
    val selected = remember { mutableStateListOf<String>() }
    val ownTones = remember { mutableStateMapOf<String, String>() }
    var query by remember { mutableStateOf("") }
    var selectedApp by remember { mutableStateOf("WhatsApp") }
    var selectedTone by remember { mutableStateOf("Casual") }
    /** Kab tak: 0 Hamesha · 1 one hour · 2 until tonight. */
    var until by remember { mutableIntStateOf(0) }
    var activeTick by remember { mutableIntStateOf(0) }
    val active = remember(activeTick) {
        val arm = AutoReplyManager.getInstance()
        if (arm.isEnabled) arm.monitoredTargets.toList() else emptyList()
    }
    val tones = TONES.map { it.first }
    val unknown = AutoReplyManager.UNKNOWN_NUMBERS
    val recent: List<String> = remember(selectedApp) {
        AutoReplyManager.getInstance().recentSendersForApp(selectedApp).orEmpty()
    }
    val typed = query.trim()

    // Phone contacts: read only if access is already there, asked for only when tapped.
    val context = LocalContext.current
    var contactsTick by remember { mutableIntStateOf(0) }
    val contactsAllowed = remember(contactsTick) { ContactResolver.readable() }
    val contacts by produceState(emptyList<String>(), contactsAllowed) {
        value = withContext(Dispatchers.IO) { ContactResolver.names() }
    }
    val contactsRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        contactsTick++
        val activity = context as? android.app.Activity
        // Blocked for good: Android shows no prompt any more, only the settings page can allow it.
        if (!granted && activity != null &&
            !activity.shouldShowRequestPermissionRationale(android.Manifest.permission.READ_CONTACTS)
        ) {
            context.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", context.packageName, null),
                )
            )
        }
    }
    val options = remember(recent, contacts, typed) {
        val recentKeys = recent.mapTo(HashSet()) { it.lowercase() }
        (recent + contacts.filterNot { it.lowercase() in recentKeys })
            .filter { typed.isEmpty() || it.contains(typed, ignoreCase = true) }
    }
    val shown = options.filterNot { it in selected }.take(if (typed.isEmpty()) 6 else 12)

    val unknownLabel = stringResource(R.string.ar_unknown)
    fun display(n: String) = if (n == unknown) unknownLabel else n
    fun toggle(n: String) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (selected.remove(n)) {
            ownTones.remove(n)
        } else {
            selected.add(n)
            val saved = KVUtils.getString(toneKey(n), "")
            if (saved in tones) ownTones[n] = saved
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.aiBubble) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetHeader(
                mood = MomoMood.Reading,
                title = stringResource(R.string.ar_title),
                subtitle = stringResource(R.string.ar_sub, name),
                colors = colors,
            )

            GuideTip("autoreply_setup", stringResource(R.string.guide_ar_sheet, name))

            // Who already gets auto-replies; tap one to stop it.
            if (active.isNotEmpty()) {
                SheetLabel(stringResource(R.string.ar_active), colors)
                active.forEach { t ->
                    val label = if (t.displayName == unknown) stringResource(R.string.ar_unknown) else t.displayName
                    val end = AutoReplyManager.getInstance().untilFor(t)
                    val sub = if (end > 0) {
                        stringResource(R.string.ar_active_until, android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(end)))
                    } else {
                        stringResource(R.string.ar_until_always)
                    }
                    PersonRow(null, "$label · ${t.appName}", sub, false, colors) {
                        val arm = AutoReplyManager.getInstance()
                        arm.removeContact(t.displayName)
                        if (arm.monitoredTargets.isEmpty()) arm.stopAll()
                        activeTick++
                    }
                }
                Text(stringResource(R.string.ar_active_tap), fontSize = 12.sp, color = colors.textTertiary)
            }

            SheetLabel(stringResource(R.string.ar_app), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                MonitorTargetSpec.supportedApps.forEach { app ->
                    ChoicePill(app, app == selectedApp, colors) { selectedApp = app }
                }
            }

            SheetLabel(if (selected.isEmpty()) stringResource(R.string.ar_who) else stringResource(R.string.ar_who_count, selected.size), colors)
            // Chosen people sit on top, each with its own tone if you want one.
            selected.toList().forEach { n ->
                ChosenRow(
                    label = display(n),
                    tone = ownTones[n] ?: selectedTone,
                    tones = tones,
                    colors = colors,
                    onTone = { ownTones[n] = it },
                    onRemove = { toggle(n) },
                )
            }
            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.ar_search),
                colors = colors,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.background)
                    .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(18.dp))
                    .padding(vertical = 4.dp),
            ) {
                if (typed.isNotEmpty() && options.none { it.equals(typed, ignoreCase = true) } && typed !in selected) {
                    PersonRow(Icons.Outlined.PersonAdd, stringResource(R.string.ar_add_typed, typed), null, false, colors) {
                        toggle(typed); query = ""
                    }
                }
                if (unknown !in selected && typed.isEmpty()) {
                    PersonRow(Icons.Outlined.PersonOutline, unknownLabel, stringResource(R.string.ar_unknown_sub), false, colors) { toggle(unknown) }
                }
                shown.forEach { n ->
                    PersonRow(null, n, null, false, colors) { toggle(n); query = "" }
                }
                if (!contactsAllowed) {
                    PersonRow(Icons.Outlined.Contacts, stringResource(R.string.ar_contacts), stringResource(R.string.ar_contacts_sub), false, colors) {
                        contactsRequest.launch(android.Manifest.permission.READ_CONTACTS)
                    }
                }
                if (options.isEmpty() && typed.isEmpty()) {
                    Text(
                        stringResource(R.string.ar_empty, selectedApp),
                        fontSize = 13.sp,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                } else if (options.size > shown.size + selected.size && typed.isEmpty()) {
                    Text(
                        stringResource(R.string.ar_more),
                        fontSize = 13.sp,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            SheetLabel(stringResource(R.string.ar_tone), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                TONES.forEach { (key, label) ->
                    ChoicePill(stringResource(label), key == selectedTone, colors) { selectedTone = key }
                }
            }

            SheetLabel(stringResource(R.string.ar_until), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                ChoicePill(stringResource(R.string.ar_until_hour), until == 1, colors) { until = 1 }
                ChoicePill(stringResource(R.string.ar_until_tonight), until == 2, colors) { until = 2 }
                ChoicePill(stringResource(R.string.ar_until_always), until == 0, colors) { until = 0 }
            }

            // A name typed but not tapped still counts when nothing else is chosen.
            val chosen = if (selected.isEmpty() && typed.isNotEmpty()) listOf(typed) else selected.toList()
            PrimaryAction(
                label = if (chosen.size > 1) stringResource(R.string.ar_start_n, chosen.size) else stringResource(R.string.common_start),
                enabled = chosen.isNotEmpty(),
                colors = colors,
            ) {
                val picked = chosen.associateWith { ownTones[it] ?: selectedTone }
                picked.forEach { (n, tone) -> KVUtils.putString(toneKey(n), tone) }
                onStart(
                    MonitorTargetSpec(
                        label = chosen.first(),
                        app = selectedApp,
                        tone = selectedTone,
                        others = chosen.drop(1),
                        tones = picked,
                        untilMs = untilMillis(until),
                    )
                )
            }
            Text(
                stringResource(R.string.ar_footer),
                fontSize = 12.5.sp,
                color = colors.textTertiary,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/** Kab tak → wall-clock end: 1 = an hour from now, 2 = tonight 11:59 PM, else 0 (always). */
private fun untilMillis(choice: Int): Long {
    val now = System.currentTimeMillis()
    return when (choice) {
        1 -> now + 60 * 60_000L
        2 -> java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 23)
            set(java.util.Calendar.MINUTE, 59)
            set(java.util.Calendar.SECOND, 0)
        }.timeInMillis.let { if (it <= now) now + 60 * 60_000L else it }
        else -> 0L
    }
}

/** "Message bhejo" — who, where, what. The agent opens the app and sends it. */
@Composable
internal fun SendMessageSheet(
    onDismiss: () -> Unit,
    onSend: (contact: String, app: String, message: String) -> Unit,
    colors: BhavishyaColors,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val name = MomoType.mascotName()
    var contact by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var selectedApp by remember { mutableStateOf("WhatsApp") }
    var picked by remember { mutableStateOf(false) }
    val apps = listOf("WhatsApp", "Telegram", "Messages")

    // Quiet suggestions while typing a name: people who wrote recently, then saved contacts.
    val recent: List<String> = remember(selectedApp) {
        AutoReplyManager.getInstance().recentSendersForApp(selectedApp).orEmpty()
    }
    val contacts by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) { ContactResolver.names() }
    }
    val typed = contact.trim()
    val suggestions = remember(recent, contacts, typed, picked) {
        if (typed.isEmpty() || picked) emptyList()
        else (recent + contacts).distinctBy { it.lowercase() }
            .filter { it.contains(typed, ignoreCase = true) && !it.equals(typed, ignoreCase = true) }
            .take(5)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.aiBubble) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetHeader(
                mood = MomoMood.Asking,
                title = stringResource(R.string.sm_title),
                subtitle = stringResource(R.string.sm_sub, name),
                colors = colors,
            )
            SheetLabel(stringResource(R.string.ar_app), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                apps.forEach { app -> ChoicePill(app, app == selectedApp, colors) { selectedApp = app } }
            }
            OutlinedTextField(
                value = contact,
                onValueChange = { contact = it; picked = false },
                label = { Text(stringResource(R.string.sm_to)) },
                placeholder = { Text(stringResource(R.string.sm_to_hint), color = colors.textTertiary) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = sheetFieldColors(colors),
                modifier = Modifier.fillMaxWidth(),
            )
            AnimatedVisibility(
                visible = suggestions.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    suggestions.forEach { s ->
                        ChoicePill(s, false, colors) { contact = s; picked = true }
                    }
                }
            }
            OutlinedTextField(
                value = message,
                onValueChange = { message = it },
                label = { Text(stringResource(R.string.sm_msg)) },
                placeholder = { Text(stringResource(R.string.sm_msg_hint), color = colors.textTertiary) },
                minLines = 3,
                shape = RoundedCornerShape(16.dp),
                colors = sheetFieldColors(colors),
                modifier = Modifier.fillMaxWidth(),
            )
            val ok = contact.isNotBlank() && message.isNotBlank()
            PrimaryAction(label = stringResource(R.string.sm_send), enabled = ok, colors = colors, icon = Icons.AutoMirrored.Outlined.Send) {
                onSend(contact.trim(), selectedApp, message.trim())
            }
            Text(
                stringResource(R.string.sm_tip),
                fontSize = 12.5.sp,
                color = colors.textTertiary,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

// ———————————————————— small shared pieces ————————————————————

@Composable
private fun SheetHeader(mood: MomoMood, title: String, subtitle: String, colors: BhavishyaColors) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Momo(mood = mood, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, fontFamily = MomoType.Display, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = colors.textPrimary)
            Text(subtitle, fontSize = 13.5.sp, lineHeight = 18.sp, color = colors.textSecondary)
        }
    }
}

@Composable
private fun SheetLabel(text: String, colors: BhavishyaColors) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary)
}

@Composable
private fun ChoicePill(label: String, on: Boolean, colors: BhavishyaColors, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        color = if (on) colors.background else colors.textPrimary,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) colors.textPrimary else colors.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit, placeholder: String, colors: BhavishyaColors) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(colors.surface2)
            .padding(horizontal = 14.dp),
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(fontFamily = MomoType.Body, fontSize = 15.sp, color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier.weight(1f).padding(vertical = 13.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, fontSize = 15.sp, color = colors.textTertiary)
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.drawer_search_clear),
                tint = colors.textTertiary,
                modifier = Modifier.size(20.dp).clip(CircleShape).clickable { onValueChange("") },
            )
        }
    }
}

@Composable
private fun PersonRow(
    icon: ImageVector?,
    title: String,
    subtitle: String?,
    checked: Boolean,
    colors: BhavishyaColors,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(34.dp).clip(CircleShape).background(colors.accentSoft),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
            } else {
                Text(
                    title.trim().firstOrNull()?.uppercase() ?: "?",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.textPrimary,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, fontSize = 12.5.sp, color = colors.textTertiary, maxLines = 1)
        }
        if (checked) Icon(Icons.Default.Check, contentDescription = stringResource(R.string.ar_selected), tint = colors.accent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ChosenRow(
    label: String,
    tone: String,
    tones: List<String>,
    colors: BhavishyaColors,
    onTone: (String) -> Unit,
    onRemove: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.accentSoft)
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Icon(Icons.Default.Check, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { open = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(toneLabel(tone), fontSize = 13.sp, color = colors.textSecondary)
                Icon(Icons.Default.ExpandMore, contentDescription = stringResource(R.string.ar_change_tone), tint = colors.textSecondary, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.aiBubble) {
                tones.forEach { t ->
                    DropdownMenuItem(
                        text = { Text(toneLabel(t), color = colors.textPrimary) },
                        trailingIcon = if (t == tone) ({ Icon(Icons.Default.Check, contentDescription = null, tint = colors.accent) }) else null,
                        onClick = { onTone(t); open = false },
                    )
                }
            }
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_delete), tint = colors.textSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun PrimaryAction(
    label: String,
    enabled: Boolean,
    colors: BhavishyaColors,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        color = if (enabled) colors.accent else colors.surface2,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 14.dp),
        ) {
            val tint = if (enabled) colors.onAccent else colors.textTertiary
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tint)
        }
    }
}

@Composable
private fun sheetFieldColors(colors: BhavishyaColors) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = colors.textPrimary,
    unfocusedTextColor = colors.textPrimary,
    focusedBorderColor = colors.accent,
    unfocusedBorderColor = colors.aiBubbleBorder,
    focusedLabelColor = colors.accent,
    unfocusedLabelColor = colors.textSecondary,
    cursorColor = colors.accent,
)
