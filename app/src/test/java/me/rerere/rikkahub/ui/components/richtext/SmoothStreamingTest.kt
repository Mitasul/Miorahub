package me.rerere.rikkahub.ui.components.richtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothStreamingTest {

    @Test
    fun `never splits utf16 surrogate pairs`() {
        val text = "A🚀B" // 'A'(0), high(1), low(2), 'B'(3)
        val safe = advanceToSafeBoundary(text, 2)
        assertEquals(3, safe)
        assertEquals("A🚀", text.substring(0, safe))
    }

    @Test
    fun `crosses consecutive markdown delimiters atomically`() {
        val bold = "这是**重点**内容"
        // 落在第一个 '*' 之后（下标 3）时，应一次跨过 "**" 到下标 4，避免单帧变成斜体
        assertEquals(4, advanceToSafeBoundary(bold, 3))

        val fence = "```kotlin\nprintln()\n```"
        // 落在第一个 '`' 之后（下标 1）时，应一次跨过 "```" 到下标 3
        assertEquals(3, advanceToSafeBoundary(fence, 1))
    }

    @Test
    fun `does not pause right after trailing backslash escape`() {
        val latex = """公式 \[x + y\]"""
        val slashAfterIndex = latex.indexOf('\\') + 1
        assertEquals(slashAfterIndex + 1, advanceToSafeBoundary(latex, slashAfterIndex))
    }

    @Test
    fun `adaptive smooth step drains burst smoothly and catches up fast backlog`() {
        val target = "这是一段一次性突发到达的二十五个字符的流式回复内容"
        var index = 0
        var carry = 0f
        var frames = 0
        while (index < target.length && frames < 60) {
            val (next, nextCarry) = computeNextSmoothStep(
                target = target,
                currentLength = index,
                dtSeconds = 0.016f,
                carry = carry,
                finishing = false,
            )
            assertTrue(next >= index)
            index = next
            carry = nextCarry
            frames++
        }
        assertEquals(target.length, index)
        // 25 字分块应在多帧内平滑推进完毕（既不是 1 帧全跳出，也不会拖延超过 1 秒）
        assertTrue("Expected multi-frame smooth reveal, got $frames frames", frames in 5..30)
    }
}
