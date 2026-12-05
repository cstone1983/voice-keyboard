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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookBackTextTest {

    @Test
    fun `words are found with their places, apostrophes kept only inside`() {
        val t = LookBackText.tokens("I'm 'here', ok")
        assertEquals(listOf("I'm", "here", "ok"), t.map { it.text })
        assertEquals(5, t[1].start)
        assertEquals(9, t[1].end)
    }

    @Test
    fun `context stops at punctuation and line breaks`() {
        val text = "Well, of you want it.\nThen go"
        val tokens = LookBackText.tokens(text)
        val w = LookBackText.window(text, tokens, 1) // "of"
        assertNull(w.left1)
        assertEquals("you", w.right1)
        assertEquals("want", w.right2)
        assertFalse(w.startsSentence)
        val it = LookBackText.window(text, tokens, 4) // "it"
        assertNull(it.right1)
        val then = LookBackText.window(text, tokens, 5) // "Then"
        assertNull(then.left1)
        assertTrue(then.startsSentence)
    }

    @Test
    fun `the edit rewrites the tail from the word and keeps what follows`() {
        val text = "let me know of you "
        val tokens = LookBackText.tokens(text)
        val e = LookBackText.edit(text, tokens[3], "if")
        assertEquals("of you ".length, e.deleteCount)
        assertEquals("of you ", e.oldTail)
        assertEquals("if you ", e.text)
    }

    @Test
    fun `case follows the word it replaces`() {
        assertEquals("If", LookBackText.matchCase("if", "Of"))
        assertEquals("IF", LookBackText.matchCase("if", "OF"))
        assertEquals("if", LookBackText.matchCase("if", "of"))
        assertEquals("A", LookBackText.matchCase("a", "I").uppercase())
    }

    @Test
    fun `names and words capitalized on purpose are never changed`() {
        assertTrue(LookBackText.isDeliberatelyCapitalized("Bob", startsSentence = false))
        assertTrue(LookBackText.isDeliberatelyCapitalized("iPhone", startsSentence = true))
        assertFalse(LookBackText.isDeliberatelyCapitalized("Of", startsSentence = true))
        assertFalse(LookBackText.isDeliberatelyCapitalized("of", startsSentence = false))
    }
}
