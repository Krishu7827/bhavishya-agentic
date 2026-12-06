// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.wakeword

import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.ui.theme.Luxe
import site.bhavishya.agent.ui.theme.LuxeGhostButton
import site.bhavishya.agent.ui.theme.LuxeGoldButton
import site.bhavishya.agent.ui.theme.luxeInk
import site.bhavishya.agent.utils.XLog

/** Settings for "Hey Bhavishya": on/off, sensitivity, and a live test meter. */
class HeyBhavishyaActivity : ComponentActivity() {

    companion object {
        fun start(context: Context) = context.startActivity(Intent(context, HeyBhavishyaActivity::class.java))
    }

    private var enabled by mutableStateOf(false)
    private var micGranted by mutableStateOf(false)
    private var testing by mutableStateOf(false)
    private var score by mutableFloatStateOf(0f)
    private var heard by mutableIntStateOf(0)
    private var testEngine: WakeWordEngine? = null

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        micGranted = WakeWordEngine.hasMicPermission(this)
        XLog.i("HeyBhavishyaActivity", "permissions $res")
        if (micGranted && pendingEnable) { pendingEnable = false; turnOn() }
    }
    private var pendingEnable = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(site.bhavishya.agent.ui.momo.MomoLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !site.bhavishya.agent.ui.chat.ThemeManager.isDark()
        setContent { Screen() }
    }

    override fun onResume() {
        super.onResume()
        enabled = HeyBhavishya.isEnabled
        micGranted = WakeWordEngine.hasMicPermission(this)
    }

    override fun onPause() {
        stopTest()
        super.onPause()
    }

    private fun requestMic() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        askMic.launch(perms.toTypedArray())
    }

    private fun turnOn() {
        HeyBhavishya.setEnabled(this, true)
        enabled = true
        askBatteryExemption()
    }

    private fun toggle(on: Boolean) {
        if (on && !WakeWordEngine.hasMicPermission(this)) { pendingEnable = true; requestMic(); return }
        if (on) turnOn() else { HeyBhavishya.setEnabled(this, false); enabled = false }
    }

    /** OEMs (Xiaomi, Oppo, Vivo, Samsung…) kill background services unless the app is exempt. */
    private fun askBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        runCatching {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
    }

    private fun startTest() {
        if (!WakeWordEngine.hasMicPermission(this)) { requestMic(); return }
        HeyBhavishya.testing = true
        heard = 0
        val e = WakeWordEngine(this, threshold = { HeyBhavishya.threshold }, consecutive = { HeyBhavishya.consecutive },
            onDetected = {
                runOnUiThread {
                    heard++
                    EdgeGlow.show(this, EdgeGlow.Mode.DETECTED)
                    window.decorView.postDelayed({ EdgeGlow.hide() }, 1200)
                    // keep testing: reopen the mic after a short pause
                    window.decorView.postDelayed({ if (testing) testEngine?.start() }, 900)
                }
            },
            onScore = { s -> runOnUiThread { score = s } })
        testEngine = e
        testing = e.start()
        if (!testing) HeyBhavishya.testing = false
    }

    private fun stopTest() {
        testEngine?.close(); testEngine = null
        testing = false; score = 0f
        HeyBhavishya.testing = false
    }

    @Composable
    private fun Screen() {
        // Momo redesign: this screen follows the app theme (was always notch-noir).
        val c = remember { with(site.bhavishya.agent.ui.chat.ThemeManager) { getColors().toComposeColors() } }
        Column(
            Modifier
                .fillMaxSize()
                .background(c.background)
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { finish() }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = c.textPrimary)
                }
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.hb_title), color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(18.dp))

            // On / off card
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.aiBubble).border(1.dp, c.aiBubbleBorder, RoundedCornerShape(22.dp)).padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.hb_head), color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.hb_sub),
                            color = c.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    Switch(
                        checked = enabled, onCheckedChange = { toggle(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = c.onAccent, checkedTrackColor = c.accent,
                            uncheckedThumbColor = c.textSecondary, uncheckedTrackColor = c.surface2,
                            uncheckedBorderColor = c.aiBubbleBorder,
                        ),
                    )
                }
                if (!micGranted) {
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.hb_needs_mic), color = c.accent, fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(14.dp))
            // Sensitivity
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.aiBubble).border(1.dp, c.aiBubbleBorder, RoundedCornerShape(22.dp)).padding(18.dp)) {
                var sens by remember { mutableFloatStateOf(HeyBhavishya.sensitivity) }
                Text(stringResource(R.string.hb_sensitivity), color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(
                    when {
                        sens < 0.34f -> stringResource(R.string.hb_strict)
                        sens < 0.67f -> stringResource(R.string.hb_balanced)
                        else -> stringResource(R.string.hb_sensitive)
                    },
                    color = c.textSecondary, fontSize = 12.sp,
                )
                Slider(
                    value = sens,
                    onValueChange = { sens = it },
                    onValueChangeFinished = { HeyBhavishya.sensitivity = sens },
                    colors = SliderDefaults.colors(
                        thumbColor = c.accent, activeTrackColor = c.accent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.1f),
                    ),
                )
            }

            Spacer(Modifier.height(14.dp))
            // Live test
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.aiBubble).border(1.dp, c.aiBubbleBorder, RoundedCornerShape(22.dp)).padding(18.dp)) {
                Text(stringResource(R.string.hb_try), color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(stringResource(R.string.hb_try_sub),
                    color = c.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(14.dp))
                val level by animateFloatAsState(score.coerceIn(0f, 1f), tween(90), label = "score")
                Box(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(c.surface2)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(level).clip(CircleShape).background(c.accent))
                }
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.hb_heard, heard),
                    color = c.textTertiary, fontSize = 11.sp)
                Spacer(Modifier.height(14.dp))
                if (!testing) {
                    LuxeGoldButton(onClick = { startTest() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.hb_start), fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    LuxeGhostButton(onClick = { stopTest() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.hb_stop), fontWeight = FontWeight.Medium)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            listOf(R.string.hb_privacy_1, R.string.hb_privacy_2, R.string.hb_privacy_3).forEach { line ->
                Text("• " + stringResource(line), color = c.textTertiary, fontSize = 12.sp, lineHeight = 17.sp,
                    modifier = Modifier.padding(bottom = 4.dp))
            }
        }
    }
}
