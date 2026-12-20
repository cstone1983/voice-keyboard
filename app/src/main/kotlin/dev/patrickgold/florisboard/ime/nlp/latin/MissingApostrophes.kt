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
 * Voice Keyboard: English contractions typed without their apostrophe ("im", "dont"), which Space may
 * write out in full when the person has asked for it (the "Add apostrophes for you" setting).
 *
 * The general apostrophe restoration in [LatinLanguageProvider] only ever *offers* these, and for a good
 * reason: "ill", "well", "were", "its", "id", "hell", "shed", "lets" and "wed" are words of their own and as
 * common as the contraction they could be rewritten into. This list is the other side of that line: only
 * spellings that are not words anyone types on purpose. "cant" and "wont" are dictionary words too, but
 * rare ones next to their contractions, which is why they are here.
 *
 * Measured on the tap log (Dec 2026): im, dont, thats, didnt, ive and isnt were among the person's most
 * typed words, every one without its apostrophe, and the learning step had started taking them as words.
 */
object MissingApostrophes {

    /** The language the list is written for, as [LatinLanguageProvider] names it. */
    const val LANG = "en"

    private val FORMS: Map<String, String> = mapOf(
        "im" to "I'm", "ive" to "I've",
        "dont" to "don't", "doesnt" to "doesn't", "didnt" to "didn't",
        "isnt" to "isn't", "arent" to "aren't", "wasnt" to "wasn't", "werent" to "weren't",
        "hasnt" to "hasn't", "havent" to "haven't", "hadnt" to "hadn't",
        "cant" to "can't", "couldnt" to "couldn't", "wont" to "won't", "wouldnt" to "wouldn't",
        "shouldnt" to "shouldn't", "mustnt" to "mustn't", "neednt" to "needn't", "aint" to "ain't",
        "thats" to "that's", "whats" to "what's", "whos" to "who's", "wheres" to "where's",
        "theres" to "there's", "heres" to "here's", "hows" to "how's",
        "youre" to "you're", "youve" to "you've", "youll" to "you'll", "youd" to "you'd",
        "theyre" to "they're", "theyve" to "they've", "theyll" to "they'll", "theyd" to "they'd",
        "weve" to "we've", "shes" to "she's", "hes" to "he's", "itll" to "it'll", "thatll" to "that'll",
        "couldve" to "could've", "wouldve" to "would've", "shouldve" to "should've",
    )

    /**
     * The contraction to write for [typed], cased as it was typed, or null when [typed] is not one of the
     * spellings above, already has an apostrophe, or is cased in a way that says it was meant (all
     * capitals, or a capital inside the word).
     */
    fun formFor(typed: CharSequence): String? {
        if (typed.length < 2 || typed.any { it == '\'' || it == '’' }) return null
        if (typed.drop(1).any { it.isUpperCase() }) return null
        val form = FORMS[typed.toString().lowercase()] ?: return null
        return when {
            form.startsWith("I'") -> form
            typed.first().isUpperCase() -> form.replaceFirstChar { it.uppercaseChar() }
            else -> form
        }
    }
}
