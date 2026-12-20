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

import kotlin.math.exp
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PrefixLetterOddsTest {
    private fun indexOf(vararg words: Pair<String, Int>): TouchBeamDecoder.PrefixIndex {
        val sorted = words.sortedBy { it.first }
        return TouchBeamDecoder.PrefixIndex(
            sorted.map { it.first }.toTypedArray(),
            IntArray(sorted.size) { sorted[it].second },
        )
    }

    private val odds = PrefixLetterOdds(
        indexOf("than" to 230, "thank" to 200, "that" to 250, "the" to 255, "then" to 220, "they" to 240, "zoo" to 150),
    )

    @Test
    fun `the next letter's share comes from the words that continue the prefix`() {
        val ctx = assertNotNull(odds.contextFor("tha"))
        val n = odds.share(ctx, 'n')
        val t = odds.share(ctx, 't')
        assertEquals(1.0, n + t, 1e-9)
        assertTrue(t > n, "that is more frequent than than + thank")
        assertEquals(0.0, odds.share(ctx, 'y'))
    }

    @Test
    fun `a word that is exactly the prefix does not count toward the next letter`() {
        val ctx = assertNotNull(odds.contextFor("the"))
        assertEquals(1.0, odds.share(ctx, 'n') + odds.share(ctx, 'y'), 1e-9)
    }

    @Test
    fun `case does not matter`() {
        val a = assertNotNull(odds.contextFor("THA"))
        val b = assertNotNull(odds.contextFor("tha"))
        assertEquals(odds.share(b, 'n'), odds.share(a, 'N'), 1e-12)
    }

    @Test
    fun `no context without a prefix the dictionary continues`() {
        assertNull(odds.contextFor(""))
        assertNull(odds.contextFor(null))
        assertNull(odds.contextFor("xq"))
        // "zoo" ends here: nothing continues it.
        assertNull(odds.contextFor("zoo"))
    }

    @Test
    fun `a letter the dictionary never has next keeps the one-letter odds share`() {
        val ctx = assertNotNull(odds.contextFor("tha"))
        val letter = -3.0f
        val expected = ln((1.0 - PrefixLetterOdds.LAMBDA) * exp(letter.toDouble())).toFloat()
        assertEquals(expected, odds.ln(ctx, 'y', letter), 1e-5f)
    }

    @Test
    fun `installing the same index again keeps the table`() {
        val index = indexOf("ab" to 200, "ac" to 100)
        try {
            PrefixLetterOdds.install(index)
            val first = PrefixLetterOdds.current
            PrefixLetterOdds.install(index)
            assertSame(first, PrefixLetterOdds.current)
        } finally {
            PrefixLetterOdds.clear()
        }
    }
}
