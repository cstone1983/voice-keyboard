# Voice Keyboard: fork notes, decisions and status

App-side plan and status. The server side (speech-to-text, cleanup model, gateway, API key, firewall)
is handled separately; this repo only needs its base URL and an API key, entered in the app.

## Decisions

| Date | Decision | Why |
|---|---|---|
| 2026-11-14 | Fork **Dictate** (Apache-2.0), not FlorisBoard or HeliBoard | Dictate already is a full FlorisBoard keyboard (swipe, suggestions, autocorrect) with OpenAI-compatible transcription + rewording, prompts, hold/toggle, custom words. Apache-2.0 allows this. HeliBoard is GPL-3.0 with no dictation; plain FlorisBoard has no dictation. |
| 2026-11-14 | Keep upstream git history, add `upstream` remote | Upstream fixes can be merged later; changes kept small and marked `Voice Keyboard:` in comments. |
| 2026-11-14 | Look and feel modelled on the keyboard the user uses today (flat keys, tinted function keys, accent enter key, Material You colours, swipe on, no symbol hints) | User's request. No third-party names, logos or artwork are used. |
| 2026-11-14 | Remove Google Play Billing; hide Dictate Cloud | Not distributed through Play; the app talks only to the user's server. Billing is a stub with upstream's API so merges stay small. |
| 2026-11-14 | Encrypt API keys with the Android Keystore (AES-256-GCM) | Upstream stores them as plain text in settings. Keys copied to another device (backup/restore) cannot be decrypted there and must be entered again. |
| 2026-11-14 | arm64-v8a only | One target phone; smaller APK. `-PallAbis=true` restores upstream's set. |
| 2026-11-14 | New application id `io.github.cstone1983.voicekeyboard`, name "Voice Keyboard" | Installs next to Dictate if both are present; no personal data in the id. |
| 2026-11-14 | ~~Build and sign in GitHub Actions; signing key kept as repo secrets~~ (replaced 2026-11-21, below) | Key never in git or chat. |
| 2026-11-14 | ~~Install by sideloading from this repo's releases~~ (replaced 2026-11-21, below) | The cloud build session cannot reach the phone directly. |
| 2026-11-21 | **Release builds move to `cstone1983/app-builder`.** It checks out this repo, runs `tools/fetch-sherpa-onnx.sh` and `tools/bergamot/build-android.sh` on a clean ubuntu-latest, builds `:app:assembleRelease` unsigned (a Gradle init script drops every signingConfig and sets versionCode = 2000000 + builder run, versionName = `<projectVersionName>.<run>`), signs it with one shared release key and publishes pre-releases titled "voice-keyboard <version>" | One builder and one key for all of the user's apps. This repo's workflow is CI only (unit tests + unsigned release build) and publishes nothing. |
| 2026-11-21 | **Installs and updates through Obtainium** from `cstone1983/app-builder` releases titled "voice-keyboard <version>" | Updates arrive on the phone without a computer. Obtainium compares versions numerically, hence plain `projectVersionName` (checked by the build). |

## Releases and installs (since 2026-11-21)

- **Where releases come from:** `cstone1983/app-builder`, pre-releases titled "voice-keyboard <version>",
  version `<projectVersionName>.<builder run>` (e.g. 6.4.0.12), versionCode 2000000 + run.
- **How the phone gets them:** Obtainium, tracking `cstone1983/app-builder`, filtered to release titles
  starting "voice-keyboard". No computer or wireless debugging needed.
- **What this repo must keep true** (the builder relies on it):
  1. `projectVersionName` in `gradle.properties` is plain dotted numbers; the build fails otherwise
     (`app/build.gradle.kts`), and the release build type adds no suffix.
  2. `:app:assembleRelease` builds with no `keystore.properties` (it is then unsigned).
  3. `tools/fetch-sherpa-onnx.sh` and `tools/bergamot/build-android.sh` run on a clean ubuntu-latest; the
     Bergamot script installs its pinned NDK/CMake with the SDK manager when they are missing.
  CI here checks all three on every push.
- **Switching over:** the builder signs with a different key than the old `build-100xxxx` releases
  of this repo (certificate `CN=Voice Keyboard`). Android does not update an app signed with another
  key, so the first app-builder build needs the old app uninstalled once. Before that: sync the profile
  (Voice Keyboard → Sync my profile now), so words, fixes, touch habits and settings come back from the
  server; the server key has to be entered again (scan the server's QR code). The old releases and the
  `SIGNING_*` secrets are left for the user to remove.

## Server setup code (QR)

The server shows a QR code with one line of JSON:

```json
{"v":1,"base_url":"https://<server>/v1/","api_key":"<64 hex chars>"}
```

- Unknown fields are ignored; optional `stt_model` / `chat_model` prefill the model fields.
- Speech-to-text: `base_url + "audio/transcriptions"`; cleanup: `base_url + "chat/completions"`;
  `Authorization: Bearer <api_key>` on every request. `GET <base_url>../health` answers `ok` without a key
  and is used as the connection test.
- The app reads the code by photo (ZXing), from a saved image, or pasted from the clipboard. The key is
  stored encrypted (Keystore) and never logged.
- Models are settings, picked from `GET <base_url>models` or typed (they may change after tuning).

## Chunked dictation (low latency on a CPU-only server)

Upstream's long-form segmented mode already transcribes cut segments while recording, shows them as a
replaceable preview, sends the last 200 characters + custom words as the Whisper prompt, and runs
cleanup once on the joined text. Voice Keyboard changes:

- On by default (`AUTO`).
- New cut rule when Smart Turn is off (`SimpleCutPolicy`): a pause (default 0.5 s) ends a chunk once it
  has at least 3 s; a chunk is cut anyway at 15 s, at the quietest window of the last second. Cuts go into
  the silence, so no word is split. Settings: Dictation → Long-form → sliders.
- One upload at a time, strictly in order (the next chunk waits for the previous one, so its prompt
  already contains the previous text).
- Network loss: a chunk is retried up to 5 times over ~15 s (it waits on disk; later chunks wait in line).
- Timing: Settings → Dictation → Dictation timing (per chunk and stop-to-text, chunked and single), and
  `adb logcat -s VKTiming` (durations only, never text).

Possible server change that would help further (not done, server is managed separately): a streaming
endpoint (WebSocket, OpenAI realtime-style) would remove per-request overhead and let the last chunk start
before stop.

## Learning (Phase 2)

Server API under `<base_url>vk/` (same Bearer key; the server maps key -> person). Code in
`app/.../vk/learning/`.

- Capture (`VkLearning`): after a dictation is inserted in the keyboard, the span is followed by the
  ~30 characters before/after it on each selection change. Ends on Send/Go/Done, field cleared, field
  left, keyboard hidden, or the next dictation. Never in password fields, fields with
  `IME_FLAG_NO_PERSONALIZED_LEARNING`, or excluded apps. Only the span (and 3 words of context per edit)
  leaves the phone.
- Diff (`CorrectionDiff`): word level; skip when nothing changed or >40 % changed; text typed on at
  either end is not a correction. `POST vk/corrections`.
- "Learn my writing style": the final span on Send/clear -> `POST vk/messages` (category from the app).
- Uploads are queued (pref JSON), retried on the next keyboard start, dropped after 7 days.
- Profile: `GET vk/profile?app=` at most hourly per app; `whisper_prompt` goes into Whisper's prompt
  (with the previous-chunk context), `replacements` are applied whole-word before cleanup,
  `cleanup_style` + up to 3 examples + "fix only fillers/grammar/punctuation, keep wording and tone, add
  nothing" are added to the automatic Clean up prompt.
- Who's using the keyboard (household key): `VkIdentity` is the one place that decides it. Picked from
  `GET vk/users` (own-server form and Learning → Switch user), sent as `X-VK-As` on every `vk/` request
  (not on speech-to-text or cleanup). A 400 "select a user" shows the picker. Queued uploads keep the
  person they were captured for; profiles are cached per person and app. To be replaced by a real
  sign-in later.
- Settings → Dictation → Learning: both switches (default off), excluded apps, learned words with
  delete (`DELETE vk/learned/<id>`), Export (`GET vk/export`), Forget everything (`DELETE vk/data`).
  "Signed in as" from `GET vk/me` after saving a server.

## Split keyboard tuned from a typing test (2026-11-14)

Test: three pangram-style sentences, unfolded, two thumbs, autocorrect off. ~18 % characters wrong,
almost all systematic: on each half touches land pulled toward the half's centre (r→e, t→r, a→s, b→n,
p→o), the right thumb about a row low (o→k ×4, h→n ×3), space→"." ×5, stray spaces from taps read as
swipes. Changes:

- `SplitTouchCorrection`: letter touches spread 15 % outward from each half's centre, right half lifted
  30 % of a row; only letters/digits, never across the gap; space/enter/backspace/punctuation unchanged.
  Settings → Dictation → "Split typing correction" + two sliders.
- Halves narrower on a foldable (310 dp portrait, 330 dp landscape).
- Split bottom row: right space bar takes a third of the "." key.
- Swipe typing off while split (setting to turn it back on).
- Space bar shows the short language name ("English").

Next: repeat the test and adjust the two values.

## Cleanup guards (server finding 2026-11-14)

The cleanup model improvises on empty/near-empty input ("text", or 60 s rambles). `VkCleanup`:
- transcription under 3 characters: no cleanup request;
- cleanup requests send `temperature: 0.2` and `max_tokens` ≈ input chars / 2 + 50;
- output rejected (raw text inserted) when empty, "text", containing `<text`, or < 30 % / > 300 % of
  the input length; such a dictation is not used for learning;
- spoken punctuation ("comma", "period" at a sentence end, "full stop", "question mark",
  "exclamation mark", "new line", "new paragraph") converted before cleanup (English).

## Learning from how the user speaks (2026-11-14)

- Dictation record `POST vk/dictations` after every dictation (with "Learn from my corrections"): id,
  app, category, lang, stt_model, raw Whisper text, cleaned (inserted), final (same end point as the
  corrections; "" when the span could not be followed), audio_ms, low_confidence, timings. Queued.
- low_confidence: `response_format=verbose_json` + `timestamp_granularities[]=word` on the own server
  when learning is on; words with probability < 0.6 (empty when the server sends no probabilities).
- "Help it learn my voice" (off): the whole recording (chunks merged) `POST vk/audio?dictation=<id>`
  after the record, Wi-Fi only by default, max 20 MB, kept in `files/vk_clips` until sent (7 days).
  "Delete my voice clips" = `DELETE vk/audio` + local clips.
- Profile `?app=&category=`; cleanup gets "Match this writing style …" + `cleanup_style` and "Do not add
  these words unless spoken: …" from `cleanup_avoid`.
- Learning screen: progress from `vk/stats` (accuracy per day as bars, totals, voice minutes, "Voice
  training: ready / X of 120 minutes"), "avoid" entries deletable, learned styles read-only.

## Speed fix after the learning build (2026-11-14)

Server measured ~9 s stop-to-text (was ~5 s): word timestamps doubled Whisper time on the CPU-only
server, and three style examples in every cleanup prompt made cleanup 2-3x slower. Now: no word
timestamps (`low_confidence: []`), cleanup prompt carries only `cleanup_style` and `cleanup_avoid`;
temperature 0.2 and `max_tokens` (≈ 2× input tokens + 50) confirmed on the wire by a test.

## Cleanup safety net (2026-11-14, cleanup added a sentence from the style notes)

- The automatic Clean up is sent as two messages: system = cleanup instruction + "Style notes (tone
  only - never add, remove or change words because of these): <cleanup_style>" + avoid list + the "be
  precise" prompt; user = only the framed text. No style examples.
- `VkCleanup.rejectReason`: empty / "text" / `<text>`, more words than raw + 2, more sentences than
  raw, a sentence > 60 % new words, shorter than half the raw text → raw text (after learned
  replacements) inserted, logged as `VKCleanup: rejected reason=…`, no corrections for that dictation.
- Trade-off: "more sentences" also rejects a cleanup that only splits an unpunctuated run-on sentence.

## Voice training (2026-11-14)

Settings → Voice Keyboard → Voice and dictation → Voice training (`VkTrainingScreen`, `vk/training/VkTraining`):
- Reading rounds of 10 sentences (generic script: messages, numbers/dates/times, punctuation, home and
  tech; 3 per round built from the user's learned words from `vk/learned`) and free-talk prompts.
- Each recording is transcribed by the user's server (no cleanup) and shown against the script with
  missed words struck through and an accuracy score; free talk is corrected by the user.
- "Send" uploads `POST vk/dictations` (`final` = script or corrected text, `source: "training"`) and the
  audio to `vk/audio` (always for training; Wi-Fi-only setting respected). Progress bar from `vk/stats`
  toward 120 minutes, "ready" when the server says `fine_tune_ready`.

## Server review fixes (2026-11-15)

1. Chunk echo: the continuity text goes LAST in the Whisper prompt (Whisper keeps the end); a chunk whose
   words are > 60 % already at the end of the previous text or in the prompt is dropped
   (`VkChunkGuard`, log `phase=chunkEchoDropped`).
2. Chunk defaults (new v2 keys so installed phones change too): at least 8 s before a pause may cut,
   0.6 s pause, 15 s max.
3. Chunk retries: 3 attempts, only for network/timeout/5xx; 20 s per request (25 s whole call); a lost
   chunk shows a "Part of your dictation could not be transcribed" toast.
4. Learning queue: record and audio are queued in one locked write; audio waits while its record is
   anywhere in the queue, and a 404 is retried later instead of deleting the clip. A voice clip always
   gets its record, even with "Learn from my corrections" off.
5. Timings/audio_ms are attached to the dictation when measured (`VkLearning.attachTimings`), not read
   at send time.
6. Only 400 "select a user", 401/403/408/429 and 5xx are retried; other 4xx are dropped. Training sends
   raw = final when the transcription is empty.
7. Automatic cleanup: 8 s limit (client and coroutine), then the raw text is inserted.
8. No `vk/profile` calls and no learned profile applied when both learning switches are off.
9. Setup QR: `user_id` is the identity (`*` = household key, ask via `vk/users`); `user` is display only.
10. Spoken punctuation: only marks it inserted get a space/capital ("voice.example.com", "e.g.",
    "Node.js" untouched).
11. Learning queue and profile cache moved from the settings datastore (backed up / device transfer) to
    `files/vk_learning` (not in the backup rules); the old settings copies are cleared once. http://
    servers only on the home network (private IPs, .lan/.local/.home.arpa/.internal, bare names);
    cleartext stays enabled in the manifest for those. SecretBox fails closed (key not stored if the
    Keystore fails). `/v1/models` `task: automatic-speech-recognition` marks speech models.

## Suggestions favour the person's most-used words (2026-11-16)

- `ime/nlp/latin/PersonalWordCounts.kt`: counts every finished word (typed, picked from the strip,
  auto-corrected to, dictated) per selected person, in `files/vk_learning/words_<hash>.json` (device only,
  outside backup; the file name is a hash, not the person's id). 30-day half-life; at most ~6000 words.
- Not counted in incognito/private fields or where suggestions are off.
- Ranking: a word used 3+ times earns a strip rank of 196 + 12·ln(uses), 209–250. It is lifted only when
  that beats its dictionary rank, and only for words the dictionary or personal dictionary knows (a slip
  typed often never becomes a suggestion). At most 3 lifted per strip; never auto-committed by this.
- Switch: Voice Keyboard → Typing extras → "Suggest my most-used words first" (on).
  "Forget everything" also clears the person's counts.
- Possible later: a server `GET vk/words` to seed counts from past dictations/messages (server chat).

## Per-person personalization (2026-11-16)

Everything the keyboard learns on the phone now belongs to the selected person, and can follow them
to other devices through their own server. Server contract: `docs/server-personalization.md`.

1. **Per-person files** (`vk/learning/VkPersonFiles.kt`): learned words and word pairs
   (`dictate_learned_words`), the personal dictionary (`floris_user_dictionary`), word counts and touch
   habits each have one file per person (hashed id), filled from that person's server profile. Nobody
   inherits what is on the phone: the old files are used only while nobody is selected, and are added to
   a person only with "Add it to <name>'s profile" on the Learning page (offered once).
   Choosing a person downloads their whole profile at once, settings included, then their spelling hint
   and voice model. An already selected person gets it on the first keyboard start after the update.
2. **Spelling hint for speech-to-text** (`VkVocabularyHint.kt`): up to 20 of the person's own words (learned
   words + personal dictionary, most used first, ≤180 chars) go at the start of the transcription prompt.
   Built in the background when recording starts. Switch: "Spell my names and words".
3. **Next-word predictions from dictation**: dictated text feeds the same learned word pairs as typing
   (`NlpManager.learnWordPairsFromText`, within clauses, numbers break a pair).
4. **Touch habits per key** (`ime/nlp/latin/TouchHabits.kt`): mean landing offset per letter, split and
   normal keyboard apart, from finished words (as typed, or the autocorrected word when the lengths match).
   Used after 12 samples, capped at 0.30/0.22 key widths, last ~60 samples. Rule 2 (6.4.0.67): each
   nearby letter scores ln P(letter | letter before, `LetterOdds.kt` from the English dictionary) minus
   d²/(2·0.30²), d = distance to its learned aim point; the touch moves off the key under it only when
   another letter wins by more than 4 to 1, and never when no nearby letter has learned anything. Taps the
   step moved are not learned from, and an autocorrected word is learned only once the correction stands
   (not when it is taken back with backspace). `tools/taplog/habit_replay.py` replays a tap log against
   the rule. Switch: "Learn my touch habits".
   Rule 3 (after 6.4.0.69, `PrefixLetterOdds.kt`): where the dictionary continues the word typed so far,
   the letter odds are 0.8 × the share of dictionary weight (2^(freq/16)) in words going on with that
   letter plus 0.2 × the rule 2 odds; the first letter, and a word the dictionary does not continue, stay
   on rule 2. Replay of Dec 13 to 20 2026: 406 letters on the wrong key became 338, wrong moves 11 to 12.
5. **Profile sync across devices** (`VkPersonSync.kt`, merge rules in `ProfileMerge.kt`): `GET`/`POST
   vk/personal` at keyboard start (at most every 15 min), right after a person switch, when leaving the
   Voice Keyboard settings page, or with "Sync my profile now". Each device keeps a *base* per person
   (`files/vk_learning/sync_base_<hash>.json`, the profile after its last sync) and merges three ways:
   counts add what each device gained since its base; an entry removed on any device is removed
   everywhere (a missing section removes nothing); a setting changed on this device goes up, otherwise
   the server's comes down (on a person switch the server's always). Uses kept while the sync runs.
   `if_updated_at` + 409 → merge again once (server side optional). 404 = no endpoint (retry after a day).
6. **Own voice model**: `vk/me` `stt_model` is stored per person and used as the transcription model on
   the own server. Switch: "Use my own voice model".

Also: a spoken "comma" next to a comma that is already there no longer gives ",," (`VkCleanup`).

Autocorrect, after 6.4.0.69: Space never swaps in a correction 3 or more letters shorter than the word
typed, or one of 2 letters or fewer for a typed word of 4 or more (`AutoCommitGate.lengthAllows`, applied
in `NlpManager` to every provider); it stays in the strip. "Add apostrophes for you" (Typing settings, on
by default, needs autocorrect): Space writes `im` as I'm and `dont` as don't, for the spellings in
`MissingApostrophes.kt` only, never ill/well/were/its; taken back twice, it stops for that word.

Learning, after 6.4.0.69: a hand fix is learned only when it looks like a slip. A word cut short or
carried on ("telegra" → "telegr"), or two letters gained or lost, is no fix (`EditDiffLearner.classify`);
a dictionary word changed to another is learned only when the new one is at least 20 more common on the
0..255 scale ("ans" → "and" yes, "of" → "if" no), and a key mix-up only between keys within 1.8 key widths
(`FixLearningGate`). A learned word pair predicts a word no dictionary knows only after 4 sightings
(`LatinLanguageProvider.UNKNOWN_PAIR_SIGHTINGS`). On the voice server (learn.py, Dec 20): a dictation rewrite
between ordinary dictionary words, or of a 1 or 2 letter word, needs 4 sightings instead of 2. A nightly
Claude review (voice server `/opt/voice/word-review`, n8n "vk-word-review", 3 AM ET) removes clear typos
from the synced profile and keeps a never-learn list.
"Forget everything" also clears the person's counts, touch habits and sync state on the phone.

## Learning from typing mistakes (2026-11-19)

Per person, in the synced profile (`fixes`, `blocked`, `confusion`), file `files/vk_learning/fixes_<hash>.json`.
Never in incognito or password fields; only words and letter pairs are kept, text windows stay in memory.

1. **Slips fixed inside a word** (`TouchTrace.repairsFor`): a tap backspaced over and replaced by another
   letter teaches touch habits (counts double) and the key mix-up (`TouchHabits.learnRepairs`).
2. **Key mix-ups** (`PersonalFixModel.confusion`): pairs mixed up often get a shorter key distance in the
   string readers (`personalSqDistance`, down to 0.35×), so autocorrect reads them as near slips.
3. **Wrong early letter, even the first** (suggest(), `NEIGHBOUR_*`): for a half-typed word that is a valid
   prefix (2–8 letters), the taps are also read on neighbouring keys (`completionsByTouch`); up to 2 words
   at least 15 more common than the best exact completion lead the strip ("rh" → "the"). Never by Space.
4. **Joined words** (`EditDiffLearner.splitJoined`): "thisbis"/"thisis" → "this is" when both halves are
   words (offered ≥150, applied by Space ≥190 and when no one-letter fix is as common). The space bar is
   a touch-habit key too, so a space hit as a letter is learned.
5. **Fixes by hand, a few words back too** (`EditDiffLearner`, `KeyboardManager.vkNoteEditWindow`): at each
   word end the words around the cursor (±400 chars) are compared with the last word end; a word changed
   to a similar word (distance ≤ 2) is a fix, one split in two a joined-words fix, anything else a change
   of mind. Fixes are offered at once and applied by Space from the second sighting (if the typed word is
   not a word itself).
6. **Corrections taken back** (immediate backspace, or changed back later): blocked for good.
7. **Reshaped keys** ("Reshape keys to my aim", on): letter keys and the space bar are *drawn* nudged
   towards the learned aim point (60 % of it, at most 0.15 key widths). Taken in `FlorisImeService.onWindowShown`
   (`TouchHabits.freezeVisual`), so keys only change when the keyboard opens, never while typing. Drawing
   only; which key a touch belongs to is decided by the touch habits as before.
8. **Touch map** (`VkTouchMap.kt`, on the Learning page): each key of the folded / split layout with a dot
   where taps for it land (once a key has enough taps).
9. Settings → Voice Keyboard → Progress, learned words, privacy → "Fixes learned from your typing" lists
   fixes, blocked corrections and the most mixed-up keys, each removable.

## Review of mistake learning after a day of use (2026-11-20)

From the synced profile: 23 folded / 17 split keys learned, 42 fixes, 45 key mix-ups. Three problems:

1. **Touch habits fed on themselves.** The trace stored the habit-corrected point (clamped to the edge of
   the key the habit picked), so every reroute pushed that key's aim further the same way, and reshaped
   keys added to it (people aim at the drawn key). Many keys sat at the caps; top-row aims low, home-row
   aims high. Fix: the trace records the split-corrected but not habit-corrected point
   (`TextKeyboard.vkTracePoint`); samples are taken relative to where the key is *drawn*; aim points add the
   drawn shift; stricter limits (12 samples, 0.30/0.22 caps, gain 0.06); fresh data (`touch2_` files,
   profile section `touch2`; the old `touch` is dropped). Reshaped keys off by default (`vk__reshape_keys_v2`).
2. **Made-up fixes** ("dr" → "de"): the text window joined the two sides of the cursor with a space, which
   split the word under the cursor. Now joined as is.
3. **Fixes of real words** ("do" → "so") led the strip. A learned fix is now used only when the typed word
   is not a word and every word of the fix is known (dictionary or personal); automatic from 2 sightings and
   3 letters.

## Wi-Fi setup with approval (2026-11-25)

"Find my server on Wi-Fi" (`app/setup/LanPairing.kt`, `LanPairingDialog.kt`): finds the server by mDNS
(`_voicekb._tcp`), lists its people (or "someone new"), asks for access for this person on this device,
and waits while the owner approves or denies in Telegram. Only an approved request hands the app its
own key (one per device, tied to the person), applied like a scanned QR code; until then the app shows
"Waiting for approval" (setup screen and the Voice Keyboard page) and uses and syncs nothing. A waiting
request is kept across screens for up to a day. Server contract: `docs/server-pairing.md`.

## Live QR scanning in the server setup (2026-11-25)

"Scan QR code" opens a full-screen camera view (`app/setup/QrCameraScanner.kt`, CameraX + ZXing, no
Play services) that keeps looking until it sees the setup code. "QR image" (a screenshot or saved
picture) stays. The app now declares CAMERA (asked for when the scanner opens), so the scan-text
trampoline (`ScanCaptureActivity`) asks for it before starting the system camera, as Android requires
for an app that declares it.

## Data review: predictions and corrections (2026-11-25)

From the server (514 dictations, 236 messages, 57 dictation corrections) and the synced profile (2212
counted words, 148 learned words, 4765 word pairs, 143 typing fixes, 53 blocked corrections, 127 key
mix-ups):

1. **Typos learned as words.** Most learned words were slips ("habe" ×9, "nkt", "tbe", "wotk", "wkth",
   "oit"), and 8 of them had been promoted into the personal dictionary, after which autocorrect never
   touched them. Two causes: the near-miss rule only speaks from six letters up, and a backspace right
   after a correction learned the restored typo at double weight (two such and it was promoted).
   Fixes: `TypoHeuristics.likelySlipOf` (one finger-slip — QWERTY neighbour, swap, doubled/extra
   neighbour, missing letter — from a word ≥200) now also counts as a slip in the learning gate; the
   undo is only learned once the restored word is still there at the next word end
   (`KeyboardManager.vkConfirmPendingUndo`); a one-time sweep per person (`forgetLikelySlips`) forgets
   slip-shaped learned words (and their dictionary entries) and words the person has a fix for.
2. **Good corrections blocked.** 53 "never again" blocks, mostly on slips ("ansd"→"and", "nkt"→"not",
   "arpund"→"around"), each from a single backspace. Now blocked only after two confirmed takebacks
   (`PersonalFixModel.noteRejection`); the sweep lifts blocks on slips.
3. **The word list holds typo-shaped words**, so the commonest slips were "known" and never corrected:
   "ans" 175 (fixed by hand 19×), "foe" 182 (10×), "amd" 186, "tne" 144, "csn" 128, "thr" 153, "ca" 228,
   "cam" 204, "yo" 220. A learned fix now overrides a dictionary word when fixed ≥2 times (≥3 for two
   letters), the fix is ≥20 more common, the word is not in the personal dictionary and it was not kept
   far more often than fixed.
4. Key mix-ups are consistent (s>d 24, o>i 15, e>r 14, b>v 11, r>e 10, m>n 9, u>i 9) and feed autocorrect.
   The new touch data (v2, real landing points) shows folded taps landing low on most keys (+0.2–0.4 key
   widths), which the touch habits now use.
5. Server side, done 2026-11-25: corrections only teach when before/after are similar (rewrites are
   kept for stats only); learned vocabulary cleaned down to the genuine names; "avoid" never holds
   everyday words; VAD filter on by default in models-merge; `drop_endings` in `GET vk/profile`. The
   app strips those endings from each chunk and from the whole text (`VkCleanup.dropEndings`), only as
   a sentence or clause of their own at the very end. Was, before the fix: vocabulary and replacements learned from rewrites rather than
   corrections ("Here is"→"Give me", "EventuallyYbe"), which then go into the Whisper prompt; "avoid" made
   of everyday words ("it", "for", "on") sent to the cleanup; Whisper adding a stray last word ("Kama.",
   "Kaaba.") that is deleted by hand every time.

## Changes made (vs. upstream)

- `app/build.gradle.kts`: application id; arm64-only by default; billing dependency removed.
- `AndroidManifest.xml`: `com.android.vending.BILLING` permission removed.
- `dictate/cloud/DictateCloudBilling.kt`: stub, always "billing unavailable".
- `ProviderRegistry.presets`, `ProviderListing.pinnedIds`, setup screen, "What's new" tour, settings
  search: Dictate Cloud removed from what the user sees.
- `dictate/provider/SecretBox.kt` + `ProviderAccounts.Serializer`: keys encrypted at rest;
  `ProviderAccount.toString()` never prints the key.
- Themes `classic_you_day/night` (Material You, default) and `classic_day/night` (fixed colours),
  generated from the FlorisBoard day stylesheet.
- Defaults: swipe typing on, symbol hints off, Classic themes.
- `.github/workflows/build.yml`: CI only since 2026-11-21 — native libraries, unit tests, unsigned
  `:app:assembleRelease`. No signing, no releases (see "Releases and installs"). Upstream's funding,
  issue templates and monthly-maintenance workflow removed.
- `tools/install-latest.sh`: install the newest app-builder release over adb (for a phone without Obtainium).
- Own server first: setup's main card is "Your own server" (`app/setup/OwnServerSetup.kt`: QR scan,
  paste, address + key, health check, model pickers, save); the same form is in Settings → AI providers
  → "Connect your own server" (`DictateOwnServerScreen`). Uses `com.google.zxing:core` (Apache-2.0).

## Status

Phase 1 (MVP keyboard) in progress:

- [x] Fork imported with history, rebranded, attribution in NOTICE/README
- [x] Billing and Dictate Cloud removed from the build and the UI
- [x] API key encryption
- [x] Classic themes and defaults
- [x] CI workflow; signing secrets set; first signed pre-release `build-1000002` (2026-11-14),
      certificate `CN=Voice Keyboard`, SHA-256 `DB:F6:6A:11:...:D9:4F` (superseded 2026-11-21: releases
      now come from cstone1983/app-builder, signed with its shared key)
- [ ] First signed build installed on the phone and checked
- [ ] Settings check against the plan: server URL + key, models, language, hold-to-talk / toggle,
      silence auto-stop, auto-send, cleanup on/off, cleanup presets ("clean up", "formal", "casual",
      "translate") — most exist upstream; fill gaps after testing on the phone
- [ ] Test against the user's server once it is up

Later phases (from the plan): learning from corrections (opt-in, on the user's server), first-run
training session, streaming and voice commands.

## Merging upstream

```bash
git fetch upstream main
git merge upstream/main
```

Conflicts are most likely in the files listed above. Re-run `tools/fetch-sherpa-onnx.sh` and the
Bergamot build if their versions change.

## Settings layout (Dec 2026)
Everything this build adds sits behind one home row, Settings → Voice Keyboard (`VkHubScreen`), in five
groups: Your server, Voice and dictation (with "All dictation settings" opening the Dictate page),
Learning, Typing extras (Fix earlier words, recent-words bar and its color, split typing, touch habits)
and Tap log. Dictate no longer has its own home row; its route is unchanged. Typing keeps only the stock
rows, Autocorrect included. Only where rows show moved: preference keys are unchanged, so no saved value
resets. The hub's rows are hand-added to `SettingsSearchIndex`.
