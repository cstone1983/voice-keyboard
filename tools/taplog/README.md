# Tap log tools

- `taplog_store.py`: the server side. Wire it into the learning service (`learn.py`) so the phone's
  uploads are kept, one folder per person under `/data/taplog/`:
  - `POST vk/taplog?name=<file>`: `store_batch(ROOT, user, name, body)`; answer its dict as JSON (200),
    or 400 on `BadBatch`. The phone deletes its copy only when `bytes` and `sha256` match.
  - `GET vk/taplog`: `status(ROOT, user)`.
  - `DELETE vk/taplog`, and the forget-everything route: `delete_all(ROOT, user)`.
  Nothing is deleted automatically.
- `taplog_report.py`: the analysis. `python3 taplog_report.py /data/taplog/<user> --out report.html`
  (`--json`, `--since YYYY-MM-DD`). Standard library only.
- `habit_replay.py`: replays the log against the touch-habit rules (today's nearest aim point and rule 2,
  letter odds plus distance) with the person's learned aim points, per Fold state.
  `python3 habit_replay.py /data/taplog/<user> --learn-db /data/learn.db --user <user>` (read-only) or
  `--model touch2.json`. Letter odds come from `tools/touch-habits/letter_odds.json`
  (`gen_letter_odds.py --json`, which also writes the app's `LetterOdds.kt`).
- `test_taplog.py`: `python3 -m unittest tools/taplog/test_taplog.py`.

The line format is in `docs/tap-log.md`.
