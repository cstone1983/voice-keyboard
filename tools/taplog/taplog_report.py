#!/usr/bin/env python3
"""Voice Keyboard tap log report.

Reads a person's tap log batches (gzipped JSON Lines, see docs/tap-log.md) and works out where typing
goes wrong: which key was meant when another was hit, how far off those taps landed, how fast and with
how many fingers, and what autocorrect and look-back changed and how often that was undone. A fix counts
wherever it happened in the text, not only on the word just typed: every character keeps the tap that
typed it until it is deleted or replaced, however much later.

    taplog_report.py /data/taplog/<user> --out report.html [--json summary.json] [--since 2026-12-01]

Only the standard library is used, so it runs on the voice server as it is.
"""

import argparse
import datetime as dt
import difflib
import glob
import gzip
import html
import json
import os
import statistics
import sys
from collections import Counter, defaultdict

DELETE = -7
DELETE_WORD = -8
FIX_GAP_MS = 15000
MAX_FIX_CHARS = 14


# --- Reading ---------------------------------------------------------------------------------------

def batch_files(paths):
    out = []
    for p in paths:
        if os.path.isdir(p):
            out.extend(glob.glob(os.path.join(p, "*.jsonl.gz")))
        else:
            out.append(p)
    return sorted(set(out), key=lambda f: os.path.basename(f))


def read_lines(files, since_ms=None):
    for f in files:
        try:
            with gzip.open(f, "rt", encoding="utf-8", errors="surrogatepass") as fh:
                for raw in fh:
                    raw = raw.strip()
                    if not raw:
                        continue
                    try:
                        obj = json.loads(raw)
                    except ValueError:
                        continue
                    if since_ms and obj.get("t", 0) < since_ms:
                        continue
                    yield obj
        except (OSError, EOFError):
            print(f"skipped unreadable batch {f}", file=sys.stderr)


def sessions(lines):
    """Groups lines into fields: a `field` line opens one, `end` or the next `field` closes it."""
    cur = None
    layout = None
    for obj in lines:
        e = obj.get("e")
        if e == "field":
            if cur:
                yield cur
            cur = {"field": obj, "lines": []}
            continue
        if cur is None:
            continue
        if e == "kb":
            layout = (obj.get("w"), obj.get("h"), obj.get("kw"), bool(obj.get("split")))
        if e == "tap":
            obj["_layout"] = layout
        cur["lines"].append(obj)
        if e == "end":
            yield cur
            cur = None
    if cur:
        yield cur


# --- Text in UTF-16 units, as the phone counts positions --------------------------------------------

def u16(s):
    b = s.encode("utf-16-le", "surrogatepass")
    return [b[i:i + 2].decode("utf-16-le", "surrogatepass") for i in range(0, len(b), 2)]


def from_u16(units):
    return "".join(units).encode("utf-16-le", "surrogatepass").decode("utf-16-le", "replace")


class Doc:
    """The part of the field seen so far; each character remembers what put it there."""

    def __init__(self):
        self.base = None
        self.chars = []  # [unit, prov]; prov: ("tap", id) | ("ac"|"lb"|"pick"|..., event index) | None

    def sync(self, at, text):
        self.base = at
        self.chars = [[c, None] for c in u16(text)]

    def gap(self):
        self.base = None
        self.chars = []

    def edit(self, at, removed, inserted, prov):
        """Applies one edit; returns the removed [unit, prov] pairs, or None if it does not line up."""
        if self.base is None:
            return None
        rel = at - self.base
        rem = u16(removed)
        if rel < 0 or rel > len(self.chars) or rel + len(rem) > len(self.chars):
            return None
        if [c for c, _ in self.chars[rel:rel + len(rem)]] != rem:
            return None
        gone = self.chars[rel:rel + len(rem)]
        self.chars[rel:rel + len(rem)] = [[c, prov] for c in u16(inserted)]
        return gone

    def text(self):
        return from_u16([c for c, _ in self.chars])


# --- Analysis ---------------------------------------------------------------------------------------

def day_of(ms):
    return dt.datetime.fromtimestamp(ms / 1000).strftime("%Y-%m-%d")


def is_letter(code):
    return isinstance(code, int) and code > 32 and chr(code).isalnum()


class Report:
    def __init__(self):
        self.taps = 0
        self.letter_taps = 0
        self.fields = 0
        self.sent = 0
        self.unaligned = 0
        self.edits = 0
        self.misses = []        # dicts: hit, meant, tap, app, day, how
        self.extra = []         # taps deleted with nothing typed in their place
        self.events = []        # autocorrect / look-back / picks that replaced letters
        self.swaps = Counter()  # (meant, typed) two letters typed in the wrong order
        self.app_taps = Counter()
        self.day_taps = Counter()
        self.centers = defaultdict(lambda: defaultdict(list))  # layout -> code -> [(kx, ky)]
        self.key_offsets = defaultdict(list)   # code -> [(dx, dy)] for kept letter taps
        self.letter_tap_list = []
        self.kept_taps = []     # letter taps whose character stayed in the text (habit_replay.py)

    # -- one field --
    def add_session(self, sess):
        field = sess["field"]
        app = field.get("app", "?")
        self.fields += 1
        lines = sess["lines"]
        taps = {}
        for obj in lines:
            if obj.get("e") == "tap":
                taps[obj.get("id")] = obj
                if obj.get("cancel") or obj.get("slid"):
                    continue
                self.taps += 1
                self.app_taps[app] += 1
                self.day_taps[day_of(obj["t"])] += 1
                k = obj.get("k")
                lay = obj.get("_layout")
                if "kx" in obj and k is not None:
                    self.centers[lay][k].append((obj["kx"], obj["ky"]))
                if is_letter(k):
                    self.letter_taps += 1
                    self.letter_tap_list.append(obj)
            elif obj.get("e") == "snap" and (str(obj.get("why", "")).startswith("action") or obj.get("why") == "cleared"):
                self.sent += 1

        doc = Doc()
        fix = None
        kept_letters = {}  # tap id -> True while its character is still in the text

        def close_fix():
            nonlocal fix
            if fix is not None:
                self._settle_fix(fix, taps, app)
            fix = None

        for obj in lines:
            e = obj.get("e")
            if e == "sync":
                close_fix()
                doc.sync(obj.get("at", 0), obj.get("text", ""))
                continue
            if e in ("gap",):
                close_fix()
                doc.gap()
                continue
            if e == "cur":
                close_fix()
                continue
            if e != "ed":
                continue
            self.edits += 1
            at, rem, ins = obj.get("at", 0), obj.get("del", ""), obj.get("ins", "")
            by, k, tap_id, t = obj.get("by"), obj.get("k"), obj.get("tap"), obj.get("t", 0)
            if fix is not None and t - fix["t"] > FIX_GAP_MS:
                close_fix()

            if by == "key" and k in (DELETE, DELETE_WORD) and rem and not ins:
                gone = doc.edit(at, rem, ins, None)
                if gone is None:
                    self.unaligned += 1
                    close_fix()
                    continue
                for _, prov in gone:
                    if prov and prov[0] == "tap":
                        kept_letters.pop(prov[1], None)
                if fix is not None and not fix["ins"] and at + len(gone) == fix["pos"]:
                    fix["rem"] = gone + fix["rem"]
                    fix["pos"] = at
                elif fix is not None and fix["ins"] and at + len(gone) == fix["pos"] + len(fix["ins"]) \
                        and len(gone) <= len(fix["ins"]):
                    del fix["ins"][len(fix["ins"]) - len(gone):]
                else:
                    close_fix()
                    fix = {"pos": at, "rem": list(gone), "ins": [], "t": t}
                fix["t"] = t
                continue

            if by == "key" and k in (DELETE, DELETE_WORD) and rem and ins:
                # Backspace right after autocorrect puts back what was typed: that correction was wrong.
                close_fix()
                gone = doc.edit(at, rem, ins, None)
                if gone is None:
                    self.unaligned += 1
                self._mark_undone(rem, ins, at)
                continue

            if by == "key" and ins and not rem:
                prov = ("tap", tap_id) if tap_id is not None else None
                gone = doc.edit(at, rem, ins, prov)
                if gone is None:
                    self.unaligned += 1
                    close_fix()
                    continue
                if tap_id is not None and is_letter(k):
                    kept_letters[tap_id] = True
                if fix is not None and not ins.strip():
                    # A space or Enter ends the retyping: the fix is what came before it.
                    close_fix()
                elif fix is not None and at == fix["pos"] + len(fix["ins"]):
                    fix["ins"].extend([[c, prov] for c in u16(ins)])
                    fix["t"] = t
                else:
                    close_fix()
                continue

            close_fix()
            if by in ("ac", "lb", "pick", "glide") and rem and ins:
                idx = len(self.events)
                gone = doc.edit(at, rem, ins, (by, idx))
                if gone is None:
                    self.unaligned += 1
                    continue
                for _, prov in gone:
                    if prov and prov[0] == "tap":
                        kept_letters.pop(prov[1], None)
                self.events.append({
                    "by": by, "del": rem, "ins": ins, "at": at, "t": t, "app": app,
                    "gone": gone, "taps": taps, "undone": False,
                })
                continue
            if by == "pb":
                gone = doc.edit(at, rem, ins, ("pb", None))
                if gone is None:
                    self.unaligned += 1
                self._mark_undone(rem, ins, at)
                continue
            gone = doc.edit(at, rem, ins, None)
            if gone is None:
                self.unaligned += 1
            else:
                for _, prov in gone:
                    if prov and prov[0] == "tap":
                        kept_letters.pop(prov[1], None)
        close_fix()

        # Where the finger landed on keys whose letter stayed in the text.
        for tid in kept_letters:
            tp = taps.get(tid)
            if tp and "x" in tp and "kx" in tp:
                self.kept_taps.append(tp)
                self.key_offsets[tp.get("k")].append((tp["x"] - tp["kx"], tp["y"] - tp["ky"]))

    def _mark_undone(self, rem, ins, at):
        r = rem.strip()
        for ev in reversed(self.events[-50:]):
            if ev["undone"]:
                continue
            if ev["ins"].strip() == r and ev["del"].strip() == ins.strip():
                ev["undone"] = True
                return
        for ev in reversed(self.events[-50:]):
            if not ev["undone"] and ev["ins"].strip() == r:
                ev["undone"] = True
                return

    def _settle_fix(self, fix, taps, app):
        rem, ins = fix["rem"], fix["ins"]
        if not rem or len(rem) > MAX_FIX_CHARS:
            return
        # Characters autocorrect or look-back put there: deleting them says that change was wrong.
        machine = [p for _, p in rem if p and p[0] in ("ac", "lb", "pick")]
        if machine:
            for _, p in rem:
                if p and p[0] in ("ac", "lb") and p[1] is not None and p[1] < len(self.events):
                    self.events[p[1]]["undone"] = True
            return
        if not ins:
            if len(rem) <= 2:
                for c, p in rem:
                    if p and p[0] == "tap" and taps.get(p[1]) and c.strip():
                        self.extra.append({"char": c, "tap": taps[p[1]], "app": app})
            return
        self._align(rem, [c for c, _ in ins], taps, app, "backspace")

    def _align(self, rem, meant_units, taps, app, how):
        a = "".join(c for c, _ in rem)
        b = "".join(meant_units)
        al, bl = a.lower(), b.lower()
        if len(al) == len(bl):
            diff = [i for i in range(len(al)) if al[i] != bl[i]]
            if len(diff) == 2 and diff[1] == diff[0] + 1 and al[diff[0]] == bl[diff[1]] and al[diff[1]] == bl[diff[0]]:
                # Two letters in the wrong order: a timing slip between two fingers, not a missed key.
                i = diff[0]
                self.swaps[(bl[i:i + 2], al[i:i + 2])] += 1
                return
        sm = difflib.SequenceMatcher(None, al, bl, autojunk=False)
        for op, i1, i2, j1, j2 in sm.get_opcodes():
            if op != "replace":
                continue
            for off in range(min(i2 - i1, j2 - j1)):
                hit_c, prov = rem[i1 + off]
                meant_c = b[j1 + off]
                if hit_c.lower() == meant_c.lower() or not hit_c.strip() or not meant_c.strip():
                    continue
                tap = taps.get(prov[1]) if prov and prov[0] == "tap" else None
                if tap is None:
                    continue
                self.misses.append({
                    "hit": hit_c.lower(), "meant": meant_c.lower(), "tap": tap, "app": app,
                    "day": day_of(tap["t"]), "how": how,
                })

    def finish(self):
        for ev in self.events:
            if ev["by"] in ("ac", "lb") and not ev["undone"]:
                self._align(ev["gone"], u16(ev["ins"]), ev["taps"], ev["app"], ev["by"])

    # -- numbers --
    def center_of(self, layout, char):
        pts = self.centers.get(layout, {}).get(ord(char))
        if not pts:
            return None
        return (statistics.median(p[0] for p in pts), statistics.median(p[1] for p in pts))

    def summary(self):
        miss_rate = len(self.misses) / self.letter_taps if self.letter_taps else 0.0
        pairs = Counter((m["meant"], m["hit"]) for m in self.misses)
        pair_rows = []
        for (meant, hit), n in pairs.most_common(30):
            offs = []
            for m in self.misses:
                if m["meant"] != meant or m["hit"] != hit:
                    continue
                c = self.center_of(m["tap"].get("_layout"), meant)
                if c and "x" in m["tap"]:
                    offs.append((m["tap"]["x"] - c[0], m["tap"]["y"] - c[1]))
            dx = statistics.mean(o[0] for o in offs) if offs else None
            dy = statistics.mean(o[1] for o in offs) if offs else None
            pair_rows.append({"meant": meant, "hit": hit, "count": n, "dx": dx, "dy": dy})

        def med(vals):
            vals = [v for v in vals if v is not None and v >= 0]
            return statistics.median(vals) if vals else None

        miss_taps = [m["tap"] for m in self.misses]
        timing = {
            "gap_ms_all": med(t.get("dt") for t in self.letter_tap_list),
            "gap_ms_miss": med(t.get("dt") for t in miss_taps),
            "press_ms_all": med(t.get("dur") for t in self.letter_tap_list),
            "press_ms_miss": med(t.get("dur") for t in miss_taps),
            "two_fingers_all": share(self.letter_tap_list, lambda t: t.get("multi", 0) > 0),
            "two_fingers_miss": share(miss_taps, lambda t: t.get("multi", 0) > 0),
            "split_all": share(self.letter_tap_list, lambda t: bool(t.get("split"))),
            "split_miss": share(miss_taps, lambda t: bool(t.get("split"))),
            "raw_differs_miss": share(miss_taps, lambda t: "raw" in t),
        }
        bias = []
        for code, offs in self.key_offsets.items():
            if len(offs) < 5 or not is_letter(code):
                continue
            bias.append({
                "key": chr(code), "taps": len(offs),
                "dx": statistics.mean(o[0] for o in offs), "dy": statistics.mean(o[1] for o in offs),
                "spread": statistics.pstdev([o[0] for o in offs]) + statistics.pstdev([o[1] for o in offs]),
            })
        bias.sort(key=lambda r: -(r["dx"] ** 2 + r["dy"] ** 2))
        by_app = Counter(m["app"] for m in self.misses)
        by_day = Counter(m["day"] for m in self.misses)
        how = Counter(m["how"] for m in self.misses)
        ev_counts = Counter(e["by"] for e in self.events)
        ev_undone = Counter(e["by"] for e in self.events if e["undone"])
        changes = Counter((e["by"], e["del"].strip(), e["ins"].strip()) for e in self.events if e["by"] in ("ac", "lb"))
        undone_changes = Counter((e["by"], e["del"].strip(), e["ins"].strip()) for e in self.events
                                 if e["by"] in ("ac", "lb") and e["undone"])
        extra = Counter(x["char"].lower() for x in self.extra)
        return {
            "fields": self.fields,
            "sent": self.sent,
            "taps": self.taps,
            "letter_taps": self.letter_taps,
            "misses": len(self.misses),
            "miss_rate": miss_rate,
            "miss_sources": dict(how),
            "unaligned_edits": self.unaligned,
            "edits": self.edits,
            "pairs": pair_rows,
            "timing": timing,
            "key_bias": bias,
            "by_app": [{"app": a, "taps": self.app_taps[a], "misses": by_app.get(a, 0),
                        "rate": by_app.get(a, 0) / self.app_taps[a] if self.app_taps[a] else 0}
                       for a in sorted(self.app_taps, key=lambda a: -self.app_taps[a])],
            "by_day": [{"day": d, "taps": self.day_taps[d], "misses": by_day.get(d, 0),
                        "rate": by_day.get(d, 0) / self.day_taps[d] if self.day_taps[d] else 0}
                       for d in sorted(self.day_taps)],
            "corrections": {k: {"count": ev_counts[k], "undone": ev_undone.get(k, 0)} for k in ev_counts},
            "top_changes": [{"by": by, "from": a, "to": b, "count": n, "undone": undone_changes.get((by, a, b), 0)}
                            for (by, a, b), n in changes.most_common(25)],
            "extra_letters": [{"key": k, "count": n} for k, n in extra.most_common(15)],
            "swaps": [{"meant": m, "typed": t, "count": n} for (m, t), n in self.swaps.most_common(15)],
        }


def share(items, pred):
    items = list(items)
    if not items:
        return None
    return sum(1 for i in items if pred(i)) / len(items)


def build(paths, since_ms=None):
    rep = Report()
    for sess in sessions(read_lines(batch_files(paths), since_ms)):
        rep.add_session(sess)
    rep.finish()
    return rep


# --- Output -----------------------------------------------------------------------------------------

def pct(v):
    return "–" if v is None else f"{v * 100:.1f}%"


def num(v, digits=2):
    return "–" if v is None else f"{v:.{digits}f}"


def table(headers, rows):
    out = ["<table><tr>" + "".join(f"<th>{html.escape(h)}</th>" for h in headers) + "</tr>"]
    for r in rows:
        out.append("<tr>" + "".join(f"<td>{html.escape(str(c))}</td>" for c in r) + "</tr>")
    out.append("</table>")
    return "\n".join(out)


def direction(dx, dy):
    if dx is None:
        return ""
    parts = []
    if abs(dy) >= 0.08:
        parts.append("low" if dy > 0 else "high")
    if abs(dx) >= 0.08:
        parts.append("right" if dx > 0 else "left")
    return " and ".join(parts) or "on target"


def to_html(s):
    t = s["timing"]
    parts = [
        "<!DOCTYPE html><html><head><meta charset='utf-8'><title>Tap log report</title>",
        "<style>body{font-family:system-ui,sans-serif;max-width:900px;margin:2em auto;padding:0 1em;color:#222}"
        "table{border-collapse:collapse;margin:.5em 0 1.5em}td,th{border:1px solid #ccc;padding:4px 8px;text-align:left}"
        "th{background:#f3f3f3}h2{margin-top:1.6em}</style></head><body>",
        "<h1>Tap log report</h1>",
        f"<p>{s['letter_taps']} letter taps in {s['fields']} text boxes, {s['sent']} messages sent. "
        f"{s['misses']} taps hit the wrong letter ({pct(s['miss_rate'])}).</p>",
        "<h2>Which letter was meant, and which was hit</h2>",
        "<p>Offsets are in key widths from the middle of the key that was meant: positive is right and down.</p>",
        table(["Meant", "Hit", "Times", "Off sideways", "Off up/down", "Where the finger went"],
              [(r["meant"], r["hit"], r["count"], num(r["dx"]), num(r["dy"]), direction(r["dx"], r["dy"]))
               for r in s["pairs"]]),
        "<h2>How misses differ from other taps</h2>",
        table(["", "All letter taps", "Misses"], [
            ("Time since the previous tap (median ms)", num(t["gap_ms_all"], 0), num(t["gap_ms_miss"], 0)),
            ("Press length (median ms)", num(t["press_ms_all"], 0), num(t["press_ms_miss"], 0)),
            ("Another finger down", pct(t["two_fingers_all"]), pct(t["two_fingers_miss"])),
            ("Split keyboard", pct(t["split_all"]), pct(t["split_miss"])),
            ("Key chosen differs from the key under the finger", "", pct(t["raw_differs_miss"])),
        ]),
        "<h2>Where taps land on each key</h2>",
        "<p>Average landing point of taps whose letter stayed in the text, from the key's middle.</p>",
        table(["Key", "Taps", "Sideways", "Up/down", "Direction", "Spread"],
              [(r["key"], r["taps"], num(r["dx"]), num(r["dy"]), direction(r["dx"], r["dy"]), num(r["spread"]))
               for r in s["key_bias"][:26]]),
        "<h2>Autocorrect and look-back</h2>",
        table(["What", "Changes", "Undone"], [(k, v["count"], v["undone"]) for k, v in s["corrections"].items()]),
        table(["By", "From", "To", "Times", "Undone"],
              [(r["by"], r["from"], r["to"], r["count"], r["undone"]) for r in s["top_changes"]]),
        "<h2>Letters typed in the wrong order</h2>",
        table(["Meant", "Typed", "Times"], [(r["meant"], r["typed"], r["count"]) for r in s["swaps"]]),
        "<h2>Extra letters deleted right away</h2>",
        table(["Key", "Times"], [(r["key"], r["count"]) for r in s["extra_letters"]]),
        "<h2>By app</h2>",
        table(["App", "Taps", "Misses", "Rate"], [(r["app"], r["taps"], r["misses"], pct(r["rate"])) for r in s["by_app"]]),
        "<h2>By day</h2>",
        table(["Day", "Taps", "Misses", "Rate"], [(r["day"], r["taps"], r["misses"], pct(r["rate"])) for r in s["by_day"]]),
        f"<p style='color:#777'>Misses found by backspace fixes: {s['miss_sources'].get('backspace', 0)}, "
        f"by autocorrect: {s['miss_sources'].get('ac', 0)}, by look-back: {s['miss_sources'].get('lb', 0)}. "
        f"{s['unaligned_edits']} of {s['edits']} text changes could not be lined up and were skipped.</p>",
        "</body></html>",
    ]
    return "\n".join(parts)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("paths", nargs="+", help="batch files or folders of them")
    ap.add_argument("--out", help="HTML report to write")
    ap.add_argument("--json", help="JSON summary to write")
    ap.add_argument("--since", help="only from this day on (YYYY-MM-DD)")
    args = ap.parse_args(argv)
    since_ms = None
    if args.since:
        since_ms = int(dt.datetime.strptime(args.since, "%Y-%m-%d").timestamp() * 1000)
    s = build(args.paths, since_ms).summary()
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(s, f, indent=1, ensure_ascii=False)
    if args.out:
        with open(args.out, "w", encoding="utf-8") as f:
            f.write(to_html(s))
    if not args.json and not args.out:
        json.dump(s, sys.stdout, indent=1, ensure_ascii=False)
        print()


if __name__ == "__main__":
    main()
