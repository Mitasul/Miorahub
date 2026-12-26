package me.rerere.rikkahub.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class)
class StreamingCoalescerTest {

    @Test
    fun `emits first token immediately and coalesces sub-frame bursts before finish`() = runTest {
        val messageId = Uuid.random()
        fun msg(text: String) = UIMessage(
            id = messageId,
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text(text)),
        )

        val timeSource = testScheduler.timeSource
        val received = mutableListOf<AgentEvent>()

        val job = launch {
            flow {
                emit(AgentEvent.MessageUpdated(msg("你")))
                emit(AgentEvent.MessageUpdated(msg("你好")))
                emit(AgentEvent.MessageUpdated(msg("你好，")))
                emit(AgentEvent.MessageUpdated(msg("你好，世")))
                val finalMsg = msg("你好，世界")
                emit(AgentEvent.MessageUpdated(finalMsg))
                emit(AgentEvent.Finished(finalMsg, AgentFinishReason.Completed))
            }
                .coalesceStreamingUpdates(intervalMs = 8L, timeSource = timeSource)
                .toList(received)
        }

        advanceTimeBy(50L)
        job.join()

        // 首包立即发出，同帧连续 4 个增量合并为最后状态并在 Finished 前刷出，绝不丢包且减少主线程风暴
        val updates = received.filterIsInstance<AgentEvent.MessageUpdated>()
        assertTrue(updates.size in 2..3)
        assertEquals("你", (updates.first().message.parts.single() as UIMessagePart.Text).text)
        assertEquals("你好，世界", (updates.last().message.parts.single() as UIMessagePart.Text).text)
        assertTrue(received.last() is AgentEvent.Finished)
    }

    @Test
    fun `flushes pending tool approval immediately without waiting frame window`() = runTest {
        val messageId = Uuid.random()
        val first = UIMessage(
            id = messageId,
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("准备执行")),
        )
        val pendingTool = UIMessage(
            id = messageId,
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("准备执行"),
                UIMessagePart.Tool(
                    toolCallId = "call_1",
                    toolName = "bash",
                    input = "{}",
                    approvalState = ToolApprovalState.Pending,
                ),
            ),
        )

        val timeSource = testScheduler.timeSource
        val received = flow {
            emit(AgentEvent.MessageUpdated(first))
            emit(AgentEvent.MessageUpdated(pendingTool))
            emit(AgentEvent.Finished(pendingTool, AgentFinishReason.AwaitingApproval(setOf("call_1"))))
        }
            .coalesceStreamingUpdates(intervalMs = 8L, timeSource = timeSource)
            .toList()

        val updates = received.filterIsInstance<AgentEvent.MessageUpdated>()
        assertEquals(2, updates.size)
        assertTrue(updates[1].message.getTools().single().isPending)
    }

    @Test
    fun `adaptive interval scales smoothly with streaming body length`() {
        fun textMsg(chars: Int) = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("a".repeat(chars))),
        )
        val shortReasoning = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Reasoning("思考".repeat(100))),
        )
        val longReasoning = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Reasoning("思考".repeat(800))),
        )

        assertEquals(24L, adaptiveStreamingIntervalMs(textMsg(120)))
        assertEquals(32L, adaptiveStreamingIntervalMs(textMsg(900)))
        assertEquals(40L, adaptiveStreamingIntervalMs(textMsg(2400)))
        assertEquals(48L, adaptiveStreamingIntervalMs(textMsg(6000)))
        assertEquals(24L, adaptiveStreamingIntervalMs(shortReasoning))
        assertEquals(32L, adaptiveStreamingIntervalMs(longReasoning))
    }
}
