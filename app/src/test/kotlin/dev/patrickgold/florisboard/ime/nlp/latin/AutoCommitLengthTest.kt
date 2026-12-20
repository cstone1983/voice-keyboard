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
    fun `same-length and one- or two-letter-shorter corrections may be swapped in`() {
        assertTrue(AutoCommitGate.lengthAllows("teh", "the"))
        assertTrue(AutoCommitGate.lengthAllows("thew", "the"))
        assertTrue(AutoCommitGate.lengthAllows("thsee", "the"))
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
        // Three letters to two is an ordinary slip.
        assertTrue(AutoCommitGate.lengthAllows("tob", "to"))
        assertTrue(AutoCommitGate.lengthAllows("ot", "to"))
    }

    @Test
    fun `longer corrections and added apostrophes or spaces are never held back`() {
        assertTrue(AutoCommitGate.lengthAllows("dont", "don't"))
        assertTrue(AutoCommitGate.lengthAllows("im", "I'm"))
        assertTrue(AutoCommitGate.lengthAllows("thisbis", "this is"))
        assertTrue(AutoCommitGate.lengthAllows("recieve", "receive"))
    }
}
