// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.subscription

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.chat.BhavishyaColors
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoReact
import site.bhavishya.agent.ui.momo.MomoFx
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.utils.XLog

/**
 * Invite a friend, as a centre popup (not a whole screen): your code is copied the moment it
 * opens, Momo asks nicely ("please?"), one Share button, and a field for a friend's code.
 */
@Composable
fun InvitePopup(colors: BhavishyaColors, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<ReferralInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var friendCode by remember { mutableStateOf("") }
    var applying by remember { mutableStateOf(false) }
    var applyMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { PremiumManager.authed(context) { api, token -> api.getReferral(token) } } }
            .onSuccess { r ->
                info = r
                // Copied straight away: paste it anywhere.
                copy(context, shareMessage(context, r))
                copied = true
            }
            .onFailure { error = it.message ?: ""; XLog.w("InvitePopup", "referral load failed: ${it.message}") }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .clip(RoundedCornerShape(28.dp))
                .background(colors.aiBubble)
                .padding(horizontal = 22.dp, vertical = 20.dp),
        ) {
            // Momo pleading: big eyes, hands together, a little sway.
            Momo(mood = MomoMood.Asking, size = 92.dp, fx = MomoFx(react = MomoReact.Pet, lookY = -0.5f))
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.invite_plead), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.invite_sub), fontSize = 13.5.sp, lineHeight = 19.sp, color = colors.textSecondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))

            val r = info
            when {
                r != null -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .border(1.5.dp, colors.accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                            .clickable { copy(context, shareMessage(context, r)); copied = true }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        Text(r.code, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 3.sp, color = colors.textPrimary)
                        Spacer(Modifier.width(10.dp))
                        PhIcon(if (copied) R.drawable.ph_check else R.drawable.ph_copy, tint = colors.accent, size = 18.dp)
                    }
                    Text(
                        stringResource(if (copied) R.string.invite_copied else R.string.invite_tap_copy),
                        fontSize = 12.sp, color = colors.textTertiary, modifier = Modifier.padding(top = 6.dp),
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareMessage(context, r))
                            runCatching { context.startActivity(Intent.createChooser(send, context.getString(R.string.ref_share_title))) }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        PhIcon(R.drawable.ph_share_network, tint = colors.onAccent, size = 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.common_share), fontWeight = FontWeight.SemiBold)
                    }
                    if (r.canApply && !r.usedCode) {
                        Spacer(Modifier.height(16.dp))
                        Text(stringResource(R.string.ref_have_code), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = friendCode,
                                onValueChange = { friendCode = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(12) },
                                singleLine = true,
                                placeholder = { Text(stringResource(R.string.ref_hint), color = colors.textTertiary) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            TextButton(
                                enabled = friendCode.length >= 4 && !applying,
                                onClick = {
                                    applying = true
                                    applyMsg = null
                                    scope.launch {
                                        runCatching { withContext(Dispatchers.IO) { PremiumManager.authed(context) { api, token -> api.applyReferral(token, friendCode) } } }
                                            .onSuccess { info = it; applyMsg = context.getString(R.string.ref_applied) }
                                            .onFailure { applyMsg = it.message ?: context.getString(R.string.ref_apply_fail) }
                                        applying = false
                                    }
                                },
                            ) { Text(stringResource(R.string.ref_apply), color = colors.accent, fontWeight = FontWeight.SemiBold) }
                        }
                        applyMsg?.let { Text(it, fontSize = 12.5.sp, color = colors.textSecondary, modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
                error != null -> Text(stringResource(R.string.invite_error), fontSize = 14.sp, color = colors.textSecondary, textAlign = TextAlign.Center)
                else -> CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.invite_later),
                fontSize = 13.5.sp,
                color = colors.textTertiary,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onDismiss).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

private fun shareMessage(context: Context, r: ReferralInfo): String =
    context.getString(R.string.ref_share_msg, r.code, r.bonusDays) + "\nhttps://play.google.com/store/apps/details?id=site.bhavishya.agent"

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Bhavishya invite", text))
}
