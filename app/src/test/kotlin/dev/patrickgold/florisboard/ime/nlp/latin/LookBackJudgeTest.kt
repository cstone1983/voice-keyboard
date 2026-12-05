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
import kotlin.test.assertNull

/**
 * Look-back autocorrect's judge ([LookBackJudge]) over the shipped English tables: what it must fix
 * once it can see the words after, and what it must leave alone. The whole-sentence numbers are
 * [LookBackEvalTest]'s, which needs a corpus; these always run.
 */
class LookBackJudgeTest {

    private companion object {
        val freq: Map<String, Int> = EvalKeyboard.readDict("en.json")
            .filterKeys { w -> w.isNotEmpty() && w.all { it in 'a'..'z' } }
        val bigrams = NgramIndex.parse(EvalKeyboard.dictFile("en_bigrams.txt").readText())
        val trigrams = NgramIndex.parse(EvalKeyboard.dictFile("en_trigrams.txt").readText())
        val sqDistance: (Char, Char) -> Float? = { a, b ->
            val pa = EvalKeyboard.centres[a]
            val pb = EvalKeyboard.centres[b]
            if (pa == null || pb == null) null
            else (pa.first - pb.first).let { it * it } + (pa.second - pb.second).let { it * it }
        }

        fun model(blocked: (String, String) -> Boolean = { _, _ -> false }) = LookBackJudge.TableModel(
            words = { freq[it] ?: 0 },
            bigrams = bigrams,
            trigrams = trigrams,
            alphabet = ('a'..'z').toSet(),
            sqDistance = sqDistance,
            personalBlocked = blocked,
        )

        val tables = model()
    }

    private fun judge(
        sentence: String,
        at: Int,
        typed: String? = null,
        level: LookBackJudge.Level = LookBackJudge.Level.AGGRESSIVE,
        model: LookBackJudge.Model = tables,
    ): String? {
        val w = sentence.split(' ')
        return LookBackJudge.judge(
            left2 = w.getOrNull(at - 2),
            left1 = w.getOrNull(at - 1),
            shown = w[at],
            typed = typed ?: w[at],
            right1 = w.getOrNull(at + 1),
            right2 = w.getOrNull(at + 2),
            model = model,
            level = level,
        )?.word
    }

    @Test
    fun `a wrong real word is fixed once the words after it show it`() {
        assertEquals("have", judge("do you gave time to talk", at = 2))
        assertEquals("for", judge("thank you fir your help", at = 2))
    }

    @Test
    fun `a typo is fixed from both sides`() {
        assertEquals("the", judge("we went to teh store", at = 3))
        assertEquals("about", judge("we need to talk abiut it", at = 4))
    }

    @Test
    fun `a right word is left alone`() {
        assertNull(judge("do you have time to talk", at = 2))
        assertNull(judge("the meeting is in an hour", at = 3))
        assertNull(judge("can you call me back", at = 2))
        assertNull(judge("i will send it to you", at = 2))
        assertNull(judge("one of the best", at = 1))
    }

    @Test
    fun `typos only never changes a real word`() {
        assertNull(judge("do you gave time to talk", at = 2, level = LookBackJudge.Level.TYPOS_ONLY))
        assertEquals("about", judge("we need to talk abiut it", at = 4, level = LookBackJudge.Level.TYPOS_ONLY))
    }

    @Test
    fun `nothing after the word means nothing new to judge`() {
        assertNull(judge("do you gave", at = 2))
    }

    @Test
    fun `a change the person turned down is never made again`() {
        val blocking = model(blocked = { typed, candidate -> typed == "gave" && candidate == "have" })
        assertNull(judge("do you gave time to talk", at = 2, model = blocking))
    }

    @Test
    fun `a Space fix the judge cannot weigh is left alone`() {
        // Space wrote something not one edit from what was typed: no fair comparison, so no change.
        assertNull(judge("we went to the store", at = 3, typed = "xyz"))
    }
}
