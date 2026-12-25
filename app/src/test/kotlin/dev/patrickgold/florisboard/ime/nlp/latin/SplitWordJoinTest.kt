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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SplitWordJoinTest {
    private val dict = mapOf(
        "willing" to 230, "comments" to 228, "many" to 250, "ma" to 140, "into" to 252, "i" to 254, "to" to 254,
        "is" to 254, "it" to 254, "go" to 252, "gone" to 245, "be" to 254, "e" to 243, "g" to 237,
        "ts" to 160, "thanks" to 244, "disney" to 200, "dis" to 120, "ey" to 90, "in" to 254, "a" to 254,
        "and" to 254, "sd" to 100,
    )
    private val freq: (String) -> Int = { dict[it] ?: 0 }

    @Test
    fun `a word cut by the space bar for n is joined`() {
        assertEquals("willing", SplitWordJoin.join("willi", "g", freq))
        assertEquals("comments", SplitWordJoin.join("comme", "ts", freq))
        assertEquals("many", SplitWordJoin.join("ma", "y", freq))
        assertEquals("disney", SplitWordJoin.join("dis", "ey", freq))
    }

    @Test
    fun `two real words are never joined`() {
        assertNull(SplitWordJoin.join("i", "to", freq))
        assertNull(SplitWordJoin.join("is", "it", freq))
        assertNull(SplitWordJoin.join("a", "d", freq).also { }) // "and": a is a word, d is not, but too short
    }

    @Test
    fun `a stray single letter can still complete a word`() {
        assertEquals("gone", SplitWordJoin.join("go", "e", freq))
    }

    @Test
    fun `nothing is joined into a rare or unknown word`() {
        assertNull(SplitWordJoin.join("xq", "zz", freq))
        assertNull(SplitWordJoin.join("s", "d", freq))
    }

    @Test
    fun `the first piece's case is kept`() {
        assertEquals("Willing", SplitWordJoin.join("Willi", "g", freq))
    }

    @Test
    fun `numbers and punctuation are left alone`() {
        assertNull(SplitWordJoin.join("willi", "g2", freq))
        assertNull(SplitWordJoin.join("wil'li", "g", freq))
    }
}
