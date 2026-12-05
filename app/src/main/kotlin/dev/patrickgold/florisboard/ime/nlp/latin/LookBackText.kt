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

/**
 * Voice Keyboard: the text side of look-back autocorrect ([LookBackJudge]), kept free of Android so it
 * can be tested on its own: where the words in front of the cursor are, which of them are context for a
 * word, and the exact edit that changes one of them.
 */
object LookBackText {

    /** A word in the text, [start] inclusive and [end] exclusive. */
    data class Token(val text: String, val start: Int, val end: Int)

    /** The word at [target] and up to two words either side that count as its context (null where none). */
    data class Window(
        val left2: String?,
        val left1: String?,
        val target: Token,
        val right1: String?,
        val right2: String?,
        /** True when the word is the first of the text or follows a sentence end (. ! ? or a new line). */
        val startsSentence: Boolean,
    )

    /** The rewrite of the text's tail: delete [deleteCount] characters before the cursor, write [text]. */
    data class Edit(val deleteCount: Int, val oldTail: String, val text: String)

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’'

    /** Every word in [text], in order. An apostrophe belongs to a word only between two letters. */
    fun tokens(text: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < text.length) {
            if (!isWordChar(text[i])) { i++; continue }
            val start = i
            while (i < text.length && isWordChar(text[i])) i++
            var s = start
            var e = i
            while (s < e && !text[s].isLetterOrDigit()) s++
            while (e > s && !text[e - 1].isLetterOrDigit()) e--
            if (e > s) out.add(Token(text.substring(s, e), s, e))
        }
        return out
    }

    /**
     * The words around `tokens[index]` that may be read as its context: only across plain spaces, the
     * rule the corpus tables were counted under, so a comma, a full stop or a line break ends it.
     */
    fun window(text: String, tokens: List<Token>, index: Int): Window {
        fun joined(a: Int, b: Int): Boolean {
            if (a < 0 || b >= tokens.size) return false
            val gap = text.substring(tokens[a].end, tokens[b].start)
            return gap.isNotEmpty() && gap.all { it == ' ' }
        }
        val l1 = if (joined(index - 1, index)) tokens[index - 1].text else null
        val l2 = if (l1 != null && joined(index - 2, index - 1)) tokens[index - 2].text else null
        val r1 = if (joined(index, index + 1)) tokens[index + 1].text else null
        val r2 = if (r1 != null && joined(index + 1, index + 2)) tokens[index + 2].text else null
        val before = if (index == 0) text.substring(0, tokens[0].start) else text.substring(tokens[index - 1].end, tokens[index].start)
        val startsSentence = index == 0 || before.any { it == '.' || it == '!' || it == '?' || it == '\n' }
        return Window(l2, l1, tokens[index], r1, r2, startsSentence)
    }

    /** The edit that writes [replacement] over [target], everything after it staying as it is. */
    fun edit(text: String, target: Token, replacement: String): Edit {
        val oldTail = text.substring(target.start)
        return Edit(
            deleteCount = oldTail.length,
            oldTail = oldTail,
            text = replacement + text.substring(target.end),
        )
    }

    /** [word] in the case [like] was written in: all capitals, a capital first letter, or as it is. */
    fun matchCase(word: String, like: String): String = when {
        like.length > 1 && like.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase()
        like.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.uppercaseChar() }
        else -> word
    }

    /**
     * True when [word]'s capitals say it is a name or written that way on purpose: any capital past the
     * first letter, or a capital first letter where no sentence starts. Such a word is never changed.
     */
    fun isDeliberatelyCapitalized(word: String, startsSentence: Boolean): Boolean {
        if (word.drop(1).any { it.isUpperCase() }) return true
        return word.firstOrNull()?.isUpperCase() == true && !startsSentence
    }
}
