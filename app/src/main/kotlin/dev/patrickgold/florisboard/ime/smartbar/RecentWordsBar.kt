/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.ime.smartbar

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.keyboard.LookBackController
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.delay
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery

/**
 * Voice Keyboard: the colors a word look-back autocorrect changed can be shown in, in the order the
 * settings offer them. Stored as the index, so a theme change never leaves an unreadable stored value.
 */
object RecentWordsColors {
    data class Swatch(val color: Color, @StringRes val name: Int)

    val swatches = listOf(
        Swatch(Color(0xFFFFB300), R.string.vk__changed_word_color__amber),
        Swatch(Color(0xFF42A5F5), R.string.vk__changed_word_color__blue),
        Swatch(Color(0xFF66BB6A), R.string.vk__changed_word_color__green),
        Swatch(Color(0xFFEC407A), R.string.vk__changed_word_color__pink),
        Swatch(Color(0xFFFF7043), R.string.vk__changed_word_color__orange),
        Swatch(Color(0xFFAB47BC), R.string.vk__changed_word_color__purple),
    )

    fun of(index: Int): Swatch = swatches[index.coerceIn(0, swatches.lastIndex)]
}

/** The bar's height: well under the strip's, it only has to hold one line of small text. */
val RecentWordsBarHeight: Dp
    @Composable get() = FlorisImeSizing.smartbarHeight * 0.6f

private val RecentWordsFontSize = 12.sp

/**
 * Whether the recent-words bar is on screen. One function for the bar and for
 * [FlorisImeSizing.panelUiHeight], so a panel opened over the keyboard reserves exactly its height.
 * While on, the bar keeps its height even when empty, so the keyboard never jumps as words come and go.
 */
@Composable
fun recentWordsBarVisible(): Boolean {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val smartbarEnabled by prefs.smartbar.enabled.collectAsState()
    val barEnabled by prefs.correction.vkRecentWordsBar.collectAsState()
    val lookBackEnabled by prefs.correction.vkLookBack.collectAsState()
    if (!smartbarEnabled || !barEnabled || !lookBackEnabled) return false
    val editorInstance by context.editorInstance()
    val editorInfo by editorInstance.activeInfoFlow.collectAsState()
    return when (editorInfo.inputAttributes.variation) {
        InputAttributes.Variation.PASSWORD,
        InputAttributes.Variation.VISIBLE_PASSWORD,
        InputAttributes.Variation.WEB_PASSWORD,
        -> false
        else -> true
    }
}

/**
 * The thin row above the suggestion strip: the last few words, newest on the right, in the strip's own
 * text color, dimmed. A word the keyboard changed stands in the chosen color, and a tap on it puts back
 * what was typed.
 */
@Composable
fun RecentWordsBar() {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val allWords by keyboardManager.lookBack.recent.collectAsState()
    // The words clear a few seconds after the last keystroke, so a sent message does not linger. The row
    // keeps its height, so the keyboard does not jump.
    val lastActivity by keyboardManager.lookBack.lastActivity.collectAsState()
    var expired by remember {
        mutableStateOf(System.currentTimeMillis() - lastActivity >= LookBackController.BAR_TIMEOUT_MS)
    }
    LaunchedEffect(allWords, lastActivity) {
        val left = lastActivity + LookBackController.BAR_TIMEOUT_MS - System.currentTimeMillis()
        expired = left <= 0
        if (left > 0) {
            delay(left)
            expired = true
        }
    }
    val words = if (expired) emptyList() else allWords
    val colorIndex by prefs.correction.vkChangedWordColor.collectAsState()
    val changedColor = RecentWordsColors.of(colorIndex).color
    val plainColor = rememberSnyggThemeQuery(FlorisImeUi.SmartbarCandidateWordText.elementName)
        .foreground(default = Color.Gray)
        .copy(alpha = 0.6f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(RecentWordsBarHeight)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Row(modifier = Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState(), reverseScrolling = true),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (word in words) {
                    val tap = if (word.changed) {
                        Modifier.clickable {
                            dev.patrickgold.florisboard.vk.taplog.TapLog.withCause("pb") {
                                keyboardManager.lookBack.putBack(word.id)
                            }
                        }
                    } else {
                        Modifier
                    }
                    Box(
                        modifier = tap.fillMaxHeight().padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = word.text,
                            color = if (word.changed) changedColor else plainColor,
                            fontSize = RecentWordsFontSize,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // Voice Keyboard tap log: the recording dot, after the newest word.
            TapLogDotInBar()
        }
    }
}
