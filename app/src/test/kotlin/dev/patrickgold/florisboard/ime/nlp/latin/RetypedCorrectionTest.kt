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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RetypedCorrectionTest {
    private val placed = RetypedCorrection.Placed(inserted = "goat", replaced = "gota", start = 10, app = "chat", atMs = 1_000L)

    @Test
    fun `retyping the replaced word where it stood is taking the correction back`() {
        // "I've got " + "gota" typed again after the correction was deleted.
        assertTrue(RetypedCorrection.isRetype(placed, "chat", 5_000L, "hey I gota", 10 + 4, "gota", "goat"))
    }

    @Test
    fun `only part of the word composing still counts`() {
        // Backspaced to "go" and typed "ta": only "ta" is composing, and Space would turn it into "at".
        assertTrue(RetypedCorrection.isRetype(placed, "chat", 5_000L, "hey I gota", 14, "ta", "at"))
    }

    @Test
    fun `the same typo somewhere else is a new word, not an undo`() {
        assertFalse(RetypedCorrection.isRetype(placed, "chat", 5_000L, "hey I goat and gota", 25, "gota", "goat"))
    }

    @Test
    fun `another app, a stale correction or a different change does not count`() {
        assertFalse(RetypedCorrection.isRetype(placed, "mail", 5_000L, "hey I gota", 14, "gota", "goat"))
        assertFalse(RetypedCorrection.isRetype(placed, "chat", 1_000L + RetypedCorrection.WINDOW_MS + 1, "hey I gota", 14, "gota", "goat"))
        assertFalse(RetypedCorrection.isRetype(placed, "chat", 5_000L, "hey I gota", 14, "gota", "gotta"))
        assertFalse(RetypedCorrection.isRetype(null, "chat", 5_000L, "hey I gota", 14, "gota", "goat"))
    }

    @Test
    fun `case is ignored`() {
        assertTrue(RetypedCorrection.isRetype(placed, "chat", 5_000L, "hey I Gota", 14, "Gota", "Goat"))
    }

    @Test
    fun `the trailing word keeps apostrophes`() {
        assertEquals("don't", RetypedCorrection.trailingWord("I don't"))
        assertEquals("", RetypedCorrection.trailingWord("I don't "))
    }
}
