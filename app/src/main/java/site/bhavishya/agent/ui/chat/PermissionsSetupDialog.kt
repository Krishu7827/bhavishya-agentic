// Copyright 2026 Bhavishya. All rights reserved.

package site.bhavishya.agent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import site.bhavishya.agent.AppRequirement

/** One row in the setup checklist. */
data class PermissionRow(val requirement: AppRequirement, val granted: Boolean)

private data class PermissionCopy(val title: String, val why: String, val icon: ImageVector)

private fun copyFor(req: AppRequirement): PermissionCopy = when (req) {
    AppRequirement.ACCESSIBILITY -> PermissionCopy("Accessibility",
        "Lets Bhavishya read the screen and tap for you. Turns itself off in payment apps.", Icons.Default.AccessibilityNew)
    AppRequirement.NOTIFICATION_PERMISSION -> PermissionCopy("Notifications",
        "Task progress, payment and plan updates.", Icons.Default.Notifications)
    AppRequirement.NOTIFICATION_ACCESS -> PermissionCopy("Notification access",
        "Read incoming messages for auto-reply and monitoring.", Icons.Default.NotificationsActive)
    AppRequirement.OVERLAY -> PermissionCopy("Display over other apps",
        "Shows the floating assistant while you use other apps.", Icons.Default.Layers)
    AppRequirement.BATTERY_OPTIMIZATION -> PermissionCopy("Run in background",
        "Keeps tasks running when the screen is off.", Icons.Default.BatteryChargingFull)
    AppRequirement.STORAGE -> PermissionCopy("Files", "Send files you ask for.", Icons.Default.Layers)
    AppRequirement.MICROPHONE -> PermissionCopy("Microphone",
        "Speak your next task from the notch. Only used while you talk.", Icons.Default.Mic)
}

/**
 * Friendly one-screen checklist: every permission with a status tick and an Allow button.
 * The list updates live as the user comes back from Android Settings; when everything is
 * granted, the screen closes by itself (see ComposeChatActivity).
 */
@Composable
fun PermissionsSetupDialog(
    rows: List<PermissionRow>,
    colors: BhavishyaColors,
    onAllow: (AppRequirement) -> Unit,
    onLater: () -> Unit,
) {
    val done = rows.count { it.granted }
    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surface,
            modifier = Modifier.fillMaxWidth(0.92f),
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Set up Bhavishya", color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Allow these once so Bhavishya can work on your phone. Tap Allow, switch it on, then come back.",
                    color = colors.textSecondary, fontSize = 14.sp,
                )
                LinearProgressIndicator(
                    progress = { if (rows.isEmpty()) 1f else done.toFloat() / rows.size },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = colors.accent,
                    trackColor = colors.textTertiary.copy(alpha = 0.2f),
                )
                Text("$done of ${rows.size} allowed", color = colors.textTertiary, fontSize = 12.sp)

                rows.forEach { row ->
                    val copy = copyFor(row.requirement)
                    Surface(shape = RoundedCornerShape(16.dp), color = colors.background) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(40.dp).background(colors.accent.copy(alpha = 0.14f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(copy.icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(copy.title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(copy.why, color = colors.textSecondary, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            if (row.granted) {
                                Icon(Icons.Default.CheckCircle, contentDescription = "Allowed",
                                    tint = colors.accent, modifier = Modifier.size(26.dp))
                            } else {
                                Button(
                                    onClick = { onAllow(row.requirement) },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.userBubble, contentColor = colors.userText),
                                ) { Text("Allow", fontSize = 13.sp) }
                            }
                        }
                    }
                }

                val next = rows.firstOrNull { !it.granted }
                if (next != null) {
                    Button(
                        onClick = { onAllow(next.requirement) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.background),
                    ) { Text("Allow ${copyFor(next.requirement).title}", fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
                }
                TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) {
                    Text(if (next == null) "Done" else "Not now", color = colors.textSecondary)
                }
            }
        }
    }
}
