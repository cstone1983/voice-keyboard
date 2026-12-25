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

import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.inputmethod.EditorInfo
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.nlp.latin.KeyProximityInfo
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.vk.learning.VkExcludedApps
import dev.patrickgold.florisboard.vk.learning.VkLearningApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Voice Keyboard: the tap log. While "Record my taps" is on, every touch on the keyboard and every
 * change to the text is written down, so the person's mistypes can later be traced from the text they
 * sent back to the taps that typed it, even when the fix came several words later.
 *
 * What is written (one JSON object per line, see [TapLogLine] and docs/tap-log.md):
 * - `field`: a field opened (app, input type, screen, the settings that shape typing);
 * - `tap`: one touch, finger down to finger up, with where it landed (in key widths from the keyboard's
 *   top left), the key nearest the raw touch, the key the keyboard chose, and what was sent;
 * - `ed`: one change to the text, at an absolute position, with what was removed and inserted, the cursor
 *   after it and its cause (a key and the tap behind it, autocorrect, look-back, a suggestion, a glide…);
 * - `cur`: the cursor or selection moved without the text changing;
 * - `snap`: the whole field (up to [SNAPSHOT_CHARS] each side of the cursor) when the text is sent or
 *   the field is left: the IME action, the keyboard closing, the field emptied, two idle minutes;
 * - `sync`: the text window when a change could not be read as one edit; `gap`: the text is unknown.
 *
 * Privacy: nothing at all is written in a field [TapLogPrivacy] refuses, checked when the field opens
 * and again before every line. The log stays on the phone in `files/vk_taplog` (not in Android backups,
 * not in profile sync) until the person's own server confirms it has a batch ([TapLogQueue]).
 *
 * Everything that records runs on the main thread (touch handling and the editor's callbacks both do);
 * files are written and sent on one background thread.
 */
object TapLog {
    private const val TAG = "VkTapLog"
    const val DIR = "vk_taplog"
    const val FORMAT = 1
    const val PAUSE_MS = 60L * 60 * 1000
    const val SNAPSHOT_CHARS = 4000
    /** The most suggestion-bar words written per line ([suggestionBar]). */
    const val BAR_WORDS = 5
    private const val IDLE_MS = 2L * 60 * 1000
    private const val BATCH_MAX_AGE_MS = 2L * 60 * 1000
    private const val BATCH_MAX_CHARS = 48 * 1024
    /** A key or a correction explains a change that shows up this soon after it. */
    private const val CAUSE_TTL_MS = 1500L
    /** After a failure, uploads wait this long unless asked for by hand. */
    private const val RETRY_AFTER_MS = 5L * 60 * 1000

    enum class State { OFF, RECORDING, PAUSED, NOT_HERE, FULL }

    data class Status(
        val state: State = State.OFF,
        val pendingBytes: Long = 0,
        val pendingFiles: Int = 0,
        val lastUploadMs: Long = 0,
        val lastError: String? = null,
    )

    private val prefs by FlorisPreferenceStore
    @Volatile private var appContext: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vk-taplog").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private var queue: TapLogQueue? = null // io thread only

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var full = false
    private val uploading = AtomicBoolean(false)
    @Volatile private var retryAfterMs = 0L

    // --- Recording state: main thread only. ---

    private class Session(
        val id: Long,
        val info: EditorInfo,
        val app: String,
        val allowedAtStart: Boolean,
    ) {
        var lastOffset = -1
        var lastText: String? = null
        var lastSelStart = -1
        var lastSelEnd = -1
        var stopped = false
    }

    private var session: Session? = null
    private val buf = StringBuilder(8 * 1024)
    private var bufStartMs = 0L
    private var tapSeq = 0
    private var lastTapDownMs = 0L
    private var lastLayout = ""

    private class Pending(
        val id: Int,
        val downMs: Long,
        val x: Float,
        val y: Float,
        var code: Int,
        val raw: Int,
        var keyX: Float,
        var keyY: Float,
        val others: Int,
        val sincePrev: Long,
        val split: Boolean,
        val splitCode: Int = 0,
        val habitAlt: Int = 0,
        val habitMargin: Float = Float.NaN,
        var moved: Boolean = false,
    )

    private val pending = HashMap<Int, Pending>(4)

    private var causeKind: String? = null
    private var causeTap = -1
    private var causeCode = 0
    private var causeMs = 0L
    // The last cause that ended, for edits the editor reports only after the code that made them returned.
    private var endedKind: String? = null
    private var endedTap = -1
    private var endedCode = 0
    private var endedMs = 0L
    private var upTapId = -1
    private var upTapMs = 0L

    private val idleRunnable = Runnable { onIdle() }

    fun attach(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        io.execute {
            queue = TapLogQueue(File(context.applicationContext.filesDir, DIR))
            refreshStatusIo()
        }
    }

    private fun now() = System.currentTimeMillis()

    fun enabled(): Boolean = runCatching { prefs.correction.vkTapLog.get() }.getOrDefault(false)

    // The pause end as last set here, so it counts at once; the preference is saved in the background.
    @Volatile private var pausedUntilSet: Long? = null

    fun pausedUntil(): Long =
        pausedUntilSet ?: runCatching { prefs.correction.vkTapLogPausedUntil.get() }.getOrDefault(0L)

    private fun setPausedUntil(ms: Long) {
        pausedUntilSet = ms
        io.execute { runCatching { runBlocking { prefs.correction.vkTapLogPausedUntil.set(ms) } } }
    }

    fun isPaused(): Boolean = pausedUntil() > now()

    fun pauseForAnHour() {
        setPausedUntil(now() + PAUSE_MS)
        main.post { endSession("pause"); publishState() }
        // So the dot comes back by itself when the hour is up.
        main.postDelayed({ publishState() }, PAUSE_MS + 1000)
    }

    /**
     * Ends a pause. [hereToo]: the keyboard is open (the dot was tapped), so the text box it is on is
     * recorded from now on instead of from the next one.
     */
    fun resume(hereToo: Boolean = false) {
        setPausedUntil(0L)
        main.post {
            if (hereToo && session == null) {
                FlorisImeService.currentEditorInfo()?.let { fieldStart(it, restarting = false) }
            }
            publishState()
        }
    }

    // --- Privacy. ---

    private fun incognitoNow(): Boolean = runCatching {
        appContext?.keyboardManager()?.value?.activeState?.isIncognitoMode == true
    }.getOrDefault(true)

    private fun internalFieldNow(): Boolean = runCatching {
        val km = appContext?.keyboardManager()?.value ?: return@runCatching true
        km.activeInternalField() != null || km.translateQuery.value != null
    }.getOrDefault(true)

    private fun skipReason(s: Session): TapLogPrivacy.Skip = TapLogPrivacy.reason(
        inputType = s.info.inputType,
        imeOptions = s.info.imeOptions,
        packageName = s.app,
        excludedApps = VkExcludedApps.current(),
        incognitoNow = incognitoNow(),
        internalField = internalFieldNow(),
    )

    /** The session that may be written to right now, or null. Asked before every line. */
    private fun writable(): Session? {
        val s = session ?: return null
        if (s.stopped || !s.allowedAtStart) return null
        if (!enabled() || isPaused() || full) return null
        if (skipReason(s) != TapLogPrivacy.Skip.NONE) return null
        return s
    }

    // --- Fields. ---

    /** A field opened (or the keyboard opened on it again). */
    fun fieldStart(info: EditorInfo?, restarting: Boolean) {
        if (appContext == null) return
        endSession(if (restarting) "restart" else "switch")
        pending.clear()
        if (info == null || !enabled()) {
            publishState()
            return
        }
        val app = info.packageName.orEmpty()
        val probe = Session(now(), info, app, allowedAtStart = true)
        val allowed = !isPaused() && !full && skipReason(probe) == TapLogPrivacy.Skip.NONE
        val s = Session(probe.id, info, app, allowedAtStart = allowed)
        session = s
        publishState()
        if (!allowed) return
        lastLayout = ""
        val line = TapLogLine("field", s.id)
            .put("v", FORMAT)
            .put("app", app)
            .put("fid", info.fieldId)
            .put("it", info.inputType)
            .put("io", info.imeOptions)
            .put("act", info.imeOptions and EditorInfo.IME_MASK_ACTION)
            .put("ver", BuildConfig.VERSION_NAME)
            .flag("re", restarting)
        appContext?.resources?.configuration?.let { c ->
            line.put("sw", c.screenWidthDp).put("sh", c.screenHeightDp)
                .put("ori", if (c.orientation == Configuration.ORIENTATION_LANDSCAPE) "land" else "port")
                .put("dpi", c.densityDpi)
        }
        line.putRaw("set", TapLogLine.obj(settingsSnapshot()))
        append(line.build())
        snapshot("start")
        scheduleIdle()
    }

    /** The keyboard closed or the field was left. */
    fun fieldEnd(why: String) {
        endSession(why)
        publishState()
    }

    private fun endSession(why: String) {
        lastBar = null
        val s = session ?: return
        if (writable() === s) {
            snapshot(why)
            append(TapLogLine("end", now()).put("why", why).build())
        }
        session = null
        pending.clear()
        main.removeCallbacks(idleRunnable)
        flush(upload = true)
    }

    private fun settingsSnapshot(): Map<String, String> = runCatching {
        mapOf(
            "autocorrect" to prefs.suggestion.autoCorrect.get().toString(),
            "strength" to prefs.correction.autoCorrectStrength.get().toString(),
            "lookBack" to prefs.correction.vkLookBack.get().toString(),
            "touchHabits" to prefs.keyboard.vkTouchHabits.get().toString(),
            "habitRule" to dev.patrickgold.florisboard.ime.nlp.latin.TouchHabitModel.RULE_VERSION.toString(),
            "reshapeKeys" to prefs.keyboard.vkReshapeKeys.get().toString(),
            "splitTouchCorrection" to prefs.keyboard.vkSplitTouchCorrection.get().toString(),
            "splitSpread" to prefs.keyboard.vkSplitTouchSpreadPercent.get().toString(),
            "splitLiftRight" to prefs.keyboard.vkSplitTouchLiftRightPercent.get().toString(),
            "suggestions" to prefs.suggestion.enabled.get().toString(),
        )
    }.getOrDefault(emptyMap())

    /** The IME action (Send, Go, Done, Search…) is about to run: the text as it stands is what was sent. */
    fun beforeEditorAction(action: Int) {
        snapshot("action:$action")
        flush(upload = true)
    }

    /** The last bar written, so an unchanged bar is not written again. */
    private var lastBar: String? = null

    /**
     * The suggestion bar now offers [words] (in bar order, at most [BAR_WORDS]) for the word being typed,
     * [current] ("" between words, where the bar predicts the next one); [auto] is the index of the one
     * Space would take, -1 for none. [clips] counts clipboard entries shown beside them, which are never
     * written. Same rules as every other line: only in a field that may be recorded, and not while paused.
     */
    fun suggestionBar(current: String, words: List<String>, auto: Int, clips: Int) {
        main.post {
            if (writable() == null) return@post
            val shown = words.take(BAR_WORDS)
            val key = current + "\u0000" + shown.joinToString("\u0001") + "\u0000" + auto + "\u0000" + clips
            if (key == lastBar) return@post
            lastBar = key
            val line = TapLogLine("bar", now()).put("w", current).put("c", shown)
            if (auto in shown.indices) line.put("ac", auto)
            if (clips > 0) line.put("clip", clips)
            append(line.build())
        }
    }

    /** A dictation was inserted, [length] characters before the cursor. */
    fun dictationInserted(length: Int) {
        main.post {
            if (writable() == null) return@post
            append(TapLogLine("mark", now()).put("what", "dict").put("n", length).build())
            endedKind = "dict"; endedTap = -1; endedCode = 0; endedMs = now()
        }
    }

    /** Reads the field (up to [SNAPSHOT_CHARS] on each side of the cursor) and writes it. */
    private fun snapshot(why: String) {
        val s = writable() ?: return
        val ic = FlorisImeService.currentInputConnection() ?: return
        runCatching {
            val before = ic.getTextBeforeCursor(SNAPSHOT_CHARS, 0)?.toString() ?: return
            val selected = ic.getSelectedText(0)?.toString().orEmpty()
            val after = ic.getTextAfterCursor(SNAPSHOT_CHARS, 0)?.toString().orEmpty()
            val selStart = s.lastSelStart
            val line = TapLogLine("snap", now()).put("why", why)
            if (selStart >= 0) line.put("at", selStart - before.length)
            line.put("cur", intArrayOf(before.length, before.length + selected.length))
                .put("text", before + selected + after)
                .flag("cut", before.length >= SNAPSHOT_CHARS || after.length >= SNAPSHOT_CHARS)
            append(line.build())
        }
    }

    // --- Text changes. ---

    /**
     * The editor's view of the field changed. [own] is true for the keyboard's own edits, reported the
     * moment they are made; false for what the editor reports back (the app's or the person's changes,
     * cursor moves, and the keyboard's edits that bypass its bookkeeping).
     */
    fun onContent(content: EditorContent, own: Boolean) {
        if (Looper.myLooper() !== Looper.getMainLooper()) {
            main.post { onContent(content, own) }
            return
        }
        val s = session ?: return
        if (writable() !== s) return
        val sel = content.selection
        if (content == EditorContent.Unspecified || content.offset < 0 || sel.isNotValid) {
            if (s.lastText != null) append(TapLogLine("gap", now()).build())
            s.lastText = null
            return
        }
        val text = content.text
        val offset = content.offset
        val prevText = s.lastText
        val t = now()
        if (prevText == null) {
            // The first view of the field, or the first after a gap: the window is written as it is.
            append(syncLine(t, offset, text, sel.start, sel.end))
        } else {
            when (val change = TapLogDiff.diff(s.lastOffset, prevText, offset, text)) {
                null -> if (sel.start != s.lastSelStart || sel.end != s.lastSelEnd) {
                    append(attachCause(TapLogLine("cur", t), own, t).put("s", sel.start).put("en", sel.end).build())
                }
                is TapLogDiff.Change.Resync -> append(attachCause(syncLineBuilder(t, offset, text, sel.start, sel.end), own, t).build())
                is TapLogDiff.Change.Edit -> {
                    if (text.isEmpty() && offset == 0 && prevText.isNotBlank()) {
                        // The app emptied the field (its own Send button): the text before is what was sent.
                        append(
                            TapLogLine("snap", t).put("why", "cleared").put("at", s.lastOffset)
                                .put("cur", intArrayOf(s.lastSelStart - s.lastOffset, s.lastSelEnd - s.lastOffset))
                                .put("text", prevText).flag("part", true).build()
                        )
                    }
                    val line = TapLogLine("ed", t).put("at", change.at)
                    if (change.removed.isNotEmpty()) line.put("del", change.removed)
                    if (change.inserted.isNotEmpty()) line.put("ins", change.inserted)
                    line.put("s", sel.start).put("en", sel.end)
                    append(attachCause(line, own, t).build())
                }
            }
        }
        s.lastOffset = offset
        s.lastText = text
        s.lastSelStart = sel.start
        s.lastSelEnd = sel.end
        scheduleIdle()
    }

    private fun syncLine(t: Long, offset: Int, text: String, s: Int, e: Int) =
        syncLineBuilder(t, offset, text, s, e).build()

    private fun syncLineBuilder(t: Long, offset: Int, text: String, s: Int, e: Int) =
        TapLogLine("sync", t).put("at", offset).put("text", text).put("s", s).put("en", e)

    private fun attachCause(line: TapLogLine, own: Boolean, t: Long): TapLogLine {
        if (!own) line.flag("x", true)
        val kind: String?
        val tap: Int
        val code: Int
        if (causeKind != null && t - causeMs <= CAUSE_TTL_MS) {
            kind = causeKind; tap = causeTap; code = causeCode
        } else if (endedKind != null && t - endedMs <= CAUSE_TTL_MS) {
            kind = endedKind; tap = endedTap; code = endedCode
        } else {
            return line
        }
        line.put("by", kind)
        if (tap >= 0) line.put("tap", tap)
        if (code != 0) line.put("k", code)
        return line
    }

    // --- Causes. ---

    /** A key event reached the keyboard (after the touch that made it, if any). */
    fun key(code: Int) {
        val t = now()
        val tap = if (upTapId >= 0 && t - upTapMs <= 1000) upTapId else -1
        causeKind = "key"; causeTap = tap; causeCode = code; causeMs = t
    }

    fun causeIs(kind: String): Boolean = causeKind == kind

    /** Runs [block] with [kind] as the cause of every change it makes. */
    fun <T> withCause(kind: String, block: () -> T): T {
        val pk = causeKind
        val pt = causeTap
        val pc = causeCode
        val pm = causeMs
        causeKind = kind
        // A correction made inside a key's handling (Space) keeps the tap that set it off.
        causeTap = if (pk == "key") pt else -1
        causeCode = if (pk == "key") pc else 0
        causeMs = now()
        try {
            return block()
        } finally {
            endedKind = kind; endedTap = causeTap; endedCode = causeCode; endedMs = now()
            causeKind = pk; causeTap = pt; causeCode = pc; causeMs = pm
        }
    }

    // --- Taps. ---

    /**
     * A finger came down on a key ([firstDown]), or slid onto another one ([firstDown] false). Positions
     * are in pixels of the keyboard view; [keyCenterX]/[keyCenterY] are the chosen key's center.
     */
    fun tapDown(
        pointerId: Int,
        xPx: Float,
        yPx: Float,
        code: Int,
        rawCode: Int,
        keyCenterX: Float,
        keyCenterY: Float,
        firstDown: Boolean,
        fingersDown: Int,
        split: Boolean,
        viewWidthPx: Int,
        viewHeightPx: Int,
        splitCode: Int = 0,
        habitAlt: Int = 0,
        habitMargin: Float = Float.NaN,
    ) {
        if (writable() == null) return
        val unit = KeyProximityInfo.keyWidth
        if (unit <= 0f) return
        val existing = pending[pointerId]
        if (!firstDown && existing != null) {
            existing.code = code
            existing.keyX = keyCenterX / unit
            existing.keyY = keyCenterY / unit
            existing.moved = true
            return
        }
        val layout = "$viewWidthPx:$viewHeightPx:$unit:$split"
        if (layout != lastLayout) {
            lastLayout = layout
            append(
                TapLogLine("kb", now()).put("w", viewWidthPx).put("h", viewHeightPx).put("kw", unit)
                    .flag("split", split).build()
            )
        }
        val t = now()
        pending[pointerId] = Pending(
            id = ++tapSeq,
            downMs = t,
            x = xPx / unit,
            y = yPx / unit,
            code = code,
            raw = rawCode,
            keyX = keyCenterX / unit,
            keyY = keyCenterY / unit,
            others = (fingersDown - 1).coerceAtLeast(0),
            sincePrev = if (lastTapDownMs > 0) t - lastTapDownMs else -1,
            split = split,
            splitCode = splitCode,
            habitAlt = habitAlt,
            habitMargin = habitMargin,
        )
        lastTapDownMs = t
    }

    /** The finger is lifting; called before the key is sent, so the text it changes points to this tap. */
    fun tapUpBegin(pointerId: Int) {
        val p = pending[pointerId] ?: return
        upTapId = p.id
        upTapMs = now()
    }

    /**
     * The finger lifted (or the touch was cancelled). [outCode] is what was sent (0: nothing), [picked]
     * an entry chosen from the long-press popup, [slid] a swipe (space-bar cursor, delete swipe, glide).
     */
    fun tapEnd(
        pointerId: Int,
        xPx: Float,
        yPx: Float,
        outCode: Int,
        cancelled: Boolean,
        slid: Boolean,
        longPress: Boolean,
        picked: Boolean,
        shift: Int,
    ) {
        val p = pending.remove(pointerId) ?: return
        if (writable() == null) return
        val unit = KeyProximityInfo.keyWidth
        val t = now()
        val line = TapLogLine("tap", p.downMs).put("id", p.id)
            .put("dur", t - p.downMs)
            .put("x", p.x).put("y", p.y)
        if (unit > 0f && !xPx.isNaN()) line.put("ux", xPx / unit).put("uy", yPx / unit)
        line.put("k", p.code)
        if (p.raw != p.code) line.put("raw", p.raw)
        // The key after the split fix alone, when it differs from the bare touch; the letter the habit step
        // weighed against it and how much likelier it scored (natural log; a move needs more than ln 4).
        if (p.splitCode != 0 && p.splitCode != p.raw) line.put("sk", p.splitCode)
        if (p.habitAlt != 0) line.put("ha", p.habitAlt)
        if (p.habitAlt != 0) line.put("hm", p.habitMargin)
        line.put("kx", p.keyX).put("ky", p.keyY)
        if (outCode != 0) line.put("out", outCode)
        if (p.sincePrev >= 0) line.put("dt", p.sincePrev)
        if (p.others > 0) line.put("multi", p.others)
        if (shift != 0) line.put("sh", shift)
        line.flag("split", p.split)
            .flag("moved", p.moved)
            .flag("slid", slid)
            .flag("lp", longPress)
            .flag("pick", picked)
            .flag("cancel", cancelled)
        append(line.build())
    }

    // --- Buffer, batches and upload. ---

    private fun append(line: String) {
        if (buf.isEmpty()) bufStartMs = now()
        buf.append(line).append('\n')
        if (buf.length >= BATCH_MAX_CHARS || now() - bufStartMs >= BATCH_MAX_AGE_MS) flush(upload = true)
    }

    private fun scheduleIdle() {
        main.removeCallbacks(idleRunnable)
        main.postDelayed(idleRunnable, IDLE_MS)
    }

    private fun onIdle() {
        if (writable() != null) snapshot("idle")
        flush(upload = true)
    }

    /** Hands the buffered lines to the background thread as one batch, and sends what is waiting. */
    fun flush(upload: Boolean) {
        val content = if (buf.isEmpty()) "" else buf.toString()
        val started = bufStartMs
        buf.setLength(0)
        if (content.isEmpty() && !upload) return
        io.execute {
            val q = queue ?: return@execute
            if (content.isNotEmpty()) {
                runCatching { q.write(content, started) }.onFailure { Log.w(TAG, "write failed: ${it.javaClass.simpleName}") }
            }
            checkFullIo(q)
            if (upload) uploadIo(q, byHand = false)
            refreshStatusIo()
        }
    }

    /** "Send to my server now" in the settings. */
    fun sendNow() {
        main.post { flush(upload = false) }
        io.execute {
            val q = queue ?: return@execute
            uploadIo(q, byHand = true)
            checkFullIo(q)
            refreshStatusIo()
        }
    }

    /** "Delete what's on the phone" in the settings: the batches and anything not yet written. */
    fun deleteLocal() {
        main.post { buf.setLength(0) }
        io.execute {
            queue?.clear()
            full = false
            refreshStatusIo()
        }
    }

    private fun checkFullIo(q: TapLogQueue) {
        val total = q.totalBytes()
        val wasFull = full
        full = if (wasFull) total >= q.resumeBytes else total >= q.capBytes
        if (wasFull != full) main.post { publishState() }
    }

    private fun uploadIo(q: TapLogQueue, byHand: Boolean) {
        if (!byHand && now() < retryAfterMs) return
        if (!uploading.compareAndSet(false, true)) return
        try {
            val api = runCatching { VkLearningApi.forActiveServer(prefs) }.getOrNull()
            if (api == null) {
                setError("no server")
                return
            }
            for (file in q.pending()) {
                val reply = try {
                    api.postFile(TapLogUpload.path(file.name), file, "application/gzip")
                } catch (e: VkLearningApi.HttpException) {
                    retryAfterMs = now() + RETRY_AFTER_MS
                    setError(if (e.status == 404) "server not ready" else "HTTP ${e.status}")
                    return
                } catch (e: Exception) {
                    retryAfterMs = now() + RETRY_AFTER_MS
                    setError("offline")
                    return
                }
                if (!q.confirm(file, reply)) {
                    retryAfterMs = now() + RETRY_AFTER_MS
                    setError("not confirmed")
                    return
                }
                _status.value = _status.value.copy(lastUploadMs = now(), lastError = null)
                // On the background thread already, so waiting for the save here holds up nothing.
                runCatching { runBlocking { prefs.correction.vkTapLogLastUpload.set(now()) } }
            }
            retryAfterMs = 0L
        } finally {
            uploading.set(false)
        }
    }

    private fun setError(what: String) {
        _status.value = _status.value.copy(lastError = what)
    }

    private fun refreshStatusIo() {
        val q = queue ?: return
        val files = q.pending()
        full = if (full) files.sumOf { it.length() } >= q.resumeBytes else files.sumOf { it.length() } >= q.capBytes
        val last = runCatching { prefs.correction.vkTapLogLastUpload.get() }.getOrDefault(0L)
        _status.value = _status.value.copy(
            pendingBytes = files.sumOf { it.length() },
            pendingFiles = files.size,
            lastUploadMs = maxOf(last, _status.value.lastUploadMs),
        )
        main.post { publishState() }
    }

    /** Works out the state shown by the dot and the settings page. */
    fun publishState() {
        val state = when {
            !enabled() -> State.OFF
            isPaused() -> State.PAUSED
            full -> State.FULL
            session?.let { it.allowedAtStart && skipReason(it) == TapLogPrivacy.Skip.NONE } == false -> State.NOT_HERE
            else -> State.RECORDING
        }
        if (_status.value.state != state) _status.value = _status.value.copy(state = state)
    }
}
