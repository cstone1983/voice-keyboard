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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TouchHabitModelTest {
    // One row "v b n", keys one width apart, centres at x = 0, 1, 2.
    private val layout = KeyProximityInfo.Layout(
        intArrayOf('v'.code, 'b'.code, 'n'.code),
        floatArrayOf(0f, 1f, 2f),
        floatArrayOf(0f, 0f, 0f),
    )
    private val chars = charArrayOf('v', 'b', 'n')
    private val centers = floatArrayOf(0f, 0f, 1f, 0f, 2f, 0f)

    private val spaceLayout = KeyProximityInfo.Layout(
        intArrayOf('v'.code, ' '.code),
        floatArrayOf(0f, 0f),
        floatArrayOf(0f, 1f),
    )

    // This person's space bar lands high, right under the touch below.
    private fun teachSpaceUp(m: TouchHabitModel) =
        repeat(12) { m.learn("v ", floatArrayOf(0f, 0f, 0f, 0.6f), spaceLayout, split = true) }

    private fun TouchHabitModel.teachV(dx: Float, times: Int) =
        repeat(times) { learn("vv", floatArrayOf(dx, 0f, dx, 0f), layout, split = true) }

    @Test
    fun `an offset is used only after enough samples`() {
        val m = TouchHabitModel()
        m.teachV(0.25f, 5) // 10 samples
        assertNull(m.offsetOf('v', split = true))
        m.teachV(0.25f, 1) // 12
        assertEquals(0.25f, assertNotNull(m.offsetOf('v', split = true))[0], 1e-4f)
    }

    @Test
    fun `a touch just over the edge is read as the key this person aims for`() {
        val m = TouchHabitModel()
        m.teachV(0.35f, 10) // capped at 0.30
        // 0.55 is inside "b" (hit index 1), but this person's "v" lands at 0.30, and after "e" a "v"
        // ("even", "every") is far likelier than a "b": moved.
        assertEquals(0, m.pick(0.55f, 0f, chars, centers, hit = 1, split = true, prev = 'e'))
        // Well inside "b": stays "b".
        assertEquals(-1, m.pick(0.95f, 0f, chars, centers, hit = 1, split = true, prev = 'e'))
    }

    @Test
    fun `the same edge touch stays when the letter before makes the key hit likelier`() {
        val m = TouchHabitModel()
        m.teachV(0.35f, 10)
        // At the start of a word "b" is far commoner than "v": being nearer the aim point is not enough.
        assertEquals(-1, m.pick(0.55f, 0f, chars, centers, hit = 1, split = true, prev = null))
        // The runner-up and margin are still reported for the tap log.
        val d = m.decide(0.55f, 0f, chars, centers, hit = 1, split = true, prev = null)
        assertEquals(0, d.alt)
        assertTrue(d.margin < kotlin.math.ln(TouchHabitModel.MIN_ODDS))
    }

    @Test
    fun `a clear tap on the other key still goes there`() {
        val m = TouchHabitModel()
        m.teachV(0.35f, 10)
        // Halfway into "b" from "v" but right on this person's "v" aim point, after "i" ("give", "live").
        assertEquals(0, m.pick(0.52f, 0f, chars, centers, hit = 1, split = true, prev = 'i'))
    }

    @Test
    fun `nothing learned means no move`() {
        val m = TouchHabitModel()
        val d = m.decide(0.51f, 0f, chars, centers, hit = 1, split = true, prev = 'e')
        assertEquals(-1, d.index)
        assertEquals(-1, d.alt)
    }

    @Test
    fun `the space bar is never a target`() {
        val m = TouchHabitModel()
        val c = charArrayOf('v', ' ')
        val cs = floatArrayOf(0f, 0f, 0f, 1f)
        teachSpaceUp(m)
        assertEquals(-1, m.pick(0f, 0.55f, c, cs, hit = 0, split = true, prev = 'e'))
    }

    @Test
    fun `split and normal keyboards are learned apart`() {
        val m = TouchHabitModel()
        m.teachV(0.35f, 10)
        assertNull(m.offsetOf('v', split = false))
        assertEquals(-1, m.pick(0.55f, 0f, chars, centers, hit = 1, split = false, prev = 'e'))
    }

    @Test
    fun `letter odds follow the letter before`() {
        // "u" after "q" is near certain; "q" after "q" is not.
        val qu = assertNotNull(LetterOdds.ln('q', 'u'))
        val qq = assertNotNull(LetterOdds.ln('q', 'q'))
        assertTrue(qu > qq + 3f)
        // Upper case reads as lower case; anything outside a-z has no odds.
        assertEquals(LetterOdds.ln('t', 'h'), LetterOdds.ln('T', 'H'))
        assertNull(LetterOdds.ln('t', 'é'))
        // Something that is not a letter before reads as the start of a word.
        assertEquals(LetterOdds.ln(null, 't'), LetterOdds.ln('\'', 't'))
        // Each row is a probability distribution.
        for (prev in listOf<Char?>(null, 'a', 'q', 'z')) {
            val sum = ('a'..'z').sumOf { kotlin.math.exp(LetterOdds.ln(prev, it)!!.toDouble()) }
            assertEquals(1.0, sum, 0.02)
        }
    }

    @Test
    fun `taps the habit step moved are not learned from`() {
        TouchTrace.reset()
        TouchTrace.pendingTapNormalizedForTest(0.1f, 0f)
        TouchTrace.commit("v")
        TouchTrace.pendingTapNormalizedForTest(0.6f, 0f, movedByHabit = true)
        TouchTrace.commit("v")
        val all = assertNotNull(TouchTrace.pointsFor("vv"))
        assertEquals(0.6f, all[2], 1e-6f)
        val learnable = assertNotNull(TouchTrace.learnablePointsFor("vv"))
        assertEquals(0.1f, learnable[0], 1e-6f)
        assertTrue(learnable[2].isNaN() && learnable[3].isNaN())
        assertEquals('v', TouchTrace.lastChar())
        val m = TouchHabitModel()
        repeat(12) { m.learn("vv", learnable, layout, split = true) }
        // Only the first tap counted: 12 samples at 0.1, none at 0.6.
        assertEquals(0.1f, assertNotNull(m.offsetOf('v', true))[0], 1e-4f)
        TouchTrace.reset()
        assertNull(TouchTrace.lastChar())
    }

    @Test
    fun `offsets are capped and far taps ignored`() {
        val m = TouchHabitModel()
        repeat(10) { m.learn("vv", floatArrayOf(0.9f, 0f, 0.9f, 0f), layout, split = true) }
        assertEquals(TouchHabitModel.MAX_SHIFT_X, assertNotNull(m.offsetOf('v', true))[0], 1e-4f)
        val far = TouchHabitModel()
        repeat(10) { far.learn("vv", floatArrayOf(1.9f, 0f, 1.9f, 0f), layout, split = true) }
        assertNull(far.offsetOf('v', true))
    }

    @Test
    fun `a reshaped key does not teach its own reshaping`() {
        val m = TouchHabitModel()
        // The key is drawn 0.15 to the right and the person taps right on the drawn key: nothing to learn.
        repeat(10) { m.learn("vv", floatArrayOf(0.15f, 0f, 0.15f, 0f), layout, split = true) { floatArrayOf(0.15f, 0f) } }
        assertEquals(0f, assertNotNull(m.offsetOf('v', true))[0], 1e-4f)
    }

    @Test
    fun `json round trip and merge keeps the key with more samples`() {
        val a = TouchHabitModel().apply { teachV(0.2f, 10) }
        val b = TouchHabitModel().apply { teachV(-0.1f, 5); loadJson(toJson()) }
        b.merge(a.toJson())
        assertEquals(0.2f, assertNotNull(b.offsetOf('v', true))[0], 1e-3f)
    }

    // Rule 3: the word typed so far. "than", "thank" and "that" are the only words after "tha".
    private val thaOdds = PrefixLetterOdds(
        TouchBeamDecoder.PrefixIndex(arrayOf("than", "thank", "that"), intArrayOf(230, 200, 250)),
    )

    @Test
    fun `the word so far moves a touch the letter before alone would leave`() {
        val m = TouchHabitModel()
        m.teachV(0f, 12)
        // 0.35 past "b" toward "n": after "a" an "n" is likelier, but not 4 times over at this distance.
        assertEquals(-1, m.pick(1.35f, 0f, chars, centers, hit = 1, split = true, prev = 'a', odds = null))
        // After "tha" no word goes on with "b": moved to "n".
        assertEquals(2, m.pick(1.35f, 0f, chars, centers, hit = 1, split = true, prev = 'a', wordSoFar = "tha", odds = thaOdds))
    }

    @Test
    fun `a word the dictionary does not continue falls back to the letter before`() {
        val m = TouchHabitModel()
        m.teachV(0f, 12)
        val rule2 = m.decide(1.35f, 0f, chars, centers, hit = 1, split = true, prev = 'a', odds = null)
        val rule3 = m.decide(1.35f, 0f, chars, centers, hit = 1, split = true, prev = 'a', wordSoFar = "xqa", odds = thaOdds)
        assertEquals(rule2, rule3)
    }

    @Test
    fun `the first letter of a word is decided as before`() {
        val m = TouchHabitModel()
        m.teachV(0f, 12)
        val rule2 = m.decide(1.35f, 0f, chars, centers, hit = 1, split = true, prev = null, odds = null)
        val rule3 = m.decide(1.35f, 0f, chars, centers, hit = 1, split = true, prev = null, wordSoFar = "", odds = thaOdds)
        assertEquals(rule2, rule3)
    }
}
