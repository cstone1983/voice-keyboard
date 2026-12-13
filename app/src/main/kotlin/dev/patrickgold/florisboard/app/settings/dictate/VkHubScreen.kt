/*
 * Copyright (C) 2026 Voice Keyboard contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.app.settings.dictate

import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.app.settings.search.settingsSearchAnchor
import dev.patrickgold.florisboard.app.setup.OwnServerEditHandoff
import dev.patrickgold.florisboard.ime.smartbar.RecentWordsColors
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.vk.learning.VkLearning
import dev.patrickgold.florisboard.vk.taplog.TapLog
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.DialogSliderPreference
import dev.patrickgold.jetpref.datastore.ui.ListPreference
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceGroup
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import dev.patrickgold.jetpref.datastore.ui.listPrefEntries
import dev.patrickgold.jetpref.material.ui.JetPrefAlertDialog
import org.florisboard.lib.compose.stringRes
import java.util.Date

/**
 * Voice Keyboard: the one place for everything this build adds on top of FlorisBoard and Dictate — the
 * user's own AI server, voice and dictation, learning, typing extras and the tap log. The stock settings
 * (Typing, Keyboard, Theme, …) keep only the stock rows; Autocorrect itself stays in Typing.
 *
 * Only where rows are shown lives here: every row writes the same preference it always did, so moving a
 * row between pages never changes or resets a saved value.
 */
@Composable
fun VkHubScreen() = FlorisScreen {
    title = stringRes(R.string.vk_hub__title)
    previewFieldVisible = true
    iconSpaceReserved = true

    val prefs by FlorisPreferenceStore

    content {
        val navController = LocalNavController.current
        val providerId by prefs.dictate.transcriptionProviderId.collectAsState()
        val accounts by prefs.dictate.providerAccounts.collectAsState()
        val signedIn by prefs.dictate.vkSignedInUser.collectAsState()
        val personalModel by prefs.dictate.vkPersonalSttModel.collectAsState()
        val autoCorrectOn by prefs.suggestion.autoCorrect.collectAsState()
        val suggestionsOn by prefs.suggestion.enabled.collectAsState()
        val context = LocalContext.current
        val syncScope = rememberCoroutineScope()
        var syncing by remember { mutableStateOf(false) }
        val lastSync by dev.patrickgold.florisboard.vk.learning.VkPersonSync.status.collectAsState()
        // Leaving this page sends any setting changed here to the person's other devices.
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { dev.patrickgold.florisboard.vk.learning.VkPersonSync.syncSoon(context.applicationContext) }
        }
        val active = accounts[providerId]?.takeIf { it.isCustom }

        PreferenceGroup(title = stringRes(R.string.vk_hub__group_server)) {
            Preference(
                icon = Icons.Default.Dns,
                modifier = Modifier.settingsSearchAnchor("vk_hub__server_connect"),
                title = stringRes(if (active != null) R.string.vk_hub__server else R.string.vk_hub__server_connect),
                summary = if (dev.patrickgold.florisboard.app.setup.LanPairing.loadPending(context) != null) {
                    "Waiting for approval of the Wi-Fi setup (check Telegram). Not used or synced until then."
                } else if (active != null) {
                    listOfNotNull(
                        signedIn.takeIf { it.isNotBlank() }?.let { "Signed in as ${VkLearning.displayName(it)}" },
                        active.customBaseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/'),
                        active.transcriptionModel.takeIf { it.isNotBlank() }?.substringAfterLast('/'),
                        active.chatModel.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                } else {
                    "Scan the server's QR code or enter its address and key"
                },
                onClick = {
                    OwnServerEditHandoff.editId = active?.providerId
                    navController.navigate(Routes.Settings.DictateOwnServer)
                },
            )
            Preference(
                modifier = Modifier.settingsSearchAnchor("vk_hub__sync_now"),
                title = stringRes(R.string.vk_hub__sync_now),
                summary = when {
                    syncing -> "Syncing…"
                    lastSync.isNotBlank() -> lastSync
                    else -> "Brings your profile down and sends this phone's changes up"
                },
                enabledIf = { prefs.dictate.vkProfileSync isEqualTo true },
                onClick = {
                    syncing = true
                    syncScope.launch {
                        dev.patrickgold.florisboard.vk.learning.VkPersonSync.syncNow(context.applicationContext)
                        syncing = false
                    }
                },
            )
            Preference(
                modifier = Modifier.settingsSearchAnchor("vk_hub__providers"),
                title = stringRes(R.string.vk_hub__providers),
                summary = "Other servers and cloud providers",
                onClick = { navController.navigate(Routes.Settings.DictateProviders) },
            )
        }

        PreferenceGroup(title = stringRes(R.string.vk_hub__group_voice)) {
            Preference(
                icon = Icons.Default.RecordVoiceOver,
                modifier = Modifier.settingsSearchAnchor("vk_hub__voice_training"),
                title = stringRes(R.string.vk_hub__voice_training),
                summary = "Read sentences aloud so your server learns your voice (counts toward 120 minutes)",
                onClick = { navController.navigate(Routes.Settings.VkTraining) },
            )
            SwitchPreference(
                prefs.dictate.vkHoldTextUntilDone,
                icon = Icons.Default.Mic,
                modifier = Modifier.settingsSearchAnchor("vk_hub__hold_text"),
                title = stringRes(R.string.vk_hub__hold_text),
                summary = "Keep dictated text out of the field until transcription and cleanup are done",
            )
            SwitchPreference(
                prefs.dictate.vkVocabularyHint,
                modifier = Modifier.settingsSearchAnchor("vk_hub__vocabulary"),
                title = stringRes(R.string.vk_hub__vocabulary),
                summary = "Sends your most-used names and terms with each dictation so they are spelled your way",
            )
            Preference(
                icon = Icons.Default.Timer,
                modifier = Modifier.settingsSearchAnchor("vk_hub__timing"),
                title = stringRes(R.string.vk_hub__timing),
                summary = "Per-chunk transcription time and time from stop to final text",
                onClick = { navController.navigate(Routes.Settings.DictateTiming) },
            )
            Preference(
                modifier = Modifier.settingsSearchAnchor("vk_hub__all_dictation"),
                title = stringRes(R.string.vk_hub__all_dictation),
                summary = "Languages, recording and chunked dictation, output, rewording, history, floating button, watch",
                onClick = { navController.navigate(Routes.Settings.Dictate) },
            )
        }

        PreferenceGroup(title = stringRes(R.string.vk_hub__group_learning)) {
            SwitchPreference(
                prefs.dictate.vkLearnCorrections,
                icon = Icons.Default.School,
                modifier = Modifier.settingsSearchAnchor("vk_hub__learn_corrections"),
                title = stringRes(R.string.vk_hub__learn_corrections),
                summary = "Words you fix after dictating are learned on your server",
            )
            SwitchPreference(
                prefs.dictate.vkLearnStyle,
                modifier = Modifier.settingsSearchAnchor("vk_hub__learn_style"),
                title = stringRes(R.string.vk_hub__learn_style),
                summary = "Sent messages are kept on your server so cleanup matches how you write",
            )
            SwitchPreference(
                prefs.dictate.vkLearnVoice,
                modifier = Modifier.settingsSearchAnchor("vk_hub__learn_voice"),
                title = stringRes(R.string.vk_hub__learn_voice),
                summary = "Dictation audio is kept on your server (up to a year) to train recognition on your voice",
            )
            SwitchPreference(
                prefs.dictate.vkProfileSync,
                modifier = Modifier.settingsSearchAnchor("vk_hub__profile_sync"),
                title = stringRes(R.string.vk_hub__profile_sync),
                summary = "Your words, touch habits and typing settings follow you to any phone or tablet",
            )
            SwitchPreference(
                prefs.dictate.vkUsePersonalModel,
                modifier = Modifier.settingsSearchAnchor("vk_hub__personal_model"),
                title = stringRes(R.string.vk_hub__personal_model),
                summary = personalModel.substringAfter('|', "").takeIf { it.isNotBlank() }
                    ?.let { "Ready: $it" } ?: "Used once your server has trained one for you",
            )
            Preference(
                modifier = Modifier.settingsSearchAnchor("vk_hub__progress"),
                title = stringRes(R.string.vk_hub__progress),
                summary = "Accuracy over time, voice minutes, who is using the keyboard, excluded apps, forget everything",
                onClick = { navController.navigate(Routes.Settings.VkLearning) },
            )
        }

        PreferenceGroup(title = stringRes(R.string.vk_hub__group_typing)) {
            // Autocorrect itself is a stock setting and stays in Typing; the look-back rows below only
            // work with it on, so they say so here instead of being greyed out without a reason.
            val needsAutocorrect = stringRes(R.string.vk_hub__needs_autocorrect)
            val autoCorrectActive = suggestionsOn && autoCorrectOn
            SwitchPreference(
                prefs.dictate.vkPersonalWordRanking,
                icon = Icons.Default.Spellcheck,
                modifier = Modifier.settingsSearchAnchor("vk_hub__word_ranking"),
                title = stringRes(R.string.vk_hub__word_ranking),
                summary = "Counts the words you type and dictate, on this phone, for each person",
            )
            SwitchPreference(
                prefs.correction.vkLookBack,
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_look_back__label"),
                title = stringRes(R.string.pref__correction__vk_look_back__label),
                summary = if (autoCorrectActive) {
                    stringRes(R.string.pref__correction__vk_look_back__summary)
                } else {
                    needsAutocorrect
                },
                enabledIf = {
                    prefs.suggestion.enabled isEqualTo true &&
                        prefs.suggestion.autoCorrect isEqualTo true
                },
            )
            SwitchPreference(
                prefs.correction.vkRecentWordsBar,
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_recent_words_bar__label"),
                title = stringRes(R.string.pref__correction__vk_recent_words_bar__label),
                summary = stringRes(R.string.pref__correction__vk_recent_words_bar__summary),
                enabledIf = { prefs.correction.vkLookBack isEqualTo true },
            )
            ListPreference(
                prefs.correction.vkChangedWordColor,
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_changed_word_color__label"),
                title = stringRes(R.string.pref__correction__vk_changed_word_color__label),
                entries = listPrefEntries {
                    RecentWordsColors.swatches.forEachIndexed { index, swatch ->
                        entry(key = index, label = stringRes(swatch.name))
                    }
                },
                enabledIf = {
                    prefs.correction.vkLookBack isEqualTo true &&
                        prefs.correction.vkRecentWordsBar isEqualTo true
                },
            )
            SwitchPreference(
                prefs.keyboard.vkSplitTouchCorrection,
                icon = Icons.Default.ViewColumn,
                modifier = Modifier.settingsSearchAnchor("vk_hub__split_correction"),
                title = stringRes(R.string.vk_hub__split_correction),
                summary = "On the split keyboard, count a touch where your thumb was aiming",
            )
            DialogSliderPreference(
                prefs.keyboard.vkSplitTouchSpreadPercent,
                modifier = Modifier.settingsSearchAnchor("vk_hub__split_reach"),
                title = stringRes(R.string.vk_hub__split_reach),
                valueLabel = { "$it %" },
                min = 0,
                max = 40,
                stepIncrement = 5,
                enabledIf = { prefs.keyboard.vkSplitTouchCorrection isEqualTo true },
            )
            DialogSliderPreference(
                prefs.keyboard.vkSplitTouchLiftRightPercent,
                modifier = Modifier.settingsSearchAnchor("vk_hub__split_lift"),
                title = stringRes(R.string.vk_hub__split_lift),
                valueLabel = { "$it %" },
                min = 0,
                max = 60,
                stepIncrement = 5,
                enabledIf = { prefs.keyboard.vkSplitTouchCorrection isEqualTo true },
            )
            SwitchPreference(
                prefs.keyboard.vkTouchHabits,
                modifier = Modifier.settingsSearchAnchor("vk_hub__touch_habits"),
                title = stringRes(R.string.vk_hub__touch_habits),
                summary = "Learns where your thumbs land on each key and reads touches the way you aim",
            )
            SwitchPreference(
                prefs.keyboard.vkReshapeKeys,
                modifier = Modifier.settingsSearchAnchor("vk_hub__reshape_keys"),
                title = stringRes(R.string.vk_hub__reshape_keys),
                summary = "Keys are drawn shifted towards where you tap. Updates when the keyboard opens, never while typing",
                enabledIf = { prefs.keyboard.vkTouchHabits isEqualTo true },
            )
            SwitchPreference(
                prefs.keyboard.vkGlideWhenSplit,
                modifier = Modifier.settingsSearchAnchor("vk_hub__glide_split"),
                title = stringRes(R.string.vk_hub__glide_split),
                summary = "Off by default: quick taps were read as swipes",
            )
            Preference(
                title = stringRes(R.string.vk_hub__all_typing),
                summary = "Autocorrect, suggestions, spelling and the rest of the stock typing settings",
                onClick = { navController.navigate(Routes.Settings.Typing) },
            )
        }

        // Tap log: exact taps and text changes, sent to the user's own server to study why words come
        // out wrong. On by default; see vk/taplog/TapLog.kt and docs/tap-log.md.
        PreferenceGroup(title = stringRes(R.string.pref__correction__vk_tap_log__title)) {
            val tapLogOn by prefs.correction.vkTapLog.collectAsState()
            val pausedUntil by prefs.correction.vkTapLogPausedUntil.collectAsState()
            val tapLogStatus by TapLog.status.collectAsState()
            var showDeleteDialog by remember { mutableStateOf(false) }
            LaunchedEffect(tapLogOn, pausedUntil) { TapLog.publishState() }
            SwitchPreference(
                prefs.correction.vkTapLog,
                icon = Icons.Default.TouchApp,
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_tap_log__label"),
                title = stringRes(R.string.pref__correction__vk_tap_log__label),
                summary = stringRes(R.string.pref__correction__vk_tap_log__summary),
            )
            val paused = pausedUntil > System.currentTimeMillis()
            val stateLine = when {
                !tapLogOn -> stringRes(R.string.pref__correction__vk_tap_log__status__off)
                paused -> stringRes(
                    R.string.pref__correction__vk_tap_log__status__paused,
                    "time" to DateFormat.getTimeFormat(context).format(Date(pausedUntil)),
                )
                tapLogStatus.state == TapLog.State.FULL ->
                    stringRes(R.string.pref__correction__vk_tap_log__status__full)
                tapLogStatus.state == TapLog.State.NOT_HERE ->
                    stringRes(R.string.pref__correction__vk_tap_log__status__not_here)
                else -> stringRes(R.string.pref__correction__vk_tap_log__status__recording)
            }
            val waitingLine = if (tapLogStatus.pendingBytes > 0) {
                stringRes(
                    R.string.pref__correction__vk_tap_log__status__waiting,
                    "size" to Formatter.formatShortFileSize(context, tapLogStatus.pendingBytes),
                )
            } else {
                stringRes(R.string.pref__correction__vk_tap_log__status__nothing_waiting)
            }
            val lastLine = tapLogStatus.lastUploadMs.takeIf { it > 0 }?.let { ms ->
                stringRes(
                    R.string.pref__correction__vk_tap_log__status__last_upload,
                    "when" to DateUtils.getRelativeTimeSpanString(ms).toString(),
                )
            }
            val errorLine = tapLogStatus.lastError?.let { err ->
                stringRes(R.string.pref__correction__vk_tap_log__status__error, "why" to err)
            }
            Preference(
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_tap_log__status__label"),
                title = stringRes(R.string.pref__correction__vk_tap_log__status__label),
                summary = listOfNotNull(stateLine, waitingLine, lastLine, errorLine).joinToString("\n"),
                visibleIf = { prefs.correction.vkTapLog isEqualTo true },
            )
            Preference(
                title = stringRes(
                    if (paused) R.string.pref__correction__vk_tap_log__resume__label
                    else R.string.pref__correction__vk_tap_log__pause__label
                ),
                visibleIf = { prefs.correction.vkTapLog isEqualTo true },
                onClick = { if (paused) TapLog.resume() else TapLog.pauseForAnHour() },
            )
            Preference(
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_tap_log__send__label"),
                title = stringRes(R.string.pref__correction__vk_tap_log__send__label),
                visibleIf = { prefs.correction.vkTapLog isEqualTo true },
                onClick = { TapLog.sendNow() },
            )
            Preference(
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_tap_log__delete__label"),
                title = stringRes(R.string.pref__correction__vk_tap_log__delete__label),
                summary = stringRes(R.string.pref__correction__vk_tap_log__delete__summary),
                enabledIf = { tapLogStatus.pendingFiles > 0 },
                onClick = { showDeleteDialog = true },
            )
            if (showDeleteDialog) {
                JetPrefAlertDialog(
                    title = stringRes(R.string.pref__correction__vk_tap_log__delete__label),
                    confirmLabel = stringRes(R.string.action__delete),
                    onConfirm = {
                        showDeleteDialog = false
                        TapLog.deleteLocal()
                    },
                    dismissLabel = stringRes(R.string.action__cancel),
                    onDismiss = { showDeleteDialog = false },
                ) {
                    Text(stringRes(R.string.pref__correction__vk_tap_log__delete__confirm))
                }
            }
        }
    }
}
