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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.vk.taplog.TapLog
import org.florisboard.lib.compose.stringRes

private val RecordingColor = Color(0xFFE53935)
private val FullColor = Color(0xFFFF9800)
private val PausedColor = Color(0x99888888)

/**
 * Voice Keyboard: the small dot that says the tap log is recording (red), has stopped because 50 MB is
 * waiting to be sent (orange) or is paused (grey). Nothing shows while it is off or in a text box it
 * never records. With [tappable], a tap pauses it for an hour or resumes it; only in the recent-words
 * bar, where a tap cannot be meant for a key or a suggestion.
 */
@Composable
fun TapLogDot(tappable: Boolean, modifier: Modifier = Modifier) {
    val status by TapLog.status.collectAsState()
    val color = when (status.state) {
        TapLog.State.RECORDING -> RecordingColor
        TapLog.State.FULL -> FullColor
        TapLog.State.PAUSED -> PausedColor
        TapLog.State.OFF, TapLog.State.NOT_HERE -> return
    }
    val description = stringRes(R.string.pref__correction__vk_tap_log__dot__description)
    val tap = if (tappable) {
        Modifier.clickable {
            if (status.state == TapLog.State.PAUSED) TapLog.resume(hereToo = true) else TapLog.pauseForAnHour()
        }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .then(tap)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(color, CircleShape),
        )
    }
}

/** The dot's place at the end of the recent-words bar. */
@Composable
fun TapLogDotInBar() {
    TapLogDot(tappable = true, modifier = Modifier.fillMaxHeight().width(28.dp))
}
