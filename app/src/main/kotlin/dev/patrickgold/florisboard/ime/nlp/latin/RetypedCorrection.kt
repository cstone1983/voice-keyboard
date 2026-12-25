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
 * Voice Keyboard: backspacing over a Space correction and typing the same word again is taking it back.
 *
 * The tap log (Dec 14 to 25 2026) shows almost nobody uses the one-backspace undo (twice in 11 days):
 * a correction is taken back by deleting into the word and retyping it. That retyped word then reached
 * the same Space correction again ("gota" → "goat", undone 7 times and never blocked), and the window
 * compare that should have counted the undo saw the correction standing both times. So the retype is
 * read at the word end itself: the word before the cursor is the one the correction replaced, written
 * where it stood, and Space is about to make the very same change again.
 */
object RetypedCorrection {
    /** How long after a correction a retype of the word it replaced still counts as taking it back. */
    const val WINDOW_MS = 60_000L

    /** A Space correction as it was made: [start] is where the word began in the field. */
    data class Placed(val inserted: String, val replaced: String, val start: Int, val app: String, val atMs: Long)

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’'

    /** The word that ends at the end of [text] (letters, digits, apostrophes), or "" when there is none. */
    fun trailingWord(text: CharSequence): String {
        var i = text.length
        while (i > 0 && isWordChar(text[i - 1])) i--
        return text.subSequence(i, text.length).toString()
    }

    /**
     * True when [candidate], about to replace [composing] at this word end, would make [placed] again over
     * the word the person retyped in its place. [textBeforeCursor] ends at [cursor], an offset in the field.
     */
    fun isRetype(
        placed: Placed?,
        app: String,
        nowMs: Long,
        textBeforeCursor: CharSequence,
        cursor: Int,
        composing: CharSequence,
        candidate: String,
    ): Boolean {
        if (placed == null || placed.app != app) return false
        if (nowMs - placed.atMs > WINDOW_MS || nowMs < placed.atMs) return false
        val word = trailingWord(textBeforeCursor)
        if (word.isEmpty() || cursor - word.length != placed.start) return false
        if (!word.equals(placed.replaced.trim(), ignoreCase = true)) return false
        // What Space would leave: the composing part of the word swapped for the candidate.
        val comp = composing.toString()
        if (!word.endsWith(comp, ignoreCase = true)) return false
        val after = word.dropLast(comp.length) + candidate
        return after.equals(placed.inserted.trim(), ignoreCase = true)
    }
}
