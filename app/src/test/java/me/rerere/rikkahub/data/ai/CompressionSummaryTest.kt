package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionSummaryTest {
    private fun reply(vararg parts: UIMessagePart) = UIMessage(
        role = MessageRole.ASSISTANT,
        parts = parts.toList(),
    )

    @Test
    fun `plain text reply is the summary`() {
        val summary = reply(UIMessagePart.Text("  [Summary of previous conversation]\n## User Goals\n...  "))
            .compressionSummaryOrNull()

        assertEquals("[Summary of previous conversation]\n## User Goals\n...", summary)
    }

    @Test
    fun `reply with a tool call is rejected even if it has text`() {
        val summary = reply(
            UIMessagePart.Text("Let me check the file first."),
            UIMessagePart.Tool(toolCallId = "call_1", toolName = "workspace_shell", input = "{}"),
        ).compressionSummaryOrNull()

        assertNull(summary)
    }

    @Test
    fun `inline think tags are stripped`() {
        val summary = reply(UIMessagePart.Text("<think>planning the summary</think>\n[Summary of previous conversation]"))
            .compressionSummaryOrNull()

        assertEquals("[Summary of previous conversation]", summary)
    }

    @Test
    fun `reasoning parts are not part of the summary`() {
        val summary = reply(
            UIMessagePart.Reasoning(reasoning = "planning the summary"),
            UIMessagePart.Text("[Summary of previous conversation]"),
        ).compressionSummaryOrNull()

        assertEquals("[Summary of previous conversation]", summary)
    }

    @Test
    fun `reply without text gives a blank summary`() {
        assertEquals("", reply().compressionSummaryOrNull())
    }

    @Test
    fun `truncated blocked and empty responses never replace the context`() {
        val result = TextGenerationResult("id", "model", UIMessage.assistant("summary"))
        for (reason in listOf("length", "MAX_TOKENS", "incomplete:max_output_tokens", "content_filter", "tool_use", "failed")) {
            assertNull(result.copy(finishReason = reason).completeSummaryOrNull())
        }
        for (reason in listOf(null, "STOP", "end_turn", "completed")) {
            assertEquals("summary", result.copy(finishReason = reason).completeSummaryOrNull())
        }
        assertNull(result.copy(message = UIMessage.assistant("  ")).completeSummaryOrNull())
        val serverTool = UIMessagePart.ServerTool("id", "search", status = ServerToolStatus.COMPLETED)
        assertNull(reply(UIMessagePart.Text("text"), serverTool).compressionSummaryOrNull())
    }

    @Test
    fun `side requests use fresh sessions without enabled tools or chat output limits`() {
        val model = Model(
            tools = setOf(BuiltInTools.Search),
            customBodies = listOf(CustomBody("tool_choice", JsonPrimitive("required"))),
        )
        val assistant = Assistant(
            maxTokens = 10,
            customHeaders = listOf(CustomHeader("Session-Id", "chat"), CustomHeader("X-Project", "test")),
            customBodies = listOf(CustomBody("max_tokens", JsonPrimitive(10)), CustomBody("seed", JsonPrimitive(2))),
        )
        val params = compressionParams(model, assistant, 2048)
        assertNotEquals(params.sessionId, compressionParams(model, assistant, 2048).sessionId)
        assertTrue(params.model.tools.isEmpty())
        assertTrue(params.tools.isEmpty())
        assertEquals(2048, params.maxTokens)
        assertEquals(listOf("seed"), params.customBody.map { it.key })
        assertEquals(listOf("X-Project"), params.customHeaders.map { it.name })
    }
}
