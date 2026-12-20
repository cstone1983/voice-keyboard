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
 * Voice Keyboard: which hand fixes ([EditDiffLearner]) are slips worth learning, and which are the person
 * changing a word they meant.
 *
 * The word audits of Dec 9 and 20 2026 removed 129 learned fixes that taught the wrong thing. Most were
 * one ordinary word swapped for another ("of" → "if", "bit" → "but", "gold" → "good", "on" → "in"):
 * rewording, not a slip, and offered in the strip every time the first word was typed again. And 203 key
 * mix-ups were between keys nowhere near each other ("a" > "n"), from whole-word edits rather than
 * mis-taps, which made autocorrect treat far keys as near.
 *
 * Shape rules (a word cut short, two letters gained or lost) live in [EditDiffLearner.classify]; these
 * two need the dictionary and the keyboard layout.
 */
object FixLearningGate {

    /**
     * When the typed word is itself a dictionary word, the fix has to be at least this much more common
     * (on the dictionary's 0..255 scale) to count as a slip. The same margin [LatinLanguageProvider]
     * asks of a learned fix before it overrides a known word, so nothing is learned that could never be
     * used. On the shipping English list: "ans" → "and" (+79), "amd" → "and" (+68), "yo" → "to" (+34)
     * and "ca" → "can" (+26) are learned; "of" → "if" (0), "on" → "in" (0), "mr" → "me" (+5), "bit" →
     * "but" (+12) and "gold" → "good" (+13) are not.
     */
    const val MIN_FREQ_GAP = 20

    /**
     * Farthest apart, in key widths squared, two keys may be for a swap of one for the other to count as
     * a mis-tap: 1.8 key widths covers the neighbours on the same row and the rows above and below, and
     * leaves out a key two over.
     */
    const val MAX_KEY_SQ_DISTANCE = 1.8f * 1.8f

    /**
     * True when [typo] → [fix] may be learned. [freq] gives a lowercase word's dictionary frequency, 0
     * when the dictionary does not have it (or none is loaded, which learns as before).
     */
    fun mayLearnFix(typo: String, fix: String, freq: (String) -> Int): Boolean {
        val typoFreq = freq(typo.lowercase())
        if (typoFreq <= 0) return true
        return freq(fix.lowercase()) >= typoFreq + MIN_FREQ_GAP
    }

    /** True when keys [sqDistance] apart (key widths squared; null = layout unknown) may be a mis-tap. */
    fun mayLearnConfusion(sqDistance: Float?): Boolean = sqDistance == null || sqDistance <= MAX_KEY_SQ_DISTANCE
}
