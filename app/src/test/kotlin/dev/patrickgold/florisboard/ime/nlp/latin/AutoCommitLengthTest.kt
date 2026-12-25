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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoCommitLengthTest {
    @Test
    fun `same-length corrections and dropped doubled letters may be swapped in`() {
        assertTrue(AutoCommitGate.lengthAllows("teh", "the"))
        assertTrue(AutoCommitGate.lengthAllows("youu", "you"))
        assertTrue(AutoCommitGate.lengthAllows("thhe", "the"))
        assertTrue(AutoCommitGate.lengthAllows("woulld", "would"))
        assertFalse(AutoCommitGate.lengthAllows("helllllo", "hello"))
        assertTrue(AutoCommitGate.lengthAllows("helllo", "hello"))
    }

    @Test
    fun `any other dropped letter is left to the strip`() {
        // Tap log Dec 20 to 25: one-letter drops were taken back 9 times out of 14.
        assertFalse(AutoCommitGate.lengthAllows("whati", "what"))
        assertFalse(AutoCommitGate.lengthAllows("uknow", "know"))
        assertFalse(AutoCommitGate.lengthAllows("thew", "the"))
        assertFalse(AutoCommitGate.lengthAllows("willi", "will"))
        assertFalse(AutoCommitGate.lengthAllows("comme", "come"))
        assertFalse(AutoCommitGate.lengthAllows("thsee", "the"))
    }

    @Test
    fun `only doubled letters count as doubled`() {
        assertTrue(AutoCommitGate.onlyDoubledLettersDropped("lettter", "letter"))
        assertFalse(AutoCommitGate.onlyDoubledLettersDropped("lettxer", "letter"))
        assertFalse(AutoCommitGate.onlyDoubledLettersDropped("sureu", "sure"))
    }

    @Test
    fun `dropping three letters or more is left to the strip`() {
        assertFalse(AutoCommitGate.lengthAllows("thinkk", "the"))
        assertFalse(AutoCommitGate.lengthAllows("abcdefg", "abcd"))
    }

    @Test
    fun `a word of four letters or more never turns into a two-letter fragment`() {
        assertFalse(AutoCommitGate.lengthAllows("exsm", "ex"))
        assertFalse(AutoCommitGate.lengthAllows("wass", "wa"))
        assertTrue(AutoCommitGate.lengthAllows("ot", "to"))
        assertTrue(AutoCommitGate.lengthAllows("too", "to"))
    }

    @Test
    fun `longer corrections and added apostrophes or spaces are never held back`() {
        assertTrue(AutoCommitGate.lengthAllows("dont", "don't"))
        assertTrue(AutoCommitGate.lengthAllows("im", "I'm"))
        assertTrue(AutoCommitGate.lengthAllows("thisbis", "this is"))
        assertTrue(AutoCommitGate.lengthAllows("recieve", "receive"))
    }
}
