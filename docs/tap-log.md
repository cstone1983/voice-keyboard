# Tap log

"Record my taps" (Settings > Voice Keyboard > Tap log) writes down every touch on the keyboard and every change
to the text, so mistypes can be traced from the text that was sent back to the taps that typed it, even
when the fix came several words later. It is on by default (and was switched on once for installs
from before that); turning it off sticks.

## Where it goes

- On the phone: `files/vk_taplog/`, gzipped JSON Lines batches named `<start ms>-<seq>.jsonl.gz`. Not in
  Android backups, not in profile sync.
- A batch is cut every 2 minutes or 48K characters, when a field is left, when the IME action (Send, Go)
  runs and after 2 idle minutes, and is sent at once over any network to the person's own server:
  `POST <server>/v1/vk/taplog?name=<file>` with the gzip as the body. The server answers
  `{"ok":true,"bytes":N,"sha256":"<hex>"}`; the phone deletes the batch only when both match its file.
- Nothing is sent while the server lacks the endpoint (404): batches wait on the phone. At 50 MB waiting,
  recording stops (orange dot) until uploads bring it under 45 MB. Nothing is ever thrown away by the phone.
- The server keeps the batches until the person deletes them (`DELETE /v1/vk/taplog`, or forget-everything).

## Never recorded

Nothing at all, not even taps, in: password fields (text and number), number, phone and date fields,
fields that ask for no personalized learning, incognito, apps on the excluded list, fields with no app
name, raw editors (terminals), and the keyboard's own fields (emoji search, translate bar). Checked when
the field opens and again before every line. Also nothing while paused (1 hour) or switched off.

## Lines

Every line is one JSON object with `e` (kind) and `t` (Unix ms). Booleans appear only when true.
Positions in the text are absolute character offsets in the field. Tap positions are in key widths
from the keyboard's top left corner.

| `e` | What | Fields |
|---|---|---|
| `field` | A field opened | `v` format (1), `app`, `fid`, `it` input type, `io` IME options, `act` action, `ver` app version, `re` restarted, `sw`/`sh` screen dp, `ori`, `dpi`, `set` typing settings (`habitRule` = version of the touch-habit rule: 2 from 6.4.0.67, 3 (word typed so far) from the first build after 6.4.0.69) |
| `kb` | Keyboard size changed | `w`, `h` px, `kw` key width px, `split` |
| `tap` | One touch, down to up (`t` is the down time) | `id`, `dur` ms, `x`,`y` landing, `ux`,`uy` lift, `k` key chosen, `raw` key under the touch itself when different, `sk` key after the split-keyboard fix alone when different from `raw`, `ha` the letter the touch-habit step weighed against the key under the touch and `hm` how much likelier it scored, as a natural log (the step moves the touch to `ha` only above ln 4 ≈ 1.39), `kx`,`ky` chosen key's center, `out` code sent (absent: nothing), `dt` ms since the previous down, `multi` other fingers down, `sh` shift (1 manual, 2 auto, 3 caps lock), `split`, `moved` slid onto another key, `slid` swipe, `lp` long press, `pick` popup entry, `cancel` |
| `ed` | One change to the text | `at`, `del` removed, `ins` inserted, `s`/`en` selection after, `by` cause, `tap` tap id, `k` key code, `x` reported by the editor rather than made by the keyboard's own bookkeeping |
| `cur` | Cursor or selection moved, text unchanged | `s`, `en`, `by`, `x` |
| `sync` | The text window, when a change could not be read as one edit | `at` offset, `text`, `s`, `en` |
| `gap` | The text is unknown until the next `sync` | |
| `snap` | The field's text | `why` (`start`, `action:N` before Send/Go, `hide`, `leave`, `switch`, `restart`, `idle`, `pause`, `cleared` = the app emptied the field, `part` then true), `at`, `cur` cursor in `text`, `text`, `cut` |
| `bar` | The suggestion bar changed (from the first build after 6.4.0.70) | `w` the word being typed ("" between words, where the bar predicts the next one), `c` the words offered in bar order (at most 5), `ac` index of the one Space would take (absent: none), `clip` clipboard entries shown beside them (their text is never written). Written only when the bar differs from the last one written in the field |
| `mark` | Something with no tap | `what` (`dict` = a dictation was inserted), `n` |
| `end` | The field ended | `why` |

Causes (`by`): `key` (a key, with the `tap` behind it when it was a touch), `ac` autocorrect on space,
`pick` a suggestion tapped, `glide` glide typing, `lb` look-back fixing an earlier word, `pb` a changed
word put back from the recent-words bar, `dict` dictation. Key codes are the keyboard's own: letters are
their Unicode value, 32 space, 10 enter, -7 backspace, -8 delete word.

## Reading it

`tools/taplog/taplog_report.py` turns a person's batches into a report: misses per key and which key was
meant, how far off the taps landed, timing, autocorrect and look-back changes and how often they were
undone, by app and by day. `tools/taplog/taplog_store.py` is the server side.
