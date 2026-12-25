/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.ime.keyboard

import dev.patrickgold.florisboard.ime.nlp.latin.LookBackText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Look-back's keyboard side ([LookBackController]) over a fake editor: it changes only words it can
 * line up with what it remembers, writes one tail edit, and puts a change back on a tap or a backspace.
 */
class LookBackControllerTest {

    /** An editor holding [text], with the cursor at its end, and a judge that knows a few fixes. */
    private class FakeHost(var text: String = "") : LookBackController.Host {
        val fixes = mutableMapOf("gave" to "have")
        var allowed = true
        var garble = false
        val changed = mutableListOf<Pair<String, String>>()
        val putBack = mutableListOf<Pair<String, String>>()

        override fun textBeforeCursor(n: Int) = text.takeLast(n)
        override fun replaceBeforeCursor(deleteCount: Int, text: String): Boolean {
            this.text = this.text.dropLast(deleteCount) + if (garble) text.uppercase() else text
            return true
        }
        override fun appKey() = "app"
        override fun mayChange() = allowed
        override fun judge(window: LookBackText.Window, typed: String): String? =
            fixes[window.target.text.lowercase()]?.let { LookBackText.matchCase(it, window.target.text) }
        override fun onChanged(inserted: String, replaced: String) { changed += inserted to replaced }
        override fun onPutBack(typed: String, wrong: String) { putBack += typed to wrong }
        val joins = mutableMapOf("willi g" to "willing")
        override fun joinSplit(first: String, second: String): String? = joins["$first $second"]
    }

    /** Types [words] the way the keyboard ends them: the word, then a space, then the word end. */
    private fun LookBackController.type(host: FakeHost, vararg words: String) {
        for (w in words) {
            host.text += "$w "
            noteWord(typed = w, shown = w, eligible = true)
            afterWordEnd()
        }
    }

    @Test
    fun `a word is changed once a word follows it, and shown changed in the bar`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "do", "you", "gave")
        assertEquals("do you gave ", host.text)
        c.type(host, "time")
        assertEquals("do you have time ", host.text)
        assertEquals(listOf("have" to "gave"), host.changed)
        val bar = c.recent.value
        assertEquals(listOf("do", "you", "have", "time"), bar.map { it.text })
        assertEquals(listOf(false, false, true, false), bar.map { it.changed })
    }

    @Test
    fun `a tap on a changed word puts back what was typed`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "do", "you", "gave", "time", "to")
        val id = c.recent.value.first { it.changed }.id
        assertTrue(c.putBack(id))
        assertEquals("do you gave time to ", host.text)
        assertEquals(listOf("gave" to "have"), host.putBack)
        assertFalse(c.recent.value.any { it.changed })
        // Not changed again on later word ends.
        c.type(host, "talk")
        assertEquals("do you gave time to talk ", host.text)
    }

    @Test
    fun `a backspace right after the change undoes it, and only then`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "do", "you", "gave", "time")
        assertTrue(c.hasUndo)
        assertTrue(c.undoLast())
        assertEquals("do you gave time ", host.text)

        val host2 = FakeHost()
        val c2 = LookBackController(host2)
        c2.type(host2, "do", "you", "gave", "time")
        c2.letUndoGo()
        assertFalse(c2.undoLast())
        assertEquals("do you have time ", host2.text)
    }

    @Test
    fun `words it cannot line up are left alone`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "do", "you")
        // Something the keyboard did not type lands in the editor (a paste, dictation).
        host.text += "gave "
        c.type(host, "time")
        assertEquals("do you gave time ", host.text)
        assertTrue(host.changed.isEmpty())
    }

    @Test
    fun `nothing is changed where changes are not allowed`() {
        val host = FakeHost().apply { allowed = false }
        val c = LookBackController(host)
        c.type(host, "do", "you", "gave", "time")
        assertEquals("do you gave time ", host.text)
    }

    @Test
    fun `an app that does not take the edit as written is left alone after`() {
        val host = FakeHost().apply { garble = true }
        val c = LookBackController(host)
        c.type(host, "do", "you", "gave", "time")
        host.garble = false
        host.text = "we gave "
        c.reset()
        c.noteWord("we", "we", true)
        c.noteWord("gave", "gave", true)
        c.type(host, "it")
        assertEquals("we gave it ", host.text)
    }

    @Test
    fun `a word placed whole is context only`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "do", "you")
        host.text += "gave "
        c.notePlaced("gave")
        c.afterWordEnd()
        c.type(host, "time")
        assertEquals("do you gave time ", host.text)
    }

    @Test
    fun `every word end and keystroke restarts the bar's timeout`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.noteActivity(at = 5L)
        assertEquals(5L, c.lastActivity.value)
        c.type(host, "do")
        assertTrue(c.lastActivity.value > 5L)
    }

    @Test
    fun `a word cut by the space bar is joined when its second half ends`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "are", "you", "willi")
        assertEquals("are you willi ", host.text)
        c.type(host, "g")
        assertEquals("are you willing ", host.text)
        assertEquals(listOf("willing" to "willi g"), host.changed)
        assertEquals(listOf("are", "you", "willing"), c.recent.value.map { it.text })
        assertTrue(c.recent.value.last().changed)
        // A backspace right away puts both halves back.
        assertTrue(c.undoLast())
        assertEquals("are you willi g ", host.text)
    }

    @Test
    fun `the halves of the word as it stands are what count, after an autocorrect of the first`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "are", "you")
        // Space turned "willi" into "will"; the typed half is still "willi".
        host.text += "will "
        c.noteWord(typed = "willi", shown = "will", eligible = true)
        c.afterWordEnd()
        c.type(host, "g")
        assertEquals("are you willing ", host.text)
    }

    @Test
    fun `words that were not typed key by key are never joined`() {
        val host = FakeHost()
        val c = LookBackController(host)
        c.type(host, "are", "you")
        host.text += "willi "
        c.noteWord(typed = "willi", shown = "willi", eligible = false)
        c.afterWordEnd()
        c.type(host, "g")
        assertEquals("are you willi g ", host.text)
    }
}
