// Copyright 2026 Bhavishya. All rights reserved.

package site.bhavishya.agent.ui.chat

import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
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

private data class PermissionCopy(
    @androidx.annotation.StringRes val title: Int,
    @androidx.annotation.StringRes val why: Int,
    val icon: ImageVector,
)

private fun copyFor(req: AppRequirement): PermissionCopy = when (req) {
    AppRequirement.ACCESSIBILITY -> PermissionCopy(R.string.perm_access, R.string.perm_access_desc, Icons.Default.AccessibilityNew)
    AppRequirement.NOTIFICATION_PERMISSION -> PermissionCopy(R.string.perm_notif, R.string.perm_notif_desc, Icons.Default.Notifications)
    AppRequirement.NOTIFICATION_ACCESS -> PermissionCopy(R.string.perm_listener, R.string.perm_listener_desc, Icons.Default.NotificationsActive)
    AppRequirement.OVERLAY -> PermissionCopy(R.string.perm_overlay, R.string.perm_overlay_desc, Icons.Default.Layers)
    AppRequirement.BATTERY_OPTIMIZATION -> PermissionCopy(R.string.perm_bg, R.string.perm_bg_desc, Icons.Default.BatteryChargingFull)
    AppRequirement.STORAGE -> PermissionCopy(R.string.perm_files, R.string.perm_files_desc, Icons.Default.Layers)
    AppRequirement.MICROPHONE -> PermissionCopy(R.string.perm_mic, R.string.perm_mic_desc, Icons.Default.Mic)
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    site.bhavishya.agent.ui.momo.Momo(mood = site.bhavishya.agent.ui.momo.MomoMood.Asking, size = 56.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.perm_title),
                        color = colors.textPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = site.bhavishya.agent.ui.momo.MomoType.Display,
                    )
                }
                Text(
                    stringResource(R.string.perm_body),
                    color = colors.textSecondary, fontSize = 14.sp,
                )
                LinearProgressIndicator(
                    progress = { if (rows.isEmpty()) 1f else done.toFloat() / rows.size },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = colors.accent,
                    trackColor = colors.textTertiary.copy(alpha = 0.2f),
                )
                Text(stringResource(R.string.perm_count, done, rows.size), color = colors.textTertiary, fontSize = 12.sp)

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
                                Text(stringResource(copy.title), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(stringResource(copy.why, site.bhavishya.agent.ui.momo.MomoType.mascotName()), color = colors.textSecondary, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            if (row.granted) {
                                Icon(Icons.Default.CheckCircle, contentDescription = stringResource(R.string.common_allowed),
                                    tint = colors.accent, modifier = Modifier.size(26.dp))
                            } else {
                                site.bhavishya.agent.ui.theme.LuxeGoldButton(
                                    onClick = { onAllow(row.requirement) },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    sheen = false,
                                    modifier = Modifier.heightIn(min = 36.dp),
                                ) { Text(stringResource(R.string.common_allow), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                            }
                        }
                    }
                }

                val next = rows.firstOrNull { !it.granted }
                if (next != null) {
                    site.bhavishya.agent.ui.theme.LuxeGoldButton(
                        onClick = { onAllow(next.requirement) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) { Text(stringResource(R.string.perm_allow_next, stringResource(copyFor(next.requirement).title)), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
                }
                TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (next == null) R.string.common_done else R.string.common_not_now), color = colors.textSecondary)
                }
            }
        }
    }
}
