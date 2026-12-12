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
- `test_taplog.py`: `python3 -m unittest tools/taplog/test_taplog.py`.

The line format is in `docs/tap-log.md`.
