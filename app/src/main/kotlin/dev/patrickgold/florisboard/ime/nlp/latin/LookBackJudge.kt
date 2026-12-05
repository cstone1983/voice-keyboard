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

import kotlin.math.ln

/**
 * Voice Keyboard: look-back autocorrect. Once a word has a word or two after it, this judges it again
 * with the words on *both* sides, which Space never can: Space acts the moment a word ends, before the
 * next one exists.
 *
 * ### What it decides
 *
 * The candidates are what was **typed** at that position plus every dictionary word one edit from it
 * (a letter swapped, dropped, added, or two letters swapped). Starting from the typed letters rather
 * than what is on screen is what lets it repair a wrong Space fix: "tge" became "toe" at Space, and the
 * next word shows it was "the".
 *
 * Each candidate is scored as a spell checker's noisy channel: how likely the sentence is with it in
 * (the trigrams that touch the position, two words either side, backing off to pairs and then word
 * frequency), plus how likely the person was to type what they typed when they meant it (kept as typed
 * is cheap; a neighbouring key is cheap; a far key, a dropped or an extra letter costs more). A change
 * is made only when the best candidate beats what is shown by a clear [Level] margin.
 *
 * Pure: no Android, no editor, no I/O. Everything it knows comes through [Model], so the evaluation
 * harness scores exactly the way the keyboard does (the rule [CorrectionReaders] is built on).
 */
object LookBackJudge {

    /** What the judge needs to know about the language and the person, all lower-case / folded. */
    interface Model {
        /** Dictionary frequency on the stored 128..255 scale; 0 when [word] is not a dictionary word. */
        fun freq(word: String): Int
        /** How often the pair "[a] [b]" was counted; 0 when the table does not have it. */
        fun pairCount(a: String, b: String): Long
        /** All pair counts that start with [a] (the denominator for P(b | a)). */
        fun pairsAfter(a: String): Long
        fun tripleCount(a: String, b: String, c: String): Long
        fun triplesAfter(a: String, b: String): Long
        /** The person's own count for the pair, from what they typed; 0 when none. */
        fun personalPair(a: String, b: String): Int = 0
        /** Squared distance between two key centres in key widths, null when unknown. */
        fun keySqDistance(typed: Char, intended: Char): Float?
        /** True when the person rejected changing [typed] into [candidate] (see [PersonalFixModel]). */
        fun isBlocked(typed: String, candidate: String): Boolean = false
        /** The letters candidates may be built from. */
        val alphabet: Set<Char>
    }

    /**
     * How much better a candidate must be than what is shown, in natural-log odds. [realWord] applies
     * when what was typed is itself a dictionary word ("of" for "if"), [typo] when it is not.
     */
    enum class Level(val realWord: Double, val typo: Double) {
        /** Typos only: a real word is never changed. */
        TYPOS_ONLY(Double.POSITIVE_INFINITY, 2.0),
        BALANCED(6.0, 2.0),
        AGGRESSIVE(6.0, 1.5);

        companion object {
            fun of(strength: AutoCorrectStrength): Level = when (strength) {
                AutoCorrectStrength.CAUTIOUS -> TYPOS_ONLY
                AutoCorrectStrength.BALANCED -> BALANCED
                AutoCorrectStrength.AGGRESSIVE -> AGGRESSIVE
            }
        }
    }

    /**
     * The [Model] the keyboard uses: a language's word frequencies and its bundled pair and triple
     * tables, plus whatever the person brings ([personalPair], [personalBlocked]). The evaluation reads
     * the same class over the same files, so what it measures is what ships.
     */
    class TableModel(
        private val words: (String) -> Int,
        private val bigrams: NgramIndex,
        private val trigrams: NgramIndex,
        override val alphabet: Set<Char>,
        private val sqDistance: (Char, Char) -> Float?,
        private val personalPairs: (String, String) -> Int = { _, _ -> 0 },
        private val personalBlocked: (String, String) -> Boolean = { _, _ -> false },
    ) : Model {
        // One judgement asks for the same denominators over and over (every candidate backs off through
        // the same left word), and a walk of a common word's range is thousands of entries.
        private val pairTotals = HashMap<String, Long>()
        private val tripleTotals = HashMap<String, Long>()

        override fun freq(word: String): Int = words(word)
        override fun pairCount(a: String, b: String): Long = bigrams.countOf("$a $b")
        override fun pairsAfter(a: String): Long = cached(pairTotals, a) { bigrams.sumWithPrefix(a) }
        override fun tripleCount(a: String, b: String, c: String): Long = trigrams.countOf("$a $b $c")
        override fun triplesAfter(a: String, b: String): Long =
            cached(tripleTotals, "$a $b") { trigrams.sumWithPrefix("$a $b") }
        override fun personalPair(a: String, b: String): Int = personalPairs(a, b)
        override fun keySqDistance(typed: Char, intended: Char): Float? = sqDistance(typed, intended)
        override fun isBlocked(typed: String, candidate: String): Boolean = personalBlocked(typed, candidate)

        private inline fun cached(map: HashMap<String, Long>, key: String, compute: () -> Long): Long {
            map[key]?.let { return it }
            if (map.size > CACHE_MAX) map.clear()
            return compute().also { map[key] = it }
        }

        private companion object {
            const val CACHE_MAX = 4096
        }
    }

    /** A change the judge would make: the word to write (lower-case) and how clearly it won. */
    data class Change(val word: String, val margin: Double)

    /** How common a word a change may write, on the dictionary scale. Space's own floor is 170. */
    const val MIN_CANDIDATE_FREQ = 150

    /** Shorter words are left alone: a one-letter word is one edit from every other one. */
    const val MIN_LENGTH = 2

    /** The share of words assumed to hold a slip. */
    private const val PRIOR_SLIP = 0.05

    /** Squared key distance up to which a substituted letter counts as a neighbouring key. */
    private const val NEIGHBOUR_SQ = 1.7f

    // log P(typed | meant) for one edit of each kind, spread over the ways that edit can happen.
    private val COST_NEIGHBOUR = ln(0.55 / 4)
    private val COST_FAR_KEY = ln(0.02 / 20)
    private val COST_DROPPED = ln(0.15 / 6)
    private val COST_EXTRA = ln(0.18 / 30)
    private val COST_SWAPPED = ln(0.10 / 5)
    private val KEPT = ln(1 - PRIOR_SLIP)
    private val SLIPPED = ln(PRIOR_SLIP)

    // Stupid backoff, and the word-frequency fallback the pair tables back off to. The line is ln of a
    // word's share of all pairs against its dictionary frequency, fitted on the English tables
    // (150,000 pairs each, like every other language's); only its slope matters between candidates.
    private val BACKOFF = ln(0.4)
    private const val UNIGRAM_A = -21.07
    private const val UNIGRAM_B = 0.0484
    private const val NOT_A_WORD = -30.0

    /** A pair the person typed themselves counts as this many corpus sightings. */
    private const val PERSONAL_PAIR_WEIGHT = 5L

    private enum class Edit { NEIGHBOUR, FAR_KEY, DROPPED, EXTRA, SWAPPED }

    /**
     * Judges the word at the centre of the window. Every word is lower-case; null where there is no
     * word (start of the text, a punctuation mark, or not typed yet).
     *
     * @param shown what is in the editor at that position now.
     * @param typed what the fingers typed there (differs from [shown] after a Space fix).
     * @return the change to make, or null to leave it.
     */
    fun judge(
        left2: String?,
        left1: String?,
        shown: String,
        typed: String,
        right1: String?,
        right2: String?,
        model: Model,
        level: Level,
    ): Change? {
        if (right1 == null) return null // nothing new to go on: Space already judged it from the left
        if (shown.length < MIN_LENGTH || typed.length < MIN_LENGTH) return null
        if (!shown.all { it in model.alphabet } || !typed.all { it in model.alphabet }) return null

        val candidates = HashMap<String, Edit?>()
        candidates[typed] = null
        for ((word, edit) in editsOf(typed, model)) {
            if (model.freq(word) >= MIN_CANDIDATE_FREQ && !model.isBlocked(typed, word)) {
                candidates.putIfAbsent(word, edit)
            }
        }
        // What Space wrote must be among the candidates, or it cannot be compared fairly: leave it.
        if (shown !in candidates) return null
        if (candidates.size == 1) return null

        fun score(c: String): Double {
            val edit = candidates[c]
            val channel = if (edit == null) KEPT else SLIPPED + costOf(edit)
            return channel + sentenceScore(left2, left1, c, right1, right2, model)
        }

        val current = score(shown)
        var best = shown
        var bestScore = current
        for (c in candidates.keys) {
            if (c == shown) continue
            if (model.freq(c) < MIN_CANDIDATE_FREQ) continue
            val s = score(c)
            if (s > bestScore) {
                best = c
                bestScore = s
            }
        }
        if (best == shown) return null
        val margin = bestScore - current
        val needed = if (model.freq(typed) > 0) level.realWord else level.typo
        return if (margin > needed) Change(best, margin) else null
    }

    /** log P of the trigrams that contain the centre word, with [c] there. */
    private fun sentenceScore(l2: String?, l1: String?, c: String, r1: String?, r2: String?, m: Model): Double {
        var s = tri(l2, l1, c, m)
        if (r1 != null) s += tri(l1, c, r1, m)
        if (r1 != null && r2 != null) s += tri(c, r1, r2, m)
        return s
    }

    private fun tri(a: String?, b: String?, w: String, m: Model): Double {
        if (a == null || b == null) return pair(b, w, m)
        val n = m.tripleCount(a, b, w)
        if (n > 0) {
            val total = m.triplesAfter(a, b)
            if (total > 0) return ln(n.toDouble() / total)
        }
        return BACKOFF + pair(b, w, m)
    }

    private fun pair(a: String?, w: String, m: Model): Double {
        if (a == null) return unigram(w, m)
        val own = m.personalPair(a, w).toLong() * PERSONAL_PAIR_WEIGHT
        val n = m.pairCount(a, w) + own
        if (n > 0) {
            val total = m.pairsAfter(a) + own
            if (total > 0) return ln(n.toDouble() / total)
        }
        return BACKOFF + unigram(w, m)
    }

    private fun unigram(w: String, m: Model): Double {
        val f = m.freq(w)
        return if (f > 0) UNIGRAM_A + UNIGRAM_B * f else NOT_A_WORD
    }

    private fun costOf(edit: Edit): Double = when (edit) {
        Edit.NEIGHBOUR -> COST_NEIGHBOUR
        Edit.FAR_KEY -> COST_FAR_KEY
        Edit.DROPPED -> COST_DROPPED
        Edit.EXTRA -> COST_EXTRA
        Edit.SWAPPED -> COST_SWAPPED
    }

    /**
     * Every string one edit from [typed], with how the fingers would have produced [typed] from it. The
     * cheapest reading wins where two edits give the same string.
     */
    private fun editsOf(typed: String, m: Model): Map<String, Edit> {
        val out = HashMap<String, Edit>()
        fun put(word: String, edit: Edit) {
            if (word == typed || word.isEmpty()) return
            val had = out[word]
            if (had == null || costOf(edit) > costOf(had)) out[word] = edit
        }
        for (i in typed.indices) {
            val t = typed[i]
            // The person meant c and hit t.
            for (c in m.alphabet) {
                if (c == t) continue
                val d = m.keySqDistance(t, c)
                val edit = if (d != null && d <= NEIGHBOUR_SQ) Edit.NEIGHBOUR else Edit.FAR_KEY
                put(typed.substring(0, i) + c + typed.substring(i + 1), edit)
            }
            // An extra letter was typed at i.
            put(typed.removeRange(i, i + 1), Edit.EXTRA)
            // Two letters came out the wrong way round.
            if (i + 1 < typed.length && typed[i] != typed[i + 1]) {
                put(typed.substring(0, i) + typed[i + 1] + typed[i] + typed.substring(i + 2), Edit.SWAPPED)
            }
        }
        // A letter was dropped before position i.
        for (i in 0..typed.length) {
            for (c in m.alphabet) put(typed.substring(0, i) + c + typed.substring(i), Edit.DROPPED)
        }
        return out
    }
}
