package dev.patrickgold.florisboard.vk.taplog

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TapLogJsonTest {
    private fun parse(line: String) = Json.parseToJsonElement(line) as JsonObject

    @Test
    fun `a line is valid JSON with kind and time first`() {
        val line = TapLogLine("tap", 1765500000123L)
            .put("id", 7)
            .put("x", 3.14159f)
            .put("k", "q")
            .flag("lp", true)
            .flag("cancel", false)
            .put("cur", intArrayOf(4, 9))
            .build()
        assertTrue(line.startsWith("{\"e\":\"tap\",\"t\":1765500000123,"))
        val obj = parse(line)
        assertEquals("tap", obj["e"]!!.jsonPrimitive.content)
        assertEquals("3.142", obj["x"]!!.jsonPrimitive.content)
        assertEquals("true", obj["lp"]!!.jsonPrimitive.content)
        assertFalse("cancel" in obj)
        assertEquals("[4,9]", obj["cur"].toString())
    }

    @Test
    fun `text with quotes, newlines and control characters round-trips`() {
        val text = "he said \"hi\"\nthen\ttabbed \\ \u0001 and   done"
        val obj = parse(TapLogLine("ed", 1).put("ins", text).build())
        assertEquals(text, obj["ins"]!!.jsonPrimitive.content)
    }

    @Test
    fun `emoji survive`() {
        val text = "ok 👍"
        val obj = parse(TapLogLine("ed", 1).put("ins", text).build())
        assertEquals(text, obj["ins"]!!.jsonPrimitive.content)
    }

    @Test
    fun `NaN and null are left out`() {
        val obj = parse(TapLogLine("tap", 1).put("ux", Float.NaN).put("app", null as String?).build())
        assertFalse("ux" in obj)
        assertFalse("app" in obj)
    }

    @Test
    fun `round3 writes short decimals`() {
        assertEquals("0", TapLogLine.round3(0f))
        assertEquals("1.5", TapLogLine.round3(1.5f))
        assertEquals("-0.25", TapLogLine.round3(-0.25f))
        assertEquals("2.001", TapLogLine.round3(2.0009f))
        assertEquals("0", TapLogLine.round3(-0.0001f))
    }

    @Test
    fun `settings snapshot nests as an object`() {
        val obj = parse(TapLogLine("field", 1).putRaw("set", TapLogLine.obj(mapOf("ac" to "true", "s\"x" to "a\nb"))).build())
        val set = obj["set"] as JsonObject
        assertEquals("true", set["ac"]!!.jsonPrimitive.content)
        assertEquals("a\nb", set["s\"x"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a list of words round-trips`() {
        val obj = parse(TapLogLine("bar", 1).put("w", "wil").put("c", listOf("will", "willing", "it's \"ok\"")).put("ac", 0).build())
        val words = obj["c"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("will", "willing", "it's \"ok\""), words)
        assertEquals("wil", obj["w"]!!.jsonPrimitive.content)
    }
}
