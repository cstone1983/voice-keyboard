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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Voice Keyboard: look-back autocorrect at the keyboard's end. Remembers the last few words this
 * keyboard finished (what the fingers typed and what was written), and at every word end looks again
 * at the word one and two back, now that it has words after it ([LookBackText], the judge behind
 * [Host.judge]). Also feeds the recent-words bar: the last few words, the changed ones marked, and a tap
 * that puts one back.
 *
 * ### Never on a guess about the text
 *
 * Nothing is remembered as a position. At every step the words in front of the cursor are read from the
 * editor itself and lined up with the remembered ones from the end; a word only counts while that line
 * holds. Anything that broke it (a word dictated, pasted, glided past, deleted, a cursor moved) simply
 * drops the older words, so the worst case is a word left alone, never a wrong word rewritten. A change
 * is written as one edit of the text's tail and read back; an app that did not take it is left alone
 * for the rest of the session.
 */
class LookBackController(private val host: Host) {

    interface Host {
        /** Up to [n] characters before the cursor, asked of the editor itself; null when it can't be. */
        fun textBeforeCursor(n: Int): String?
        /** Replaces the [deleteCount] characters before the cursor with [text] in one edit. */
        fun replaceBeforeCursor(deleteCount: Int, text: String): Boolean
        /** The app the field belongs to. */
        fun appKey(): String
        /** True when look-back may change words in this field now (switches, field kind, app). */
        fun mayChange(): Boolean
        /** What to write over [window]'s word, typed as [typed], or null to leave it. */
        fun judge(window: LookBackText.Window, typed: String): String?
        /** Look-back wrote [inserted] over [replaced]. */
        fun onChanged(inserted: String, replaced: String)
        /** The person put [typed] back over [wrong], a change they did not want. */
        fun onPutBack(typed: String, wrong: String)
        /**
         * The word [first] and [second] (as typed, one space apart) were cut from by a space-bar slip, or
         * null to leave them ([dev.patrickgold.florisboard.ime.nlp.latin.SplitWordJoin]).
         */
        fun joinSplit(first: String, second: String): String? = null
    }

    /** One word in the recent-words bar. [changed] when the keyboard wrote something other than was typed. */
    data class RecentWord(val id: Long, val text: String, val changed: Boolean)

    private class Rec(
        val id: Long,
        var shown: String,
        val typed: String,
        var eligible: Boolean,
        var changed: Boolean,
        var looks: Int = 0,
    )

    private data class Aligned(val rec: Rec, val tokenIndex: Int)

    private val recs = ArrayDeque<Rec>()
    private var nextId = 1L
    private val badApps = HashSet<String>()
    private var undoable: Long? = null

    private val _recent = MutableStateFlow<List<RecentWord>>(emptyList())
    val recent: StateFlow<List<RecentWord>> = _recent.asStateFlow()

    private val _lastActivity = MutableStateFlow(0L)

    /**
     * When the person last touched the keyboard (a key, a glide, a tap in the bar), in wall-clock
     * milliseconds. The bar clears its words [BAR_TIMEOUT_MS] after it: a message sent with the app's own
     * button empties the field without a word end, so nothing else would tell the bar its words are gone.
     */
    val lastActivity: StateFlow<Long> = _lastActivity.asStateFlow()

    /** A keystroke, a glide or a tap: restarts the bar's timeout. */
    fun noteActivity(at: Long = System.currentTimeMillis()) {
        _lastActivity.value = at
    }

    /**
     * A word just ended: [typed] is what the fingers wrote, [shown] what stands now (a Space fix, or
     * [typed]). [eligible] is false for anything look-back must never change.
     */
    fun noteWord(typed: String, shown: String, eligible: Boolean) {
        if (shown.isBlank()) return
        recs.addLast(
            Rec(
                id = nextId++,
                shown = shown,
                typed = typed.ifBlank { shown },
                eligible = eligible && typed.isNotBlank(),
                changed = typed.isNotBlank() && !typed.equals(shown, ignoreCase = true),
            ),
        )
        while (recs.size > MAX_RECS) recs.removeFirst()
    }

    /** A word that was placed whole (picked from the strip, glided): context for others, never changed. */
    fun notePlaced(text: String) {
        for (word in LookBackText.tokens(text)) noteWord(word.text, word.text, eligible = false)
    }

    /** A new field: nothing remembered belongs to it. */
    fun reset() {
        recs.clear()
        undoable = null
        _recent.value = emptyList()
    }

    /** Any keystroke but a backspace lets the one-keystroke undo go. */
    fun letUndoGo() {
        undoable = null
    }

    /** True while a backspace would put back the change the last word end made. */
    val hasUndo: Boolean get() = undoable != null

    /**
     * Run once the boundary after a word (space, punctuation, or the last word before Enter) is in the
     * editor: re-judges the word one back and the word two back, and changes at most one of them.
     */
    fun afterWordEnd() {
        undoable = null
        val text = host.textBeforeCursor(SNAPSHOT) ?: return reset()
        val tokens = LookBackText.tokens(text)
        val aligned = align(text, tokens)
        publish(aligned, tokens)
        if (aligned.isEmpty() || !host.mayChange() || host.appKey() in badApps) return
        if (joinLastTwo(text, tokens, aligned)) return
        for (back in 1..2) {
            val k = aligned.size - 1 - back
            if (k < 0) break
            val (rec, ti) = aligned[k]
            if (!rec.eligible || rec.looks >= MAX_LOOKS) continue
            val window = LookBackText.window(text, tokens, ti)
            if (window.right1 == null) continue
            if (LookBackText.isDeliberatelyCapitalized(window.target.text, window.startsSentence)) {
                rec.eligible = false
                continue
            }
            rec.looks++
            val replacement = host.judge(window, rec.typed) ?: continue
            if (replacement == window.target.text) continue
            if (write(text, tokens[ti], replacement)) {
                val old = window.target.text
                rec.shown = replacement
                rec.changed = !replacement.equals(rec.typed, ignoreCase = true)
                rec.eligible = false
                host.onChanged(inserted = replacement, replaced = old)
                undoable = rec.id
                // The text changed under the snapshot: read it again for the bar.
                host.textBeforeCursor(SNAPSHOT)?.let { now ->
                    val nowTokens = LookBackText.tokens(now)
                    publish(align(now, nowTokens), nowTokens)
                }
            }
            return
        }
    }

    /**
     * The word just finished and the one before it, typed one space apart, as the two halves of a word the
     * space bar cut: written back as that word, in one edit, with a backspace or a tap in the bar to undo it.
     * Only words typed key by key, and only the pair that has just been completed.
     */
    private fun joinLastTwo(text: String, tokens: List<LookBackText.Token>, aligned: List<Aligned>): Boolean {
        if (aligned.size < 2) return false
        val (first, t1) = aligned[aligned.size - 2]
        val (second, t2) = aligned[aligned.size - 1]
        if (!first.eligible || !second.eligible) return false
        if (t2 != tokens.size - 1 || t1 != t2 - 1) return false
        if (text.substring(tokens[t1].end, tokens[t2].start) != " ") return false
        val joined = host.joinSplit(first.typed, second.typed) ?: return false
        val old = text.substring(tokens[t1].start, tokens[t2].end)
        if (joined == old) return false
        if (!writeSpan(text, tokens[t1].start, tokens[t2].end, joined)) return false
        recs.removeLast()
        recs.removeLast()
        val rec = Rec(
            id = nextId++,
            shown = joined,
            typed = "${first.typed} ${second.typed}",
            eligible = false,
            changed = true,
        )
        recs.addLast(rec)
        host.onChanged(inserted = joined, replaced = old)
        undoable = rec.id
        host.textBeforeCursor(SNAPSHOT)?.let { now ->
            val nowTokens = LookBackText.tokens(now)
            publish(align(now, nowTokens), nowTokens)
        }
        return true
    }

    /** Backspace right after the word end that made a change: put it back. True when it did. */
    fun undoLast(): Boolean {
        val id = undoable ?: return false
        undoable = null
        return putBack(id)
    }

    /** A tap on a changed word in the bar: put back what was typed. True when it did. */
    fun putBack(id: Long): Boolean {
        val text = host.textBeforeCursor(SNAPSHOT) ?: return false
        val tokens = LookBackText.tokens(text)
        val aligned = align(text, tokens)
        val (rec, ti) = aligned.firstOrNull { it.rec.id == id } ?: return false
        if (!rec.changed) return false
        val wrong = tokens[ti].text
        if (!write(text, tokens[ti], rec.typed)) return false
        rec.shown = rec.typed
        rec.changed = false
        rec.eligible = false
        if (undoable == id) undoable = null
        host.onPutBack(typed = rec.typed, wrong = wrong)
        host.textBeforeCursor(SNAPSHOT)?.let { now ->
            val nowTokens = LookBackText.tokens(now)
            publish(align(now, nowTokens), nowTokens)
        }
        return true
    }

    /** Writes [replacement] over [target] as one edit of the tail, and checks the editor took it. */
    private fun write(text: String, target: LookBackText.Token, replacement: String): Boolean =
        writeSpan(text, target.start, target.end, replacement)

    /** Writes [replacement] over text[[start], [end]) as one edit of the tail, and checks the editor took it. */
    private fun writeSpan(text: String, start: Int, end: Int, replacement: String): Boolean {
        val oldTail = text.substring(start)
        val edit = LookBackText.Edit(deleteCount = oldTail.length, oldTail = oldTail, text = replacement + text.substring(end))
        if (edit.deleteCount > MAX_TAIL) return false
        if (!host.replaceBeforeCursor(edit.deleteCount, edit.text)) return false
        val back = host.textBeforeCursor(edit.text.length)
        if (back != edit.text) {
            // The app did not take the edit as written. Leave this app alone from now on, and forget
            // the words: what stands in the editor is no longer known.
            badApps.add(host.appKey())
            reset()
            return false
        }
        return true
    }

    /**
     * Lines the remembered words up with [tokens] from the end and forgets those that no longer stand.
     * The first word of a cut-off snapshot may be cut too, so it never counts.
     */
    private fun align(text: String, tokens: List<LookBackText.Token>): List<Aligned> {
        val out = ArrayList<Aligned>()
        var t = tokens.size - 1
        var r = recs.size - 1
        while (t >= 0 && r >= 0 && tokens[t].text.equals(recs[r].shown, ignoreCase = true)) {
            if (t == 0 && tokens[0].start == 0 && text.length >= SNAPSHOT) break
            out.add(Aligned(recs[r], t))
            t--; r--
        }
        repeat(r + 1) { recs.removeFirst() }
        out.reverse()
        return out
    }

    private fun publish(aligned: List<Aligned>, tokens: List<LookBackText.Token>) {
        noteActivity()
        _recent.value = aligned.takeLast(BAR_WORDS).map { (rec, ti) ->
            RecentWord(id = rec.id, text = tokens[ti].text, changed = rec.changed)
        }
    }

    companion object {
        /** How long the bar keeps its words after the last keystroke. */
        const val BAR_TIMEOUT_MS = 10_000L

        private const val SNAPSHOT = 240
        private const val MAX_TAIL = 160
        private const val MAX_RECS = 12
        private const val MAX_LOOKS = 2
        private const val BAR_WORDS = 5
    }
}
