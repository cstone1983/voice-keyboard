/*
 * Copyright (C) 2026 Voice Keyboard contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.vk.learning

/**
 * Voice Keyboard: guards around the automatic cleanup (a small local model that improvises when it is
 * given almost nothing, server finding 2026-11-14), and spoken punctuation before it.
 */
object VkCleanup {
    const val MIN_INPUT_CHARS = 3
    const val TEMPERATURE = 0.2

    /** Whether the transcription is worth sending to cleanup at all. */
    fun shouldClean(input: String): Boolean = input.trim().length >= MIN_INPUT_CHARS

    /** The longest transcription (in words) that may skip cleanup when there is nothing to clean. */
    const val SKIP_MAX_WORDS = 15

    /** Words that only fill a pause, which cleanup exists to take out. */
    private val FILLERS = setOf("um", "umm", "uh", "uhh", "uhm", "er", "erm", "hmm", "hm", "mm", "mhm", "ah", "eh")

    /**
     * Whether cleanup would have nothing to do: a short transcription with no filler word, no word said
     * twice in a row, and no "like" or "so" at its start. Cleanup on the voice server takes about 1.7 s on a
     * short clip and changed no words in 77 % of the clips under 5 s (dictation history, Nov 25 to Dec 20
     * 2026), so those go in as Whisper wrote them, tidied by [tidy].
     */
    fun nothingToClean(input: String): Boolean {
        val ws = words(input).map(::norm).filter { it.isNotEmpty() }
        if (ws.isEmpty() || ws.size > SKIP_MAX_WORDS) return false
        if (ws.any { it in FILLERS }) return false
        if (ws.first() == "like" || ws.first() == "so") return false
        for (i in 1 until ws.size) if (ws[i] == ws[i - 1]) return false
        val lower = " " + ws.joinToString(" ") + " "
        if (" you know " in lower || " i mean " in lower) return false
        return true
    }

    /** What cleanup would still have done to a transcription with nothing to clean: a capital to start. */
    fun tidy(input: String): String {
        val t = input.trim()
        val i = t.indexOfFirst { it.isLetter() }
        if (i < 0 || !t[i].isLowerCase()) return t
        return t.substring(0, i) + t[i].uppercaseChar() + t.substring(i + 1)
    }

    /** Answer budget: about twice the input in tokens (≈ 4 characters a token), plus room. */
    fun maxTokens(input: String): Int = input.length / 2 + 50

    /** True when the cleanup output can be used; otherwise the raw transcription goes in. */
    fun isSane(input: String, output: String): Boolean = rejectReason(input, output) == null

    /**
     * Why a cleanup answer must not be used, or null when it may. The cleanup may only remove fillers and fix
     * grammar and punctuation, so its answer must not grow (server finding 2026-11-14: a style note was copied
     * into the text as a whole new sentence):
     * - empty, "text", or `<text>` tags;
     * - more words than the raw text + 2, or more sentences than the raw text;
     * - a sentence whose words are mostly (> 60 %) not in the raw text;
     * - shorter than half of the raw text.
     */
    fun rejectReason(input: String, output: String): String? {
        val out = output.trim()
        if (out.isEmpty()) return "empty"
        if (out.equals("text", ignoreCase = true)) return "text"
        if (out.contains("<text", ignoreCase = true) || out.contains("</text", ignoreCase = true)) return "tags"
        val rawWords = words(input)
        val outWords = words(out)
        if (outWords.size > rawWords.size + 2) return "more_words"
        if (sentences(out).size > sentences(input).size.coerceAtLeast(1)) return "more_sentences"
        val known = rawWords.map(::norm).toSet()
        for (s in sentences(out)) {
            val ws = words(s).map(::norm).filter { it.isNotEmpty() }
            if (ws.size < 2) continue
            val unknown = ws.count { it !in known }
            if (unknown.toDouble() / ws.size > 0.6) return "new_sentence"
        }
        if (out.length < input.trim().length * 0.5) return "too_short"
        return null
    }

    private fun words(s: String) = s.split(Regex("\\s+")).filter { w -> w.any { it.isLetterOrDigit() } }

    private fun norm(w: String) = w.trim { !it.isLetterOrDigit() }.lowercase()

    /** Sentences: pieces ending in . ! ? or a line break, that contain a letter or digit. */
    private fun sentences(s: String) =
        s.split(Regex("(?<=[.!?])\\s+|\\n+")).map { it.trim() }.filter { p -> p.any { it.isLetterOrDigit() } }

    private val SPOKEN = listOf(
        Regex("""\s*,?\s*\b(new paragraph)\b[.,]?\s*""", RegexOption.IGNORE_CASE) to "\n\n",
        Regex("""\s*,?\s*\b(new line|newline)\b[.,]?\s*""", RegexOption.IGNORE_CASE) to "\n",
        Regex("""\s*,?\s*\b(question mark)\b[.,?]?""", RegexOption.IGNORE_CASE) to "?",
        Regex("""\s*,?\s*\b(exclamation (?:mark|point))\b[.,!]?""", RegexOption.IGNORE_CASE) to "!",
        Regex("""\s*,?\s*\b(full stop)\b[.,]?""", RegexOption.IGNORE_CASE) to ".",
        // "period" only where it ends a sentence (followed by the end, a line break or a capital), so "a
        // trial period of two weeks" stays as it is.
        Regex("""\s*,?\s*\bperiod\b[.,]?(?=\s*$|\s*\n|\s+[A-Z])""") to ".",
        Regex("""\s*,?\s*\bPeriod\b[.,]?(?=\s*$|\s*\n)""") to ".",
        Regex("""\s*,?\s*\b(comma)\b[,.]?""", RegexOption.IGNORE_CASE) to ",",
    )

    /** "comma", "period", "question mark", "new line" … said aloud become the marks themselves. */
    fun spokenPunctuation(text: String): String {
        // Every mark this step inserts is followed by MARK until the end, so the spacing and capital fixes
        // below touch only those — never "voice.example.com", "e.g." or "Node.js" that were already there.
        var out = text
        for ((re, mark) in SPOKEN) out = re.replace(out, Regex.escapeReplacement(mark + MARK))
        // A mark that was already there next to the one just inserted ("Hi, comma, there", or a cleanup
        // that kept both the word and the mark) must not double it: keep one.
        out = out.replace(Regex("""[,;:]\s*([,.?!\n])$MARK"""), "$1$MARK")
        out = out.replace(Regex("""([.?!])\s*,$MARK"""), "$1")
        out = out.replace(Regex("""([,.?!])$MARK\s*\1(?!\1)"""), "$1$MARK")
        out = out.replace(Regex(""",$MARK\s*([.?!])"""), "$1")
        // An inserted mark directly followed by a letter gets its space ("hi,there" -> "hi, there").
        out = out.replace(Regex("""([,.?!])$MARK(?=\p{L})"""), "$1 ")
        // A capital after an inserted sentence end or line break.
        out = out.replace(Regex("""([.?!\n])$MARK(\s*)(\p{Ll})""")) { m ->
            m.groupValues[1] + m.groupValues[2] + m.groupValues[3].uppercase()
        }
        return out.replace(MARK, "").trim()
    }

    /**
     * Removes a short ending Whisper adds on its own and the person keeps deleting ("…about, Kama."),
     * from the server's list for this person ([endings], learned from their deletions). Only as a
     * sentence or clause of its own at the very end — after punctuation, or as the whole text — so a
     * name that ends a real sentence ("I met Adam.") stays. A comma left in front becomes a full stop.
     */
    fun dropEndings(text: String, endings: List<String>): String {
        if (endings.isEmpty() || text.isBlank()) return text
        var out = text.trimEnd()
        var changed = false
        repeat(3) {
            val before = out
            for (e in endings) {
                val m = Regex("(^|[.!?,;:…]\\s*)" + Regex.escape(e) + "[.!?,;:…\"'”’)]*$", RegexOption.IGNORE_CASE)
                    .find(out) ?: continue
                val sep = m.groupValues[1].trim()
                out = out.substring(0, m.range.first).trimEnd() + when {
                    sep.isEmpty() -> ""
                    sep in listOf(",", ";", ":") -> "."
                    else -> sep
                }
                changed = true
                break
            }
            if (out == before) return@repeat
        }
        return if (changed) out.trim() else text
    }

    /** Invisible marker for punctuation inserted by [spokenPunctuation]; removed before it returns. */
    private const val MARK = "\u0001"
}
