package me.rerere.rikkahub.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.autoCompressAtTokens
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.insertContextCheckpoint
import me.rerere.rikkahub.data.model.isAwaitingToolApproval
import me.rerere.rikkahub.data.model.lastContextTokens
import me.rerere.rikkahub.data.model.promptPresetFor
import kotlin.uuid.Uuid

/** 只决定是否等待已经发出的请求，不会提前开始压缩。 */
internal fun nearContextLimit(used: Int?, window: Int?, maxOutput: Int?): Boolean {
    if (used == null || window == null || window <= 0) return false
    val reserve = (maxOutput ?: 4_096).coerceIn(512, 8_192).coerceAtMost(window / 4)
    return used >= window - reserve
}

internal fun summaryBudget(limit: Int): Int = (limit / 4).coerceIn(512, 4_096)

/** 只总结已选分支的一段前缀。等待模型时，后面可以继续追加整轮对话。 */
internal class CompressionSnapshot(
    val conversation: Conversation,
    val settings: Settings,
    val incarnation: Int,
    val end: Int,
    val midTurn: Boolean = false,
) {
    private val nodes = conversation.messageNodes
    private val checkpoint = nodes.indexOfLast { it.currentMessage.isContextCheckpoint }
    val hasNewMessages get() = end > checkpoint + 1 && end <= nodes.size
    val messages: List<UIMessage>
        get() = nodes.subList(checkpoint.coerceAtLeast(0), end).map { it.currentMessage }

    val hasUnfinishedTools: Boolean
        get() = nodes.subList(checkpoint + 1, end).any { node ->
            node.currentMessage.parts.any {
                (it is UIMessagePart.Tool && !it.isExecuted) || (it is UIMessagePart.ServerTool && !it.isFinished)
            }
        }

    fun matches(latest: Conversation, current: Settings, generation: Int): Boolean {
        if (generation != incarnation || latest.id != conversation.id || latest.assistantId != conversation.assistantId ||
            latest.customSystemPrompt != conversation.customSystemPrompt || latest.workspaceCwd != conversation.workspaceCwd ||
            latest.config?.copy(lastDocument = null, toolOrigin = null) !=
                conversation.config?.copy(lastDocument = null, toolOrigin = null)
        ) return false
        val model = settings.getChatModelOf(conversation) ?: return false
        val previousAssistant = settings.getAssistantOf(conversation)
        val currentAssistant = current.getAssistantOf(latest)
        if (current.getChatModelOf(latest) != model ||
            model.findProvider(settings.providers) != model.findProvider(current.providers) ||
            previousAssistant != currentAssistant ||
            settings.promptPresetFor(previousAssistant) != current.promptPresetFor(currentAssistant)
        ) return false
        val now = latest.messageNodes
        if (now.size < nodes.size || now.indexOfLast { it.currentMessage.isContextCheckpoint } != checkpoint) return false
        // 翻译、收藏、模型显示名不影响摘要，编辑、删除、切换分支会使它失效。
        return (checkpoint.coerceAtLeast(0) until nodes.size).all { i ->
            val before = nodes[i].currentMessage
            val after = now[i].currentMessage
            nodes[i].id == now[i].id && before.id == after.id && before.role == after.role && before.parts == after.parts
        }
    }

    fun insert(latest: Conversation, current: Settings, generation: Int, summary: String): Conversation? {
        if (summary.isBlank() || !hasNewMessages || !matches(latest, current, generation)) return null
        return latest.insertContextCheckpoint(nodes[end - 1].id, summary)
    }
}

/** 常规对话尽量原样保留最近一轮。长工具任务则在整批工具都有结果后封住当前步骤。 */
internal fun Conversation.autoCompressionEnd(midTurn: Boolean, limit: Int): Int {
    if (midTurn) return messageNodes.size
    val checkpoint = messageNodes.indexOfLast { it.currentMessage.isContextCheckpoint }
    val lastUser = messageNodes.indexOfLast { it.role == MessageRole.USER && !it.currentMessage.isContextCheckpoint }
    if (lastUser <= checkpoint + 1 || messageNodes[lastUser - 1].role != MessageRole.ASSISTANT) return messageNodes.size
    // 单轮超长输入占满预算时，仅总结很短的前文无法腾出空间。
    val previous = messageNodes[lastUser - 1].currentMessage.contextTokens()
    val current = messageNodes.last().currentMessage.contextTokens()
    if (previous != null && current != null && current - previous >= limit - summaryBudget(limit)) return messageNodes.size
    return lastUser
}

/** 每个会话最多一份在途或待采用的摘要。状态与消息共用会话锁，模型请求在锁外运行。 */
internal class AutoCompression(private val session: ConversationSession) {
    private class Pending(val snapshot: CompressionSnapshot) {
        lateinit var job: Job
        var summary: String? = null
    }

    private val _active = MutableStateFlow(false)
    val active = _active.asStateFlow()

    private var pending: Pending? = null
        set(value) {
            field = value
            _active.value = value != null
        }
    private var lastAttempt: Uuid? = null

    val job: Job? get() = synchronized(session) { pending?.job }
    val ready: Boolean get() = synchronized(session) { pending?.summary != null }

    fun cancel() = synchronized(session) {
        val previous = pending
        pending = null
        previous?.job?.cancel()
    }

    fun cancelIfChanged(settings: Settings? = null) = synchronized(session) {
        val snapshot = pending?.snapshot ?: return@synchronized
        val current = settings ?: snapshot.settings
        if (current.autoCompressAtTokens != snapshot.settings.autoCompressAtTokens ||
            !snapshot.matches(session.state.value, current, session.incarnation)
        ) cancel()
    }

    fun shouldStart(settings: Settings, reply: UIMessage): Boolean = synchronized(session) {
        val limit = settings.autoCompressAtTokens ?: return false
        pending == null && reply.id != lastAttempt && (reply.contextTokens() ?: 0) >= limit &&
            settings.getAssistantOf(session.state.value).contextMessageLimit <= 0
    }

    fun start(
        settings: () -> Settings,
        midTurn: Boolean,
        launchLazy: (suspend () -> Unit) -> Job,
        summarize: suspend (CompressionSnapshot) -> String,
        onFailure: (Throwable) -> Unit,
    ): Boolean = synchronized(session) {
        val current = settings()
        val limit = current.autoCompressAtTokens ?: return false
        val conversation = session.state.value
        val reply = conversation.messageNodes.lastOrNull()?.currentMessage ?: return false
        if (!session.isInitialized || session.inbox.state.value.paused || session.getJob()?.isCancelled == true ||
            reply.role != MessageRole.ASSISTANT || !shouldStart(current, reply) || conversation.isAwaitingToolApproval ||
            (!midTurn && conversation.lastContextTokens() == null) || current.getChatModelOf(conversation) == null
        ) return false
        val snapshot = CompressionSnapshot(
            conversation, current, session.incarnation, conversation.autoCompressionEnd(midTurn, limit), midTurn,
        )
        if (!snapshot.hasNewMessages || snapshot.hasUnfinishedTools) return false
        val task = Pending(snapshot)
        lastAttempt = reply.id
        task.job = launchLazy {
            try {
                val result = summarize(snapshot)
                currentCoroutineContext().ensureActive()
                val installed = synchronized(session) {
                    if (pending !== task) return@launchLazy
                    task.summary = result
                    session.getJob() == null && applyReady(settings())
                }
                if (installed) session.flush()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure(e)
            }
        }
        pending = task
        task.job.invokeOnCompletion {
            synchronized(session) {
                if (pending === task && task.summary == null) pending = null
            }
        }
        session.trackBackgroundJob(task.job)
        true
    }

    /** 在空闲、下一轮开始前或一批工具结束后调用。只修改最新内存状态，由调用方落库。 */
    fun applyReady(settings: Settings): Boolean = synchronized(session) {
        val task = pending ?: return false
        val summary = task.summary ?: return false
        pending = null
        if (session.inbox.state.value.paused || session.state.value.isAwaitingToolApproval ||
            settings.autoCompressAtTokens != task.snapshot.settings.autoCompressAtTokens
        ) return false
        session.tryUpdate { latest ->
            task.snapshot.insert(latest, settings, session.incarnation, summary)
        } != null
    }
}
