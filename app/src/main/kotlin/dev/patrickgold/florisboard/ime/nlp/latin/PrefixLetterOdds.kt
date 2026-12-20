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

import kotlin.math.exp
import kotlin.math.pow

/**
 * Voice Keyboard: how likely each letter is to come next, given the whole word typed so far — for the
 * touch-habit step ([TouchHabitModel.decide], rule 3).
 *
 * Rule 2 weighed the keys around a touch by the one letter before it ([LetterOdds]). After "tha" that
 * makes "t" about as likely as "n", although "than"/"thank"/"that" leave little room for anything but
 * "n" and "t", and none at all for "y". Read from the dictionary instead, by summing word frequencies over
 * every word that starts with the prefix and the candidate letter.
 *
 * The two are mixed ([LAMBDA] dictionary, the rest [LetterOdds]) so that a word the dictionary does not
 * have, a name or a slang spelling, is never made impossible: the letter odds alone still carry it.
 *
 * Replayed over a week of the person's tap log (Dec 13 to 20 2026, same 4-to-1 bar): rule 2 left 406
 * letters on the wrong key, this left 338, and the step moved a right key away 12 times against 11. It
 * changes nothing for the first letter of a word, where there is no prefix.
 */
class PrefixLetterOdds(val index: TouchBeamDecoder.PrefixIndex) {

    /** Running sums of word weights in [index]'s order, so any prefix range is summed in O(1). */
    private val cum = DoubleArray(index.words.size + 1).also { a ->
        val hasFreqs = index.freqs.size == index.words.size
        for (i in index.words.indices) a[i + 1] = a[i] + weight(if (hasFreqs) index.freqs[i] else 0)
    }

    /** The words that start with one prefix, and their total weight not counting the prefix itself. */
    class Context internal constructor(val lo: Int, val hi: Int, val depth: Int, val total: Double)

    /**
     * The context for [prefix], or null when there is nothing to go on: an empty prefix, one no dictionary
     * word continues, or a character the dictionary does not use.
     */
    fun contextFor(prefix: CharSequence?): Context? {
        if (prefix.isNullOrEmpty()) return null
        val p = prefix.toString().lowercase()
        val packed = index.rangeOf(p)
        if (packed < 0) return null
        val lo = (packed ushr 32).toInt()
        val hi = (packed and 0xFFFFFFFFL).toInt()
        var total = cum[hi] - cum[lo]
        // The word that is exactly the prefix sorts first and ends here: it says nothing about the next letter.
        if (index.words[lo].length == p.length) total -= cum[lo + 1] - cum[lo]
        if (total <= 0.0) return null
        return Context(lo, hi, p.length, total)
    }

    /** Share of [ctx]'s weight in words whose next letter is [c] (0 when none). */
    fun share(ctx: Context, c: Char): Double {
        val packed = index.narrow(ctx.lo, ctx.hi, ctx.depth, c.lowercaseChar())
        if (packed < 0) return 0.0
        val a = (packed ushr 32).toInt()
        val b = (packed and 0xFFFFFFFFL).toInt()
        return (cum[b] - cum[a]) / ctx.total
    }

    /** The dictionary frequency (0..255) of [word], or 0 when the dictionary does not have it. */
    fun freqOf(word: String): Int {
        val w = word.lowercase()
        val packed = index.rangeOf(w)
        if (packed < 0 || index.freqs.size != index.words.size) return 0
        val lo = (packed ushr 32).toInt()
        return if (index.words[lo] == w) index.freqs[lo] else 0
    }

    /** ln of the mixed odds of [c] next: [LAMBDA] × [share] plus the rest × exp([letterOddsLn]). */
    fun ln(ctx: Context, c: Char, letterOddsLn: Float): Float {
        val mixed = LAMBDA * share(ctx, c) + (1.0 - LAMBDA) * exp(letterOddsLn.toDouble())
        return kotlin.math.ln(mixed).toFloat()
    }

    companion object {
        /** How much the dictionary counts against [LetterOdds]; 0.8 was best in the replay. */
        const val LAMBDA = 0.8

        /** A word's weight from its dictionary frequency (0..255, about logarithmic): 2^(freq/16). */
        fun weight(freq: Int): Double = 2.0.pow(freq / 16.0)

        /** The table for the active language's dictionary, or null before one is loaded. */
        @Volatile
        var current: PrefixLetterOdds? = null
            private set

        /** Makes [index] the one used, unless it already is (building the sums is a pass over it). */
        fun install(index: TouchBeamDecoder.PrefixIndex) {
            if (current?.index === index) return
            current = PrefixLetterOdds(index)
        }

        /** For tests. */
        internal fun clear() { current = null }
    }
}
