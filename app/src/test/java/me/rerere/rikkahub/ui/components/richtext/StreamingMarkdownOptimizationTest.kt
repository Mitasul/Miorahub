package me.rerere.rikkahub.ui.components.richtext

import me.rerere.rikkahub.ui.components.message.previewReasoningTail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingMarkdownOptimizationTest {

    @Test
    fun `splitStreamingMarkdownSegments keeps frozen prefixes identical as tail grows`() {
        val sec1 = "## 第一章\n\n" + "第一段详细阐述内容。".repeat(120)
        val sec2 = "## 第二章\n\n" + "第二段详细推导过程。".repeat(120)
        val tailStart = "## 第三章\n\n" + "正在流式输出的末尾文本。".repeat(35)

        val stepA = "$sec1\n\n$sec2\n\n$tailStart"
        val stepB = "$stepA 新增的一句话。"
        val stepC = "$stepB\n\n补充更多结尾说明。".repeat(1)

        val (frozenA, tailA) = splitStreamingMarkdownSegments(stepA)
        val (frozenB, tailB) = splitStreamingMarkdownSegments(stepB)
        val (frozenC, _) = splitStreamingMarkdownSegments(stepC)

        assertEquals(2, frozenA.size)
        assertEquals(sec1, frozenA[0])
        assertEquals(sec2, frozenA[1])
        assertEquals(tailStart, tailA)
        assertEquals(frozenA, frozenB)
        assertTrue(tailB.startsWith(tailA))
        assertEquals(frozenA[0], frozenC[0])
        assertEquals(frozenA[1], frozenC[1])
    }

    @Test
    fun `splitStreamingMarkdownSegments never splits inside code fence or math block`() {
        val intro = "前言说明。\n\n" + "背景介绍文字。".repeat(110)
        val bigCode = "```kotlin\n" + ("val x = 1\n\nval y = 2\n".repeat(80)) + "```"
        val outro = "总结段落。" + "收尾内容。".repeat(80)

        val doc = "$intro\n\n$bigCode\n\n$outro"
        val (frozen, tail) = splitStreamingMarkdownSegments(doc)

        val all = frozen + tail
        assertTrue(all.none { segment ->
            val fences = Regex("(?m)^```").findAll(segment).count()
            fences % 2 != 0
        })
    }

    @Test
    fun `previewReasoningTail bounds length at newline boundary and preserves open code fence`() {
        val prefix = "思考步骤\n".repeat(200) + "```python\n" + "x = 1\n".repeat(150)
        val recent = "y = 2\nz = x + y"
        val tail = previewReasoningTail("$prefix$recent", maxChars = 240, maxLines = 8)

        assertTrue(tail.startsWith("```python\n"))
        assertTrue(tail.endsWith(recent))
        assertTrue(tail.length < 400)
    }
}
