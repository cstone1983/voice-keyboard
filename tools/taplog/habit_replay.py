#!/usr/bin/env python3
"""Replays a person's tap log against the keyboard's touch-habit rules.

Every letter tap whose meaning is known — its letter stayed in the text, or the report found the letter
that was meant when it was fixed — is run again through the split-keyboard fix and then through each
habit rule, with the person's learned aim points. The answer per Fold state (normal keyboard, split
keyboard) is how many taps each rule reads as the letter meant, and how often the habit step moved a
touch onto the right key or away from it.

    habit_replay.py /data/taplog/<user> --learn-db /data/learn.db --user <user> [--json out.json]
    habit_replay.py /data/taplog/<user> --model touch2.json

Rules: "bare" the key under the touch, "split" after the split fix alone, "today" (rule 1: the nearest
learned aim point, ahead by 0.06 key widths²), "v2" (rule 2, TouchHabits.kt: letter odds after the letter
before plus distance, moved only at 4 to 1). The learn database is opened read-only. Standard library only.
"""

import argparse
import json
import math
import os
import sqlite3
import statistics
import sys
from collections import Counter, defaultdict

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import taplog_report as rp  # noqa: E402

LETTERS = "abcdefghijklmnopqrstuvwxyz"
ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")
DEFAULT_ODDS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "touch-habits", "letter_odds.json")

# TouchHabitModel, as in the app.
MIN_SAMPLES = 12
MAX_SHIFT_X = 0.30
MAX_SHIFT_Y = 0.22
NEAR = 1.6
TODAY_MIN_GAIN = 0.06
SPREAD = 0.30
MIN_ODDS = 4.0


def load_model(path=None, learn_db=None, user=None):
    """The person's touch habits: {"n:e": [dx, dy, samples], ...}."""
    if path:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
    else:
        db = sqlite3.connect(f"file:{learn_db}?mode=ro", uri=True)
        row = db.execute("select body from personal where user=?", (user,)).fetchone()
        db.close()
        if not row:
            raise SystemExit(f"no profile for {user}")
        data = json.loads(row[0]).get("touch2") or {}
    if isinstance(data, str):
        data = json.loads(data)
    return {k: v for k, v in data.items() if isinstance(v, list) and len(v) == 3}


def load_odds(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)["ln"]


class Habits:
    def __init__(self, model, odds):
        self.model = model
        self.odds = odds

    def offset(self, c, split):
        e = self.model.get(("s:" if split else "n:") + c)
        if not e or e[2] < MIN_SAMPLES:
            return None
        return (max(-MAX_SHIFT_X, min(MAX_SHIFT_X, e[0])), max(-MAX_SHIFT_Y, min(MAX_SHIFT_Y, e[1])))

    def ln(self, prev, c):
        if c not in LETTERS:
            return None
        pi = LETTERS.index(prev) if prev and prev in LETTERS else 26
        return self.odds[pi][LETTERS.index(c)]

    def aim(self, cen, c, split):
        o = self.offset(c, split) or (0.0, 0.0)
        return cen[c][0] + o[0], cen[c][1] + o[1]

    def today(self, cen, x, y, hit, split, prev):
        """Rule 1: the nearest learned aim point, space bar included."""
        cs = near(cen, x, y)
        if hit not in cs or len(cs) < 2 or not any(self.offset(c, split) for c in cs):
            return hit
        d = {}
        for c in cs:
            ax, ay = self.aim(cen, c, split)
            d[c] = (x - ax) ** 2 + (y - ay) ** 2
        best = min(d, key=d.get)
        return best if best != hit and d[hit] - d[best] > TODAY_MIN_GAIN else hit

    def v2(self, cen, x, y, hit, split, prev):
        """Rule 2, as TouchHabitModel.decide: letters only, letter odds plus distance, 4 to 1."""
        cs = [c for c in near(cen, x, y) if c in LETTERS]
        if hit not in cs or len(cs) < 2 or not any(self.offset(c, split) for c in cs):
            return hit
        score = {}
        for c in cs:
            ax, ay = self.aim(cen, c, split)
            score[c] = self.ln(prev, c) - ((x - ax) ** 2 + (y - ay) ** 2) / (2 * SPREAD * SPREAD)
        alt = max((c for c in cs if c != hit), key=score.get)
        return alt if score[alt] - score[hit] > math.log(MIN_ODDS) else hit


def near(cen, x, y):
    return [c for c, (cx, cy) in cen.items() if abs(cx - x) <= NEAR and abs(cy - y) <= NEAR]


def key_centres(rep, layout):
    """Each letter's centre (and the space bar's) on one keyboard size, from where the log says keys are."""
    pts = defaultdict(list)
    for code, ps in rep.centers.get(layout, {}).items():
        if isinstance(code, int) and code > 0:
            c = chr(code).lower()
            if c in LETTERS or c == " ":
                pts[c].extend(ps)
    cen = {c: (statistics.median(p[0] for p in v), statistics.median(p[1] for p in v)) for c, v in pts.items()}
    # A letter never typed on this size: placed from its row neighbours.
    for row in ROWS:
        known = [(i, c) for i, c in enumerate(row) if c in cen]
        if len(known) < 2:
            continue
        y = statistics.median(cen[c][1] for _, c in known)
        for i, c in enumerate(row):
            if c in cen:
                continue
            (i1, c1), (i2, c2) = sorted(known, key=lambda k: abs(k[0] - i))[:2]
            step = (cen[c2][0] - cen[c1][0]) / (i2 - i1)
            cen[c] = (cen[c1][0] + (i - i1) * step, y)
    return cen


def key_at(cen, x, y):
    """The key under a point: the nearest row, then the nearest key in it (None: off the letters)."""
    rows = [(i, statistics.median(cen[c][1] for c in row if c in cen))
            for i, row in enumerate(ROWS) if any(c in cen for c in row)]
    if " " in cen:
        rows.append((3, cen[" "][1]))
    if not rows:
        return None
    ri = min(rows, key=lambda r: abs(r[1] - y))[0]
    if ri == 3:
        return " "
    row = [c for c in ROWS[ri] if c in cen]
    xs = [cen[c][0] for c in row]
    half = (xs[-1] - xs[0]) / (len(xs) - 1) / 2 if len(xs) > 1 else 0.5
    if x < xs[0] - half or x > xs[-1] + half:
        return None
    return min(row, key=lambda c: abs(cen[c][0] - x))


def split_fix(cen, layout, x, y, spread, lift):
    """SplitTouchCorrection.adjust, in key widths."""
    w, _, kw, _ = layout
    width = w / kw
    top = [cen[c][0] for c in "qwert"]
    right = [cen[c][0] for c in "yuiop"]
    pitch = (top[-1] - top[0]) / 4
    half = top[-1] + pitch / 2
    gap = (right[0] - pitch / 2) - half
    rows_y = [statistics.median(cen[c][1] for c in r) for r in ROWS]
    row_pitch = (rows_y[2] - rows_y[0]) / 2
    left = x < half + gap / 2
    cx = half / 2 if left else width - half / 2
    cy = row_pitch * 3 / 2
    nx = cx + (x - cx) * (1 + spread)
    ny = cy + (y - cy) * (1 + spread)
    if not left:
        ny -= lift * row_pitch
    nx = min(max(nx, 0), half - 1 / kw) if left else min(max(nx, half + gap + 1 / kw), width)
    ny = max(ny, 0)
    k = key_at(cen, nx, ny)
    return (nx, ny) if k and k != " " else (x, y)


def letter_before(sess_lines):
    """For each tap, the letter typed just before it in the same word (None at a word's start)."""
    out = {}
    word = []
    for t in sess_lines:
        if t.get("e") != "tap" or t.get("cancel") or t.get("slid"):
            continue
        out[id(t)] = word[-1] if word else None
        k = t.get("k")
        if isinstance(k, int) and k > 0 and chr(k).lower() in LETTERS:
            word.append(chr(k).lower())
        elif k == rp.DELETE:
            if word:
                word.pop()
        else:
            word = []
    return out


def replay(paths, habits, since_ms=None):
    rep = rp.Report()
    prev = {}
    settings = {}
    for sess in rp.sessions(rp.read_lines(rp.batch_files(paths), since_ms)):
        prev.update(letter_before(sess["lines"]))
        s = sess["field"].get("set") or {}
        for t in sess["lines"]:
            if t.get("e") == "tap":
                settings[id(t)] = s
        rep.add_session(sess)
    rep.finish()
    meant = {id(m["tap"]): m["meant"] for m in rep.misses}
    kept = {id(t) for t in rep.kept_taps}
    centres = {lay: key_centres(rep, lay) for lay in rep.centers if lay is not None}
    res = defaultdict(lambda: defaultdict(Counter))
    for t in sorted(rep.letter_tap_list, key=lambda t: t["t"]):
        lay = t.get("_layout")
        if lay not in centres or "x" not in t:
            continue
        if id(t) in meant:
            label = meant[id(t)]
        elif id(t) in kept:
            label = chr(t["k"]).lower()
        else:
            continue
        cen = centres[lay]
        split = bool(t.get("split"))
        x, y = t["x"], t["y"]
        bare = key_at(cen, x, y)
        sx, sy = x, y
        s = settings.get(id(t), {})
        if split and s.get("splitTouchCorrection", "true") != "false":
            try:
                sx, sy = split_fix(cen, lay, x, y, float(s.get("splitSpread", 15)) / 100,
                                   float(s.get("splitLiftRight", 20)) / 100)
            except (KeyError, ValueError, ZeroDivisionError, statistics.StatisticsError):
                pass
        hit = key_at(cen, sx, sy)
        if hit is None or hit == " ":
            continue
        p = prev.get(id(t))
        picks = {
            "bare": bare,
            "split": hit,
            "today": habits.today(cen, sx, sy, hit, split, p),
            "v2": habits.v2(cen, sx, sy, hit, split, p),
        }
        r = res["split" if split else "normal"]
        for name, pick in picks.items():
            c = r[name]
            c["taps"] += 1
            c["right"] += pick == label
            if name in ("today", "v2") and pick != hit:
                c["moved_right"] += pick == label
                c["moved_wrong"] += hit == label
    return {k: {n: dict(c) for n, c in v.items()} for k, v in res.items()}


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("paths", nargs="+", help="batch files or folders of them")
    src = ap.add_mutually_exclusive_group(required=True)
    src.add_argument("--model", help="the person's touch habits as JSON ({\"n:e\": [dx, dy, samples]})")
    src.add_argument("--learn-db", help="the learning service's database (read-only), with --user")
    ap.add_argument("--user", help="whose profile in --learn-db")
    ap.add_argument("--odds", default=DEFAULT_ODDS, help="letter odds (gen_letter_odds.py --json)")
    ap.add_argument("--since", help="only from this day on (YYYY-MM-DD)")
    ap.add_argument("--json", help="write the result here as well")
    a = ap.parse_args(argv)
    if a.learn_db and not a.user:
        ap.error("--learn-db needs --user")
    since_ms = None
    if a.since:
        import datetime as dt
        since_ms = int(dt.datetime.strptime(a.since, "%Y-%m-%d").timestamp() * 1000)
    habits = Habits(load_model(a.model, a.learn_db, a.user), load_odds(a.odds))
    out = replay(a.paths, habits, since_ms)
    if a.json:
        with open(a.json, "w", encoding="utf-8") as f:
            json.dump(out, f, indent=1)
    for state, rules in sorted(out.items()):
        print(f"{state} keyboard:")
        for name in ("bare", "split", "today", "v2"):
            c = rules.get(name, {})
            line = f"  {name:6} {c.get('right', 0)}/{c.get('taps', 0)} right"
            if name in ("today", "v2"):
                line += f", moved {c.get('moved_right', 0)} right and {c.get('moved_wrong', 0)} wrong"
            print(line)


if __name__ == "__main__":
    main()
