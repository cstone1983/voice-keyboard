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

import java.io.File
import kotlin.math.abs

/**
 * Voice Keyboard: where this person's touches land on each letter key, relative to its centre, so a
 * touch is read as the key it was aimed at (someone who always hits the right edge of "v" gets "v", not
 * "b"). Learned from finished words: the letters of the word that stood (typed as is, or what autocorrect
 * turned it into) against where the taps for them landed. Separate for the split and the normal
 * keyboard, because thumbs reach differently on each.
 *
 * Offsets are in key widths. A key needs [MIN_SAMPLES] samples before its offset is used, and an offset
 * is capped at [MAX_SHIFT_X]/[MAX_SHIFT_Y] so a bad stretch of typing cannot move a key far.
 */
class TouchHabitModel {
    /** "s:v" / "n:v" → (dx, dy, samples). */
    internal val keys = HashMap<String, FloatArray>()
    var changes = 0
        internal set

    /** Learns from one finished word: [intended] letters, [points] the taps (`x0,y0,x1,y1…`, key widths). */
    @Synchronized
    fun learn(
        intended: String,
        points: FloatArray,
        layout: KeyProximityInfo.Layout,
        split: Boolean,
        drawnShift: (Char) -> FloatArray? = { null },
    ) {
        if (intended.length < 2 || points.size != intended.length * 2) return
        for (i in intended.indices) {
            val c = intended[i].lowercaseChar()
            // Letters, and the space bar (a space typed as a letter, "thisbis" for "this is").
            if (!c.isLetter() && c != ' ') continue
            val px = points[i * 2]
            val py = points[i * 2 + 1]
            if (px.isNaN() || py.isNaN()) continue
            val idx = layout.indexOf(c)
            if (idx < 0) continue
            // Relative to where the key is drawn: a reshaped key must not teach its own reshaping.
            val shift = drawnShift(c)
            val dx = px - layout.xAt(idx) - (shift?.get(0) ?: 0f)
            val dy = py - layout.yAt(idx) - (shift?.get(1) ?: 0f)
            // Further than a key and a bit from the key meant: not an aim, a different word.
            if (dx * dx + dy * dy > MAX_SAMPLE_DIST * MAX_SAMPLE_DIST) continue
            val e = keys.getOrPut(keyOf(split, c)) { FloatArray(3) }
            val n = (e[2] + 1f).coerceAtMost(WINDOW)
            e[0] += (dx - e[0]) / n
            e[1] += (dy - e[1]) / n
            e[2] = n
            changes++
        }
    }

    /** Learns one tap at ([x], [y]) (key widths) that was meant for [meant] (a backspaced-over slip). */
    @Synchronized
    fun learnTap(
        meant: Char,
        x: Float,
        y: Float,
        layout: KeyProximityInfo.Layout,
        split: Boolean,
        drawnShift: (Char) -> FloatArray? = { null },
    ) {
        val c = meant.lowercaseChar()
        if (!c.isLetter() && c != ' ') return
        val idx = layout.indexOf(c)
        if (idx < 0 || x.isNaN() || y.isNaN()) return
        val shift = drawnShift(c)
        val dx = x - layout.xAt(idx) - (shift?.get(0) ?: 0f)
        val dy = y - layout.yAt(idx) - (shift?.get(1) ?: 0f)
        if (dx * dx + dy * dy > MAX_SAMPLE_DIST * MAX_SAMPLE_DIST) return
        val e = keys.getOrPut(keyOf(split, c)) { FloatArray(3) }
        // A slip says more than a hit: it counts as two samples.
        repeat(2) {
            val n = (e[2] + 1f).coerceAtMost(WINDOW)
            e[0] += (dx - e[0]) / n
            e[1] += (dy - e[1]) / n
            e[2] = n
        }
        changes++
    }

    /** The learned offset of [c]'s key, in key widths, or null while it has too few samples. */
    @Synchronized
    fun offsetOf(c: Char, split: Boolean): FloatArray? {
        val e = keys[keyOf(split, c.lowercaseChar())] ?: return null
        if (e[2] < MIN_SAMPLES) return null
        return floatArrayOf(e[0].coerceIn(-MAX_SHIFT_X, MAX_SHIFT_X), e[1].coerceIn(-MAX_SHIFT_Y, MAX_SHIFT_Y))
    }

    /**
     * What the habit step made of one touch: [index] the key it moves the touch to (-1: keep the key
     * hit), [alt] the most likely other key (-1: none weighed), [margin] how much more likely [alt] is
     * than the key hit, as a natural log (NaN: none weighed). [alt] and [margin] go to the tap log.
     */
    data class Decision(val index: Int, val alt: Int, val margin: Float) {
        companion object {
            val KEEP = Decision(-1, -1, Float.NaN)
        }
    }

    /**
     * Which of the candidate keys a touch at ([x], [y]) was aimed at. [centers] is `cx0, cy0, …` for
     * [chars], all in key widths; [prev] is the letter typed just before in the same word (null at the
     * start of a word), [wordSoFar] the whole word typed so far. Returns the index into [chars], or -1 to
     * keep the key that was hit ([hit]).
     */
    fun pick(
        x: Float,
        y: Float,
        chars: CharArray,
        centers: FloatArray,
        hit: Int,
        split: Boolean,
        prev: Char? = null,
        wordSoFar: CharSequence? = null,
        odds: PrefixLetterOdds? = PrefixLetterOdds.current,
    ): Int = decide(x, y, chars, centers, hit, split, prev, wordSoFar, odds).index

    /**
     * Each nearby letter gets a score: how near the touch is to where this person's taps for that letter
     * land (a spread of [SPREAD] key widths), plus how often that letter follows [prev] ([LetterOdds]).
     * The touch moves only when another letter scores [MIN_ODDS] times as likely as the key hit.
     *
     * Since v3 the letter odds come from the whole word typed so far ([wordSoFar]) where the dictionary
     * ([odds]) continues it, mixed with the one-letter odds ([PrefixLetterOdds]); otherwise, and at the
     * first letter of a word, the one-letter odds alone, as in v2.
     *
     * Before v2 the touch simply went to the nearest learned aim point. That ignored how often each
     * letter is typed, so a tap on the edge of "o" went to "p" whenever this person's "p" landed toward
     * "o" — on the tap log it moved the right key away almost as often as it rescued a wrong one.
     */
    @Synchronized
    fun decide(
        x: Float,
        y: Float,
        chars: CharArray,
        centers: FloatArray,
        hit: Int,
        split: Boolean,
        prev: Char? = null,
        wordSoFar: CharSequence? = null,
        odds: PrefixLetterOdds? = PrefixLetterOdds.current,
    ): Decision {
        if (hit !in chars.indices || !chars[hit].isLetter()) return Decision.KEEP
        var anyLearned = false
        var priorsKnown = true
        for (c in chars) {
            if (!c.isLetter()) continue
            if (LetterOdds.ln(prev, c) == null) priorsKnown = false
        }
        val context = if (priorsKnown && odds != null) odds.contextFor(wordSoFar) else null
        val scores = FloatArray(chars.size) { Float.NaN }
        for (i in chars.indices) {
            if (!chars[i].isLetter()) continue
            val off = offsetOf(chars[i], split)
            if (off != null) anyLearned = true
            val ex = centers[i * 2] + (off?.get(0) ?: 0f)
            val ey = centers[i * 2 + 1] + (off?.get(1) ?: 0f)
            val d = (x - ex) * (x - ex) + (y - ey) * (y - ey)
            // With a letter outside a–z among them, letter odds would favour the a–z ones: distance only.
            val letterOdds = if (priorsKnown) LetterOdds.ln(prev, chars[i]) ?: 0f else 0f
            val prior = if (context != null) odds!!.ln(context, chars[i], letterOdds) else letterOdds
            scores[i] = prior - d / (2f * SPREAD * SPREAD)
        }
        // Nothing learned yet: the habit step has no opinion of its own and leaves the touch alone.
        if (!anyLearned) return Decision.KEEP
        var alt = -1
        for (i in chars.indices) {
            if (i == hit || scores[i].isNaN()) continue
            if (alt < 0 || scores[i] > scores[alt]) alt = i
        }
        if (alt < 0) return Decision.KEEP
        val margin = scores[alt] - scores[hit]
        return Decision(if (margin > LN_MIN_ODDS) alt else -1, alt, margin)
    }

    @Synchronized
    fun clear() { keys.clear(); changes++ }

    /** Merges another device's model: per key, the one with more samples. */
    @Synchronized
    fun merge(remoteJson: String) {
        val other = TouchHabitModel().apply { loadJson(remoteJson) }
        for ((k, v) in other.keys) {
            val mine = keys[k]
            if (mine == null || v[2] > mine[2]) { keys[k] = v.copyOf(); changes++ }
        }
    }

    @Synchronized
    fun toJson(): String = keys.entries.joinToString(",", "{", "}") { (k, v) ->
        "\"$k\":[${fmt(v[0])},${fmt(v[1])},${fmt(v[2])}]"
    }

    @Synchronized
    fun loadJson(text: String) {
        keys.clear()
        for (m in ENTRY.findAll(text)) {
            val a = m.groupValues[2].toFloatOrNull() ?: continue
            val b = m.groupValues[3].toFloatOrNull() ?: continue
            val n = m.groupValues[4].toFloatOrNull() ?: continue
            if (abs(a) > 2f || abs(b) > 2f) continue
            keys[m.groupValues[1]] = floatArrayOf(a, b, n.coerceIn(0f, WINDOW))
        }
    }

    companion object {
        const val MIN_SAMPLES = 12f
        /** Old samples fade: the mean is over roughly the last this many. */
        const val WINDOW = 60f
        const val MAX_SHIFT_X = 0.30f
        const val MAX_SHIFT_Y = 0.22f
        private const val MAX_SAMPLE_DIST = 1.2f
        /** How far this person's taps for one key spread around its aim point, in key widths. */
        const val SPREAD = 0.30f
        /** How many times as likely another key must be before the touch is moved to it. */
        const val MIN_ODDS = 4f
        private val LN_MIN_ODDS = kotlin.math.ln(MIN_ODDS)
        /** The version of the habit rule, for the tap log (2: letter odds, 3: word-so-far odds, see [decide]). */
        const val RULE_VERSION = 3
        private val ENTRY = Regex("\"([sn]:.)\":\\[(-?[0-9.]+),(-?[0-9.]+),([0-9.]+)]")

        fun keyOf(split: Boolean, c: Char) = (if (split) "s:" else "n:") + c
        private fun fmt(f: Float) = String.format(java.util.Locale.ROOT, "%.4f", f)
    }
}

/** The app's [TouchHabitModel] for the selected person, saved in `files/vk_learning/touch2_<hash>.json` (v2: the v1 data learned from habit-corrected points and is not used). */
object TouchHabits {
    private val prefs by dev.patrickgold.florisboard.app.FlorisPreferenceStore
    @Volatile private var dir: File? = null
    @Volatile private var loadedFor: String? = null
    @Volatile private var model = TouchHabitModel()
    private var savedAt = 0

    /** Where the habits are kept; a model read before the first attach was empty and is read again (see [PersonalFixes.attach]). */
    @Synchronized
    fun attach(context: android.content.Context) {
        if (dir != null) return
        dir = File(context.applicationContext.filesDir, "vk_learning")
        loadedFor = null
    }

    fun enabled(): Boolean = prefs.keyboard.vkTouchHabits.get()

    // ---- What the person sees: the touch map and the reshaped keys --------------------------------

    /** The last layout of each kind (split / normal), for the touch map. */
    @Volatile private var layoutSplit: KeyProximityInfo.Layout? = null
    @Volatile private var layoutNormal: KeyProximityInfo.Layout? = null

    /** The keyboard was laid out: remember its geometry for the touch map. */
    fun noteLayout(split: Boolean) {
        val l = KeyProximityInfo.snapshot() ?: return
        if (split) layoutSplit = l else layoutNormal = l
    }

    fun layoutFor(split: Boolean): KeyProximityInfo.Layout? = if (split) layoutSplit else layoutNormal

    /**
     * Where each key is *drawn*, nudged towards where this person aims ("s:v" → dx, dy in key widths).
     * Taken only when the keyboard opens ([freezeVisual]), so keys never move under the fingers while
     * typing. Drawing only: which key a touch belongs to is decided as before.
     */
    private val _visualOffsets = kotlinx.coroutines.flow.MutableStateFlow<Map<String, FloatArray>>(emptyMap())
    val visualOffsets: kotlinx.coroutines.flow.StateFlow<Map<String, FloatArray>> = _visualOffsets

    /** The drawn shift of [c]'s key now, in key widths (null when keys are not reshaped). */
    fun drawnShiftOf(c: Char, split: Boolean): FloatArray? =
        _visualOffsets.value[(if (split) "s:" else "n:") + c.lowercaseChar()]

    fun reshapeEnabled(): Boolean = prefs.keyboard.vkReshapeKeys.get() && enabled()

    /** The keyboard opened: take the current habits as the key shapes until it opens again. */
    fun freezeVisual() {
        if (!reshapeEnabled()) {
            if (_visualOffsets.value.isNotEmpty()) _visualOffsets.value = emptyMap()
            return
        }
        val m = current()
        val out = HashMap<String, FloatArray>()
        synchronized(m) {
            for ((k, _) in m.keys) {
                val split = k.startsWith("s:")
                val c = k.substringAfter(':').firstOrNull() ?: continue
                val off = m.offsetOf(c, split) ?: continue
                out[k] = floatArrayOf(
                    (off[0] * VISUAL_SCALE).coerceIn(-VISUAL_MAX, VISUAL_MAX),
                    (off[1] * VISUAL_SCALE).coerceIn(-VISUAL_MAX, VISUAL_MAX),
                )
            }
        }
        _visualOffsets.value = out
    }

    /** Keys are drawn this share of the way to the learned aim point, at most [VISUAL_MAX] key widths. */
    private const val VISUAL_SCALE = 0.6f
    private const val VISUAL_MAX = 0.15f

    /** Whether the keyboard last touched was split; set on every letter touch. */
    @Volatile var lastSplit: Boolean = false

    /**
     * Learns from the slips fixed inside [word] by backspacing ([TouchTrace.repairsFor]): each such tap
     * was meant for the letter typed in its place. Also counts them as the person's key mix-ups.
     */
    fun learnRepairs(word: String) {
        val repairs = TouchTrace.repairsFor(word)
        if (repairs.isEmpty() || repairs.size > maxOf(2, word.length / 2)) return
        val layout = KeyProximityInfo.snapshot()
        val m = current()
        val fixes = PersonalFixes.current()
        for (r in repairs) {
            val split = lastSplit
            if (enabled() && layout != null) m.learnTap(r.meant, r.x, r.y, layout, split) { c -> drawnShiftOf(c, split) }
            fixes.noteConfusion(r.tapped, r.meant)
        }
    }

    /**
     * Learns from a finished word: [intended] is what stands in the text, [typed] what the taps spelled
     * (the same word, or what autocorrect replaced). Only same-length pairs: then letter i was aimed at
     * intended[i].
     */
    fun learnWord(intended: String, typed: String) {
        prepareWord(intended, typed)?.let { learnPrepared(it) }
    }

    /** One finished word with everything needed to learn from it later (the trace is gone by then). */
    private class PreparedWord(
        val intended: String,
        val points: FloatArray,
        val layout: KeyProximityInfo.Layout,
        val split: Boolean,
    )

    private fun prepareWord(intended: String, typed: String): PreparedWord? {
        if (!enabled() || intended.length != typed.length) return null
        // Taps the habit step moved onto another key are left out (NaN): it must not teach itself.
        val pts = TouchTrace.learnablePointsFor(typed) ?: return null
        val layout = KeyProximityInfo.snapshot() ?: return null
        return PreparedWord(intended, pts, layout, lastSplit)
    }

    private fun learnPrepared(w: PreparedWord) {
        current().learn(w.intended, w.points, w.layout, w.split) { c -> drawnShiftOf(c, w.split) }
    }

    /** An autocorrected word waiting to be learned until the correction is known to stand. */
    @Volatile private var deferred: PreparedWord? = null

    /**
     * Like [learnWord], for a word autocorrect just changed: learned only once the correction stands
     * ([keepDeferred], at the next key that is not a backspace), and dropped when it is taken back
     * ([dropDeferred]). A correction taken back says the taps were aimed at what was typed, not at the
     * correction, so learning them as the correction taught wrong aim points.
     */
    @Synchronized
    fun deferWord(intended: String, typed: String) {
        keepDeferred()
        deferred = prepareWord(intended, typed)
    }

    /** The deferred autocorrected word stood: learn it now. */
    @Synchronized
    fun keepDeferred() {
        val w = deferred ?: return
        deferred = null
        learnPrepared(w)
    }

    /** The deferred autocorrected word was taken back: forget it. */
    @Synchronized
    fun dropDeferred() {
        deferred = null
    }

    /** The selected person's model (loads it when the person changed). */
    @Synchronized
    fun current(): TouchHabitModel {
        val who = dev.patrickgold.florisboard.vk.learning.VkPersonFiles.personKey() ?: "default"
        if (who != loadedFor) {
            save()
            model = TouchHabitModel().also { m ->
                runCatching { fileFor(who)?.takeIf { it.isFile }?.readText() }.getOrNull()?.let { m.loadJson(it) }
            }
            savedAt = model.changes
            loadedFor = who
        }
        return model
    }

    /** Saves when enough changed since the last save. */
    @Synchronized
    fun saveIfDue() {
        if (model.changes - savedAt >= 40) save()
    }

    @Synchronized
    fun save() {
        val who = loadedFor ?: return
        if (model.changes == savedAt) return
        savedAt = model.changes
        runCatching {
            val f = fileFor(who) ?: return
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(model.toJson())
            tmp.renameTo(f)
        }
    }

    @Synchronized
    fun clear() {
        current().clear()
        loadedFor?.let { fileFor(it)?.delete() }
        savedAt = model.changes
    }

    /** The touch habits learned while nobody was selected, as JSON ("" when there are none). */
    fun unassignedJson(): String =
        runCatching { fileFor("default")?.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()

    private fun fileFor(who: String): File? = dir?.let { File(it.apply { mkdirs() }, "touch2_$who.json") }
}
