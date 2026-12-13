package dev.patrickgold.florisboard.vk.taplog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TapLogUploadTest {
    @Test
    fun `batches go to the learning service under vk, like the other learning endpoints`() {
        assertEquals("vk/taplog?name=1797127190000-001.jsonl.gz", TapLogUpload.path("1797127190000-001.jsonl.gz"))
        assertTrue(TapLogUpload.PATH.startsWith("vk/"))
    }

    @Test
    fun `a batch name the queue makes matches the server's pattern once encoded`() {
        val name = "1797127190000-001.jsonl.gz"
        assertTrue(Regex("""^\d{10,16}-\d{3}\.jsonl\.gz$""").matches(name))
        assertEquals("vk/taplog?name=$name", TapLogUpload.path(name))
    }
}
