"""Tests for the tap log server store and report: python3 -m unittest tools/taplog/test_taplog.py"""

import gzip
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import habit_replay as hr  # noqa: E402
import taplog_report as rp  # noqa: E402
import taplog_store as st  # noqa: E402


def gz(lines):
    return gzip.compress(("\n".join(json.dumps(l) for l in lines) + "\n").encode("utf-8"))


class Typist:
    """Writes the lines the phone would write while typing in one field."""

    def __init__(self, app="com.example.chat"):
        self.t = 1_765_500_000_000
        self.tap_id = 0
        self.text = ""
        self.lines = [
            {"e": "field", "t": self.t, "v": 1, "app": app, "it": 1},
            {"e": "kb", "t": self.t, "w": 1080, "h": 700, "kw": 108, "split": False},
            {"e": "sync", "t": self.t, "at": 0, "text": "", "s": 0, "en": 0},
        ]
        # Key centers in key widths: a tiny keyboard row.
        self.centers = {c: (i + 0.5, 1.5) for i, c in enumerate("qwertyuiop")}
        self.centers.update({c: (i + 1.0, 2.5) for i, c in enumerate("asdfghjkl")})
        self.centers.update({c: (i + 1.5, 3.5) for i, c in enumerate("zxcvbnm")})

    def tick(self, ms=180):
        self.t += ms
        return self.t

    def key(self, ch, aim=None):
        """Taps the key for `ch`; `aim` is the letter the finger was meant for (lands near its edge)."""
        self.tap_id += 1
        t = self.tick()
        cx, cy = self.centers[ch]
        x, y = cx, cy
        if aim:
            ax, ay = self.centers[aim]
            x, y = cx + (ax - cx) * 0.4, cy + (ay - cy) * 0.4
        at = len(self.text)
        self.lines.append({"e": "ed", "t": t, "at": at, "ins": ch, "s": at + 1, "en": at + 1,
                           "by": "key", "tap": self.tap_id, "k": ord(ch)})
        self.lines.append({"e": "tap", "t": t - 60, "id": self.tap_id, "dur": 60, "x": x, "y": y,
                           "k": ord(ch), "kx": cx, "ky": cy, "out": ord(ch), "dt": 180})
        self.text += ch

    def space(self):
        self.tap_id += 1
        t = self.tick()
        at = len(self.text)
        self.lines.append({"e": "ed", "t": t, "at": at, "ins": " ", "s": at + 1, "en": at + 1,
                           "by": "key", "tap": self.tap_id, "k": 32})
        self.lines.append({"e": "tap", "t": t - 60, "id": self.tap_id, "dur": 60, "x": 5, "y": 4.5,
                           "k": 32, "kx": 5, "ky": 4.5, "out": 32})
        self.text += " "

    def backspace(self, n=1):
        for _ in range(n):
            self.tap_id += 1
            t = self.tick()
            at = len(self.text) - 1
            gone = self.text[-1]
            self.lines.append({"e": "ed", "t": t, "at": at, "del": gone, "s": at, "en": at,
                               "by": "key", "tap": self.tap_id, "k": -7})
            self.lines.append({"e": "tap", "t": t - 60, "id": self.tap_id, "dur": 60, "x": 9.5, "y": 3.5,
                               "k": -7, "kx": 9.5, "ky": 3.5, "out": -7})
            self.text = self.text[:-1]

    def replace_word(self, by, old, new):
        t = self.tick(5)
        at = self.text.rindex(old)
        self.lines.append({"e": "ed", "t": t, "at": at, "del": old, "ins": new, "s": at + len(new),
                           "en": at + len(new), "by": by})
        self.text = self.text[:at] + new + self.text[at + len(old):]

    def type(self, word):
        for ch in word:
            self.key(ch)

    def send(self):
        t = self.tick()
        self.lines.append({"e": "snap", "t": t, "why": "action:4", "cur": [len(self.text)] * 2, "text": self.text})
        self.lines.append({"e": "end", "t": t, "why": "leave"})


class ReportTest(unittest.TestCase):
    def run_report(self, *typists):
        with tempfile.TemporaryDirectory() as d:
            for i, ty in enumerate(typists):
                with open(os.path.join(d, f"{ty.t + i}-00{i}.jsonl.gz"), "wb") as f:
                    f.write(gz(ty.lines))
            return rp.build([d]).summary()

    def test_backspace_fix_finds_the_meant_letter(self):
        ty = Typist()
        ty.key("h")
        ty.key("r", aim="e")  # meant e, hit r
        ty.key("l")
        ty.backspace(2)
        ty.type("ello")
        ty.space()
        ty.send()
        s = self.run_report(ty)
        self.assertEqual(1, s["misses"])
        pair = s["pairs"][0]
        self.assertEqual(("e", "r"), (pair["meant"], pair["hit"]))
        # The finger landed right of e's middle (toward r).
        self.assertGreater(pair["dx"], 0.2)
        self.assertEqual(1, s["sent"])

    def test_a_fix_words_later_still_points_at_the_tap(self):
        ty = Typist()
        ty.type("i")
        ty.key("d", aim="s")  # meant "is", typed "id"
        ty.space()
        ty.type("good")
        ty.space()
        # Two words on, look-back fixes it: the miss still points at the tap that typed the d.
        ty.replace_word("lb", "id", "is")
        ty.send()
        s = self.run_report(ty)
        self.assertEqual([("s", "d")], [(p["meant"], p["hit"]) for p in s["pairs"]])
        self.assertEqual(1, s["miss_sources"].get("lb"))

    def test_autocorrect_changes_and_undo(self):
        ty = Typist()
        ty.type("teh")
        ty.replace_word("ac", "teh", "the")
        ty.space()
        ty.type("wprd")
        ty.replace_word("ac", "wprd", "word")
        ty.space()
        ty.type("of")
        ty.replace_word("lb", "of", "if")
        ty.replace_word("pb", "if", "of")  # put back from the recent-words bar
        ty.send()
        s = self.run_report(ty)
        self.assertEqual([{"meant": "he", "typed": "eh", "count": 1}], s["swaps"])
        self.assertEqual([("o", "p")], [(p["meant"], p["hit"]) for p in s["pairs"]])
        self.assertEqual(1, s["corrections"]["lb"]["undone"])
        self.assertEqual(0, s["corrections"]["ac"]["undone"])

    def test_extra_letter_and_private_bits_are_counted(self):
        ty = Typist()
        ty.type("hii")
        ty.backspace(1)
        ty.space()
        ty.send()
        s = self.run_report(ty)
        self.assertEqual([{"key": "i", "count": 1}], s["extra_letters"])
        self.assertEqual(0, s["misses"])

    def test_emoji_positions_count_in_utf16(self):
        d = rp.Doc()
        d.sync(0, "a\U0001F44D")
        self.assertIsNotNone(d.edit(3, "", "b", None))
        self.assertEqual("a\U0001F44Db", d.text())
        self.assertIsNone(d.edit(9, "x", "", None))

    def test_html_renders(self):
        ty = Typist()
        ty.type("ok")
        ty.send()
        s = self.run_report(ty)
        self.assertIn("<table>", rp.to_html(s))


class HabitReplayTest(unittest.TestCase):
    def test_rule_two_keeps_a_likely_letter_that_rule_one_moved(self):
        ty = Typist()
        ty.key("h")
        ty.key("r", aim="e")  # meant "he": a slip onto r, fixed with backspace
        ty.backspace()
        ty.key("e")
        ty.space()
        ty.key("t")
        ty.key("o")
        ty.lines[-1]["x"] = 8.9  # an "o" on its right edge, where this person's "p" lands
        ty.space()
        ty.send()
        model = {"n:e": [0.3, 0.0, 20], "n:p": [-0.3, 0.0, 20]}
        habits = hr.Habits(model, hr.load_odds(hr.DEFAULT_ODDS))
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, f"{ty.t}-000.jsonl.gz"), "wb") as f:
                f.write(gz(ty.lines))
            out = hr.replay([d], habits)["normal"]
        # Rule 1 rescues the slip onto r but moves the kept "o" to "p"; rule 2 does only the first.
        self.assertEqual(1, out["today"]["moved_right"])
        self.assertEqual(1, out["today"]["moved_wrong"])
        self.assertEqual(1, out["v2"]["moved_right"])
        self.assertEqual(0, out["v2"]["moved_wrong"])
        self.assertEqual(out["v2"]["taps"], out["v2"]["right"])


class StoreTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()

    def test_store_answers_with_bytes_and_sha(self):
        body = gz([{"e": "tap", "t": 1}])
        r = st.store_batch(self.root, "chris", "1765500000000-001.jsonl.gz", body)
        self.assertTrue(r["ok"])
        self.assertEqual(len(body), r["bytes"])
        import hashlib
        self.assertEqual(hashlib.sha256(body).hexdigest(), r["sha256"])
        again = st.store_batch(self.root, "chris", "1765500000000-001.jsonl.gz", body)
        self.assertTrue(again.get("dup"))
        other = st.store_batch(self.root, "chris", "1765500000000-001.jsonl.gz", gz([{"e": "x", "t": 2}]))
        self.assertNotEqual("1765500000000-001.jsonl.gz", other["name"])
        s = st.status(self.root, "chris")
        self.assertEqual(2, s["files"])
        self.assertEqual(1765500000000, s["first_ms"])
        self.assertEqual({"ok": True, "deleted": 2}, st.delete_all(self.root, "chris"))
        self.assertEqual(0, st.status(self.root, "chris")["files"])

    def test_bad_uploads_are_refused(self):
        good = gz([{"e": "tap", "t": 1}])
        for name, body, user in [
            ("../x.jsonl.gz", good, "u"),
            ("1765500000000-001.txt", good, "u"),
            ("1765500000000-001.jsonl.gz", b"not gzip", "u"),
            ("1765500000000-001.jsonl.gz", gzip.compress(b"[1,2]\n"), "u"),
            ("1765500000000-001.jsonl.gz", good, ""),
            ("1765500000000-001.jsonl.gz", good, ".."),
        ]:
            with self.assertRaises(st.BadBatch, msg=f"{name} {user}"):
                st.store_batch(self.root, user, name, body)

    def test_user_names_stay_inside_the_root(self):
        path = st.user_dir(self.root, "../../etc")
        self.assertTrue(os.path.abspath(path).startswith(os.path.abspath(self.root)))


if __name__ == "__main__":
    unittest.main()
