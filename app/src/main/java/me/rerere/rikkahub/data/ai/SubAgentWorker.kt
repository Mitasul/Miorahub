package me.rerere.rikkahub.data.ai

import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.ToolExecution
import me.rerere.ai.agent.runAgent
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.createWorkspaceTools
import me.rerere.rikkahub.data.ai.tools.localProjectTools
import me.rerere.rikkahub.data.ai.transformers.transformThinkTags
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.coalesceStreamingUpdates
import me.rerere.workspace.WorkspaceShellStatus
import kotlin.time.Clock
import kotlin.uuid.Uuid

private val workspaceReadTools = setOf(
    "workspace_list_files",
    "workspace_search_files",
    "workspace_read_file",
)

private val extraReadTools = setOf(
    "search_web",
    "phone_storage_overview",
    "phone_list_directory",
    "phone_scan_junk",
    "phone_find_large_files",
    "phone_find_duplicates",
)

internal val subAgentAllowedReadTools: Set<String> = workspaceReadTools + extraReadTools

internal fun subAgentExecution(toolName: String): ToolExecution = when (toolName) {
    SUB_AGENT_TOOL -> ToolExecution.Background
    in subAgentAllowedReadTools -> ToolExecution.ReadOnly
    else -> ToolExecution.Ordered
}

/**
 * 为子 Agent 构建只读探索工具集：同时支持本地工作区与远程 SSH/VPS 工作区，不做隐藏文件或过度目录封锁。
 */
internal suspend fun subAgentReadTools(
    workspace: WorkspaceEntity?,
    repository: WorkspaceRepository,
    cwd: String?,
    parentTools: List<Tool> = emptyList(),
): List<Tool> {
    val wsReads = when {
        workspace == null || workspace.shellStatus == WorkspaceShellStatus.FILES_MISSING.name -> emptyList()
        !workspace.isSsh() -> {
            localProjectTools(workspace, repository, cwd, includeHidden = true)
                .filter { it.name in workspaceReadTools }
        }
        workspace.shellStatus == WorkspaceShellStatus.READY.name -> {
            createWorkspaceTools(workspace.id, repository, cwd)
                .filter { it.name in workspaceReadTools }
        }
        else -> emptyList()
    }
    val inheritedReads = parentTools.filter { it.name in extraReadTools }
    return (wsReads + inheritedReads)
        .distinctBy { it.name }
        .map { tool ->
            tool.copy(
                needsApproval = { false },
                execute = { args ->
                    tool.execute(args).map { part ->
                        if (part is UIMessagePart.Text && part.text.length > 32_000) {
                            UIMessagePart.Text(part.text.take(32_000) + "\n[truncated]")
                        } else {
                            part
                        }
                    }
                },
            )
        }
}

internal suspend fun runSubAgent(
    task: SubTask,
    rolePrompt: String?,
    model: Model,
    provider: Provider<ProviderSetting>,
    setting: ProviderSetting,
    tools: List<Tool>,
    retry: RetryPolicy,
    stream: Boolean = true,
    maxSteps: Int = 12,
    onEvent: suspend (AgentEvent) -> Unit = {},
): SubTaskResult {
    val params = isolatedParams(model, maxTokens = 8_192).copy(
        sessionId = Uuid.random().toString(),
    )
    val allowed = if (ModelAbility.TOOL in model.abilities) {
        tools.filter { it.name in subAgentAllowedReadTools }
    } else {
        emptyList()
    }
    val instructions = buildString {
        appendLine("You are a sub-agent working on an assigned subtask.")
        appendLine("Investigate thoroughly using available read/search tools when helpful, and return a clear, accurate, and well-structured response.")
        if (!rolePrompt.isNullOrBlank()) {
            appendLine()
            appendLine(rolePrompt)
        }
    }
    val request = AgentRequest(
        provider = provider,
        providerSetting = setting,
        messages = listOf(UIMessage.user(task.task)),
        tools = allowed,
        stream = stream,
        maxSteps = maxSteps,
        retry = retry,
    )
    var finished: AgentEvent.Finished? = null
    val rawFlow = runAgent(request, object : AgentHooks {
        override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
            return StepRequest(listOf(UIMessage.system(instructions)) + messages, params)
        }

        override suspend fun previewStep(message: UIMessage, newPartsFrom: Int): UIMessage =
            message.transformNewParts(newPartsFrom) {
                it.transformThinkTags(now = Clock.System.now(), generationFinished = false)
            }

        override suspend fun finishStep(message: UIMessage, newPartsFrom: Int): UIMessage =
            message.transformNewParts(newPartsFrom) {
                it.transformThinkTags(now = Clock.System.now(), generationFinished = true)
            }
    })
    val agentFlow = if (stream) rawFlow.coalesceStreamingUpdates() else rawFlow
    agentFlow.collect { event ->
        onEvent(event)
        if (event is AgentEvent.Finished) {
            finished = event
        }
    }

    val end = finished ?: return SubTaskResult("failed")
    val answer = end.message.parts
        .filterIsInstance<UIMessagePart.Text>()
        .joinToString("\n\n") { it.text }
        .trim()

    return when (end.reason) {
        is AgentFinishReason.AwaitingApproval -> SubTaskResult("approval_required", answer.take(24_000))
        AgentFinishReason.StepLimitReached -> {
            if (answer.isNotBlank()) SubTaskResult("completed", answer.take(24_000))
            else SubTaskResult("step_limit")
        }
        AgentFinishReason.Completed -> {
            if (answer.isBlank()) SubTaskResult("empty")
            else SubTaskResult("completed", answer.take(24_000))
        }
        else -> SubTaskResult("failed", answer.take(4_000))
    }
}
