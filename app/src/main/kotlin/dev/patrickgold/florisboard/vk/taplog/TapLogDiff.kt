/*
 * Copyright (C) 2026 Voice Keyboard contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.vk.taplog

/**
 * Voice Keyboard: what changed between two views of the same field.
 *
 * The keyboard only ever sees a window of the field around the cursor (a few hundred characters, with
 * its absolute start, the offset). Two windows taken one edit apart overlap almost entirely; the edit is
 * what is left between their common start and their common end, in absolute positions. That is all the
 * tap log needs to follow the field change by change, whoever made the change.
 *
 * A difference too long to be one edit is reported as [Change.Resync] rather than guessed at: the two
 * windows were cut at different places (a long jump of the cursor, a paste), and the log then writes the
 * new window as it is.
 */
object TapLogDiff {

    /** Longer than this on either side and the change is written as a resync, not as an edit. */
    const val MAX_EDIT = 200

    sealed interface Change {
        /** At absolute position [at], [removed] was replaced by [inserted]. */
        data class Edit(val at: Int, val removed: String, val inserted: String) : Change

        /** The windows cannot be lined up; the new window is the truth from here on. */
        data object Resync : Change
    }

    /** The change from ([oldOffset], [oldText]) to ([newOffset], [newText]), or null if the text is the same. */
    fun diff(oldOffset: Int, oldText: String, newOffset: Int, newText: String): Change? {
        if (oldOffset < 0 || newOffset < 0) return Change.Resync
        val start = maxOf(oldOffset, newOffset)
        val oldEnd = oldOffset + oldText.length
        val newEnd = newOffset + newText.length
        // No common stretch at all: only an empty field next to an empty field lines up.
        if (start > oldEnd || start > newEnd) return Change.Resync
        val a = oldText.substring(start - oldOffset)
        val b = newText.substring(start - newOffset)
        val max = minOf(a.length, b.length)
        var p = 0
        while (p < max && a[p] == b[p]) p++
        // Never split a surrogate pair: back up to the start of the character.
        if (p > 0 && p < a.length && a[p].isLowSurrogate()) p--
        var s = 0
        val maxS = minOf(a.length, b.length) - p
        while (s < maxS && a[a.length - 1 - s] == b[b.length - 1 - s]) s++
        if (s > 0 && a.length - s < a.length && a[a.length - s].isLowSurrogate()) s--
        val removed = a.substring(p, a.length - s)
        val inserted = b.substring(p, b.length - s)
        if (removed.isEmpty() && inserted.isEmpty()) return null
        if (removed.length > MAX_EDIT || inserted.length > MAX_EDIT) return Change.Resync
        return Change.Edit(start + p, removed, inserted)
    }
}
