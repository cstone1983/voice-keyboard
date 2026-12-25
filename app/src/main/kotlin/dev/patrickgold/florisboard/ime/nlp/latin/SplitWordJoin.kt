/*
 * Copyright (C) 2026 Voice Keyboard contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.ime.nlp.latin

/**
 * Voice Keyboard: a word cut in two by the space bar, where a key just above it was meant.
 *
 * The bottom letter row sits on the space bar, and a thumb aimed at n lands on it often enough to matter:
 * "willi g", "comme ts", "dis ey", "ma y" — about 26 times in four and a half days of one person's
 * typing (tap log, Dec 20 to 25 2026), 16 of them for n. The space tap itself looks like any other (same
 * spot sideways, barely higher), so the word list decides, once the second piece is finished: the two
 * pieces with one of those letters between them make a common word, and the pieces are not both words.
 * That last rule is what keeps "is it" or "go to" from ever being joined.
 */
object SplitWordJoin {
    /** The keys that touch the space bar on a QWERTY layout, most often hit first. */
    const val LETTERS = "nmbvc"

    /** The joined word must be at least this common (dictionary frequency 0..255). */
    const val MIN_JOINED_FREQ = 120

    /** A piece of two letters or more counts as a word from this frequency on. */
    const val MIN_PIECE_FREQ = 150

    /** One-letter words; any other single letter is a piece, not a word. */
    private val ONE_LETTER_WORDS = setOf("a", "i", "u")

    private fun lettersOnly(s: String) = s.isNotEmpty() && s.all { it.isLetter() }

    /** True when [piece] reads as a word of its own. */
    fun isWord(piece: String, freqOf: (String) -> Int): Boolean {
        val p = piece.lowercase()
        if (p.length == 1) return p in ONE_LETTER_WORDS
        return freqOf(p) >= MIN_PIECE_FREQ
    }

    /**
     * The word [first] and [second] were cut from, in [first]'s case, or null when they should stand.
     * [freqOf] answers dictionary frequencies (0 when unknown) for lowercase words.
     */
    fun join(first: String, second: String, freqOf: (String) -> Int): String? {
        if (!lettersOnly(first) || !lettersOnly(second)) return null
        if (first.length + second.length + 1 < 4) return null
        if (isWord(first, freqOf) && isWord(second, freqOf)) return null
        var best: String? = null
        var bestFreq = MIN_JOINED_FREQ - 1
        for (c in LETTERS) {
            val joined = first.lowercase() + c + second.lowercase()
            val f = freqOf(joined)
            if (f > bestFreq) {
                best = joined
                bestFreq = f
            }
        }
        val word = best ?: return null
        return LookBackText.matchCase(word, first)
    }
}
