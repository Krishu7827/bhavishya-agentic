// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.momo

import androidx.compose.ui.platform.LocalContext
import site.bhavishya.agent.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import site.bhavishya.agent.ui.chat.BhavishyaColors
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog

/**
 * First meeting with Momo (shown once, before the existing permission checklist — whose order and
 * behaviour are unchanged). Picks the language and lets the user rename the mascot.
 */
object MomoIntroPrefs {
    private const val KEY_DONE = "MOMO_INTRO_DONE"
    const val KEY_LANG = "APP_LANG" // "hinglish" | "hi" | "en"

    fun isDone(): Boolean = runCatching { KVUtils.getString(KEY_DONE, "") == "1" }.getOrDefault(true)

    fun finish(name: String, lang: String) {
        KVUtils.putString("MOMO_NAME", name.trim().take(20).ifBlank { "Momo" })
        KVUtils.putString(KEY_LANG, lang)
        KVUtils.putString(KEY_DONE, "1")
        XLog.i("MomoIntro", "done: name=${name.trim()}, lang=$lang")
    }
}

// Each language names itself, so the chips read the same whichever is picked.
private data class LangChoice(val id: String, val label: String)

private val LANGS = listOf(LangChoice("hinglish", "Hinglish"), LangChoice("hi", "हिंदी"), LangChoice("en", "English"))

@Composable
fun MomoIntro(colors: BhavishyaColors, onDone: (lang: String) -> Unit) {
    var lang by remember { mutableStateOf("hinglish") }
    var name by remember { mutableStateOf("Momo") }
    // The screen speaks the language being picked, as soon as it's tapped.
    val base = LocalContext.current
    val words = remember(lang) { MomoLocale.contextFor(base, lang) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.headerTop, colors.background)))
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Momo(mood = MomoMood.Waving, size = 170.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            words.getString(R.string.intro_hello, name.trim().ifBlank { "Momo" }),
            fontFamily = MomoType.Display,
            fontWeight = FontWeight.Bold,
            fontSize = 30.sp,
            lineHeight = 34.sp,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            words.getString(R.string.intro_body),
            fontFamily = MomoType.Body,
            fontSize = 16.sp,
            lineHeight = 23.sp,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        Text(
            words.getString(R.string.intro_lang),
            fontFamily = MomoType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = colors.textSecondary,
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            LANGS.forEach { choice ->
                val on = choice.id == lang
                Surface(
                    onClick = { lang = choice.id },
                    shape = RoundedCornerShape(50),
                    color = if (on) colors.textPrimary else colors.aiBubble,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .then(if (on) Modifier else Modifier.border(1.dp, colors.aiBubbleBorder, RoundedCornerShape(50))),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
                        Text(
                            choice.label,
                            fontFamily = MomoType.Body,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = if (on) colors.background else colors.textPrimary,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(20) },
            label = { Text(words.getString(R.string.intro_name), fontFamily = MomoType.Body) },
            singleLine = true,
            textStyle = TextStyle(fontFamily = MomoType.Body, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.aiBubbleBorder,
                focusedLabelColor = colors.accent,
                unfocusedLabelColor = colors.textSecondary,
                cursorColor = colors.accent,
                focusedContainerColor = colors.aiBubble,
                unfocusedContainerColor = colors.aiBubble,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(28.dp))
        Surface(
            onClick = {
                MomoIntroPrefs.finish(name, lang)
                onDone(lang)
            },
            shape = RoundedCornerShape(50),
            color = colors.accent,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 14.dp)) {
                Text(
                    words.getString(R.string.intro_start),
                    fontFamily = MomoType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = colors.onAccent,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            words.getString(R.string.intro_perm_note),
            fontFamily = MomoType.Body,
            fontSize = 13.sp,
            color = colors.textTertiary,
            textAlign = TextAlign.Center,
        )
    }
}
