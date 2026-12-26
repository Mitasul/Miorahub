package me.rerere.rikkahub.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlOutputTest {
    @Test
    fun onlyCompleteHtmlBlocksAreSaveable() {
        val ticks = "\u0060".repeat(3)
        val blocks = htmlOutputs(
            "Intro\n${ticks}HTML title\n<div>方案一</div>\n$ticks\n" +
                "~~~js\nalert('ignored')\n~~~\n~~~htm\n<p>二</p>\n~~~\n" +
                "${ticks}html\nunfinished"
        )
        assertEquals(listOf("<div>方案一</div>\n", "<p>二</p>\n"), blocks)
        assertTrue(htmlOutputs("~~~text\n<html>example</html>\n~~~").isEmpty())
        assertTrue(htmlOutputs("See <html>example</html>").isEmpty())
        assertTrue(htmlOutputs("~~~html\n\n~~~").isEmpty())
    }

    @Test
    fun rawDocumentSurvivesAndInnerFencesDoNotEndAnOuterBlock() {
        val raw = "<!DOCTYPE html>\r\n<html lang='zh'>中文</html>"
        assertEquals(listOf(raw), htmlOutputs(raw))
        assertEquals(listOf("~~~\n"), htmlOutputs("~~~~html\n~~~\n~~~~"))
        assertEquals(listOf("<html>hi</html>\n"), htmlOutputs("~~~\n<html>hi</html>\n~~~"))
    }

    @Test
    fun onlyRegularProjectHtmlGetsAResultCard() {
        assertEquals("one/page.HTM", relativeHtmlPath("/workspace", "/workspace/one/page.HTM"))
        assertNull(relativeHtmlPath("/workspace", "/workspace/.ssh/page.html"))
        assertEquals(".ssh/page.html", relativeHtmlFilePath("/workspace", "/workspace/.ssh/page.html"))
        assertNull(relativeHtmlPath("/workspace", "/workspace/../page.html"))
        assertNull(relativeHtmlPath("/workspace", "/workspace/page.txt"))
        assertNull(relativeHtmlPath("/workspace", "/upload/page.html"))
    }

    @Test
    fun outputMustStayInSelectedWorkspace() {
        assertEquals("", relativeProjectFolder("/workspace", null))
        assertEquals("one/two", relativeProjectFolder("/workspace", "/workspace/one/two/"))
        assertEquals("team", relativeProjectFolder("/", "/team"))
        assertNull(relativeProjectFolder("/workspace", "/workspace-2"))
        assertNull(relativeProjectFolder("/workspace", "/workspace/../etc"))
        assertNull(relativeProjectFolder("/workspace", "/workspace/a\\..\\etc"))
        assertNull(relativeProjectFolder("/workspace", "/tmp"))
    }
}
