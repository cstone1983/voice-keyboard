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

class MissingApostrophesTest {
    @Test
    fun `contractions get their apostrophe`() {
        assertEquals("I'm", MissingApostrophes.formFor("im"))
        assertEquals("I've", MissingApostrophes.formFor("ive"))
        assertEquals("don't", MissingApostrophes.formFor("dont"))
        assertEquals("didn't", MissingApostrophes.formFor("didnt"))
        assertEquals("that's", MissingApostrophes.formFor("thats"))
        assertEquals("isn't", MissingApostrophes.formFor("isnt"))
    }

    @Test
    fun `a capital at the start is kept`() {
        assertEquals("Don't", MissingApostrophes.formFor("Dont"))
        assertEquals("I'm", MissingApostrophes.formFor("Im"))
    }

    @Test
    fun `words of their own are left alone`() {
        for (word in listOf("ill", "well", "were", "its", "id", "hell", "shell", "shed", "lets", "wed", "were", "the")) {
            assertNull(MissingApostrophes.formFor(word), word)
        }
    }

    @Test
    fun `spellings that look meant are left alone`() {
        assertNull(MissingApostrophes.formFor("DONT"))
        assertNull(MissingApostrophes.formFor("dOnt"))
        assertNull(MissingApostrophes.formFor("don't"))
        assertNull(MissingApostrophes.formFor("don’t"))
        assertNull(MissingApostrophes.formFor(""))
    }
}
