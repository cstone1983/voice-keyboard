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

import dev.patrickgold.florisboard.ime.nlp.latin.EditDiffLearner.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FixLearningGateTest {
    // Frequencies as the shipping English list has them.
    private val freq = mapOf(
        "of" to 254, "if" to 254, "on" to 254, "in" to 254, "bit" to 242, "but" to 254, "gold" to 240,
        "good" to 253, "ans" to 175, "and" to 254, "yo" to 220, "to" to 254, "ca" to 228, "can" to 254, "the" to 255,
    )
    private val f: (String) -> Int = { freq[it] ?: 0 }

    @Test
    fun `a typo that is no word is learned`() {
        assertTrue(FixLearningGate.mayLearnFix("tbe", "the", f))
        assertTrue(FixLearningGate.mayLearnFix("Tbe", "The", f))
    }

    @Test
    fun `a rare word fixed to a far commoner one is a slip`() {
        assertTrue(FixLearningGate.mayLearnFix("ans", "and", f))
        assertTrue(FixLearningGate.mayLearnFix("yo", "to", f))
        assertTrue(FixLearningGate.mayLearnFix("ca", "can", f))
    }

    @Test
    fun `one common word changed to another is rewording`() {
        assertFalse(FixLearningGate.mayLearnFix("of", "if", f))
        assertFalse(FixLearningGate.mayLearnFix("on", "in", f))
        assertFalse(FixLearningGate.mayLearnFix("bit", "but", f))
        assertFalse(FixLearningGate.mayLearnFix("gold", "good", f))
    }

    @Test
    fun `no dictionary loaded learns as before`() {
        assertTrue(FixLearningGate.mayLearnFix("of", "if") { 0 })
    }

    @Test
    fun `only keys near each other are mix-ups`() {
        assertTrue(FixLearningGate.mayLearnConfusion(1f))
        assertTrue(FixLearningGate.mayLearnConfusion(2.2f))
        assertFalse(FixLearningGate.mayLearnConfusion(4f))
        assertTrue(FixLearningGate.mayLearnConfusion(null))
    }

    @Test
    fun `far key swaps are not counted as mix-ups`() {
        val m = PersonalFixModel()
        m.noteConfusionsOf("bat", "ban") { a, b -> !(a == 't' && b == 'n') }
        assertEquals(0, m.confusionOf('t', 'n'))
        m.noteConfusionsOf("thw", "the")
        assertEquals(1, m.confusionOf('w', 'e'))
    }

    @Test
    fun `a word cut short or carried on is not a fix`() {
        assertNull(EditDiffLearner.classify(listOf("telegra"), listOf("telegr")))
        assertNull(EditDiffLearner.classify(listOf("seem"), listOf("seems")))
        assertNull(EditDiffLearner.classify(listOf("ideas"), listOf("idea")))
    }

    @Test
    fun `two letters gained or lost is part of a larger edit`() {
        assertNull(EditDiffLearner.classify(listOf("sheis"), listOf("she")))
        assertNull(EditDiffLearner.classify(listOf("restod"), listOf("rest")))
    }

    @Test
    fun `ordinary slips are still fixes`() {
        assertEquals(Event.Fixed("thw", "the"), EditDiffLearner.classify(listOf("thw"), listOf("the")))
        assertEquals(Event.Fixed("tomorow", "tomorrow"), EditDiffLearner.classify(listOf("tomorow"), listOf("tomorrow")))
        assertEquals(Event.Fixed("teh", "the"), EditDiffLearner.classify(listOf("teh"), listOf("the")))
    }
}
