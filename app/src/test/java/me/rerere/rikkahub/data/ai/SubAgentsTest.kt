package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.ToolCallId
import me.rerere.ai.agent.runAgent
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.SubAgentConfig
import me.rerere.rikkahub.data.model.SubAgentScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class SubAgentsTest {
    private val enabled = SubAgentConfig(scope = SubAgentScope.Conversation, parallelism = 2)
    private val monitor = SubAgentMonitor()
    private val twoTasks = """{"tasks":[{"task":"a","title":"任务A"},{"task":"b","title":"任务B"}]}"""
    private val fourTasks = """{"tasks":[{"task":"a"},{"task":"b"},{"task":"c"},{"task":"d"}]}"""
    private val model = Model(modelId = "child", abilities = listOf(ModelAbility.TOOL))

    private suspend fun SubAgents.invoke(input: String = twoTasks, id: String = "call"): String =
        withContext(ToolCallId(id)) {
            (tool().execute(Json.parseToJsonElement(input)).single() as UIMessagePart.Text).text
        }

    private fun String.results() = Json.decodeFromString<SubTaskResults>(this).results

    @Test
    fun parallelismUpToFourIsBoundedAndResultsKeepOrderWithoutTurnQuotaWall() = runTest {
        for (count in 1..SUB_AGENT_MAX_BATCH) {
            var active = 0
            var peak = 0
            val prepared = mutableListOf<Uuid>()
            val agents = SubAgents(
                config = enabled.copy(parallelism = count),
                monitor = monitor,
                roles = emptyMap(),
                canRead = false,
                onPrepareConversation = { childId, _, _ -> prepared += childId },
            ) { childId, title, task, _ ->
                peak = maxOf(peak, ++active)
                delay(if (task.task == "a") 100L else 10L)
                active--
                SubTaskResult("completed", task.task, conversationId = childId.toString(), title = title)
            }
            val firstBatch = agents.invoke(fourTasks, id = "call-1").results()
            assertEquals(listOf("a", "b", "c", "d"), firstBatch.map { it.summary })
            assertEquals(4, prepared.size)
            assertEquals(prepared.map { it.toString() }, firstBatch.map { it.conversationId })
            assertEquals(count, peak)

            // 同一轮或后续步骤再次调用 spawn_agent 不再触发人为 2 次额度封锁
            val secondBatch = agents.invoke(twoTasks, id = "call-2").results()
            assertEquals(listOf("a", "b"), secondBatch.map { it.summary })
            assertEquals(listOf("任务A", "任务B"), secondBatch.map { it.title })
            assertTrue(monitor.progress.value.isEmpty())
        }
    }

    @Test
    fun oneStoppedTaskDoesNotCancelSibling() = runTest {
        val agents = SubAgents(enabled, monitor, emptyMap(), true) { _, _, task, _ ->
            if (task.task == "a") awaitCancellation()
            SubTaskResult("completed", "b")
        }
        val job = async { agents.invoke().results() }
        testScheduler.runCurrent()
        monitor.progress.value.single { it.slot == 0 }.stop!!.invoke()
        val res = job.await()
        assertEquals(listOf("cancelled", "completed"), res.map { it.status })
        assertTrue(res.all { !it.conversationId.isNullOrBlank() })
        assertTrue(monitor.progress.value.isEmpty())
    }

    @Test
    fun parentCancellationReleasesAllWorkers() = runTest {
        var stopped = 0
        val agents = SubAgents(enabled, monitor, emptyMap(), false) { _, _, _, _ ->
            try {
                awaitCancellation()
            } finally {
                stopped++
            }
        }
        val job = async { agents.invoke() }
        testScheduler.runCurrent()
        assertEquals(2, monitor.progress.value.size)
        job.cancelAndJoin()
        assertEquals(2, stopped)
        assertTrue(monitor.progress.value.isEmpty())
    }

    @Test
    fun failurePreservesDiagnosticMessageAndTimeoutIsIsolated() = runTest {
        val agents = SubAgents(enabled, monitor, emptyMap(), true) { _, _, task, _ ->
            if (task.task == "a") error("workspace file missing")
            awaitCancellation()
        }
        val results = agents.invoke().results()
        assertEquals(listOf("failed", "timeout"), results.map { it.status })
        assertTrue(results[0].summary.contains("workspace file missing"))
        assertNotNull(results[0].conversationId)
        assertNotNull(results[1].conversationId)
        assertTrue(monitor.progress.value.isEmpty())
    }

    @Test
    fun roleInstructionsReachSelectedWorkerAndBatchValidationWorks() = runTest {
        val agents = SubAgents(
            config = enabled,
            monitor = monitor,
            roles = mapOf("audit" to SubAgentRolePrompt("review data", "private role prompt")),
            canRead = true,
        ) { _, _, task, role ->
            SubTaskResult("completed", "$role/${task.task}")
        }
        assertFalse(agents.tool().description.contains("private role prompt"))
        assertTrue(agents.tool().description.contains("review data"))
        assertTrue(agents.invoke("""{"tasks":[{"task":"a","role":"unknown"}]}""").contains("Unknown"))
        assertTrue(agents.invoke("""{"tasks":[]}""").contains("error"))
        assertTrue(
            agents.invoke("""{"tasks":[{"task":"1"},{"task":"2"},{"task":"3"},{"task":"4"},{"task":"5"}]}""")
                .contains("error")
        )

        val single = agents.invoke("""{"tasks":[{"task":"verify","role":"audit","title":"安全审计"}]}""").results().single()
        assertEquals("private role prompt/verify", single.summary)
        assertEquals("audit · 安全审计", single.title)
    }

    private class ChildProvider(private val answer: (Int) -> UIMessage) : Provider<ProviderSetting> {
        val params = mutableListOf<TextGenerationParams>()
        val inputs = mutableListOf<List<UIMessage>>()
        override suspend fun listModels(providerSetting: ProviderSetting) = emptyList<Model>()
        override suspend fun streamText(
            providerSetting: ProviderSetting,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): Flow<StreamChunk> = error("not streaming")

        override suspend fun generateText(
            providerSetting: ProviderSetting,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): TextGenerationResult {
            inputs += messages
            this.params += params
            return TextGenerationResult("result", "child", answer(inputs.size))
        }
    }

    private fun requestTool(step: Int) = UIMessage.assistant("").copy(
        parts = listOf(UIMessagePart.Tool("read-$step", "workspace_read_file", "{}")),
    )

    @Test
    fun childUsesAllowedReadToolsStripsThinkTagsAndIsolatesSession() = runTest {
        val provider = ChildProvider {
            if (it % 2 == 1) requestTool(it)
            else UIMessage.assistant("<think>internal analysis</think>clean answer")
        }
        val unsafe = model.copy(
            tools = setOf(BuiltInTools.Search),
            customHeaders = listOf(CustomHeader("Session-Id", "parent")),
            customBodies = listOf("previous_response_id", "messages", "tools", "session_id").map {
                CustomBody(it, JsonPrimitive("parent"))
            },
        )
        val tools = listOf(
            "workspace_read_file",
            "search_web",
            "phone_scan_junk",
            "workspace_shell",
            "spawn_agent",
            "memory",
            "workspace_write_file",
        ).map {
            Tool(it, it, execute = { listOf(UIMessagePart.Text("raw evidence")) })
        }
        val observedMessages = mutableListOf<UIMessage>()
        repeat(2) {
            val result = runSubAgent(
                task = SubTask("specific task"),
                rolePrompt = null,
                model = unsafe,
                provider = provider,
                setting = ProviderSetting.OpenAI(),
                tools = tools,
                retry = RetryPolicy.NONE,
                stream = false,
                onEvent = { event ->
                    if (event is AgentEvent.Finished) observedMessages += event.message
                },
            )
            assertEquals(SubTaskResult("completed", "clean answer"), result)
        }
        assertTrue(observedMessages.all { msg -> msg.parts.any { it is UIMessagePart.Reasoning } })
        assertEquals(4, provider.params.size)
        assertEquals("specific task", provider.inputs.first().last().toText())
        assertEquals(2, provider.inputs.first().size)
        provider.params.forEach {
            assertEquals(
                listOf("workspace_read_file", "search_web", "phone_scan_junk"),
                it.tools.map { tool -> tool.name },
            )
            assertTrue(it.model.tools.isEmpty() && it.customHeaders.isEmpty() && it.customBody.isEmpty())
            assertFalse(it.sessionId.isNullOrBlank())
        }
        assertEquals(provider.params[0].sessionId, provider.params[1].sessionId)
        assertNotEquals(provider.params[0].sessionId, provider.params[2].sessionId)
    }

    @Test
    fun approvalsAndTwelveStepLimitBehaveGracefully() = runTest {
        val provider = ChildProvider(::requestTool)
        var reads = 0
        val tool = Tool("workspace_read_file", "read", needsApproval = { true }, execute = {
            reads++
            listOf(UIMessagePart.Text("raw evidence"))
        })
        suspend fun execute(t: Tool, customProvider: ChildProvider = provider) = runSubAgent(
            task = SubTask("task"),
            rolePrompt = null,
            model = model,
            provider = customProvider,
            setting = ProviderSetting.OpenAI(),
            tools = listOf(t),
            retry = RetryPolicy.NONE,
            stream = false,
        )
        assertEquals("approval_required", execute(tool).status)
        assertEquals(0, reads)
        assertEquals("step_limit", execute(tool.copy(needsApproval = { false })).status)
        assertEquals(12, reads)

        // 若达到步数上限前已经产出了部分文本说明，不丢弃已收集的结论
        val partialProvider = ChildProvider { step ->
            UIMessage.assistant("partial findings").copy(
                parts = listOf(
                    UIMessagePart.Text("partial findings"),
                    UIMessagePart.Tool("read-$step", "workspace_read_file", "{}"),
                )
            )
        }
        val partialResult = execute(tool.copy(needsApproval = { false }), partialProvider)
        assertEquals("completed", partialResult.status)
        assertTrue(partialResult.summary.contains("partial findings"))
    }

    @Test
    fun mainAgentJoinsChildSummariesWithoutTransferringChatHistoryOrRawEvidence() = runTest {
        val parent = ChildProvider { step ->
            if (step == 1) UIMessage.assistant("").copy(parts = listOf(UIMessagePart.Tool("call-1", SUB_AGENT_TOOL, twoTasks)))
            else UIMessage.assistant("merged")
        }
        val children = mutableListOf<ChildProvider>()
        val tools = listOf(Tool("workspace_read_file", "read", execute = {
            delay(50)
            listOf(UIMessagePart.Text("raw evidence"))
        }))
        val agents = SubAgents(enabled, monitor, emptyMap(), true) { childId, title, task, prompt ->
            val child = ChildProvider { step ->
                if (step == 1) requestTool(step) else UIMessage.assistant("summary-" + task.task)
            }
            children += child
            runSubAgent(
                task = task,
                rolePrompt = prompt,
                model = model,
                provider = child,
                setting = ProviderSetting.OpenAI(),
                tools = tools,
                retry = RetryPolicy.NONE,
                stream = false,
            ).copy(conversationId = childId.toString(), title = title)
        }
        val request = AgentRequest(
            provider = parent,
            providerSetting = ProviderSetting.OpenAI(),
            messages = listOf(UIMessage.user("private parent history")),
            tools = listOf(agents.tool()),
            stream = false,
        )
        val end = runAgent(request, object : AgentHooks {
            override fun executionOf(toolName: String) = subAgentExecution(toolName)
            override suspend fun prepareStep(messages: List<UIMessage>) =
                StepRequest(messages, TextGenerationParams(model = model, sessionId = "main"))
        }).filterIsInstance<AgentEvent.Finished>().single()
        assertEquals(AgentFinishReason.Completed, end.reason)
        assertEquals(2, parent.inputs.size)
        assertEquals(2, children.size)
        assertEquals(50L, testScheduler.currentTime)
        assertTrue(children.all { child -> child.params.size == 2 && !child.inputs.toString().contains("private parent history") })
        assertEquals(2, children.map { it.params.first().sessionId }.toSet().size)
        val call = parent.inputs.last().last().getTools().single()
        assertEquals("call-1", call.toolCallId)
        assertFalse(parent.inputs.toString().contains("raw evidence"))
        val results = (call.output.single() as UIMessagePart.Text).text.results()
        assertEquals(listOf("summary-a", "summary-b"), results.map { it.summary })
        assertTrue(results.all { !it.conversationId.isNullOrBlank() })
        assertTrue(monitor.progress.value.isEmpty())
    }
}
