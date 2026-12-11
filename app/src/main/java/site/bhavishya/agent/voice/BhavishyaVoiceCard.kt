// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.chat.ThemeManager
import site.bhavishya.agent.ui.momo.MomoType
import site.bhavishya.agent.ui.theme.Chrome
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.utils.XLog
import java.util.Locale

@Composable
internal fun BhavishyaVoiceCard() {
    val colors = with(ThemeManager) { getColors().toComposeColors() }
    val base = if (colors.isDark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = colors.accent, onPrimary = colors.onAccent,
        surface = colors.aiBubble, onSurface = colors.textPrimary,
        onSurfaceVariant = colors.textSecondary, outline = colors.divider,
        secondaryContainer = colors.surface2, onSecondaryContainer = colors.textPrimary,
        error = Chrome.Danger,
    )
    val type = Typography()
    MaterialTheme(colorScheme = scheme, typography = type.copy(
        bodyLarge = type.bodyLarge.copy(fontFamily = MomoType.Body, fontSize = 15.sp, letterSpacing = 0.sp),
        bodySmall = type.bodySmall.copy(fontFamily = MomoType.Body, fontSize = 12.5.sp, lineHeight = 17.sp, letterSpacing = 0.sp),
        labelLarge = type.labelLarge.copy(fontFamily = MomoType.Body, fontSize = 15.sp, letterSpacing = 0.sp),
        labelMedium = type.labelMedium.copy(fontFamily = MomoType.Body, fontSize = 13.sp, letterSpacing = 0.sp),
    )) {
        VoiceCarousel()
    }
}

@Composable
private fun VoiceCarousel() {
    var active by remember { mutableStateOf(ChirpTts.selected()) }
    var voices by remember { mutableStateOf<List<ChirpTts.Voice>>(emptyList()) }
    var language by rememberSaveable { mutableStateOf(active?.languageCode.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var previewing by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var previewGeneration by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val uiLocale = LocalConfiguration.current.locales[0]
    val audioManager = LocalContext.current.getSystemService(AudioManager::class.java)
    val loadFailure = stringResource(R.string.bv_load_failed)
    val emptyCatalog = stringResource(R.string.bv_empty)
    val previewFailure = stringResource(R.string.bv_preview_failed)
    val saveFailure = stringResource(R.string.bv_save_failed)
    val mutedMessage = stringResource(R.string.bv_media_muted)

    fun cancelPreview() {
        if (previewJob?.isActive == true) XLog.i("BhavishyaVoice", "preview cancelled; discard pending audio")
        previewJob?.cancel()
        previewJob = null
        previewing = false
        playing = false
        previewGeneration?.let(VoiceTts::cancelPreview)
        previewGeneration = null
    }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) cancelPreview()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            cancelPreview()
        }
    }

    fun load() {
        if (loading) return
        loading = true
        error = null
        XLog.i("BhavishyaVoice", "catalog: loading")
        scope.launch {
            try {
                voices = withContext(Dispatchers.IO) { ChirpTts.voices() }
                val languages = voices.flatMap { it.languageCodes }.distinct().sorted()
                if (language !in languages) {
                    language = languages.firstOrNull { it == uiLocale.toLanguageTag() }
                        ?: languages.firstOrNull { it == "en-IN" }
                        ?: languages.firstOrNull().orEmpty()
                }
                if (languages.isEmpty()) error = emptyCatalog
                XLog.i("BhavishyaVoice", "catalog: loaded=${voices.size}, locale=$language")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                XLog.e("BhavishyaVoice", "catalog failed", e)
                error = "$loadFailure ${e.message ?: e.javaClass.simpleName}"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { load() }
    val available = remember(voices, language) {
        voices.filter { language in it.languageCodes }.sortedBy { it.name }
    }

    Surface(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.bv_subtitle), Modifier.padding(horizontal = Chrome.Gutter, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
            active?.let {
                Text(stringResource(R.string.bv_current, it.name.substringAfterLast("Chirp3-HD-"), it.languageCode),
                    Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center)
            }
            if (loading) {
                CircularProgressIndicator(Modifier.padding(24.dp).size(28.dp))
            } else if (available.isNotEmpty()) {
                val languages = remember(voices) { voices.flatMap { it.languageCodes }.distinct().sorted() }
                val languageList = rememberLazyListState()
                LaunchedEffect(languages, language) {
                    languageList.scrollToItem(languages.indexOf(language).coerceAtLeast(0))
                }
                LazyRow(state = languageList, contentPadding = PaddingValues(horizontal = Chrome.Gutter),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(languages, key = { it }) { tag ->
                        FilterChip(selected = language == tag, onClick = {
                            if (language != tag) {
                                cancelPreview()
                                error = null
                                language = tag
                                XLog.i("BhavishyaVoice", "browse language=$tag; saved voice unchanged")
                            }
                        }, shape = CircleShape, border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ), label = { Text(Locale.forLanguageTag(tag).getDisplayName(uiLocale)) })
                    }
                }
                key(language) {
                    val initial = available.indexOfFirst { it.name == active?.name }.coerceAtLeast(0)
                    val pager = rememberPagerState(initialPage = initial) { available.size }
                    val voice = available[pager.currentPage]
                    val name = voice.name.substringAfterLast("Chirp3-HD-")
                    val isActive = active?.name == voice.name && active?.languageCode == language
                    LaunchedEffect(pager.currentPage, pager.isScrollInProgress) {
                        cancelPreview()
                        XLog.d("BhavishyaVoice", "browse voice=${voice.name}; saved voice unchanged")
                    }
                    HorizontalPager(state = pager, contentPadding = PaddingValues(horizontal = 32.dp),
                        pageSpacing = 12.dp, modifier = Modifier.fillMaxWidth()) { index ->
                        val character = available[index].name.substringAfterLast("Chirp3-HD-")
                        val hue = Math.floorMod(character.hashCode(), 360).toFloat()
                        Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.clearAndSetSemantics {}.size(112.dp).background(Brush.radialGradient(listOf(
                                Color.hsv(hue, 0.16f, 1f), Color.hsv(hue, 0.60f, 0.78f)
                            )), CircleShape), contentAlignment = Alignment.Center) {
                                Text(character.take(1), color = Color(0xFF171321), fontSize = 40.sp, fontWeight = FontWeight.Medium)
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(character, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = Chrome.Gutter), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(enabled = pager.currentPage > 0 && !pager.isScrollInProgress, onClick = {
                            scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
                        }) { PhIcon(R.drawable.ph_arrow_left, tint = LocalContentColor.current, description = stringResource(R.string.bv_previous)) }
                        Text("${pager.currentPage + 1} / ${available.size}", style = MaterialTheme.typography.labelMedium)
                        IconButton(enabled = pager.currentPage < available.lastIndex && !pager.isScrollInProgress, onClick = {
                            scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                        }) { PhIcon(R.drawable.ph_arrow_right, tint = LocalContentColor.current, description = stringResource(R.string.bv_next)) }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !previewing && !pager.isScrollInProgress, onClick = {
                            if (previewing) return@FilledTonalButton
                            val volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            val muted = audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
                            XLog.i("BhavishyaVoice", "preview media check: volume=$volume, muted=$muted")
                            if (volume == 0 || muted) {
                                error = mutedMessage
                                return@FilledTonalButton
                            }
                            val generation = try { VoiceTts.interruptSpeech() } catch (e: Exception) {
                                XLog.e("BhavishyaVoice", "preview reservation rejected", e)
                                error = "$previewFailure ${e.message ?: e.javaClass.simpleName}"
                                return@FilledTonalButton
                            }
                            previewing = true
                            error = null
                            previewGeneration = generation
                            val selection = ChirpTts.Selection(voice.name, language)
                            XLog.i("BhavishyaVoice", "preview: ${selection.name}, locale=${selection.languageCode}")
                            previewJob = scope.launch {
                                try {
                                    val locale = Locale.forLanguageTag(selection.languageCode)
                                    val sample = when (locale.language) {
                                        "hi" -> "नमस्ते! मैं भविष्य हूँ।"
                                        "en" -> "Hello! I'm Bhavishya. This is my voice."
                                        else -> "${locale.getDisplayLanguage(locale)}. $name."
                                    }
                                    playing = true
                                    VoiceTts.playPreview(sample, generation, chirp = selection)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    coroutineContext.ensureActive()
                                    XLog.e("BhavishyaVoice", "preview failed for ${selection.name}", e)
                                    error = "$previewFailure ${e.message ?: e.javaClass.simpleName}"
                                } finally {
                                    if (previewGeneration == generation) {
                                        previewing = false
                                        playing = false
                                        previewGeneration = null
                                        previewJob = null
                                    }
                                }
                            }
                        }) { Text(stringResource(when {
                            playing -> R.string.bv_playing
                            previewing -> R.string.bv_loading
                            else -> R.string.bv_preview
                        })) }
                        Button(modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !isActive && !pager.isScrollInProgress, onClick = {
                            cancelPreview()
                            try {
                                VoiceTts.selectChirp(voice, language)
                                active = ChirpTts.selected()
                                error = null
                                XLog.i("BhavishyaVoice", "selected: ${voice.name}, locale=$language")
                            } catch (e: Exception) {
                                XLog.e("BhavishyaVoice", "selection failed", e)
                                error = "$saveFailure ${e.message ?: e.javaClass.simpleName}"
                            }
                        }) { Text(stringResource(if (isActive) R.string.bv_selected else R.string.bv_use)) }
                    }
                    Text(stringResource(R.string.bv_usage), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.bv_audio_output), Modifier.padding(horizontal = Chrome.Gutter),
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (previewing) {
                        TextButton(onClick = {
                            XLog.i("BhavishyaVoice", "stop preview requested")
                            cancelPreview()
                        }) { Text(stringResource(R.string.bv_stop)) }
                    }
                }
            }
            error?.let {
                Text(it, Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            if (!loading && available.isEmpty()) {
                OutlinedButton(onClick = { load() }) { Text(stringResource(R.string.bv_retry)) }
            }
            if (active != null) {
                TextButton(onClick = {
                    cancelPreview()
                    try {
                        VoiceTts.clearChirp()
                        active = null
                        error = null
                        XLog.i("BhavishyaVoice", "cleared direct Chirp voice; using saved BYOK or Android voice")
                    } catch (e: Exception) {
                        XLog.e("BhavishyaVoice", "clear failed", e)
                        error = "$saveFailure ${e.message ?: e.javaClass.simpleName}"
                    }
                }) { Text(stringResource(R.string.bv_other_instead)) }
            }
        }
    }
}
