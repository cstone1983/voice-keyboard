/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.ime.nlp.latin

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A measuring stand for look-back autocorrect ([LookBackJudge]): whole sentences typed with slips,
 * fixed the way Space fixes them today, then again with look-back re-judging each word once one and
 * two words follow it, and once more at the sentence end.
 *
 * Needs held-out English sentences that the tables were not built from: one sentence per line, words
 * separated by spaces, in a file named by the system property `lookback.corpus` or the environment
 * variable `LOOKBACK_CORPUS`. Without one it prints that it skipped, the way [ContextCompletionEvalTest]
 * does without its corpora; the behaviour it guards is pinned in [LookBackJudgeTest], which always runs.
 *
 * Space is modelled, not called: a known word stands, and a non-word becomes its best one-edit word by
 * frequency and the pair with the word before, when that word is common enough and the slip is a
 * neighbouring key or the letters start no word. Look-back is the shipping judge over the shipping
 * tables ([LookBackJudge.TableModel]).
 *
 * What it showed (Dec 2026, 1,500 Brown corpus sentences): with 5 % of words slipped, whole sentences
 * right rose from 77.9 % with today's Space to 87.6 % with look-back at the default (aggressive) level,
 * and from 60.5 % to 78.3 % with 10 % slipped. Non-word slips fixed went from about 84 % to 92 %,
 * real-word slips ("of" for "if") from never to about half, and correct words wrongly changed stayed
 * near one in a thousand. A lower real-word margin at the aggressive level fixed a few more real-word
 * slips but changed nearly three correct words in a thousand and gained no whole sentences, so both
 * levels share it. Looking three or four words back added nothing over one and two.
 */
class LookBackEvalTest {

    private companion object {
        const val SEED = 7
        const val MAX_SENTENCES = 1500
        const val SPACE_MIN_FREQ = 170
        const val MAX_HARM_PER_1000 = 1.5
    }

    private val freq: Map<String, Int> = EvalKeyboard.readDict("en.json")
        .filterKeys { w -> w.isNotEmpty() && w.all { it in 'a'..'z' } }
    private val bigrams = NgramIndex.parse(EvalKeyboard.dictFile("en_bigrams.txt").readText())
    private val trigrams = NgramIndex.parse(EvalKeyboard.dictFile("en_trigrams.txt").readText())
    private val alphabet = ('a'..'z').toSet()
    private val neighbours = EvalKeyboard.neighbours

    private val sqDistance: (Char, Char) -> Float? = { a, b ->
        val pa = EvalKeyboard.centres[a]
        val pb = EvalKeyboard.centres[b]
        if (pa == null || pb == null) null
        else (pa.first - pb.first).let { it * it } + (pa.second - pb.second).let { it * it }
    }

    // One model for the whole run: its denominator caches are what make 1,500 sentences quick.
    private val model = LookBackJudge.TableModel(
        words = { freq[it] ?: 0 }, bigrams = bigrams, trigrams = trigrams,
        alphabet = alphabet, sqDistance = sqDistance,
    )

    private val prefixes: Set<String> by lazy {
        HashSet<String>().also { out -> for (w in freq.keys) for (k in 1 until w.length) out.add(w.substring(0, k)) }
    }

    private fun corpus(): File? {
        val path = System.getProperty("lookback.corpus") ?: System.getenv("LOOKBACK_CORPUS") ?: return null
        return File(path).takeIf { it.isFile }
    }

    // ── Slips ───────────────────────────────────────────────────────────────────────────────────

    private fun slip(w: String, rng: Random): String {
        repeat(20) {
            val r = rng.nextDouble()
            val i = rng.nextInt(w.length)
            val nb = neighbours[w[i]].orEmpty()
            val t = when {
                r < 0.60 -> if (nb.isEmpty()) w else w.substring(0, i) + nb.random(rng) + w.substring(i + 1)
                r < 0.75 -> if (w.length < 3) w else w.removeRange(i, i + 1)
                r < 0.90 -> w.substring(0, i + 1) + (nb + w[i]).random(rng) + w.substring(i + 1)
                else -> if (i + 1 >= w.length || w[i] == w[i + 1]) w
                else w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2)
            }
            if (t != w) return t
        }
        return w
    }

    private fun edits1(w: String): Map<String, Boolean> {
        // word -> whether the edit is a neighbouring-key substitution
        val out = HashMap<String, Boolean>()
        for (i in w.indices) {
            for (c in alphabet) if (c != w[i]) {
                val near = neighbours[w[i]].orEmpty().contains(c)
                val k = w.substring(0, i) + c + w.substring(i + 1)
                out[k] = (out[k] ?: false) || near
            }
            out.putIfAbsent(w.removeRange(i, i + 1), false)
            if (i + 1 < w.length && w[i] != w[i + 1]) {
                out.putIfAbsent(w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2), false)
            }
        }
        for (i in 0..w.length) for (c in alphabet) out.putIfAbsent(w.substring(0, i) + c + w.substring(i), false)
        out.remove(w)
        return out
    }

    /** Today's Space, approximated (see the class comment). */
    private fun spaceToday(typed: String, prev: String?): String {
        if (typed in freq) return typed
        val cands = edits1(typed).filterKeys { it in freq }
        if (cands.isEmpty()) return typed
        val (best, near) = cands.entries.maxBy { (c, near) ->
            val pair = if (prev == null) 0L else bigrams.countOf("$prev $c")
            freq.getValue(c) + 0.3 * kotlin.math.ln(pair + 1.0) - (if (near) 0 else 4)
        }.toPair()
        if (freq.getValue(best) < SPACE_MIN_FREQ) return typed
        return if (near || typed !in prefixes) best else typed
    }

    private fun judgeAt(text: List<String>, typed: List<String>, i: Int, level: LookBackJudge.Level): String? {
        val r1 = text.getOrNull(i + 1) ?: return null
        return LookBackJudge.judge(
            left2 = text.getOrNull(i - 2), left1 = text.getOrNull(i - 1),
            shown = text[i], typed = typed[i], right1 = r1, right2 = text.getOrNull(i + 2),
            model = model, level = level,
        )?.word
    }

    private class Stats {
        var sentences = 0; var words = 0; var slipped = 0
        var todayRight = 0; var lookRight = 0
        var realSlips = 0; var realFixedToday = 0; var realFixedLook = 0
        var nonSlips = 0; var nonFixedToday = 0; var nonFixedLook = 0
        var harmToday = 0; var harmLook = 0
    }

    private fun run(sentences: List<List<String>>, slipRate: Double, level: LookBackJudge.Level): Stats {
        val rng = Random(SEED + (slipRate * 1000).toInt())
        val s = Stats()
        for (words in sentences) {
            val typed = words.map { if (it.length >= 2 && rng.nextDouble() < slipRate) slip(it, rng) else it }
            val today = ArrayList<String>()
            for ((j, t) in typed.withIndex()) today.add(spaceToday(t, today.getOrNull(j - 1)))
            val text = ArrayList<String>()
            val changed = HashSet<Int>()
            for ((j, t) in typed.withIndex()) {
                text.add(spaceToday(t, text.getOrNull(j - 1)))
                for (d in 1..2) {
                    val i = j - d
                    if (i < 0 || i in changed) continue
                    val w = judgeAt(text, typed, i, level) ?: continue
                    text[i] = w; changed.add(i)
                }
            }
            for (i in maxOf(0, text.size - 2) until text.size) {
                if (i in changed) continue
                val w = judgeAt(text, typed, i, level) ?: continue
                text[i] = w; changed.add(i)
            }
            s.sentences++
            s.words += words.size
            if (today == words) s.todayRight++
            if (text == words) s.lookRight++
            for (k in words.indices) {
                val w = words[k]; val t = typed[k]
                if (t != w) {
                    s.slipped++
                    if (t in freq) {
                        s.realSlips++
                        if (today[k] == w) s.realFixedToday++
                        if (text[k] == w) s.realFixedLook++
                    } else {
                        s.nonSlips++
                        if (today[k] == w) s.nonFixedToday++
                        if (text[k] == w) s.nonFixedLook++
                    }
                } else {
                    if (today[k] != w) s.harmToday++
                    if (text[k] != w) s.harmLook++
                }
            }
        }
        return s
    }

    private fun pct(a: Int, b: Int) = if (b == 0) "-" else "%.1f%%".format(100.0 * a / b)

    @Test
    fun wholeSentenceAccuracy() {
        val file = corpus()
        if (file == null) {
            println("LookBackEvalTest: no held-out corpus (set -Dlookback.corpus or LOOKBACK_CORPUS); skipped")
            return
        }
        val sentences = file.readLines()
            .map { line -> line.trim().lowercase().split(' ').filter { it.isNotEmpty() } }
            .filter { ws -> ws.size in 5..25 && ws.all { it in freq } }
            .shuffled(Random(SEED))
            .take(MAX_SENTENCES)
        for (rate in listOf(0.05, 0.10)) {
            for (level in LookBackJudge.Level.entries) {
                val s = run(sentences, rate, level)
                println(
                    "slips ${(rate * 100).toInt()}% $level: sentences ${s.sentences}, slipped words ${s.slipped} " +
                        "(non-word ${s.nonSlips}, real-word ${s.realSlips})\n" +
                        "  whole sentence right: today ${pct(s.todayRight, s.sentences)}, look-back ${pct(s.lookRight, s.sentences)}\n" +
                        "  non-word slips fixed: today ${pct(s.nonFixedToday, s.nonSlips)}, look-back ${pct(s.nonFixedLook, s.nonSlips)}\n" +
                        "  real-word slips fixed: today ${pct(s.realFixedToday, s.realSlips)}, look-back ${pct(s.realFixedLook, s.realSlips)}\n" +
                        "  correct words changed per 1000: today ${"%.2f".format(1000.0 * s.harmToday / s.words)}, " +
                        "look-back ${"%.2f".format(1000.0 * s.harmLook / s.words)}",
                )
                assertTrue(s.lookRight >= s.todayRight, "look-back must not lose whole sentences at $level")
                assertTrue(
                    1000.0 * s.harmLook / s.words <= MAX_HARM_PER_1000,
                    "look-back changed too many correct words at $level",
                )
            }
        }
    }
}
