package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.Json
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.uuid.Uuid

class SubAgentConfigTest {
    private val project = Uuid.random()
    private val target = WorkTarget(project, "/workspace/data")
    private val enabledConfig = SubAgentConfig(
        scope = SubAgentScope.Conversation,
        modelId = Uuid.random(),
        parallelism = 4,
        roles = listOf(SubAgentRole(Uuid.random(), "review data")),
    )
    private val config = ConversationConfig(workMode = true, workspaceId = project, subAgents = enabledConfig)
    private val chat = Conversation.ofId(Uuid.random()).copy(config = config, workspaceCwd = target.cwd)

    @Test
    fun legacyAndChatConversationsRespectEnableState() {
        val old = Json.decodeFromString<ConversationConfig>("""{"workMode":true}""")
        assertEquals(SubAgentScope.Off, old.subAgents.scope)
        assertFalse(old.subAgents.isEnabled)
        assertNull(old.parentConversationId)

        // 兼容旧配置中的 Once 枚举反序列化，仍视为开启
        val legacyOnce = Json.decodeFromString<ConversationConfig>("""{"workMode":true,"subAgents":{"scope":"Once"}}""")
        assertTrue(legacyOnce.subAgents.isEnabled)

        assertNull(chat.copy(config = config.copy(workMode = false)).activeSubAgents(target))
        assertNull(chat.activeSubAgents(null))
        assertNull(chat.activeSubAgents(target.copy(workspaceId = Uuid.random())))
        assertEquals(enabledConfig, chat.activeSubAgents(target))
    }

    @Test
    fun childSubAgentConversationCannotRecursivelySpawnSubAgents() {
        val parentId = Uuid.random()
        val childChat = chat.copy(
            config = config.copy(parentConversationId = parentId),
        )
        assertNull(childChat.activeSubAgents(target))

        val persisted = Json.decodeFromString<ConversationConfig>(Json.encodeToString(childChat.config!!))
        assertEquals(parentId, persisted.parentConversationId)
    }

    @Test
    fun subAgentsPersistAcrossAssistantEditsWorkspaceSwitchesAndForks() {
        val assistant = Assistant(
            id = chat.assistantId,
            workspaceId = project,
            defaultSubAgents = enabledConfig,
        )
        val settings = Settings(assistants = listOf(assistant), assistantId = assistant.id)

        // 新建会话首次绑定时自动继承助手默认的子 Agent 配置
        val freshBound = Conversation(assistantId = assistant.id, messageNodes = emptyList()).bindConfig(settings)
        assertEquals(enabledConfig, freshBound.config?.subAgents)

        val message = UIMessage.user("task")
        val current = chat.copy(messageNodes = listOf(message.toMessageNode()))

        // 修改助手搜索/模型或切换工作区不会强行关闭已开启的子 Agent
        val edited = current.withAssistantUpdate(assistant.copy(enableWebSearch = true), settings)
        assertEquals(enabledConfig, edited.config?.subAgents)

        val switchedWorkspace = current.withWorkMode(settings, Uuid.random())
        assertEquals(enabledConfig, switchedWorkspace.config?.subAgents)

        // 从子 Agent 子对话派生分支（Fork）时，保留配置但升级为顶层独立会话（清除 parentConversationId）
        val childConversation = current.copy(config = config.copy(parentConversationId = Uuid.random()))
        val forked = childConversation.fork(message.id, emptySet()) { it }
        assertEquals(enabledConfig, forked?.config?.subAgents)
        assertNull(forked?.config?.parentConversationId)
    }

    @Test
    fun interruptedTasksAreClosedWithoutReplayingSiblingToolsOrDiscardingResults() {
        val done = UIMessagePart.Tool("done", "read", "{}", output = listOf(UIMessagePart.Text("kept")))
        val task = UIMessagePart.Tool("active", "spawn_agent", "{}", startedAt = Clock.System.now())
        val pending = UIMessagePart.Tool("other", "write", "{}")
        fun stored(other: UIMessagePart.Tool) = chat.copy(messageNodes = listOf(
            UIMessage.assistant("").copy(parts = listOf(done, task, other)).toMessageNode(),
        ))
        val restored = stored(pending).recoverInterruptedTools()
        val tools = restored.currentMessages.single().getTools()
        assertTrue(tools.all { it.isExecuted })
        assertEquals(done, tools.first())
        assertTrue(tools.last().output.toString().contains("interrupted"))
        assertSame(restored, restored.recoverInterruptedTools())
        val approval = stored(pending.copy(approvalState = ToolApprovalState.Pending))
        assertSame(approval, approval.recoverInterruptedTools())
        assertFalse(approval.currentMessages.single().getTools().last().isExecuted)
    }
}
