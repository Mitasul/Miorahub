package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.ToolExecution
import me.rerere.ai.agent.expandNotices
import me.rerere.ai.agent.withRetry
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.prompts.buildMemoryPrompt
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.tools.MemoryToolNames
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.transformers.Base64ImageToLocalFileTransformer
import me.rerere.rikkahub.data.ai.transformers.DocumentAsPromptTransformer
import me.rerere.rikkahub.data.ai.transformers.InputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.OcrTransformer
import me.rerere.rikkahub.data.ai.transformers.OutputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.PlaceholderTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.ThinkTagTransformer
import me.rerere.rikkahub.data.ai.transformers.WorkspaceReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.assemblePrompts
import me.rerere.rikkahub.data.ai.transformers.onGenerationFinish
import me.rerere.rikkahub.data.ai.transformers.transformThinkTags
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.ai.transformers.visualTransforms
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.SubAgentConfig
import me.rerere.rikkahub.data.model.ToolOrigin
import me.rerere.rikkahub.data.model.WorkTarget
import me.rerere.rikkahub.data.model.workTarget
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.memoryId
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "ChatRequestFactory"

/**
 * 一轮对话的请求上下文，按会话固定的配置解析一次。
 */
class ChatTurnContext internal constructor(
    val settings: Settings,
    val assistant: Assistant,
    val model: Model,
    val providerSetting: ProviderSetting,
    val conversationId: Uuid,
    val conversationSystemPrompt: String?,
    val workspaceCwd: String?,
    val workspaceUpdatedAt: Long?,
    val memories: List<MemoryFile>,
    val recall: DatedRecall?,
    val tools: List<Tool>,
    internal val subAgents: SubAgents? = null,
)

/** 把会话变成发给模型的请求：系统提示词、上下文裁剪、输入输出转换都在这里 */
class ChatRequestFactory(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val chatToolFactory: ChatToolFactory,
    private val memoryRepository: MemoryRepository,
    private val conversationRepository: ConversationRepository,
    templateTransformer: TemplateTransformer,
    private val workspaceRepository: WorkspaceRepository,
) {
    private val inputTransformers: List<InputMessageTransformer> = listOf(
        PlaceholderTransformer,
        DocumentAsPromptTransformer,
        OcrTransformer,
        templateTransformer,
        WorkspaceReminderTransformer(workspaceRepository),
    )

    private val outputTransformers: List<OutputMessageTransformer> = listOf(
        ThinkTagTransformer,
        Base64ImageToLocalFileTransformer,
        RegexOutputTransformer,
    )

    suspend fun isCurrentProject(origin: ToolOrigin): Boolean {
        val target = origin.target ?: return true
        return origin.matchesWorkspace(workspaceRepository.getById(target.workspaceId.toString())?.updatedAt)
    }

    internal fun wrapSubAgentProvider(
        childProvider: ProviderSetting,
        assistantId: Uuid,
        conversationId: Uuid,
    ) = usageRecorder.wrap(
        providerManager.getProviderByType(childProvider),
        UsageTag(UsageSource.SUBAGENT, assistantId, conversationId),
    )

    /** 解析本轮的助手、模型、记忆和工具；MCP 服务名不合法时抛出 InvalidMcpServerNamesException */
    internal suspend fun createContext(
        settings: Settings,
        conversation: Conversation,
        workTarget: WorkTarget? = conversation.workTarget,
        userInput: UIMessage? = null,
        subAgentConfig: SubAgentConfig? = null,
        monitor: SubAgentMonitor? = null,
        onPrepareSubAgent: suspend (childConversationId: Uuid, title: String, task: SubTask, childModelId: Uuid?) -> Unit = { _, _, _, _ -> },
        onRunSubAgent: (suspend (
            childConversationId: Uuid,
            title: String,
            task: SubTask,
            rolePrompt: String?,
            childModel: Model,
            childProvider: ProviderSetting,
            reads: List<Tool>,
        ) -> SubTaskResult)? = null,
    ): ChatTurnContext {
        // 模型、思考级别、搜索、工具等以会话上固定的配置为准
        val configured = settings.getAssistantOf(conversation)
        val scoped = configured.forWorkTarget(workTarget)
        val model = settings.getChatModelOf(conversation)
            ?: throw IllegalStateException("No chat model selected")
        val provider = model.findProvider(settings.providers) ?: error("Provider not found")
        val allowed = (scoped.enableMemory || scoped.enableRecentChatsReference) &&
            settings.allowsPersonalization(provider) && !settings.excludesFromMemory(conversation)
        val assistant = scoped.withPersonalization(allowed)
        val workspace = workTarget?.let {
            checkNotNull(workspaceRepository.getById(it.workspaceId.toString())) {
                context.getString(R.string.chat_page_project_changed)
            }
        }
        val memories = if (assistant.enableMemory) {
            memoryRepository.getFiles(assistant.memoryId)
        } else {
            emptyList()
        }
        val baseTools = chatToolFactory.createTools(
            settings = settings,
            assistant = assistant,
            model = model,
            conversationId = conversation.id,
            memoryInput = userInput?.toText(),
            workspaceCwd = workTarget?.cwd,
            workspace = workspace,
        )
        val agents = if (subAgentConfig != null && monitor != null && workspace != null && ModelAbility.TOOL in model.abilities) {
            val childModel = if (subAgentConfig.modelId == null) model else settings.findModelById(subAgentConfig.modelId)
            val childProvider = childModel?.findProvider(settings.providers)
            val roles = buildMap {
                for (role in subAgentConfig.roles) {
                    val template = settings.getAssistantById(role.assistantId) ?: continue
                    val name = template.name.trim().take(80)
                    if (name.isBlank()) continue
                    var alias = name
                    var number = 2
                    while (containsKey(alias)) alias = "$name (${number++})"
                    put(alias, SubAgentRolePrompt(role.description.take(240), template.systemPrompt))
                }
            }
            val reads = if (childModel != null && ModelAbility.TOOL in childModel.abilities) {
                subAgentReadTools(workspace, workspaceRepository, workTarget.cwd, parentTools = baseTools)
            } else {
                emptyList()
            }
            SubAgents(
                config = subAgentConfig,
                monitor = monitor,
                roles = roles,
                canRead = reads.isNotEmpty(),
                onPrepareConversation = { childId, title, task ->
                    onPrepareSubAgent(childId, title, task, childModel?.id)
                },
            ) { childId, title, task, prompt ->
                if (childModel == null || childModel.type != ModelType.CHAT || childProvider == null || !childProvider.enabled) {
                    SubTaskResult("model_unavailable", conversationId = childId.toString(), title = title)
                } else if (onRunSubAgent != null) {
                    onRunSubAgent(childId, title, task, prompt, childModel, childProvider, reads)
                } else {
                    runSubAgent(
                        task = task,
                        rolePrompt = prompt,
                        model = childModel,
                        provider = wrapSubAgentProvider(childProvider, assistant.id, childId),
                        setting = childProvider,
                        tools = reads,
                        retry = settings.retryPolicy(),
                    )
                }
            }
        } else null
        return ChatTurnContext(
            settings = settings,
            assistant = assistant,
            model = model,
            providerSetting = provider,
            conversationId = conversation.id,
            conversationSystemPrompt = conversation.customSystemPrompt,
            workspaceCwd = workTarget?.cwd,
            workspaceUpdatedAt = workspace?.updatedAt,
            memories = memories,
            recall = settings.recallFor(assistant, conversation, userInput) {
                conversationRepository.getRecentConversations(assistant.id, limit = 12)
            },
            tools = if (agents != null) baseTools + agents.tool() else baseTools,
            subAgents = agents,
        )
    }

    /**
     * 本轮交给 runAgent 的请求和钩子。[messages] 的最后一条是助手消息时从它继续，否则新建一条助手消息。
     * [processingStatus] 用来显示 OCR 这类输入转换的进度；[takePendingParts] 取出要在请求模型前写进助手消息的通知。
     * [pauseAfterTools] 在一批工具执行完之后调用，返回 true 时这次运行以 Paused 结束。
     */
    fun createAgent(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?>,
        takePendingParts: suspend () -> List<UIMessagePart> = { emptyList() },
        pauseAfterTools: (UIMessage) -> Boolean = { false },
    ): Pair<AgentRequest, AgentHooks> {
        val request = AgentRequest(
            provider = usageRecorder.wrap(
                providerManager.getProviderByType(turn.providerSetting),
                UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
            ),
            providerSetting = turn.providerSetting,
            messages = messages,
            tools = turn.tools,
            stream = turn.assistant.streamOutput,
            retry = turn.settings.retryPolicy(),
        )
        val hooks = object : AgentHooks {
            override fun executionOf(toolName: String): ToolExecution =
                if (turn.subAgents == null) ToolExecution.Ordered else subAgentExecution(toolName)

            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
                Log.i(TAG, "prepareStep: ${turn.model.id}")
                return buildStep(turn, messages, processingStatus)
            }

            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.visualTransforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                }

            override suspend fun finishStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.transforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                        .visualTransforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                        .onGenerationFinish(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                }

            override suspend fun pendingParts() = takePendingParts()

            override suspend fun shouldPause(message: UIMessage) = pauseAfterTools(message)
        }
        return request to hooks
    }

    /** 侧请求沿用聊天模型，独立于聊天的服务端会话，不加载工作区、工具和个人记忆。 */
    suspend fun generateCompressionSummary(
        settings: Settings,
        conversation: Conversation,
        messages: List<UIMessage>,
        compressPrompt: String,
        maxTokens: Int,
    ): String {
        val model = settings.getChatModelOf(conversation) ?: error("No chat model selected")
        val provider = model.findProvider(settings.providers) ?: error("Provider not found")
        val assistant = settings.getAssistantOf(conversation).withPersonalization(false)
        val params = compressionParams(model, assistant, maxTokens)
        val history = messages.filterPersonalTools(assistant).transforms(
            transformers = listOf(DocumentAsPromptTransformer),
            context = context,
            model = params.model,
            assistant = assistant,
            settings = settings,
        ).expandNotices()
        val result = withRetry(
            policy = settings.retryPolicy(),
            onRetry = { Log.w(TAG, "Compression request failed, retrying in ${it.delay}", it.cause) },
        ) {
            currentCoroutineContext().ensureActive()
            usageRecorder.wrap(
                providerManager.getProviderByType(provider),
                UsageTag(UsageSource.COMPRESSION, assistant.id, conversation.id),
            ).generateText(
                providerSetting = provider,
                messages = history + UIMessage.user(compressPrompt),
                params = params,
            )
        }
        if (result.message.hasPart<UIMessagePart.Tool>() || result.message.hasPart<UIMessagePart.ServerTool>()) {
            error(context.getString(R.string.chat_page_compress_tool_call_response))
        }
        return result.completeSummaryOrNull() ?: error(context.getString(R.string.chat_page_compress_incomplete))
    }

    private suspend fun buildStep(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?> = MutableStateFlow(null),
    ): StepRequest {
        val assistant = turn.assistant
        val history = messages.filterPersonalTools(assistant)
        val runtime = buildString {
            if (assistant.enableMemory) {
                appendLine()
                append(buildMemoryPrompt(turn.memories, canEdit = turn.tools.any { it.name in MemoryToolNames.WRITES }))
            }
            turn.tools.forEach { tool ->
                appendLine()
                append(tool.systemPrompt(turn.model, history))
            }
        }
        val requestMessages = turn.settings.assemblePrompts(
            assistant = assistant,
            history = history,
            conversationPrompt = turn.conversationSystemPrompt,
            runtimePrompt = runtime,
            provider = turn.providerSetting,
        ).transforms(
            transformers = inputTransformers,
            context = context,
            model = turn.model,
            assistant = assistant,
            settings = turn.settings,
            processingStatus = processingStatus,
            workspaceCwd = turn.workspaceCwd,
        ).expandNotices()
        val params = TextGenerationParams(
            model = turn.model,
            temperature = assistant.temperature,
            topP = assistant.topP,
            maxTokens = assistant.maxTokens,
            tools = turn.tools,
            reasoningLevel = assistant.reasoningLevel,
            customHeaders = buildList {
                addAll(assistant.customHeaders)
                addAll(turn.model.customHeaders)
            },
            customBody = buildList {
                addAll(assistant.customBodies)
                addAll(turn.model.customBodies)
            },
            sessionId = turn.conversationId.toString(),
        )
        return StepRequest(turn.recall?.attachTo(requestMessages) ?: requestMessages, params)
    }
}

private val isolatedOverrides = setOf(
    "tools", "tool_choice", "tool_config", "toolconfig", "functions", "function_call",
    "max_tokens", "max_output_tokens", "max_completion_tokens", "previous_response_id", "conversation",
    "messages", "input", "contents", "system", "instructions", "session_id",
)

internal fun compressionParams(model: Model, assistant: Assistant, maxTokens: Int): TextGenerationParams =
    isolatedParams(model, maxTokens, assistant)

internal fun isolatedParams(model: Model, maxTokens: Int, assistant: Assistant? = null): TextGenerationParams =
    TextGenerationParams(
        model = model.copy(tools = emptySet()),
        maxTokens = maxTokens,
        customHeaders = (assistant?.customHeaders.orEmpty() + model.customHeaders).filterNot {
            it.name.equals("session-id", ignoreCase = true)
        },
        customBody = (assistant?.customBodies.orEmpty() + model.customBodies).filterNot {
            it.key.lowercase() in isolatedOverrides
        },
    )

internal fun TextGenerationResult.completeSummaryOrNull(): String? {
    when (finishReason?.lowercase()?.substringBefore(':')) {
        null, "", "unknown", "stop", "end_turn", "stop_sequence", "completed", "complete", "success" -> Unit
        else -> return null
    }
    return message.compressionSummaryOrNull()?.takeIf { it.isNotBlank() }
}

private const val CONTINUATION_HINT =
    "The conversation history before this point was replaced by the summary above. " +
        "If a task was in progress, continue it from where it left off: do not reply to the summary itself, " +
        "and do not ask the user to repeat anything."

/**
 * 检查点后面不是用户消息时（一轮中途压缩，后面直接是助手的回复或什么都没有），告诉模型接着干活，
 * 否则它会把摘要当成用户发来的内容去回应。
 *
 * 按"后面不是用户消息"而不是"在末尾"判断：这一轮之后的请求里检查点仍然带着这段话，前缀不变，不影响提示词缓存。
 */
internal fun List<UIMessage>.withContinuationHint(): List<UIMessage> {
    val index = indexOfLast { it.isContextCheckpoint }
    if (index < 0 || getOrNull(index + 1)?.role == MessageRole.USER) return this
    val checkpoint = this[index]
    return toMutableList().also {
        it[index] = checkpoint.copy(parts = checkpoint.parts + UIMessagePart.Text(CONTINUATION_HINT))
    }
}

/**
 * 取出压缩请求回复里的摘要正文。
 *
 * 指令要求不调用工具，模型仍可能发起调用。这时附带的文本只是"我先看看文件"之类的说明，
 * 当成摘要保存会让之后的请求丢掉全部历史，所以返回 null 交给调用方报错。
 * 压缩请求不经过输出转换器，正文开头的 <think> 思考内容也要在这里剥掉，否则会存进摘要。
 */
internal fun UIMessage.compressionSummaryOrNull(): String? {
    if (hasPart<UIMessagePart.Tool>() || hasPart<UIMessagePart.ServerTool>()) return null
    return listOf(this)
        .transformThinkTags(now = Clock.System.now(), generationFinished = true)
        .single()
        .toText()
        .trim()
}

/**
 * 输出转换只处理这一步新生成的 part：之前步骤的内容已经处理过，再处理一遍会让正则这类改写叠加，
 * 也能让每一步开头的 <think> 都被识别出来。
 */
internal suspend fun UIMessage.transformNewParts(
    newPartsFrom: Int,
    transform: suspend (List<UIMessage>) -> List<UIMessage>,
): UIMessage {
    val transformed = transform(listOf(copy(parts = parts.drop(newPartsFrom)))).single()
    return transformed.copy(parts = parts.take(newPartsFrom) + transformed.parts)
}

/** 标题、建议、记忆整理这类后台请求的参数：只带模型自己的自定义请求头和请求体 */
internal fun backgroundTextGenerationParams(
    model: Model,
    sessionId: Uuid,
    reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
): TextGenerationParams = TextGenerationParams(
    model = model,
    reasoningLevel = reasoningLevel,
    customHeaders = model.customHeaders,
    customBody = model.customBodies,
    sessionId = sessionId.toString(),
)

internal fun Settings.retryPolicy() =
    if (networkSetting.enableAutoRetry) RetryPolicy.NETWORK else RetryPolicy.NONE

internal fun Assistant.forWorkTarget(target: WorkTarget?): Assistant = if (target == null) {
    copy(
        workspaceId = null,
        enabledSkills = emptySet(),
        localTools = localTools.filterNot {
            it == LocalToolOption.PhoneUse ||
                it == LocalToolOption.PhoneFiles ||
                it == LocalToolOption.Calendar ||
                it == LocalToolOption.Clipboard
        },
    )
} else {
    copy(workspaceId = target.workspaceId)
}
