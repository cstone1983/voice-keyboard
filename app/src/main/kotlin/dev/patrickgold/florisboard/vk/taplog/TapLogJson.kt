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

import kotlin.math.roundToLong

/**
 * Voice Keyboard: one line of the tap log, as compact JSON (JSON Lines: one object per line).
 *
 * Hand-written rather than through a serializer because it runs on the touch path: a line is a few
 * appends into one StringBuilder. Every line starts with its kind (`e`) and its time (`t`, Unix ms);
 * the keys are short because a day holds thousands of lines. The format is read by
 * `tools/taplog/taplog_report.py` and documented in `docs/tap-log.md`.
 */
class TapLogLine(kind: String, timeMs: Long) {
    private val sb = StringBuilder(160)

    init {
        sb.append("{\"e\":")
        quote(sb, kind)
        sb.append(",\"t\":").append(timeMs)
    }

    private fun key(k: String) {
        sb.append(',')
        quote(sb, k)
        sb.append(':')
    }

    fun put(k: String, v: String?): TapLogLine {
        if (v == null) return this
        key(k)
        quote(sb, v)
        return this
    }

    fun put(k: String, v: Int): TapLogLine {
        key(k)
        sb.append(v)
        return this
    }

    fun put(k: String, v: Long): TapLogLine {
        key(k)
        sb.append(v)
        return this
    }

    /** Booleans are only written when true, to keep lines short; a missing key reads as false. */
    fun flag(k: String, v: Boolean): TapLogLine {
        if (!v) return this
        key(k)
        sb.append("true")
        return this
    }

    /** Three decimals is a thousandth of a key width, far below what a finger can do. NaN is left out. */
    fun put(k: String, v: Float): TapLogLine {
        if (v.isNaN() || v.isInfinite()) return this
        key(k)
        sb.append(round3(v))
        return this
    }

    fun put(k: String, v: IntArray): TapLogLine {
        key(k)
        sb.append('[')
        v.forEachIndexed { i, n ->
            if (i > 0) sb.append(',')
            sb.append(n)
        }
        sb.append(']')
        return this
    }

    /** A list of strings (the words the suggestion bar offered). */
    fun put(k: String, v: List<String>): TapLogLine {
        key(k)
        sb.append('[')
        v.forEachIndexed { i, w ->
            if (i > 0) sb.append(',')
            quote(sb, w)
        }
        sb.append(']')
        return this
    }

    /** A nested object already written as JSON (the settings snapshot). */
    fun putRaw(k: String, json: String): TapLogLine {
        key(k)
        sb.append(json)
        return this
    }

    fun build(): String = sb.append('}').toString()

    companion object {
        fun round3(v: Float): String {
            val scaled = (v.toDouble() * 1000.0).roundToLong()
            val neg = scaled < 0
            val abs = if (neg) -scaled else scaled
            val whole = abs / 1000
            val frac = abs % 1000
            val out = StringBuilder(12)
            if (neg && abs != 0L) out.append('-')
            out.append(whole)
            if (frac != 0L) {
                out.append('.')
                var f = frac.toString().padStart(3, '0')
                while (f.endsWith('0')) f = f.dropLast(1)
                out.append(f)
            }
            return out.toString()
        }

        fun quote(sb: StringBuilder, s: String) {
            sb.append('"')
            for (c in s) {
                when (c) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (c < ' ' || c == '\u2028' || c == '\u2029') {
                        sb.append("\\u").append(Integer.toHexString(c.code).padStart(4, '0'))
                    } else {
                        sb.append(c)
                    }
                }
            }
            sb.append('"')
        }

        /** A flat object of string values, for the settings snapshot. */
        fun obj(values: Map<String, String>): String {
            val sb = StringBuilder(64 + values.size * 24)
            sb.append('{')
            var first = true
            for ((k, v) in values) {
                if (!first) sb.append(',')
                first = false
                quote(sb, k)
                sb.append(':')
                quote(sb, v)
            }
            return sb.append('}').toString()
        }
    }
}
