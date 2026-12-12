package dev.patrickgold.florisboard.vk.taplog

import dev.patrickgold.florisboard.vk.taplog.TapLogDiff.Change
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TapLogDiffTest {
    @Test
    fun `a typed letter is one insert at the cursor`() {
        assertEquals(Change.Edit(4, "", "o"), TapLogDiff.diff(0, "hell", 0, "hello"))
    }

    @Test
    fun `nothing changed`() {
        assertNull(TapLogDiff.diff(10, "same text", 10, "same text"))
    }

    @Test
    fun `a word fixed far back is found where it is`() {
        val old = "I went to teh store and bought milk"
        val new = "I went to the store and bought milk"
        // "t" is common to both, so the edit starts one letter into the word.
        assertEquals(Change.Edit(11, "eh", "he"), TapLogDiff.diff(0, old, 0, new))
    }

    @Test
    fun `windows at different offsets line up`() {
        // The window moved right by 3 as the text grew past its start.
        val old = "abcdefghij"            // offset 100: 100..109
        val new = "defghijX"              // offset 103: 103..110
        assertEquals(Change.Edit(110, "", "X"), TapLogDiff.diff(100, old, 103, new))
    }

    @Test
    fun `backspace removes`() {
        assertEquals(Change.Edit(2, "c", ""), TapLogDiff.diff(0, "abc", 0, "ab"))
    }

    @Test
    fun `windows that do not overlap resync`() {
        assertEquals(Change.Resync, TapLogDiff.diff(0, "abc", 50, "xyz"))
        assertEquals(Change.Resync, TapLogDiff.diff(-1, "abc", 0, "abc"))
    }

    @Test
    fun `a long paste resyncs`() {
        val pasted = "x".repeat(TapLogDiff.MAX_EDIT + 1)
        assertEquals(Change.Resync, TapLogDiff.diff(0, "ab", 0, "a${pasted}b"))
    }

    @Test
    fun `an emoji is never split`() {
        val thumbs = "👍"
        val ok = "👌"
        val c = TapLogDiff.diff(0, "a$thumbs", 0, "a$ok")
        assertEquals(Change.Edit(1, thumbs, ok), c)
    }

    @Test
    fun `emptied field`() {
        assertEquals(Change.Edit(0, "hello", ""), TapLogDiff.diff(0, "hello", 0, ""))
    }
}
