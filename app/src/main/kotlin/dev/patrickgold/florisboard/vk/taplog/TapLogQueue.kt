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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/**
 * Voice Keyboard: the tap log's batch files waiting on the phone for the server.
 *
 * Each batch is a gzipped JSON Lines file, named by the time it was started, so a plain sort gives the
 * upload order. A batch leaves the phone only when the server has confirmed every byte of it ([confirm]):
 * a failed upload leaves it for the next try. When the batches reach [capBytes] (no connection for a long
 * time) the log stops recording rather than throwing anything away; [isFull] is what the recorder asks.
 *
 * Not thread-safe by itself: the recorder calls it from one background thread.
 */
class TapLogQueue(val dir: File, val capBytes: Long = DEFAULT_CAP_BYTES) {

    private var seq = 0

    init {
        dir.mkdirs()
        // A batch cut off half-written by a crash or a kill is never sent: only finished files are renamed in.
        dir.listFiles { f -> f.name.endsWith(TMP_SUFFIX) }?.forEach { it.delete() }
    }

    /** Writes [lines] (already joined, one JSON object per line) as a new batch. Null if there is nothing. */
    fun write(content: String, startedMs: Long): File? {
        if (content.isEmpty()) return null
        dir.mkdirs()
        seq = (seq + 1) % 1000
        val name = "$startedMs-${seq.toString().padStart(3, '0')}$SUFFIX"
        val tmp = File(dir, name + TMP_SUFFIX)
        GZIPOutputStream(tmp.outputStream().buffered()).use { it.write(content.toByteArray(Charsets.UTF_8)) }
        val out = File(dir, name)
        if (!tmp.renameTo(out)) {
            tmp.delete()
            return null
        }
        return out
    }

    /** Finished batches, oldest first. */
    fun pending(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }?.sortedBy { it.name } ?: emptyList()

    fun totalBytes(): Long = pending().sumOf { it.length() }

    /** Full means stop recording until uploads make room again; resumes below [resumeBytes]. */
    fun isFull(): Boolean = totalBytes() >= capBytes

    val resumeBytes: Long get() = capBytes - capBytes / 10

    /**
     * The server's answer to the upload of [file]. The batch is deleted only when the answer says ok and
     * names the same number of bytes and the same SHA-256 as the file on the phone; anything else keeps it.
     */
    fun confirm(file: File, reply: String): Boolean {
        if (!accepts(file, reply)) return false
        return file.delete()
    }

    fun accepts(file: File, reply: String): Boolean {
        val obj = runCatching { Json.parseToJsonElement(reply) as? JsonObject }.getOrNull() ?: return false
        if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull != true) return false
        val bytes = (obj["bytes"] as? JsonPrimitive)?.longOrNull ?: return false
        val sha = (obj["sha256"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return false
        if (bytes != file.length()) return false
        return sha.equals(sha256(file), ignoreCase = true)
    }

    /** Deletes every batch on the phone (the settings page's "Delete what's on the phone"). */
    fun clear(): Int {
        var n = 0
        dir.listFiles()?.forEach { if (it.delete()) n++ }
        return n
    }

    companion object {
        const val SUFFIX = ".jsonl.gz"
        private const val TMP_SUFFIX = ".part"
        const val DEFAULT_CAP_BYTES = 50L * 1024 * 1024

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
