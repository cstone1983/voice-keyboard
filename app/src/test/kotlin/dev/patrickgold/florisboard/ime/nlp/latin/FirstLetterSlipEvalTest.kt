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

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A measuring stand for a wrong first letter: `wes` on the way to `yes`, `gear` for `year`.
 *
 * Both readers already treat letter 1 like any other, so a finished word with a wrong first letter is
 * mostly fixed. What failed was the strip while the word is still being typed: the words that start with
 * exactly what was typed filled it first (five slots for an unknown prefix, all eight for a real word),
 * and the readings of the slip were appended behind them, off screen. This compares that order ("before",
 * modelled on `suggest()` as it was) with [CorrectionReaders.blend] at a few margins, over:
 *
 *  - **first-letter slips**, half-typed and finished: what must get better;
 *  - **correct prefixes and correct words**: typed exactly; must not get worse;
 *  - **other slips**, the populations [PrefixSlipEvalTest] and [AutocorrectEvalTest] guard: must not get
 *    worse.
 *
 * As in those files, the walk is modelled (the dictionary half of it is one line), everything that reads
 * taps or strings is the shipping code, and there is no sentence context.
 *
 * What it showed (Dec 2026, 600 of the 3,000 commonest words): ranking does little for the first three
 * slots, because with two or three letters typed the meant word is one of many; the gain is in reaching
 * the strip at all. Half-typed first-letter slips 23.1 % / 36.7 % (first three / all eight) before,
 * 23.8 % / 43.8 % at margin 30 with four completions per reading; other half-typed slips 48.8 % / 73.6 %
 * before, 49.7 % / 83.4 % after. Correct prefixes and words, and finished slips, held within one case.
 * A smaller margin finds more, and costs a correctly typed real-word prefix its word (75.0 % to 63.4 %
 * at 10).
 */
class FirstLetterSlipEvalTest {

    private companion object {
        const val SAMPLE_SIZE = 600
        const val SEED = 20261205L
        const val STRIP = 8
        const val RESERVE = 3
        const val NEIGHBOUR_MAX = 2
        const val NEIGHBOUR_MARGIN = 15
        val MARGINS = listOf(10, 20, 30, 40)
    }

    private val layout = EvalKeyboard.layout

    private val sqDistance: (Char, Char) -> Float? = { a, b ->
        if (a == b) {
            0f
        } else {
            val ia = layout.indexOf(a)
            val ib = layout.indexOf(b)
            if (ia < 0 || ib < 0) null else layout.sqDistanceBetween(ia, ib)
        }
    }

    private lateinit var freq: Map<String, Int>
    private lateinit var ranked: List<String>
    private lateinit var alphabet: Set<Char>
    private lateinit var index: TouchBeamDecoder.PrefixIndex

    private fun f(w: String) = freq[w] ?: 0

    /** Every model's strip for one typed word: "before", then one per margin in [MARGINS]. */
    private fun strips(typed: String, taps: FloatArray): List<List<String>> {
        val known = typed in freq
        val mayCorrect = !known && typed.length >= 3
        val walk = ranked.asSequence().filter { it.startsWith(typed) }
            .take(if (mayCorrect) STRIP - RESERVE else STRIP).toList()

        val byTouch = CorrectionReaders.completionsByTouch(
            points = taps, typed = typed, folded = typed, prefixIndex = index, layout = layout,
            maxCount = STRIP, contextScore = { 0.0 },
        )
        val byString = CorrectionReaders.completionsByString(
            folded = typed, prefixIndex = index, alphabet = alphabet, maxCount = STRIP,
            sqDistance = sqDistance, contextScore = { 0.0 },
        )
        val completions = CorrectionReaders.completions(byTouch, byString)

        if (!mayCorrect) {
            // Before: the neighbour block, taps only, two words at most, 15 points commoner than the best
            // exact completion, ahead of the walk.
            val bestExact = walk.maxOfOrNull { f(it) } ?: 0
            val neighbours = CorrectionReaders.completionsByTouch(taps, typed, typed, index, layout, 6) { 0.0 }
                .filter { !it.startsWith(typed) && f(it) >= bestExact + NEIGHBOUR_MARGIN && it !in walk }
                .take(NEIGHBOUR_MAX)
            val before = (neighbours + walk).distinct().take(STRIP)
            val slips = completions.filter { !it.startsWith(typed) }
            val exact = neighbours + walk
            val score: (String) -> Int = { if (it in neighbours) Int.MAX_VALUE else f(it) }
            return listOf(before) + MARGINS.map { m -> CorrectionReaders.blend(exact, score, slips, ::f, STRIP, m) }
        }

        val touch = CorrectionReaders.byTouch(
            points = taps, typed = typed, folded = typed, freq = freq, alphabet = alphabet,
            prefixIndex = index, layout = layout, maxCount = CorrectionReaders.MAX_CORRECTIONS,
            contextScore = { 0.0 },
        )
        val string = CorrectionReaders.byString(typed, freq, alphabet, index, sqDistance, { 0.0 }, allowDistance2 = touch == null)
        val fixes = CorrectionReaders.merge(touch?.words.orEmpty(), string.words, CorrectionReaders.MAX_CORRECTIONS)
        val offers = CorrectionReaders.withCompletions(fixes, completions, ::f)
        // The typed word is kept, tappable, when nothing extends it (the auto-commit gate is not modelled).
        val exact = if (fixes.isNotEmpty() && walk.isEmpty()) walk + typed else walk
        val pinnedScore: (String) -> Int = { if (it == typed) Int.MAX_VALUE else f(it) }
        val before = (exact + offers).distinct().take(STRIP)
        return listOf(before) + MARGINS.map { m -> CorrectionReaders.blend(exact, pinnedScore, offers, ::f, STRIP, m) }
    }

    // ── First-letter slips ───────────────────────────────────────────────────────────────────────

    private fun neighbourFirst(word: String, rng: Random): Pair<String, FloatArray>? {
        val options = EvalKeyboard.neighbours[word[0]].orEmpty()
        if (options.isEmpty()) return null
        val typed = options[rng.nextInt(options.size)] + word.substring(1)
        return typed to EvalKeyboard.tapsFor(typed)
    }

    /** The finger aimed at the right key and landed on a neighbour: taps off-centre, as on a phone. */
    private fun noisyFirst(word: String, rng: Random): Pair<String, FloatArray>? {
        val taps = EvalKeyboard.tapsFor(word)
        val (cx, cy) = EvalKeyboard.centres.getValue(word[0])
        repeat(50) {
            val x = cx + (rng.nextDouble() * 2 - 1).toFloat() * 0.9f
            val y = cy + (rng.nextDouble() * 2 - 1).toFloat() * 0.9f
            val landed = EvalKeyboard.centres.minByOrNull { (_, p) -> (p.first - x) * (p.first - x) + (p.second - y) * (p.second - y) }!!.key
            if (landed != word[0]) {
                taps[0] = x
                taps[1] = y
                return landed + word.substring(1) to taps
            }
        }
        return null
    }

    private fun farFirst(word: String, rng: Random): Pair<String, FloatArray> {
        val near = EvalKeyboard.neighbours[word[0]].orEmpty()
        val far = EvalKeyboard.centres.keys.filter { it != word[0] && it !in near }
        val typed = far[rng.nextInt(far.size)] + word.substring(1)
        return typed to EvalKeyboard.tapsFor(typed)
    }

    private fun droppedFirst(word: String): Pair<String, FloatArray> {
        val typed = word.substring(1)
        return typed to EvalKeyboard.tapsFor(typed)
    }

    private fun firstLetterSlips(text: String, rng: Random): List<Pair<String, () -> Pair<String, FloatArray>?>> = listOf(
        "neighbour" to { neighbourFirst(text, rng) },
        "noisy" to { noisyFirst(text, rng) },
        "far key" to { farFirst(text, rng) },
        "dropped" to { droppedFirst(text) },
    )

    /** The slips [PrefixSlipEvalTest] measures, anywhere in the word. */
    private fun otherSlips(text: String, rng: Random): List<Pair<String, () -> Pair<String, FloatArray>?>> = listOf(
        "clean 1" to { EvalKeyboard.cleanNeighbourSlip(text, rng, slips = 1) },
        "noisy" to { EvalKeyboard.noisySlip(text, rng, sigma = 0.55f) },
        "transpose" to { EvalKeyboard.transposition(text, rng) },
    )

    // ── The experiment ───────────────────────────────────────────────────────────────────────────

    private class Row(val kind: String, val intended: String, val strips: List<List<String>>)

    @Test
    fun measureWrongFirstLetter() {
        val en = EvalKeyboard.readDict("en.json").filterKeys { EvalKeyboard.typeable(it) }
        freq = en
        ranked = en.entries.sortedByDescending { it.value }.map { it.key }
        alphabet = en.keys.flatMapTo(HashSet()) { it.asIterable() }
        val sorted = en.keys.sorted().toTypedArray()
        index = TouchBeamDecoder.PrefixIndex(sorted, IntArray(sorted.size) { en.getValue(sorted[it]) })

        val rng = Random(SEED)
        // The words people mostly type: the 3,000 commonest of four letters or more.
        val pool = ranked.filter { it.length >= 4 }.take(3000)
        val corpus = List(SAMPLE_SIZE) { pool[rng.nextInt(pool.size)] }

        val results = LinkedHashMap<String, MutableList<Row>>()
        fun record(population: String, kind: String, intended: String, typed: String, taps: FloatArray) {
            results.getOrPut(population) { ArrayList() }.add(Row(kind, intended, strips(typed, taps)))
        }
        for (word in corpus) {
            // Stopped part-way: at least two letters typed, at least one left.
            val cut = 2 + rng.nextInt(word.length - 2)
            val prefix = word.take(cut)
            record("correct prefix", if (prefix in en) "a word" else "not a word", word, prefix, EvalKeyboard.tapsFor(prefix))
            record("correct word", "exact", word, word, EvalKeyboard.tapsFor(word))
            for ((kind, generate) in firstLetterSlips(prefix, rng)) {
                val (typed, taps) = generate() ?: continue
                if (typed.length < 2 || word.startsWith(typed)) continue
                record("1st letter, half", kind + if (typed in en) " (word)" else "", word, typed, taps)
            }
            for ((kind, generate) in firstLetterSlips(word, rng)) {
                val (typed, taps) = generate() ?: continue
                if (en.containsKey(typed)) continue
                record("1st letter, whole", kind, word, typed, taps)
            }
            if (prefix.length >= 3) {
                for ((kind, generate) in otherSlips(prefix, rng)) {
                    val (typed, taps) = generate() ?: continue
                    if (typed.length < 3 || word.startsWith(typed)) continue
                    record("other slip, half", kind, word, typed, taps)
                }
            }
            for ((kind, generate) in otherSlips(word, rng)) {
                val (typed, taps) = generate() ?: continue
                if (en.containsKey(typed)) continue
                record("other slip, whole", kind, word, typed, taps)
            }
        }

        fun rate(rows: List<Row>, model: Int, first: Int) =
            rows.count { it.intended in it.strips[model].take(first) } * 100.0 / rows.size

        val names = listOf("before") + MARGINS.map { "blend $it" }
        println()
        println("=== wrong first letter: intended word among the first 3 strip entries / among all $STRIP ===")
        for ((population, rows) in results) {
            println()
            println("%-18s %5s   %s".format(population, "n", names.joinToString("   ") { "%-15s".format(it) }))
            println("-".repeat(26 + names.size * 18))
            for (kind in rows.map { it.kind }.distinct().sorted() + "ALL") {
                val rs = if (kind == "ALL") rows else rows.filter { it.kind == kind }
                val cells = names.indices.joinToString("   ") { m -> "%5.1f / %5.1f%%  ".format(rate(rs, m, 3), rate(rs, m, STRIP)) }
                println("%-18s %5d   %s".format(kind, rs.size, cells))
            }
        }
        println()

        val shipped = 1 + MARGINS.indexOf(CorrectionReaders.SLIP_MARGIN)
        val cases = videoCases(shipped)

        // Loose on purpose: the table is the evidence, these only hold its shape.
        fun all(p: String) = results.getValue(p)
        assertTrue(rate(all("1st letter, half"), shipped, STRIP) > rate(all("1st letter, half"), 0, STRIP) + 3, "half-typed first-letter slips must reach the strip more often")
        assertTrue(rate(all("1st letter, half"), shipped, 3) >= rate(all("1st letter, half"), 0, 3), "half-typed first-letter slips must not lose the first three")
        assertTrue(rate(all("correct prefix"), shipped, 3) > rate(all("correct prefix"), 0, 3) - 2, "correct prefixes must keep their word in sight")
        assertTrue(rate(all("correct word"), shipped, 3) > rate(all("correct word"), 0, 3) - 1, "correct words must stay in the first three")
        assertTrue(rate(all("other slip, whole"), shipped, 3) > rate(all("other slip, whole"), 0, 3) - 1, "finished words must keep their fixes in sight")
        assertTrue(rate(all("other slip, half"), shipped, 3) > rate(all("other slip, half"), 0, 3) - 1, "other half-typed slips must not get worse")
        assertTrue("year" in cases.getValue("tea"), "tea: ${cases["tea"]}")
    }

    /** Half-typed words with a wrong first letter, typed dead-centre. */
    private fun videoCases(shipped: Int): Map<String, List<String>> {
        val cases = listOf(
            "tea" to "year", "gome" to "home", "rhan" to "thank", "fpod" to "good", "gelp" to "help",
            "nome" to "home", "qould" to "would", "vecau" to "because", "dtart" to "start", "xomp" to "computer",
        )
        val out = LinkedHashMap<String, List<String>>()
        println("typed    before, then shipped")
        println("-".repeat(100))
        for ((typed, wanted) in cases) {
            val strips = strips(typed, EvalKeyboard.tapsFor(typed))
            fun show(s: List<String>) = s.joinToString(" · ") { if (it == wanted) "[$it]" else it }
            println("%-8s %s\n%-8s %s".format(typed, show(strips[0]), "", show(strips[shipped])))
            out[typed] = strips[shipped]
        }
        println()
        return out
    }
}
