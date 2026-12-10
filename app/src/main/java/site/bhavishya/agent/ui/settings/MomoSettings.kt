// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.
@file:OptIn(ExperimentalMaterial3Api::class)

package site.bhavishya.agent.ui.settings

import androidx.compose.ui.res.vectorResource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import site.bhavishya.agent.ui.theme.Chrome
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.ui.theme.RoundIconButton

import site.bhavishya.agent.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import site.bhavishya.agent.service.AutoReplyManager
import site.bhavishya.agent.subscription.PaymentEntry
import site.bhavishya.agent.subscription.PremiumManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.AppCapabilityCoordinator
import site.bhavishya.agent.AppRequirement
import site.bhavishya.agent.ServiceBindingState
import site.bhavishya.agent.auth.AuthSession
import site.bhavishya.agent.floating.FloatingCircleManager
import site.bhavishya.agent.labs.Labs
import site.bhavishya.agent.shake.ShakeSettingsActivity
import site.bhavishya.agent.shake.ShakeToTalk
import site.bhavishya.agent.subscription.PlansActivity
import site.bhavishya.agent.subscription.ReferralActivity
import site.bhavishya.agent.subscription.SubscriptionStatus
import site.bhavishya.agent.ui.chat.BhavishyaColors
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.ui.chat.UsageAvatar
import site.bhavishya.agent.ui.momo.Momo
import site.bhavishya.agent.ui.momo.MomoIntroPrefs
import site.bhavishya.agent.ui.momo.MomoLocale
import site.bhavishya.agent.ui.momo.MomoMood
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.voice.VoiceSettingsActivity
import site.bhavishya.agent.voice.VoiceTts
import site.bhavishya.agent.wakeword.HeyBhavishya
import site.bhavishya.agent.wakeword.HeyBhavishyaActivity

/*
 * Momo v2 Settings (ChatGPT-style): one home list → one page per topic, grouped rounded cards,
 * value + chevron on the right, help text under the card. Every setting lives in exactly one place.
 * The Tum sheet shows the same category list ([SettingsCategoryList]) under its quick controls.
 */

/** Things only the Activity can do (dialogs built on Views, launchers, sign-out). */
class SettingsActions(
    val back: () -> Unit,
    val signOut: () -> Unit,
    val openBudget: () -> Unit,
    val toggleExternalAutomation: () -> Unit,
    val telegram: () -> Unit,
    val discord: () -> Unit,
    val wechat: () -> Unit,
    val lan: () -> Unit,
    val applyTheme: (String) -> Unit,
    val applyLanguage: (String) -> Unit,
    /** Account deleted on the server: wipe this phone and go to sign-in. */
    val afterAccountDeleted: () -> Unit = {},
)

class SettingsData(
    val tick: Int,
    val status: SubscriptionStatus?,
    val telegramBound: Boolean,
    val discordBound: Boolean,
    val wechatBound: Boolean,
    val lanLabel: String?,
    val budgetLabel: String,
)

/** The Settings pages. The id is what other screens pass in (SettingsActivity.EXTRA_PAGE). */
enum class SettingsPage(val id: String, @androidx.annotation.DrawableRes val icon: Int, val title: Int) {
    Home("home", R.drawable.ph_gear, R.string.set_title),
    General("general", R.drawable.ph_sliders_horizontal, R.string.sp_general),
    Momo("momo", R.drawable.ph_smiley_wink, R.string.sp_momo),
    Voice("voice", R.drawable.ph_waveform, R.string.sp_voice),
    AutoReply("autoreply", R.drawable.ph_chat_teardrop_dots, R.string.sp_autoreply),
    Notifications("notifications", R.drawable.ph_bell, R.string.sp_notifications),
    Safety("safety", R.drawable.ph_shield_check, R.string.sp_safety),
    Permissions("permissions", R.drawable.ph_lock, R.string.set_perms),
    Connections("connections", R.drawable.ph_plugs_connected, R.string.set_connections),
    Plan("plan", R.drawable.ph_chart_pie_slice, R.string.sp_plan),
    Privacy("privacy", R.drawable.ph_shield_checkered, R.string.sp_privacy),
    Help("help", R.drawable.ph_question, R.string.sp_help),
    /** Voice → "My words" (Q139): the user's own voice corrections. */
    MyWords("mywords", R.drawable.ph_text_aa, R.string.sp_mywords),
    /** General → Files (Q163): space used and "clear old files". */
    Storage("storage", R.drawable.ph_hard_drives, R.string.sp_storage),
    /** General → Mere details (Q188): number, name, birth year, address — on the phone only. */
    MyDetails("mydetails", R.drawable.ph_identification_card, R.string.sp_mydetails),
    /** General → My rules (Q177): standing instructions the user gave Momo ("ab se consent kam poochho"). */
    MyRules("myrules", R.drawable.ph_list_checks, R.string.sp_myrules),
    /** Help → What's new (Q195): every version's highlights. */
    WhatsNew("whatsnew", R.drawable.ph_sparkle, R.string.sp_whatsnew);

    /** A page opened from another page goes back there, not to Home. */
    val parentPage: SettingsPage?
        get() = when (this) {
            MyWords -> Voice
            Storage -> General
            MyDetails -> General
            MyRules -> General
            WhatsNew -> Help
            else -> null
        }

    companion object {
        fun of(id: String?): SettingsPage = entries.firstOrNull { it.id == id } ?: Home
        /** The category rows, in order (Home itself and sub-pages excluded). */
        val categories: List<SettingsPage> get() = entries.filter { it != Home && it.parentPage == null }
    }
}

/** The main group of Settings home (Q109), in order. */
private val MAIN_GROUP = listOf(
    SettingsPage.General, SettingsPage.Voice, SettingsPage.AutoReply, SettingsPage.Notifications,
    SettingsPage.Safety, SettingsPage.Permissions, SettingsPage.Connections, SettingsPage.Plan,
    SettingsPage.Privacy, SettingsPage.Help,
)

/** The grouped category rows (kept for other screens that list Settings pages). */
@Composable
fun SettingsCategoryList(colors: BhavishyaColors, onOpen: (SettingsPage) -> Unit) {
    Card(colors) {
        MAIN_GROUP.forEachIndexed { i, p ->
            NavRow(ph(p.icon), stringResource(p.title), null, colors) { onOpen(p) }
            if (i < MAIN_GROUP.size - 1) Divider(colors)
        }
    }
}

/**
 * Settings (Q103, Q107, Q109): its own full screen, opened from the sidebar photo, rising like a
 * sheet. Home is always underneath: page → Settings → back to where you came from (even when it
 * was opened straight on a page). One top-bar height, round back/close button, centred title.
 * Momo jumps out of the avatar when you scroll and gives one help line per page (Q100).
 */
@Composable
fun MomoSettingsScreen(
    data: SettingsData,
    actions: SettingsActions,
    colors: BhavishyaColors,
    startPage: SettingsPage = SettingsPage.Home,
) {
    var page by rememberSaveable { mutableStateOf(startPage.id) }
    var forward by remember { mutableStateOf(true) }
    val current = SettingsPage.of(page)
    fun open(p: SettingsPage) { forward = true; page = p.id }
    fun goBack() {
        val parent = current.parentPage
        when {
            current == SettingsPage.Home -> actions.back()
            parent != null -> { forward = false; page = parent.id }
            else -> { forward = false; page = SettingsPage.Home.id }
        }
    }
    BackHandler(enabled = current != SettingsPage.Home) { goBack() }

    // ONE Momo for all of Settings (Q100): he sits in your photo on Home; scroll past it (or open a page)
    // and he jumps out of the photo — which is left empty, waiting for him — to ~70% across; come back up
    // and he jumps back in. One help line per page the first time.
    var scrolledPast by remember { mutableStateOf(false) }
    var helpFor by remember { mutableStateOf<SettingsPage?>(null) }
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    /** Centre of the photo seat in root coordinates (null when Home isn't on screen). */
    var seat by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var boxWidth by remember { mutableIntStateOf(0) }
    var boxHeight by remember { mutableIntStateOf(0) }
    val wantOut = current != SettingsPage.Home || scrolledPast
    /** 0 = in the photo, 1 = out at his spot. */
    val out = remember { androidx.compose.animation.core.Animatable(if (wantOut) 1f else 0f) }
    val squash = remember { androidx.compose.animation.core.Animatable(1f) }
    var tapHop by remember { mutableIntStateOf(0) }
    LaunchedEffect(wantOut) {
        val target = if (wantOut) 1f else 0f
        if (out.value == target) return@LaunchedEffect
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        site.bhavishya.agent.ui.momo.MomoSounds.play(site.bhavishya.agent.ui.momo.MomoSound.Whoosh)
        // A little crouch, the jump along an arc, then a squashy landing.
        squash.animateTo(0.82f, androidx.compose.animation.core.tween(90))
        squash.animateTo(1.08f, androidx.compose.animation.core.tween(110))
        out.animateTo(target, androidx.compose.animation.core.tween(520, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        site.bhavishya.agent.ui.momo.MomoSounds.play(site.bhavishya.agent.ui.momo.MomoSound.Pop)
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        squash.snapTo(0.78f)
        squash.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 420f))
    }
    LaunchedEffect(tapHop) {
        if (tapHop == 0) return@LaunchedEffect
        site.bhavishya.agent.ui.momo.MomoSounds.play(site.bhavishya.agent.ui.momo.MomoSound.Pop)
        squash.snapTo(0.8f)
        squash.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = 500f))
    }
    LaunchedEffect(current) {
        site.bhavishya.agent.utils.SessionTrace.event("settings_page", "page" to current.id)
        if (current != SettingsPage.Home) scrolledPast = false
        if (helpFor != null && helpFor != current) helpFor = null
        if (current != SettingsPage.Home && SettingsGuide.firstTime(current)) {
            kotlinx.coroutines.delay(450)
            helpFor = current
            kotlinx.coroutines.delay(4_500)
            if (helpFor == current) helpFor = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .then(Modifier.onGloballyPositionedCompat { o, w, h -> origin = o; boxWidth = w; boxHeight = h }),
    ) {
        Column(Modifier.fillMaxSize()) {
            // One top bar for every page: × on home, ← on pages, title centred.
            Box(Modifier.fillMaxWidth().height(Chrome.TopBarHeight).padding(horizontal = 10.dp)) {
                RoundIconButton(
                    if (current == SettingsPage.Home) R.drawable.ph_x else R.drawable.ph_arrow_left,
                    stringResource(if (current == SettingsPage.Home) R.string.common_close else R.string.common_back),
                    colors.textPrimary, colors.surface2, onClick = { goBack() },
                    modifier = Modifier.align(Alignment.CenterStart),
                )
                Text(
                    stringResource(current.title),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            AnimatedContent(
                targetState = current,
                transitionSpec = {
                    val dir = if (forward) 1 else -1
                    (slideInHorizontally(Chrome.motion()) { it * dir / 3 } + fadeIn(Chrome.motion())) togetherWith
                        (slideOutHorizontally(Chrome.motion()) { -it * dir / 3 } + fadeOut(Chrome.motion()))
                },
                label = "settingsPage",
                modifier = Modifier.fillMaxSize(),
            ) { shown ->
                val scroll = rememberScrollState()
                if (shown == SettingsPage.Home) {
                    // Scrolling past the photo: Momo jumps out (Q100); back near the top: he jumps back in.
                    // Early, so he leaves before the photo slides under the top bar.
                    val past = with(density) { 28.dp.toPx() }
                    LaunchedEffect(scroll.value > past) { scrolledPast = scroll.value > past }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scroll)
                        .padding(horizontal = Chrome.Gutter),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (shown) {
                        SettingsPage.Home -> HomePage(
                            data, actions, colors,
                            seatEmpty = out.value > 0.12f,
                            onSeat = { seat = it },
                            onSeatTap = {
                                if (out.value > 0.5f) scope.launch { scroll.animateScrollTo(0, androidx.compose.animation.core.tween(380)) }
                                else { tapHop++; helpFor = if (helpFor == null) SettingsPage.Home else null }
                            },
                            onOpen = { open(it) },
                        )
                        SettingsPage.General -> GeneralPage(data, actions, colors, onOpen = { open(it) })
                        SettingsPage.Momo -> MomoPage(data, actions, colors)
                        SettingsPage.Voice -> VoicePage(data, colors, onOpen = { open(it) })
                        SettingsPage.AutoReply -> AutoReplyPage(data, colors)
                        SettingsPage.Notifications -> NotificationsPage(data, colors)
                        SettingsPage.Safety -> SafetyPage(data, colors)
                        SettingsPage.Permissions -> PermissionsSection(data.tick, colors)
                        SettingsPage.Connections -> ConnectionsPage(data, actions, colors)
                        SettingsPage.Plan -> PlanPage(data, colors)
                        SettingsPage.Privacy -> PrivacyPage(actions, colors)
                        SettingsPage.Help -> HelpPage(actions, colors, onOpen = { open(it) })
                        SettingsPage.MyWords -> MyWordsPage(colors)
                        SettingsPage.Storage -> StoragePage(colors)
                        SettingsPage.MyDetails -> MyDetailsPage(colors)
                        SettingsPage.MyRules -> MyRulesPage(colors)
                        SettingsPage.WhatsNew -> WhatsNewPage(colors)
                    }
                    Spacer(Modifier.height(96.dp))
                }
            }
        }

        // The one Momo: in the photo seat, or out low on the right side, about 70% down the screen (Q100),
        // where your thumb is — not up at the top bar.
        val sizeIn = 70.dp
        val sizeOut = 52.dp
        val p = out.value
        val px = with(density) {
            val park = androidx.compose.ui.geometry.Offset(
                boxWidth - Chrome.Gutter.toPx() - sizeOut.toPx() / 2f,
                boxHeight * PARK_DOWN,
            )
            val home = seat?.let { it - origin } ?: park
            val arc = kotlin.math.sin(Math.PI * p).toFloat() * 46.dp.toPx()
            val cx = home.x + (park.x - home.x) * p
            val cy = home.y + (park.y - home.y) * p - arc
            Triple(cx, cy, (sizeIn + (sizeOut - sizeIn) * p))
        }
        val (cx, cy, sizeNow) = px
        val flying = p in 0.04f..0.96f
        val sizePx = with(density) { sizeNow.toPx() }
        // Until the photo has been measured he isn't drawn in it (no flash at the wrong spot).
        if (boxWidth > 0 && (seat != null || p > 0.99f)) Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset((cx - sizePx / 2f).roundToIntCompat(), (cy - sizePx / 2f).roundToIntCompat()) }
                .size(sizeNow)
                .graphicsLayerCompat(
                    scaleX = 2f - squash.value,
                    scaleY = squash.value,
                    // He leans into the jump: right on the way out, left on the way back.
                    rotation = if (flying) kotlin.math.sin(Math.PI * p).toFloat() * (if (wantOut) 14f else -14f) else 0f,
                )
                .clip(CircleShape)
                // In the photo, taps go to the photo itself (and its status bubble); out, he is the button.
                .then(
                    if (p > 0.5f) Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) {
                        tapHop++
                        helpFor = if (helpFor == null) current else null
                    } else Modifier,
                ),
        ) {
            Momo(
                mood = when {
                    flying -> MomoMood.Done
                    helpFor != null -> MomoMood.Asking
                    else -> MomoMood.Idle
                },
                size = sizeNow,
            )
        }
        // His help line sits next to him: above him when he is low (out), under him when he is in the photo.
        val help = helpFor
        var bubbleH by remember { mutableIntStateOf(0) }
        val bubbleAbove = cy > boxHeight / 2f
        AnimatedVisibility(
            visible = help != null && !flying,
            enter = fadeIn(Chrome.motion()) + scaleIn(Chrome.motion(), initialScale = 0.9f),
            exit = fadeOut(Chrome.motion()),
            modifier = Modifier.offset {
                val w = 280.dp.roundToPx()
                val edge = 14.dp.roundToPx()
                val x = (cx - w / 2f).roundToIntCompat().coerceIn(edge, (boxWidth - w - edge).coerceAtLeast(edge))
                val y = if (bubbleAbove) cy - sizePx / 2f - 8.dp.toPx() - bubbleH else cy + sizePx / 2f + 8.dp.toPx()
                androidx.compose.ui.unit.IntOffset(x, y.roundToIntCompat())
            }.widthIn(max = 280.dp).onSizeChanged { bubbleH = it.height },
        ) {
            if (help != null) {
                Column(
                    Modifier
                        .shadow(8.dp, RoundedCornerShape(18.dp))
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xF21E1A17))
                        .border(1.dp, Color(0x8CFF8A1F), RoundedCornerShape(18.dp))
                        .clickable { helpFor = null }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(stringResource(SettingsGuide.line(help)), fontSize = 14.sp, lineHeight = 19.sp, color = Color.White)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable {
                        helpFor = null
                        FloatingCircleManager.startVoiceFromShortcut()
                    }) {
                        PhIcon(R.drawable.ph_microphone, tint = Color(0xFFFF8A1F), size = 15.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.guide_ask_me), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFFF8A1F))
                    }
                }
            }
        }
    }
}

private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

/** Where Momo waits when he is out of the photo: this far down the screen (0 top … 1 bottom). */
private const val PARK_DOWN = 0.70f

private fun Modifier.onGloballyPositionedCompat(block: (androidx.compose.ui.geometry.Offset, Int, Int) -> Unit): Modifier =
    this.onGloballyPositioned { block(it.positionInRoot(), it.size.width, it.size.height) }

private fun Modifier.graphicsLayerCompat(scaleX: Float, scaleY: Float, rotation: Float): Modifier =
    this.graphicsLayer {
        this.scaleX = scaleX
        this.scaleY = scaleY
        rotationZ = rotation
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.9f)
    }

/** One help line per Settings page, shown by Momo the first time you open it (Q100). */
internal object SettingsGuide {
    fun firstTime(p: SettingsPage): Boolean {
        val key = "guide_seen_settings_${p.id}"
        if (KVUtils.getBoolean(key, false)) return false
        KVUtils.putBoolean(key, true)
        return true
    }

    fun line(p: SettingsPage): Int = when (p) {
        SettingsPage.Home -> R.string.guide_settings_home
        SettingsPage.General -> R.string.guide_general
        SettingsPage.Momo -> R.string.guide_momo
        SettingsPage.Voice -> R.string.guide_voice
        SettingsPage.AutoReply -> R.string.guide_autoreply
        SettingsPage.Notifications -> R.string.guide_notifications
        SettingsPage.Safety -> R.string.guide_safety
        SettingsPage.Permissions -> R.string.guide_permissions
        SettingsPage.Connections -> R.string.guide_connections
        SettingsPage.Plan -> R.string.guide_plan
        SettingsPage.Privacy -> R.string.guide_privacy
        SettingsPage.Help -> R.string.guide_help
        SettingsPage.MyWords -> R.string.guide_mywords
        SettingsPage.Storage -> R.string.guide_storage
        SettingsPage.MyDetails -> R.string.guide_mydetails
        SettingsPage.MyRules -> R.string.guide_myrules
        SettingsPage.WhatsNew -> R.string.guide_whatsnew
    }
}

// ======================== PAGES ========================

/**
 * Settings home = the old Tum sheet merged in (Q109): live Momo in a round avatar with a status
 * bubble (Calm / Normal / Playful, Q93), your name, the plan card, then Account, Momo, the main
 * group and Log out.
 */
@Composable
private fun HomePage(
    data: SettingsData,
    actions: SettingsActions,
    colors: BhavishyaColors,
    seatEmpty: Boolean,
    onSeat: (androidx.compose.ui.geometry.Offset?) -> Unit,
    onSeatTap: () -> Unit,
    onOpen: (SettingsPage) -> Unit,
) {
    val context = LocalContext.current
    val user = (AuthSession.getInstance(context).state.value as? AuthSession.State.Available)?.user
    var levelTick by remember { mutableIntStateOf(0) }
    var pickLevel by remember { mutableStateOf(false) }
    val level = remember(data.tick, levelTick) { site.bhavishya.agent.ui.momo.MomoPrefs.level }

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Box {
            // His seat. Momo himself is drawn above everything (he can jump out); when he is out the photo
            // stays empty with a dashed ring, waiting for him. Tap it: he comes back (or hops, if he's in).
            DisposableEffect(Unit) { onDispose { onSeat(null) } }
            val ring = colors.accent.copy(alpha = 0.55f)
            val seatAlpha by androidx.compose.animation.core.animateFloatAsState(if (seatEmpty) 1f else 0f, Chrome.motion(), label = "seat")
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(92.dp)
                    .onGloballyPositioned { c ->
                        val pos = c.positionInRoot()
                        onSeat(androidx.compose.ui.geometry.Offset(pos.x + c.size.width / 2f, pos.y + c.size.height / 2f))
                    }
                    .clip(CircleShape)
                    .background(colors.surface2)
                    .drawBehind {
                        if (seatAlpha > 0f) drawCircle(
                            color = ring.copy(alpha = ring.alpha * seatAlpha),
                            radius = size.minDimension / 2f - 3.dp.toPx(),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 2.dp.toPx(),
                                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx())),
                            ),
                        )
                    }
                    .clickable(onClick = onSeatTap),
            ) {
                // A faint "be right back" mark in the empty seat.
                if (seatAlpha > 0.01f) PhIcon(R.drawable.ph_sparkle, tint = colors.textTertiary.copy(alpha = 0.6f * seatAlpha), size = 22.dp)
            }
            // GitHub-style status bubble: tap to set how lively he is.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 6.dp, y = 2.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.aiBubble)
                    .border(2.dp, colors.background, CircleShape)
                    .clickable { pickLevel = true },
            ) {
                LevelFace(level, 26.dp)
            }
            DropdownMenu(expanded = pickLevel, onDismissRequest = { pickLevel = false }, containerColor = colors.aiBubble, shape = RoundedCornerShape(18.dp)) {
                site.bhavishya.agent.ui.momo.MomoLevel.entries.forEach { l ->
                    DropdownMenuItem(
                        leadingIcon = { LevelFace(l, 28.dp) },
                        text = {
                            Column {
                                Text(stringResource(levelName(l)), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                                Text(stringResource(levelHint(l)), fontSize = 12.5.sp, color = colors.textTertiary)
                            }
                        },
                        trailingIcon = { if (l == level) PhIcon(R.drawable.ph_check, tint = colors.accent, size = 18.dp) },
                        onClick = {
                            site.bhavishya.agent.ui.momo.MomoPrefs.level = l
                            levelTick++
                            pickLevel = false
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(user?.name ?: stringResource(R.string.set_not_signed_in), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (user != null) Text(user.email, fontSize = 13.sp, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

    PlanCard(data, colors) { onOpen(SettingsPage.Plan) }

    // "You" and "Momo" in one card instead of two one-row cards (Q224: fewer, clearer groups).
    Card(colors) {
        NavRow(ph(R.drawable.ph_user_circle), stringResource(R.string.set_account), user?.name ?: "", colors) { onOpen(SettingsPage.Privacy) }
        Divider(colors)
        NavRowSub(ph(R.drawable.ph_smiley_wink), stringResource(R.string.set_customize_momo, MomoType.mascotName()),
            stringResource(R.string.set_customize_momo_sub), colors) { onOpen(SettingsPage.Momo) }
    }
    SettingsCategoryList(colors) { onOpen(it) }
    var signOutOpen by remember { mutableStateOf(false) }
    Card(colors) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { signOutOpen = true }.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            PhIcon(R.drawable.ph_sign_out, tint = site.bhavishya.agent.ui.theme.Chrome.Danger, size = 20.dp)
            Spacer(Modifier.width(16.dp))
            Text(stringResource(R.string.set_signout), fontSize = 15.sp, color = site.bhavishya.agent.ui.theme.Chrome.Danger)
        }
    }
    if (signOutOpen) {
        AlertDialog(
            onDismissRequest = { signOutOpen = false },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.set_signout_title), color = colors.textPrimary) },
            text = { Text(stringResource(R.string.set_signout_body), color = colors.textSecondary) },
            confirmButton = { TextButton(onClick = { signOutOpen = false; actions.signOut() }) { Text(stringResource(R.string.set_signout), color = site.bhavishya.agent.ui.theme.Chrome.Danger) } },
            dismissButton = { TextButton(onClick = { signOutOpen = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
    Text(
        stringResource(R.string.set_version, site.bhavishya.agent.BuildConfig.VERSION_NAME),
        fontSize = 12.sp,
        color = colors.textTertiary,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

/** A tiny Momo face for a liveliness level (no emojis, Q86/Q93). */
@Composable
private fun LevelFace(level: site.bhavishya.agent.ui.momo.MomoLevel, size: androidx.compose.ui.unit.Dp) {
    val mood = when (level) {
        site.bhavishya.agent.ui.momo.MomoLevel.Calm -> MomoMood.Sleeping
        site.bhavishya.agent.ui.momo.MomoLevel.Normal -> MomoMood.Idle
        site.bhavishya.agent.ui.momo.MomoLevel.Playful -> MomoMood.Done
    }
    Momo(mood = mood, size = size, animate = false)
}

private fun levelName(l: site.bhavishya.agent.ui.momo.MomoLevel) = when (l) {
    site.bhavishya.agent.ui.momo.MomoLevel.Calm -> R.string.level_calm
    site.bhavishya.agent.ui.momo.MomoLevel.Normal -> R.string.level_normal
    site.bhavishya.agent.ui.momo.MomoLevel.Playful -> R.string.level_playful
}

private fun levelHint(l: site.bhavishya.agent.ui.momo.MomoLevel) = when (l) {
    site.bhavishya.agent.ui.momo.MomoLevel.Calm -> R.string.level_calm_hint
    site.bhavishya.agent.ui.momo.MomoLevel.Normal -> R.string.level_normal_hint
    site.bhavishya.agent.ui.momo.MomoLevel.Playful -> R.string.level_playful_hint
}

/** "Do more with Bhavishya" (free) or your plan with today's use (paid) — ChatGPT style. */
@Composable
private fun PlanCard(data: SettingsData, colors: BhavishyaColors, onClick: () -> Unit) {
    val s = data.status
    val premium = s?.isPremium == true
    val usage = s?.usage?.percentUsed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.aiBubble)
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (premium) (s?.plan?.replaceFirstChar { it.uppercase() } ?: "Pro") else stringResource(R.string.set_do_more),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                )
                Text(
                    stringResource(if (premium) R.string.set_plan_manage else R.string.set_do_more_sub),
                    fontSize = 12.5.sp, color = colors.textTertiary,
                )
            }
            Text(
                stringResource(if (premium) R.string.set_plan_open else R.string.chat_upgrade),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (premium) colors.textPrimary else colors.onAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (premium) colors.surface2 else colors.accent)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        if (usage != null) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.usage_today), fontSize = 12.5.sp, color = colors.textSecondary, modifier = Modifier.weight(1f))
                Text("$usage%", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { (usage / 100f).coerceIn(0f, 1f) },
                color = if (usage >= 90) site.bhavishya.agent.ui.theme.Chrome.Danger else colors.accent,
                trackColor = colors.surface2,
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
            )
        }
    }
}

@Composable
private fun GeneralPage(data: SettingsData, actions: SettingsActions, colors: BhavishyaColors, onOpen: (SettingsPage) -> Unit = {}) {
    val tick = data.tick
    var renameOpen by remember { mutableStateOf(false) }
    var nickOpen by remember { mutableStateOf(false) }
    Card(colors) {
        Label(stringResource(R.string.tum_theme), colors)
        ThemePicker(ThemeManager.themeId(), colors, actions.applyTheme)
        Spacer(Modifier.height(10.dp))
    }
    Card(colors) {
        Label(stringResource(R.string.tum_language), colors)
        val lang = remember(tick) { KVUtils.getString(MomoIntroPrefs.KEY_LANG, "hinglish") }
        ChoiceRow(
            options = listOf(
                "hinglish" to stringResource(R.string.lang_hinglish), "hi" to stringResource(R.string.lang_hindi),
                "en" to stringResource(R.string.lang_english),
            ),
            selected = lang,
            colors = colors,
            onPick = actions.applyLanguage,
        )
        Spacer(Modifier.height(12.dp))
    }
    val name = remember(tick, renameOpen) { MomoType.mascotName() }
    val nick = remember(tick, nickOpen) { KVUtils.getString(KEY_NICKNAME, "") }
    Card(colors) {
        NavRow(ph(R.drawable.ph_smiley_wink), stringResource(R.string.sp_momo_name), name, colors) { renameOpen = true }
        Divider(colors)
        NavRow(ph(R.drawable.ph_user), stringResource(R.string.sp_nickname), nick.ifBlank { stringResource(R.string.sp_nickname_empty) }, colors) { nickOpen = true }
    }
    Help(stringResource(R.string.sp_nickname_help, name), colors)
    // Q163: how much space Bhavishya's files use, and clearing old ones.
    val context = LocalContext.current
    val used by produceState("…", tick) { value = withContext(Dispatchers.IO) { site.bhavishya.agent.ui.chat.ChatFiles.sizeLabel(context) } }
    Card(colors) {
        NavRow(ph(R.drawable.ph_folder_simple), stringResource(R.string.sp_storage), used, colors) { onOpen(SettingsPage.Storage) }
    }
    // Q188 / Q177: the user's own details and standing rules.
    val detailsCount = remember(tick) { site.bhavishya.agent.profile.MyDetails.Field.entries.count { site.bhavishya.agent.profile.MyDetails.has(it) } }
    val rulesCount = remember(tick) { site.bhavishya.agent.agent.MyRules.all().size }
    Card(colors) {
        NavRow(ph(R.drawable.ph_identification_card), stringResource(R.string.sp_mydetails),
            if (detailsCount == 0) null else "$detailsCount/4", colors) { onOpen(SettingsPage.MyDetails) }
        Divider(colors)
        NavRow(ph(R.drawable.ph_list_checks), stringResource(R.string.sp_myrules),
            if (rulesCount == 0) null else rulesCount.toString(), colors) { onOpen(SettingsPage.MyRules) }
    }

    if (renameOpen) {
        TextDialog(
            title = stringResource(R.string.set_name_title, MomoType.mascotName()),
            initial = MomoType.mascotName(),
            maxLength = 20,
            singleLine = true,
            colors = colors,
            onDismiss = { renameOpen = false },
            onSave = { KVUtils.putString("MOMO_NAME", it.trim().ifBlank { "Momo" }); renameOpen = false },
        )
    }
    if (nickOpen) {
        TextDialog(
            title = stringResource(R.string.sp_nickname),
            initial = KVUtils.getString(KEY_NICKNAME, ""),
            maxLength = 24,
            singleLine = true,
            colors = colors,
            onDismiss = { nickOpen = false },
            onSave = { KVUtils.putString(KEY_NICKNAME, it.trim()); nickOpen = false },
        )
    }
}

// ======================== MY WORDS (Q139) ========================

/**
 * Voice → My words: what Google heard → what you meant. Learned by itself when you retype a misheard
 * task; here you can add, fix and delete them. Used on the phone only, instantly, with no network.
 */
@Composable
private fun MyWordsPage(colors: BhavishyaColors) {
    var tick by remember { mutableIntStateOf(0) }
    val pairs = remember(tick) { site.bhavishya.agent.voice.VoiceWords.pairs() }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var adding by remember { mutableStateOf(false) }
    Card(colors) {
        NavRow(ph(R.drawable.ph_plus), stringResource(R.string.mw_add), null, colors) { adding = true }
    }
    if (pairs.isEmpty()) {
        Card(colors) {
            Text(stringResource(R.string.mw_empty), fontSize = 14.5.sp, lineHeight = 21.sp, color = colors.textSecondary, modifier = Modifier.padding(16.dp))
        }
    } else {
        Card(colors) {
            pairs.forEachIndexed { i, (heard, meant) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { editing = heard to meant }
                        .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("“$heard”", fontSize = 13.5.sp, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PhIcon(R.drawable.ph_arrow_right, tint = colors.accent, size = 14.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(meant, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    RoundIconButton(R.drawable.ph_trash, stringResource(R.string.common_delete), colors.textTertiary, colors.surface2,
                        onClick = { site.bhavishya.agent.voice.VoiceWords.remove(heard); tick++ }, filled = false, size = 38.dp, iconSize = 18.dp)
                }
                if (i < pairs.size - 1) Divider(colors)
            }
        }
    }
    Help(stringResource(R.string.mw_help), colors)
    val current = editing
    if (adding || current != null) {
        WordPairDialog(
            heard = current?.first.orEmpty(),
            meant = current?.second.orEmpty(),
            colors = colors,
            onDismiss = { adding = false; editing = null },
            onSave = { h, m ->
                if (current != null && current.first != h.trim().lowercase()) site.bhavishya.agent.voice.VoiceWords.remove(current.first)
                site.bhavishya.agent.voice.VoiceWords.put(h, m)
                adding = false; editing = null; tick++
            },
        )
    }
}

@Composable
private fun WordPairDialog(heard: String, meant: String, colors: BhavishyaColors, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var h by remember { mutableStateOf(heard) }
    var m by remember { mutableStateOf(meant) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.textPrimary, unfocusedTextColor = colors.textPrimary,
        focusedBorderColor = colors.accent, unfocusedBorderColor = colors.aiBubbleBorder, cursorColor = colors.accent,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.aiBubble,
        title = { Text(stringResource(if (heard.isEmpty()) R.string.mw_add else R.string.mw_edit), color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = h, onValueChange = { h = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.mw_heard)) },
                    shape = RoundedCornerShape(14.dp), colors = fieldColors, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = m, onValueChange = { m = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.mw_meant)) },
                    shape = RoundedCornerShape(14.dp), colors = fieldColors, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = h.isNotBlank() && m.isNotBlank(), onClick = { onSave(h, m) }) { Text(stringResource(R.string.common_save), color = colors.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
    )
}

// ======================== MERE DETAILS (Q188) ========================

/** Number, name, birth year, address: on the phone only; Momo uses them for the user's own logins and orders. */
@Composable
private fun MyDetailsPage(colors: BhavishyaColors) {
    val d = site.bhavishya.agent.profile.MyDetails
    var tick by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<site.bhavishya.agent.profile.MyDetails.Field?>(null) }
    val fields = site.bhavishya.agent.profile.MyDetails.Field.entries
    Card(colors) {
        fields.forEachIndexed { i, f ->
            val value = remember(tick) { d.get(f) }
            NavRow(ph(detailIcon(f)), stringResource(detailLabel(f)), value.ifEmpty { stringResource(R.string.me_not_set) }, colors) { editing = f }
            if (i < fields.size - 1) Divider(colors)
        }
    }
    Help(stringResource(R.string.me_help), colors)
    editing?.let { f ->
        TextDialog(
            title = stringResource(detailLabel(f)),
            initial = d.get(f),
            maxLength = if (f == site.bhavishya.agent.profile.MyDetails.Field.Address) 200 else 40,
            singleLine = f != site.bhavishya.agent.profile.MyDetails.Field.Address,
            colors = colors,
            onDismiss = { editing = null },
            onSave = { v ->
                val ok = when (f) {
                    site.bhavishya.agent.profile.MyDetails.Field.Phone -> v.isBlank() || d.validPhone(v)
                    site.bhavishya.agent.profile.MyDetails.Field.BirthYear -> v.isBlank() || d.validYear(v)
                    else -> true
                }
                if (ok) { d.set(f, v); editing = null; tick++ }
            },
        )
    }
}

private fun detailLabel(f: site.bhavishya.agent.profile.MyDetails.Field) = when (f) {
    site.bhavishya.agent.profile.MyDetails.Field.Phone -> R.string.me_phone
    site.bhavishya.agent.profile.MyDetails.Field.Name -> R.string.me_name
    site.bhavishya.agent.profile.MyDetails.Field.BirthYear -> R.string.me_birth_year
    site.bhavishya.agent.profile.MyDetails.Field.Address -> R.string.me_address
}

private fun detailIcon(f: site.bhavishya.agent.profile.MyDetails.Field) = when (f) {
    site.bhavishya.agent.profile.MyDetails.Field.Phone -> R.drawable.ph_phone
    site.bhavishya.agent.profile.MyDetails.Field.Name -> R.drawable.ph_user
    site.bhavishya.agent.profile.MyDetails.Field.BirthYear -> R.drawable.ph_calendar_blank
    site.bhavishya.agent.profile.MyDetails.Field.Address -> R.drawable.ph_map_pin
}

// ======================== MY RULES (Q177) ========================

/** Standing instructions the user gave Momo by voice or chat; each can be deleted. */
@Composable
private fun MyRulesPage(colors: BhavishyaColors) {
    var tick by remember { mutableIntStateOf(0) }
    val rules = remember(tick) { site.bhavishya.agent.agent.MyRules.all() }
    if (rules.isEmpty()) {
        Card(colors) {
            Text(stringResource(R.string.rules_empty), fontSize = 14.5.sp, lineHeight = 21.sp, color = colors.textSecondary, modifier = Modifier.padding(16.dp))
        }
    } else {
        Card(colors) {
            rules.forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)) {
                    Text(r, fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    RoundIconButton(R.drawable.ph_trash, stringResource(R.string.common_delete), colors.textTertiary, colors.surface2,
                        onClick = { site.bhavishya.agent.agent.MyRules.remove(r); tick++ }, filled = false, size = 38.dp, iconSize = 18.dp)
                }
                if (i < rules.size - 1) Divider(colors)
            }
        }
    }
    Help(stringResource(R.string.rules_help), colors)
}

// ======================== WHAT'S NEW (Q195, Q197) ========================

/** Every version, newest first: its date, the highlights with their icons, then the rest. */
@Composable
private fun WhatsNewPage(colors: BhavishyaColors) {
    val context = LocalContext.current
    val releases = remember { site.bhavishya.agent.ui.momo.WhatsNew.releases(context) }
    LaunchedEffect(Unit) { site.bhavishya.agent.ui.momo.WhatsNew.closeCard() }
    releases.forEachIndexed { i, r ->
        Label(stringResource(R.string.whatsnew_version_date, r.version, r.date), colors)
        Card(colors) {
            val lines = r.highlights + r.all
            lines.forEachIndexed { j, line ->
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) {
                    Icon(ph(line.icon), contentDescription = null, tint = if (j < r.highlights.size) colors.accent else colors.textSecondary,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(line.text, fontSize = 14.5.sp, lineHeight = 20.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                }
                if (j < lines.size - 1) Divider(colors)
            }
        }
        if (i < releases.size - 1) Spacer(Modifier.height(6.dp))
    }
    Text(
        site.bhavishya.agent.ui.momo.WhatsNew.versionLine(),
        fontSize = 12.sp,
        color = colors.textTertiary,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

// ======================== FILES STORAGE (Q163) ========================

@Composable
private fun StoragePage(colors: BhavishyaColors) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val used by produceState("…", tick) { value = withContext(Dispatchers.IO) { site.bhavishya.agent.ui.chat.ChatFiles.sizeLabel(context) } }
    var confirm by remember { mutableStateOf<site.bhavishya.agent.ui.chat.ChatFiles.Clear?>(null) }
    Card(colors) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            PhIcon(R.drawable.ph_folder_simple_duo, tint = colors.accent, size = 30.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(used, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                Text(stringResource(R.string.st_used), fontSize = 13.sp, color = colors.textTertiary)
            }
        }
    }
    Card(colors) {
        site.bhavishya.agent.ui.chat.ChatFiles.Clear.entries.forEachIndexed { i, c ->
            NavRow(ph(R.drawable.ph_broom), stringResource(c.label), null, colors) { confirm = c }
            if (i < site.bhavishya.agent.ui.chat.ChatFiles.Clear.entries.size - 1) Divider(colors)
        }
    }
    Help(stringResource(R.string.st_help), colors)
    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(c.label), color = colors.textPrimary) },
            text = { Text(stringResource(R.string.st_confirm), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { site.bhavishya.agent.ui.chat.ChatFiles.clear(context, c) }
                        android.widget.Toast.makeText(context, context.getString(R.string.st_cleared, n), android.widget.Toast.LENGTH_SHORT).show()
                        tick++
                    }
                }) { Text(stringResource(R.string.common_delete), color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
}

/** A Phosphor icon (res/drawable/ph_*) as an ImageVector, for rows that take one. */
@Composable
internal fun ph(@androidx.annotation.DrawableRes id: Int): ImageVector = ImageVector.vectorResource(id)

/** What the user wants Momo to call them (used in his replies). */
const val KEY_NICKNAME = "USER_NICKNAME"

@Composable
private fun MomoPage(data: SettingsData, actions: SettingsActions, colors: BhavishyaColors) {
    val context = LocalContext.current
    val tick = data.tick
    var local by remember { mutableIntStateOf(0) }
    var promptOpen by remember { mutableStateOf(false) }
    val level = remember(tick, local) { site.bhavishya.agent.ui.momo.MomoPrefs.level }
    val custom = remember(tick, local) { site.bhavishya.agent.ui.momo.MomoPrefs.isCustom }
    Card(colors) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(14.dp)) {
            Momo(mood = MomoMood.Idle, size = 52.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(MomoType.mascotName(), fontFamily = MomoType.Display, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = colors.textPrimary)
                Text(stringResource(R.string.set_assistant), fontSize = 13.sp, color = colors.textSecondary)
            }
        }
        Divider(colors)
        Label(stringResource(R.string.tum_level, MomoType.mascotName()), colors)
        ChoiceRow(
            options = listOf(
                site.bhavishya.agent.ui.momo.MomoLevel.Calm.id to stringResource(R.string.level_calm),
                site.bhavishya.agent.ui.momo.MomoLevel.Normal.id to stringResource(R.string.level_normal),
                site.bhavishya.agent.ui.momo.MomoLevel.Playful.id to stringResource(R.string.level_playful),
            ),
            selected = if (custom) "" else level.id,
            colors = colors,
            onPick = { id ->
                site.bhavishya.agent.ui.momo.MomoLevel.entries.firstOrNull { it.id == id }?.let { site.bhavishya.agent.ui.momo.MomoPrefs.level = it }
                local++
            },
        )
        Spacer(Modifier.height(12.dp))
    }
    Card(colors) {
        listOf(
            site.bhavishya.agent.ui.momo.MomoPrefs.Switch.Bubbles to R.string.sw_bubbles,
            site.bhavishya.agent.ui.momo.MomoPrefs.Switch.Fun to R.string.sw_fun,
            site.bhavishya.agent.ui.momo.MomoPrefs.Switch.Sounds to R.string.sw_sounds,
            site.bhavishya.agent.ui.momo.MomoPrefs.Switch.Ideas to R.string.sw_ideas,
        ).forEachIndexed { i, (sw, label) ->
            val v = remember(tick, local) { site.bhavishya.agent.ui.momo.MomoPrefs.on(sw) }
            SwitchRow(null, stringResource(label), null, v, colors) { site.bhavishya.agent.ui.momo.MomoPrefs.set(sw, it); local++ }
            if (i < 3) Divider(colors)
        }
        Divider(colors)
        val quiet = remember(tick, local) { site.bhavishya.agent.ui.momo.MomoPrefs.quietNights }
        SwitchRow(null, stringResource(R.string.sp_quiet), stringResource(R.string.sp_quiet_sub), quiet, colors) {
            site.bhavishya.agent.ui.momo.MomoPrefs.quietNights = it; local++
        }
    }
    Card(colors) {
        val overOn = remember(tick, local) { FloatingCircleManager.wanted.value }
        SwitchRow(ph(R.drawable.ph_picture_in_picture), stringResource(R.string.sp_over_apps), stringResource(R.string.sp_over_apps_sub, MomoType.mascotName()), overOn, colors) { on ->
            if (on) FloatingCircleManager.turnOnByUser(context) else FloatingCircleManager.dismissByUser()
            FloatingCircleManager.refreshWanted()
            local++
        }
    }
    Help(stringResource(R.string.sp_over_apps_help, MomoType.mascotName()), colors)
    Card(colors) {
        val prompt = remember(tick, promptOpen) { KVUtils.getGlobalPrompt() }
        NavRow(
            ph(R.drawable.ph_note_pencil), stringResource(R.string.set_instructions),
            if (prompt.isBlank()) stringResource(R.string.set_instructions_empty) else prompt.take(40) + if (prompt.length > 40) "…" else "",
            colors,
        ) { promptOpen = true }
        Divider(colors)
        NavRow(ph(R.drawable.ph_gauge), stringResource(R.string.set_budget), data.budgetLabel, colors, onClick = actions.openBudget)
    }
    if (promptOpen) {
        TextDialog(
            title = stringResource(R.string.set_instructions),
            hint = stringResource(R.string.set_instructions_hint),
            initial = KVUtils.getGlobalPrompt(),
            maxLength = 2000,
            singleLine = false,
            colors = colors,
            onDismiss = { promptOpen = false },
            onSave = { KVUtils.setGlobalPrompt(it.trim()); promptOpen = false },
        )
    }
}

@Composable
private fun VoicePage(data: SettingsData, colors: BhavishyaColors, onOpen: (SettingsPage) -> Unit = {}) {
    val context = LocalContext.current
    data.tick
    Card(colors) {
        NavRow(ph(R.drawable.ph_microphone), stringResource(R.string.set_hey), stringResource(if (HeyBhavishya.isEnabled) R.string.common_on else R.string.common_off), colors) {
            HeyBhavishyaActivity.start(context)
        }
        Divider(colors)
        NavRow(
            ph(R.drawable.ph_vibrate), stringResource(R.string.set_shake),
            stringResource(
                when { !ShakeToTalk.isAvailable -> R.string.set_shake_na; ShakeToTalk.isEnabled -> R.string.common_on; else -> R.string.common_off },
            ),
            colors,
        ) { ShakeSettingsActivity.start(context) }
    }
    Card(colors) {
        NavRow(ph(R.drawable.ph_waveform), stringResource(R.string.set_voice), VoiceTts.activeLabel() ?: stringResource(R.string.set_voice_value), colors) {
            VoiceSettingsActivity.start(context)
        }
    }
    // Q139: the user's own corrections, so voice gets better every day.
    Card(colors) {
        val count = remember(data.tick) { site.bhavishya.agent.voice.VoiceWords.pairs().size }
        NavRow(ph(R.drawable.ph_text_aa), stringResource(R.string.sp_mywords), if (count == 0) null else count.toString(), colors) { onOpen(SettingsPage.MyWords) }
    }
    // Q219 (debug builds only): record what the wake-word mic hears, to retrain "Hey Bhavishya" on real voices and songs.
    if (site.bhavishya.agent.BuildConfig.DEBUG) {
        var recOn by remember { mutableStateOf(site.bhavishya.agent.wakeword.WakeSampleRecorder.on) }
        var recTick by remember { mutableIntStateOf(0) }
        val minutes = remember(recTick, recOn, data.tick) { site.bhavishya.agent.wakeword.WakeSampleRecorder.minutes() }
        Card(colors) {
            SwitchRow(ph(R.drawable.ph_microphone), stringResource(R.string.wake_rec_title),
                stringResource(R.string.wake_rec_sub, minutes), recOn, colors) { on ->
                if (on) site.bhavishya.agent.wakeword.WakeSampleRecorder.start() else site.bhavishya.agent.wakeword.WakeSampleRecorder.stop()
                recOn = site.bhavishya.agent.wakeword.WakeSampleRecorder.on
                recTick++
            }
            Divider(colors)
            // Q220: with a song playing, 1 min each in 3 mic modes; the row shows which mode and how long is left.
            var testLabel by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(recTick) {
                while (true) {
                    val t = site.bhavishya.agent.wakeword.WakeSampleRecorder.micTest()
                    testLabel = t?.let { "${it.ordinal + 1}/3 · ${it.label} · ${site.bhavishya.agent.wakeword.WakeSampleRecorder.testSecondsLeft()} s" }
                    recOn = site.bhavishya.agent.wakeword.WakeSampleRecorder.on
                    if (t == null && testLabel == null) kotlinx.coroutines.delay(1_000) else kotlinx.coroutines.delay(500)
                }
            }
            NavRowSub(ph(R.drawable.ph_music_notes), stringResource(R.string.wake_test_title),
                testLabel ?: stringResource(R.string.wake_test_sub), colors) {
                if (site.bhavishya.agent.wakeword.WakeSampleRecorder.micTest() == null) {
                    site.bhavishya.agent.wakeword.WakeSampleRecorder.startMicTest()
                } else {
                    site.bhavishya.agent.wakeword.WakeSampleRecorder.stopMicTest()
                }
                recTick++
            }
            Divider(colors)
            NavRow(ph(R.drawable.ph_trash), stringResource(R.string.wake_rec_clear), null, colors) {
                site.bhavishya.agent.wakeword.WakeSampleRecorder.clear()
                recOn = false
                recTick++
                android.widget.Toast.makeText(context, context.getString(R.string.wake_rec_cleared), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    Help(stringResource(R.string.sp_voice_help), colors)
}

@Composable
private fun AutoReplyPage(data: SettingsData, colors: BhavishyaColors) {
    val context = LocalContext.current
    var local by remember { mutableIntStateOf(0) }
    val arm = AutoReplyManager.getInstance()
    var showSheet by remember { mutableStateOf(false) }
    val targets = remember(data.tick, local) { if (arm.isEnabled) arm.monitoredTargets.toList() else emptyList() }
    Card(colors) {
        if (targets.isEmpty()) {
            Text(stringResource(R.string.kaam_ar_off), fontSize = 15.sp, color = colors.textSecondary, modifier = Modifier.padding(16.dp))
        } else {
            targets.forEachIndexed { i, t ->
                val end = arm.untilFor(t)
                val label = if (t.displayName == AutoReplyManager.UNKNOWN_NUMBERS) stringResource(R.string.ar_unknown) else t.displayName
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("$label · ${t.appName}", fontSize = 15.sp, color = colors.textPrimary)
                        Text(
                            if (end > 0) stringResource(R.string.ar_active_until, android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(end)))
                            else stringResource(R.string.ar_until_always),
                            fontSize = 12.5.sp, color = colors.textTertiary,
                        )
                    }
                    SmallPill(stringResource(R.string.momo_menu_stop), colors) {
                        arm.removeContact(t.displayName)
                        if (arm.monitoredTargets.isEmpty()) arm.stopAll()
                        local++
                    }
                }
                if (i < targets.size - 1) Divider(colors)
            }
        }
        Divider(colors)
        // v4 bug: adding people stays inside Settings (the same sheet as in the chat), never jumps to the chat.
        NavRow(ph(R.drawable.ph_user_plus), stringResource(if (targets.isEmpty()) R.string.kaam_ar_setup else R.string.sp_ar_add), null, colors) {
            showSheet = true
        }
    }
    if (showSheet) {
        site.bhavishya.agent.ui.chat.AutoReplySheet(
            onDismiss = { showSheet = false },
            onStart = { target ->
                showSheet = false
                if (startAutoReplyHere(context, target)) local++
            },
            colors = colors,
        )
    }
    Card(colors) {
        var undo by remember(data.tick) { mutableStateOf(Labs.undo()) }
        SwitchRow(ph(R.drawable.ph_arrow_u_up_left), stringResource(R.string.labs_undo), stringResource(R.string.labs_undo_sub), undo, colors) {
            Labs.setUndo(it); undo = it
        }
    }
    Help(stringResource(R.string.sp_ar_help), colors)
}

/**
 * Starts auto-reply from Settings with the same data the chat uses. When access is missing, opens the right system
 * page and says what to turn on; returns true when it started.
 */
private fun startAutoReplyHere(context: android.content.Context, target: site.bhavishya.agent.ui.chat.MonitorTargetSpec): Boolean {
    val missing = AppCapabilityCoordinator.missingMonitorRequirements(context)
    if (missing.isNotEmpty()) {
        android.widget.Toast.makeText(context, context.getString(R.string.sp_ar_needs, missing.joinToString(" & ") { it.label }), android.widget.Toast.LENGTH_LONG).show()
        val action = if (AppRequirement.ACCESSIBILITY in missing) android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
        else "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"
        runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        return false
    }
    val people = (listOf(target.label) + target.others).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (people.isEmpty()) return false
    val arm = AutoReplyManager.getInstance()
    people.forEach {
        arm.addTarget(it, target.app, target.tones[it] ?: target.tone)
        arm.setUntil(it, target.app, target.untilMs)
    }
    arm.setEnabled(true)
    android.widget.Toast.makeText(context, context.getString(R.string.sp_ar_started, people.joinToString(", "), target.app), android.widget.Toast.LENGTH_SHORT).show()
    return true
}

/** Real Android notification channels of this app, each opening its system page. */
private data class Chan(val id: String, val title: Int, val sub: Int)

private val CHANNELS = listOf(
    Chan("bhavishya_urgent_message", R.string.sp_n_urgent, R.string.sp_n_urgent_sub),
    Chan("bhavishya_auto_reply_issues", R.string.sp_n_autoreply, R.string.sp_n_autoreply_sub),
    Chan("bhavishya_scheduled", R.string.sp_n_scheduled, R.string.sp_n_scheduled_sub),
    Chan("subscription_updates", R.string.sp_n_plan, R.string.sp_n_plan_sub),
    Chan("bhavishya_payment_safety", R.string.sp_n_payment, R.string.sp_n_payment_sub),
    Chan("Bhavishya_foreground_channel", R.string.sp_n_background, R.string.sp_n_background_sub),
)

@Composable
private fun NotificationsPage(data: SettingsData, colors: BhavishyaColors) {
    val context = LocalContext.current
    val nm = remember { context.getSystemService(android.app.NotificationManager::class.java) }
    val appOn = remember(data.tick) { nm?.areNotificationsEnabled() != false }
    // Urgent messages must always have their channel, even before the first one arrives.
    LaunchedEffect(Unit) {
        runCatching {
            if (nm?.getNotificationChannel("bhavishya_urgent_message") == null) {
                nm?.createNotificationChannel(android.app.NotificationChannel(
                    "bhavishya_urgent_message", context.getString(R.string.sp_n_urgent), android.app.NotificationManager.IMPORTANCE_HIGH))
            }
        }
    }
    if (!appOn) {
        Card(colors) {
            NavRow(ph(R.drawable.ph_bell_slash), stringResource(R.string.sp_n_all_off), stringResource(R.string.common_turn_on), colors) {
                runCatching {
                    context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
            }
        }
    }
    val rows = remember(data.tick) { CHANNELS.filter { nm?.getNotificationChannel(it.id) != null } }
    Card(colors) {
        rows.forEachIndexed { i, c ->
            val ch = nm?.getNotificationChannel(c.id)
            val on = appOn && ch != null && ch.importance != android.app.NotificationManager.IMPORTANCE_NONE
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        runCatching {
                            context.startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, c.id))
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(c.title), fontSize = 15.sp, color = colors.textPrimary)
                    Text(stringResource(c.sub), fontSize = 12.5.sp, color = colors.textTertiary)
                }
                Text(stringResource(if (on) R.string.common_on else R.string.common_off), fontSize = 13.sp, color = colors.textTertiary)
                Icon(ph(R.drawable.ph_caret_right), contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(20.dp))
            }
            if (i < rows.size - 1) Divider(colors)
        }
    }
    Help(stringResource(R.string.sp_n_help), colors)
}

@Composable
private fun SafetyPage(data: SettingsData, colors: BhavishyaColors) {
    var ask by remember(data.tick) { mutableStateOf(Labs.alwaysAsk()) }
    var auto by remember(data.tick) { mutableStateOf(Labs.autopilot()) }
    Card(colors) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Icon(ph(R.drawable.ph_credit_card), contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sp_pay_guard), fontSize = 15.sp, color = colors.textPrimary)
                Text(stringResource(R.string.sp_pay_guard_sub, MomoType.mascotName()), fontSize = 12.5.sp, color = colors.textTertiary)
            }
            Text(stringResource(R.string.sp_always), fontSize = 13.sp, color = colors.textTertiary)
        }
    }
    Card(colors) {
        SwitchRow(ph(R.drawable.ph_shield_check), stringResource(R.string.labs_ask), stringResource(R.string.labs_ask_sub), ask, colors) {
            Labs.setAlwaysAsk(it); ask = it
        }
        Divider(colors)
        SwitchRow(ph(R.drawable.ph_magic_wand), stringResource(R.string.labs_autopilot), stringResource(R.string.labs_autopilot_sub), auto, colors) {
            Labs.setAutopilot(it); auto = it
        }
    }
    Help(stringResource(R.string.sp_safety_help), colors)
}

@Composable
private fun ConnectionsPage(data: SettingsData, actions: SettingsActions, colors: BhavishyaColors) {
    Card(colors) {
        NavRow(ph(R.drawable.ph_paper_plane_tilt), stringResource(R.string.set_telegram), linked(data.telegramBound), colors, onClick = actions.telegram)
        Divider(colors)
        NavRow(ph(R.drawable.ph_chat_teardrop_dots), "Discord", linked(data.discordBound), colors, onClick = actions.discord)
        Divider(colors)
        NavRow(ph(R.drawable.ph_chat_circle), "WeChat", linked(data.wechatBound), colors, onClick = actions.wechat)
        Divider(colors)
        NavRow(ph(R.drawable.ph_plugs_connected), stringResource(R.string.set_lan), data.lanLabel ?: stringResource(R.string.common_off), colors, onClick = actions.lan)
    }
    Card(colors) {
        val ext = remember(data.tick) { KVUtils.isExternalAutomationEnabled() }
        SwitchRow(ph(R.drawable.ph_devices), stringResource(R.string.set_automation), stringResource(R.string.set_automation_sub), ext, colors) {
            actions.toggleExternalAutomation()
        }
    }
}

@Composable
private fun PlanPage(data: SettingsData, colors: BhavishyaColors) {
    val context = LocalContext.current
    val s = data.status
    val usage = s?.usage?.percentUsed
    var inviteOpen by remember { mutableStateOf(false) }
    var payments by remember { mutableStateOf<List<PaymentEntry>?>(null) }
    // A failed load is said plainly (it used to look like "no payments").
    var paymentsError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(data.status, reload) {
        paymentsError = null
        runCatching { PremiumManager.authed(context) { api, token -> api.getPayments(token) } }
            .onSuccess { payments = it }
            .onFailure {
                site.bhavishya.agent.utils.XLog.w("PlanPage", "payment history failed: ${it.message}")
                paymentsError = it.message ?: ""
                payments = emptyList()
            }
    }
    // Today's limit, like ChatGPT's "Usage and limits".
    Card(colors) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sp_today_limit), fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Text(
                    if (usage != null) stringResource(R.string.sp_left, (100 - usage).coerceIn(0, 100)) else "—",
                    fontSize = 14.sp, color = colors.textSecondary,
                )
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { ((100 - (usage ?: 0)) / 100f).coerceIn(0f, 1f) },
                color = if ((usage ?: 0) >= 90) site.bhavishya.agent.ui.theme.Chrome.Danger else colors.accent,
                trackColor = colors.surface2,
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            )
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.sp_resets), fontSize = 12.5.sp, color = colors.textTertiary)
        }
    }
    val plan = s?.plan?.takeIf { s.isPremium }?.replaceFirstChar { it.uppercase() } ?: "Free"
    Card(colors) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sp_your_plan), fontSize = 13.sp, color = colors.textSecondary)
                Text(plan, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                val days = s?.remainingDays
                if (s?.current?.isTrial == true && days != null) {
                    Text(stringResource(R.string.sp_trial_left, days), fontSize = 12.5.sp, color = colors.accent)
                } else if (s?.isPremium == true && days != null) {
                    Text(stringResource(R.string.sp_renews_in, days), fontSize = 12.5.sp, color = colors.textTertiary)
                }
            }
            SmallPill(stringResource(R.string.sp_change_plan), colors) { context.startActivity(Intent(context, PlansActivity::class.java)) }
        }
        Divider(colors)
        NavRow(ph(R.drawable.ph_gift), stringResource(R.string.set_invite), stringResource(R.string.set_invite_sub), colors) { inviteOpen = true }
    }
    if (inviteOpen) site.bhavishya.agent.subscription.InvitePopup(colors) { inviteOpen = false }
    Help(stringResource(R.string.sp_refund_rule), colors)
    Label(stringResource(R.string.sp_history), colors)
    Card(colors) {
        val list = payments
        when {
            list == null -> Text(stringResource(R.string.sp_loading), fontSize = 14.sp, color = colors.textTertiary, modifier = Modifier.padding(16.dp))
            paymentsError != null -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.sp_payments_error), fontSize = 14.sp, color = colors.textSecondary, modifier = Modifier.weight(1f))
                SmallPill(stringResource(R.string.common_retry), colors) { payments = null; reload++ }
            }
            list.isEmpty() -> Text(stringResource(R.string.sp_no_payments), fontSize = 14.sp, color = colors.textTertiary, modifier = Modifier.padding(16.dp))
            else -> list.forEachIndexed { i, p ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (p.kind == "refund") stringResource(R.string.sp_refund) else (p.plan?.replaceFirstChar { it.uppercase() } ?: stringResource(R.string.sp_payment)),
                            fontSize = 15.sp, color = colors.textPrimary,
                        )
                        Text(
                            (p.at?.let { android.text.format.DateFormat.getMediumDateFormat(context).format(java.util.Date(it)) } ?: "") + " · " + p.status,
                            fontSize = 12.5.sp, color = colors.textTertiary,
                        )
                    }
                    Text(
                        (if (p.kind == "refund") "+ " else "") + "₹" + String.format(java.util.Locale.US, "%.2f", p.amountPaise / 100.0),
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = if (p.kind == "refund") site.bhavishya.agent.ui.theme.Chrome.Success else colors.textPrimary,
                    )
                }
                if (i < list.size - 1) Divider(colors)
            }
        }
    }
}

@Composable
private fun PrivacyPage(actions: SettingsActions, colors: BhavishyaColors) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clearOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { ChatExport.write(context, uri) }.isSuccess }
            android.widget.Toast.makeText(context, context.getString(if (ok) R.string.sp_export_done else R.string.sp_export_fail), android.widget.Toast.LENGTH_LONG).show()
        }
    }
    Card(colors) {
        NavRow(ph(R.drawable.ph_download_simple), stringResource(R.string.sp_export), null, colors) { export.launch("bhavishya-chats.json") }
        Divider(colors)
        NavRow(ph(R.drawable.ph_broom), stringResource(R.string.sp_clear), null, colors) { clearOpen = true }
    }
    Help(stringResource(R.string.sp_privacy_help), colors)
    Card(colors) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { deleteOpen = true }.padding(horizontal = 16.dp, vertical = 15.dp),
        ) {
            Icon(ph(R.drawable.ph_user_minus), contentDescription = null, tint = site.bhavishya.agent.ui.theme.Chrome.Danger, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.sp_delete), fontSize = 15.5.sp, color = site.bhavishya.agent.ui.theme.Chrome.Danger, fontWeight = FontWeight.SemiBold)
        }
    }
    if (clearOpen) {
        AlertDialog(
            onDismissRequest = { clearOpen = false },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.sp_clear_title), color = colors.textPrimary) },
            text = { Text(stringResource(R.string.sp_clear_body), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    clearOpen = false
                    val n = ChatExport.clear(context)
                    android.widget.Toast.makeText(context, context.getString(R.string.sp_cleared, n), android.widget.Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.sp_clear_yes), color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
            },
            dismissButton = { TextButton(onClick = { clearOpen = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
    if (deleteOpen) DeleteAccountSheet(colors, onDismiss = { deleteOpen = false }, onDeleted = actions.afterAccountDeleted)
}

@Composable
private fun HelpPage(actions: SettingsActions, colors: BhavishyaColors, onOpen: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    var signOutOpen by remember { mutableStateOf(false) }
    Card(colors) {
        NavRow(ph(R.drawable.ph_question), stringResource(R.string.set_help), "bhavishya.site", colors) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://bhavishya.site/"))) }
                .onFailure {
                    android.widget.Toast.makeText(context, context.getString(R.string.set_help_fail, "bhavishya.site"), android.widget.Toast.LENGTH_LONG).show()
                }
        }
        Divider(colors)
        NavRow(ph(R.drawable.ph_shield_warning), stringResource(R.string.sp_privacy_policy), null, colors) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://bhavishya.site/privacy"))) }
        }
        Divider(colors)
        NavRow(ph(R.drawable.ph_sparkle), stringResource(R.string.sp_whatsnew), null, colors) { onOpen(SettingsPage.WhatsNew) }
        Divider(colors)
        // Q197: version, build date and git hash, so every build can be told apart.
        NavRow(ph(R.drawable.ph_info), stringResource(R.string.sp_version), site.bhavishya.agent.ui.momo.WhatsNew.versionLine(), colors) {}
        if (site.bhavishya.agent.BuildConfig.DEBUG) {
            Divider(colors)
            NavRow(ph(R.drawable.ph_arrow_clockwise), stringResource(R.string.whatsnew_show_again), null, colors) {
                site.bhavishya.agent.ui.momo.WhatsNew.showAgain()
                android.widget.Toast.makeText(context, context.getString(R.string.whatsnew_shown_again), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    Card(colors) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { signOutOpen = true }.padding(horizontal = 16.dp, vertical = 15.dp),
        ) {
            Icon(ph(R.drawable.ph_sign_out), contentDescription = null, tint = site.bhavishya.agent.ui.theme.Chrome.Danger, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.set_signout), fontSize = 15.5.sp, color = site.bhavishya.agent.ui.theme.Chrome.Danger, fontWeight = FontWeight.SemiBold)
        }
    }
    if (signOutOpen) {
        AlertDialog(
            onDismissRequest = { signOutOpen = false },
            containerColor = colors.aiBubble,
            title = { Text(stringResource(R.string.set_signout_title), color = colors.textPrimary) },
            text = { Text(stringResource(R.string.set_signout_body), color = colors.textSecondary) },
            confirmButton = { TextButton(onClick = { signOutOpen = false; actions.signOut() }) { Text(stringResource(R.string.set_signout), color = site.bhavishya.agent.ui.theme.Chrome.Danger) } },
            dismissButton = { TextButton(onClick = { signOutOpen = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
        )
    }
}

// ======================== DELETE ACCOUNT ========================

/**
 * What will happen (30-day restore, refund ₹X or none, chats on this phone erased), then
 * "Hold to delete" for 2 s while Momo sniffs. No typing "DELETE".
 */
@Composable
private fun DeleteAccountSheet(colors: BhavishyaColors, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<site.bhavishya.agent.subscription.AccountDeletePreview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        runCatching { PremiumManager.authed(context) { api, token -> api.previewDeleteAccount(token) } }
            .onSuccess { preview = it }
            .onFailure { error = it.message ?: context.getString(R.string.sp_delete_fail) }
    }
    ModalBottomSheet(onDismissRequest = { if (!working) onDismiss() }, containerColor = colors.aiBubble) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Momo(
                    mood = MomoMood.Error,
                    size = 56.dp,
                    fx = site.bhavishya.agent.ui.momo.MomoFx(react = if (progress > 0f) site.bhavishya.agent.ui.momo.MomoReact.Sniff else site.bhavishya.agent.ui.momo.MomoReact.None),
                )
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.sp_delete_title), fontWeight = FontWeight.Bold, fontSize = 19.sp, color = colors.textPrimary)
            }
            val p = preview
            listOf(
                stringResource(R.string.sp_delete_p1),
                if (p == null) stringResource(R.string.sp_loading)
                else if (p.refundPaise > 0) stringResource(R.string.sp_delete_p2_refund, String.format(java.util.Locale.US, "%.2f", p.refundPaise / 100.0))
                else if (p.hasPaidPlan) stringResource(R.string.sp_delete_p2_none) else stringResource(R.string.sp_delete_p2_free),
                stringResource(R.string.sp_delete_p3),
                stringResource(R.string.sp_delete_p4),
            ).forEach { line ->
                Row { Text("•  ", color = colors.textSecondary); Text(line, fontSize = 14.5.sp, color = colors.textSecondary) }
            }
            error?.let { Text(it, fontSize = 13.sp, color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
            // Hold to delete.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x22D4483B))
                    .pointerInput(preview, working) {
                        if (preview == null || working) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown()
                            val start = System.currentTimeMillis()
                            var done = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val held = System.currentTimeMillis() - start
                                progress = (held / 2000f).coerceIn(0f, 1f)
                                if (held >= 2000 && !done) {
                                    done = true
                                    working = true
                                    scope.launch {
                                        runCatching { PremiumManager.authed(context) { api, token -> api.deleteAccount(token) } }
                                            .onSuccess {
                                                withContext(Dispatchers.IO) { ChatExport.clear(context) }
                                                onDeleted()
                                            }
                                            .onFailure {
                                                working = false
                                                progress = 0f
                                                error = it.message ?: context.getString(R.string.sp_delete_fail)
                                            }
                                    }
                                }
                                if (ev.changes.none { it.pressed }) break
                            }
                            if (!done) progress = 0f
                        }
                    },
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).align(Alignment.CenterStart).background(site.bhavishya.agent.ui.theme.Chrome.Danger))
                Text(
                    stringResource(if (working) R.string.sp_deleting else R.string.sp_hold_delete),
                    fontWeight = FontWeight.Bold,
                    color = if (progress > 0.5f) Color.White else site.bhavishya.agent.ui.theme.Chrome.Danger,
                )
            }
            TextButton(onClick = onDismiss, enabled = !working, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.common_cancel), color = colors.textSecondary)
            }
        }
    }
}

/** Chats on this phone: export as JSON, or clear them all. */
object ChatExport {
    fun write(context: Context, uri: Uri) {
        val arr = org.json.JSONArray()
        site.bhavishya.agent.ui.chat.ChatHistoryManager.listConversations(context).forEach { c ->
            arr.put(org.json.JSONObject().put("title", c.title).put("file", c.file.name).put("markdown", c.file.readText()))
        }
        val json = org.json.JSONObject().put("app", "Bhavishya").put("exportedAt", java.time.Instant.now().toString()).put("chats", arr)
        context.contentResolver.openOutputStream(uri)?.use { it.write(json.toString(2).toByteArray()) }
            ?: error("cannot open $uri")
        site.bhavishya.agent.utils.XLog.i("ChatExport", "exported ${arr.length()} chats")
    }

    /** Deletes every saved chat; returns how many. */
    fun clear(context: Context): Int {
        val all = site.bhavishya.agent.ui.chat.ChatHistoryManager.listConversations(context)
        val n = all.count { site.bhavishya.agent.ui.chat.ChatHistoryManager.delete(it.file) }
        site.bhavishya.agent.utils.XLog.i("ChatExport", "cleared $n of ${all.size} chats")
        return n
    }
}

private val mascot: String get() = MomoType.mascotName()

@Composable
private fun linked(on: Boolean): String = stringResource(if (on) R.string.set_connected else R.string.set_connect)

@Composable
private fun Card(colors: BhavishyaColors, content: @Composable ColumnScope.() -> Unit) {
    // ChatGPT style: soft grey card, no border, compact rows.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.aiBubble),
        content = content,
    )
}

/** The grey line under a card (ChatGPT style). */
@Composable
private fun Help(text: String, colors: BhavishyaColors) {
    Text(text, fontSize = 12.5.sp, lineHeight = 17.sp, color = colors.textTertiary, modifier = Modifier.padding(horizontal = 14.dp).offset(y = (-4).dp))
}

// ======================== ACCOUNT ========================

@Composable
private fun AccountCard(data: SettingsData, colors: BhavishyaColors, onClick: () -> Unit) {
    val context = LocalContext.current
    val user = (AuthSession.getInstance(context).state.value as? AuthSession.State.Available)?.user
    val s = data.status
    val plan = s?.plan?.takeIf { s.isPremium }?.replaceFirstChar { it.uppercase() } ?: "Free"
    val usage = s?.usage?.percentUsed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.verticalGradient(listOf(colors.accentSoft, colors.aiBubble)))
            .border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            UsageAvatar(pictureUrl = user?.picture, name = user?.name, percentUsed = usage, colors = colors, onClick = onClick, avatarSize = 52.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(user?.name ?: stringResource(R.string.set_not_signed_in), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (user != null) Text(user.email, fontSize = 13.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                plan.uppercase(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = colors.onAccent,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.accent).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
        if (usage != null) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.usage_today), fontSize = 13.sp, color = colors.textSecondary, modifier = Modifier.weight(1f))
                Text("$usage%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { (usage / 100f).coerceIn(0f, 1f) },
                color = if (usage >= 90) site.bhavishya.agent.ui.theme.Chrome.Danger else colors.accent,
                trackColor = colors.surface2,
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (s?.isPremium == true) R.string.set_plans else R.string.plans_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
            Icon(ph(R.drawable.ph_caret_right), contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
        }
    }
}

// ======================== PERMISSIONS ========================

private data class Perm(val icon: ImageVector, val title: String, val why: String, val on: Boolean, val req: AppRequirement)

@Composable
private fun PermissionsSection(tick: Int, colors: BhavishyaColors) {
    val context = LocalContext.current
    val snap = remember(tick) { AppCapabilityCoordinator.snapshot(context) }
    val perms = listOf(
        Perm(ph(R.drawable.ph_hand_tap), stringResource(R.string.perm_access), stringResource(R.string.perm_access_desc),
            snap.accessibilityState == ServiceBindingState.READY, AppRequirement.ACCESSIBILITY),
        Perm(ph(R.drawable.ph_chat_dots), stringResource(R.string.perm_listener), stringResource(R.string.perm_listener_desc),
            snap.notificationAccessState == ServiceBindingState.READY, AppRequirement.NOTIFICATION_ACCESS),
        Perm(ph(R.drawable.ph_bell), stringResource(R.string.perm_notif), stringResource(R.string.perm_notif_desc),
            snap.notificationPermissionGranted, AppRequirement.NOTIFICATION_PERMISSION),
        Perm(ph(R.drawable.ph_picture_in_picture), stringResource(R.string.perm_overlay), stringResource(R.string.perm_overlay_desc, MomoType.mascotName()),
            snap.overlayGranted, AppRequirement.OVERLAY),
        Perm(ph(R.drawable.ph_battery_charging), stringResource(R.string.perm_bg), stringResource(R.string.perm_bg_desc),
            snap.batteryOptimizationIgnored, AppRequirement.BATTERY_OPTIMIZATION),
        Perm(ph(R.drawable.ph_folder_simple), stringResource(R.string.perm_files), stringResource(R.string.perm_files_desc),
            snap.storageAccessGranted, AppRequirement.STORAGE),
    )
    val on = perms.count { it.on }
    Section(stringResource(R.string.settings_perm_count, on, perms.size), colors) {
        perms.forEach { p ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !p.on) { runCatching { AppCapabilityCoordinator.openSystemSettings(context, p.req) } }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Icon(p.icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, fontSize = 15.sp, color = colors.textPrimary)
                    Text(p.why, fontSize = 12.5.sp, color = colors.textTertiary)
                }
                if (p.on) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(26.dp).clip(CircleShape).background(Color(0x262E9E62)),
                    ) {
                        Icon(ph(R.drawable.ph_check), contentDescription = stringResource(R.string.common_allowed), tint = site.bhavishya.agent.ui.theme.Chrome.Success, modifier = Modifier.size(16.dp))
                    }
                } else {
                    Text(
                        stringResource(R.string.common_allow),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onAccent,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.accent).padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

// ======================== BUILDING BLOCKS ========================

@Composable
private fun Section(title: String, colors: BhavishyaColors, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.textTertiary, modifier = Modifier.weight(1f))
            if (trailing != null) Text(trailing, fontSize = 12.sp, color = colors.textTertiary)
        }
        Card(colors, content)
    }
}

@Composable
private fun Divider(colors: BhavishyaColors) {
    Box(Modifier.fillMaxWidth().padding(start = 52.dp).height(0.5.dp).background(colors.divider))
}

@Composable
private fun Label(text: String, colors: BhavishyaColors) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.textTertiary, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp))
}

@Composable
private fun NavRow(icon: ImageVector?, title: String, value: String?, colors: BhavishyaColors, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(16.dp))
        }
        Text(title, fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        if (!value.isNullOrEmpty()) {
            Text(value, fontSize = 13.5.sp, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
            Spacer(Modifier.width(4.dp))
        }
        Icon(ph(R.drawable.ph_caret_right), contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(15.dp))
    }
}

/** A row with a second line ("Personality, sounds, habits"). */
@Composable
private fun NavRowSub(icon: ImageVector, title: String, subtitle: String, colors: BhavishyaColors, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = colors.textPrimary)
            Text(subtitle, fontSize = 12.5.sp, color = colors.textTertiary)
        }
        Icon(ph(R.drawable.ph_caret_right), contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun SwitchRow(icon: ImageVector?, title: String, subtitle: String?, checked: Boolean, colors: BhavishyaColors, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = colors.textPrimary)
            if (subtitle != null) Text(subtitle, fontSize = 12.5.sp, color = colors.textTertiary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textTertiary,
                uncheckedTrackColor = colors.surface2,
                uncheckedBorderColor = colors.aiBubbleBorder,
            ),
        )
    }
}

@Composable
private fun SmallPill(label: String, colors: BhavishyaColors, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = colors.textPrimary,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun ChoiceRow(options: List<Pair<String, String>>, selected: String, colors: BhavishyaColors, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        options.forEach { (id, label) ->
            val on = id == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on) colors.textPrimary else colors.surface2)
                    .clickable(enabled = !on) { onPick(id) },
            ) {
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) colors.background else colors.textPrimary)
            }
        }
    }
}

private data class ThemeSwatch(val id: String, val label: String, val bg: Color, val primary: Color, val second: Color)

private val SWATCHES = listOf(
    ThemeSwatch("sunrise_light", "Sunrise", Color(0xFFFFF8F2), Color(0xFFD4502F), Color(0xFFEEE9FF)),
    ThemeSwatch("sage_light", "Sage", Color(0xFFF6F3EC), Color(0xFFB4532F), Color(0xFFE1EBDC)),
    ThemeSwatch("lavender_light", "Lavender", Color(0xFFFBFAFF), Color(0xFF6550DD), Color(0xFFFFF2BF)),
    ThemeSwatch("ember_dark", "Noir", Color(0xFF0B0906), Color(0xFFE2AD5E), Color(0xFF2A2112)),
)

@Composable
private fun ThemePicker(current: String, colors: BhavishyaColors, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        SWATCHES.forEach { sw ->
            val on = sw.id == current
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !on) { onPick(sw.id) }
                    .padding(vertical = 6.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(sw.bg)
                        .border(if (on) 3.dp else 1.dp, if (on) colors.accent else colors.aiBubbleBorder, CircleShape),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(sw.primary))
                        Box(Modifier.size(20.dp).clip(CircleShape).background(sw.second).border(1.dp, sw.bg, CircleShape))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(sw.label, fontSize = 12.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = colors.textPrimary)
            }
        }
    }
}

@Composable
private fun TextDialog(
    title: String,
    initial: String,
    maxLength: Int,
    singleLine: Boolean,
    colors: BhavishyaColors,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    hint: String? = null,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.aiBubble,
        title = { Text(title, color = colors.textPrimary) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(maxLength) },
                singleLine = singleLine,
                minLines = if (singleLine) 1 else 4,
                placeholder = if (hint != null) ({ Text(hint, color = colors.textTertiary) }) else null,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.aiBubbleBorder,
                    cursorColor = colors.accent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.common_save), color = colors.accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
    )
}
