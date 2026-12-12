package dev.patrickgold.florisboard.vk.taplog

import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TapLogQueueTest {
    private val dir: File = Files.createTempDirectory("taplog").toFile()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    private fun okReply(f: File, bytes: Long = f.length(), sha: String = TapLogQueue.sha256(f)) =
        """{"ok":true,"bytes":$bytes,"sha256":"$sha"}"""

    @Test
    fun `a batch is gzipped JSON lines, oldest first`() {
        val q = TapLogQueue(dir)
        val b = assertNotNull(q.write("{\"e\":\"b\"}\n", 2000))
        val a = assertNotNull(q.write("{\"e\":\"a\"}\n", 1000))
        assertEquals(listOf(a, b), q.pending())
        val text = GZIPInputStream(a.inputStream()).bufferedReader().readText()
        assertEquals("{\"e\":\"a\"}\n", text)
        assertNull(q.write("", 3000))
    }

    @Test
    fun `only a matching confirmation deletes the batch`() {
        val q = TapLogQueue(dir)
        val f = assertNotNull(q.write("line\n", 1))
        assertFalse(q.confirm(f, "not json"))
        assertFalse(q.confirm(f, """{"ok":false,"bytes":${f.length()},"sha256":"${TapLogQueue.sha256(f)}"}"""))
        assertFalse(q.confirm(f, okReply(f, bytes = f.length() + 1)))
        assertFalse(q.confirm(f, okReply(f, sha = "00".repeat(32))))
        assertTrue(f.exists())
        assertTrue(q.confirm(f, okReply(f, sha = TapLogQueue.sha256(f).uppercase())))
        assertFalse(f.exists())
        assertTrue(q.pending().isEmpty())
    }

    @Test
    fun `full at the cap, half-written files are dropped, clear empties it`() {
        val q = TapLogQueue(dir, capBytes = 200)
        repeat(10) { q.write("x".repeat(500) + it, it.toLong()) }
        assertTrue(q.isFull())
        assertTrue(q.resumeBytes < q.capBytes)
        File(dir, "123-001.jsonl.gz.part").writeText("half")
        val again = TapLogQueue(dir, capBytes = 200)
        assertFalse(File(dir, "123-001.jsonl.gz.part").exists())
        assertEquals(10, again.pending().size)
        again.clear()
        assertTrue(again.pending().isEmpty())
        assertFalse(again.isFull())
    }
}
