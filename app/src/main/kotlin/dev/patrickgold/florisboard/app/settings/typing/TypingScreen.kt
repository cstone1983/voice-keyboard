/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.app.settings.typing

import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.settings.search.settingsSearchAnchor
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.app.enumDisplayEntriesOf
import dev.patrickgold.florisboard.ime.keyboard.DoubleSpaceAction
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.nlp.SpellingLanguageMode
import dev.patrickgold.florisboard.ime.nlp.latin.AutoCorrectStrength
import dev.patrickgold.florisboard.ime.smartbar.RecentWordsColors
import dev.patrickgold.florisboard.lib.compose.FlorisHyperlinkText
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.vk.taplog.TapLog
import dev.patrickgold.jetpref.material.ui.JetPrefAlertDialog
import java.util.Date
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.ExperimentalJetPrefDatastoreUi
import dev.patrickgold.jetpref.datastore.ui.ListPreference
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceGroup
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import dev.patrickgold.jetpref.datastore.ui.listPrefEntries
import org.florisboard.lib.android.AndroidVersion
import org.florisboard.lib.compose.stringRes

@OptIn(ExperimentalJetPrefDatastoreUi::class)
@Composable
fun TypingScreen() = FlorisScreen {
    title = stringRes(R.string.settings__typing__title)
    previewFieldVisible = true

    val navController = LocalNavController.current

    content {
        // First on this screen rather than last (issue #375): the personal dictionary and the words the
        // keyboard picks up are what make it yours, and they were at the bottom of the longest settings
        // page in the app — reported as "too hidden under Typing".
        PreferenceGroup(title = stringRes(R.string.settings__dictionary__title)) {
            Preference(
                icon = Icons.AutoMirrored.Filled.LibraryBooks,
                modifier = Modifier.settingsSearchAnchor("settings__dictionary__title"),
                title = stringRes(R.string.settings__dictionary__title),
                onClick = { navController.navigate(Routes.Settings.Dictionary) },
            )
        }

        PreferenceGroup(title = stringRes(R.string.pref__suggestion__title)) {
            SwitchPreference(
                prefs.suggestion.enabled,
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__enabled__label"),
                title = stringRes(R.string.pref__suggestion__enabled__label),
                summary = stringRes(R.string.pref__suggestion__enabled__summary),
            )
            SwitchPreference(
                prefs.suggestion.autoCorrect,
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__auto_correct__label"),
                title = stringRes(R.string.pref__suggestion__auto_correct__label),
                summary = stringRes(R.string.pref__suggestion__auto_correct__summary),
                enabledIf = { prefs.suggestion.enabled isEqualTo true },
            )
            ListPreference(
                prefs.correction.autoCorrectStrength,
                modifier = Modifier.settingsSearchAnchor("pref__correction__auto_correct_strength__label"),
                title = stringRes(R.string.pref__correction__auto_correct_strength__label),
                entries = enumDisplayEntriesOf(AutoCorrectStrength::class),
                // Sits with autocorrect rather than in the Correction group below, because it changes
                // nothing else — and it is greyed out when autocorrect is off, where it genuinely does
                // nothing (issue #297: a disabled child preference must actually stop applying).
                enabledIf = {
                    prefs.suggestion.enabled isEqualTo true &&
                        prefs.suggestion.autoCorrect isEqualTo true
                },
            )
            SwitchPreference(
                prefs.correction.vkLookBack,
                modifier = Modifier.settingsSearchAnchor("pref__correction__vk_look_back__label"),
                title = stringRes(R.string.pref__correction__vk_look_back__label),
                summary = stringRes(R.string.pref__correction__vk_look_back__summary),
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
                prefs.suggestion.multilingualTyping,
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__multilingual_typing__label"),
                title = stringRes(R.string.pref__suggestion__multilingual_typing__label),
                summary = stringRes(R.string.pref__suggestion__multilingual_typing__summary),
                enabledIf = { prefs.suggestion.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.suggestion.nextWordPrediction,
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__next_word_prediction__label"),
                title = stringRes(R.string.pref__suggestion__next_word_prediction__label),
                summary = stringRes(R.string.pref__suggestion__next_word_prediction__summary),
                enabledIf = { prefs.suggestion.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.suggestion.ignoreAppSuggestionBlock,
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__ignore_app_suggestion_block__label"),
                title = stringRes(R.string.pref__suggestion__ignore_app_suggestion_block__label),
                summary = stringRes(R.string.pref__suggestion__ignore_app_suggestion_block__summary),
                enabledIf = { prefs.suggestion.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.suggestion.mathSuggestions,
                icon = Icons.Default.Calculate,
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__math_suggestions__label"),
                title = stringRes(R.string.pref__suggestion__math_suggestions__label),
                summary = stringRes(R.string.pref__suggestion__math_suggestions__summary),
            )
            SwitchPreference(
                prefs.suggestion.api30InlineSuggestionsEnabled,
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__api30_inline_suggestions_enabled__label"),
                title = stringRes(R.string.pref__suggestion__api30_inline_suggestions_enabled__label),
                summary = stringRes(R.string.pref__suggestion__api30_inline_suggestions_enabled__summary),
                visibleIf = { AndroidVersion.ATLEAST_API30_R },
            )
            ListPreference(
                prefs.suggestion.incognitoMode,
                icon = ImageVector.vectorResource(id = R.drawable.ic_incognito),
                modifier = Modifier.settingsSearchAnchor("pref__suggestion__incognito_mode__label"),
                title = stringRes(R.string.pref__suggestion__incognito_mode__label),
                entries = enumDisplayEntriesOf(IncognitoMode::class),
            )
        }

        PreferenceGroup(title = stringRes(R.string.pref__correction__title)) {
            SwitchPreference(
                prefs.correction.autoCapitalization,
                modifier = Modifier.settingsSearchAnchor("pref__correction__auto_capitalization__label"),
                title = stringRes(R.string.pref__correction__auto_capitalization__label),
                summary = stringRes(R.string.pref__correction__auto_capitalization__summary),
            )
            val isAutoSpacePunctuationEnabled by prefs.correction.autoSpacePunctuation.collectAsState()
            SwitchPreference(
                prefs.correction.autoSpacePunctuation,
                icon = Icons.Default.SpaceBar,
                modifier = Modifier.settingsSearchAnchor("pref__correction__auto_space_punctuation__label"),
                title = stringRes(R.string.pref__correction__auto_space_punctuation__label),
                summary = stringRes(R.string.pref__correction__auto_space_punctuation__summary),
            )
            if (isAutoSpacePunctuationEnabled) {
                Card(modifier = Modifier.padding(8.dp)) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Text(
                            text = """
                                Auto-space after punctuation is an experimental feature which may break or behave
                                unexpectedly. If you want, please give feedback about it in below linked feedback
                                thread. This helps a lot in improving this feature. Thanks!
                            """.trimIndent().replace('\n', ' '),
                        )
                        FlorisHyperlinkText(
                            text = "Feedback thread (GitHub)",
                            url = "https://github.com/florisboard/florisboard/discussions/1935",
                        )
                    }
                }
            }
            // The other half of auto-space (issue #329), and its own switch on purpose: auto-space adds
            // a character, this one takes one the user already typed away.
            SwitchPreference(
                prefs.correction.tightenPunctuationSpacing,
                icon = Icons.Default.FormatClear,
                modifier = Modifier.settingsSearchAnchor("pref__correction__tighten_punctuation_spacing__label"),
                title = stringRes(R.string.pref__correction__tighten_punctuation_spacing__label),
                summary = stringRes(R.string.pref__correction__tighten_punctuation_spacing__summary),
            )
            SwitchPreference(
                prefs.correction.rememberCapsLockState,
                modifier = Modifier.settingsSearchAnchor("pref__correction__remember_caps_lock_state__label"),
                title = stringRes(R.string.pref__correction__remember_caps_lock_state__label),
                summary = stringRes(R.string.pref__correction__remember_caps_lock_state__summary),
            )
            // Switch and choice in one row, the way the hinted number row and the feedback modes do it:
            // whether the shortcut runs and what it writes are one question, and splitting them left a
            // second row standing around saying nothing whenever the first was off (issue #333).
            ListPreference(
                listPref = prefs.correction.doubleSpaceAction,
                switchPref = prefs.correction.doubleSpacePeriod,
                modifier = Modifier.settingsSearchAnchor("pref__correction__double_space_period__label"),
                title = stringRes(R.string.pref__correction__double_space_period__label),
                summarySwitchDisabled = stringRes(R.string.state__disabled),
                entries = enumDisplayEntriesOf(DoubleSpaceAction::class),
            )
        }

        // Voice Keyboard tap log: exact taps and text changes, sent to the user's own server to study
        // why words come out wrong. Off by default; see vk/taplog/TapLog.kt and docs/tap-log.md.
        PreferenceGroup(title = stringRes(R.string.pref__correction__vk_tap_log__title)) {
            val tapLogOn by prefs.correction.vkTapLog.collectAsState()
            val pausedUntil by prefs.correction.vkTapLogPausedUntil.collectAsState()
            val tapLogStatus by TapLog.status.collectAsState()
            var showDeleteDialog by remember { mutableStateOf(false) }
            LaunchedEffect(tapLogOn, pausedUntil) { TapLog.publishState() }
            val context = LocalContext.current
            SwitchPreference(
                prefs.correction.vkTapLog,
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

        PreferenceGroup(title = stringRes(R.string.pref__spelling__title)) {
            val florisSpellCheckerEnabled = remember { mutableStateOf(false) }
            SpellCheckerServiceSelector(florisSpellCheckerEnabled)
            ListPreference(
                prefs.spelling.languageMode,
                icon = Icons.Default.Language,
                modifier = Modifier.settingsSearchAnchor("pref__spelling__language_mode__label"),
                title = stringRes(R.string.pref__spelling__language_mode__label),
                entries = enumDisplayEntriesOf(SpellingLanguageMode::class),
                enabledIf = { florisSpellCheckerEnabled.value },
            )
            SwitchPreference(
                prefs.spelling.useContacts,
                icon = Icons.Default.Contacts,
                modifier = Modifier.settingsSearchAnchor("pref__spelling__use_contacts__label"),
                title = stringRes(R.string.pref__spelling__use_contacts__label),
                summary = stringRes(R.string.pref__spelling__use_contacts__summary),
                enabledIf = { florisSpellCheckerEnabled.value },
                visibleIf = { false }, // For now
            )
            SwitchPreference(
                prefs.spelling.useUdmEntries,
                icon = Icons.AutoMirrored.Filled.LibraryBooks,
                modifier = Modifier.settingsSearchAnchor("pref__spelling__use_udm_entries__label"),
                title = stringRes(R.string.pref__spelling__use_udm_entries__label),
                summary = stringRes(R.string.pref__spelling__use_udm_entries__summary),
                enabledIf = { florisSpellCheckerEnabled.value },
                visibleIf = { false }, // For now
            )
        }

    }
}
