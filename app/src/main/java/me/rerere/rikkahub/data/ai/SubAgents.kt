package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.agent.ToolCallId
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.SubAgentConfig
import kotlin.uuid.Uuid

internal const val SUB_AGENT_TOOL = "spawn_agent"
internal const val SUB_AGENT_MAX_BATCH = 4
private const val TASK_TIMEOUT_MS = 300_000L

@Serializable
internal data class SubTask(
    val task: String,
    val role: String? = null,
    val title: String? = null,
)

@Serializable
internal data class SubTaskResult(
    val status: String,
    val summary: String = "",
    val conversationId: String? = null,
    val title: String? = null,
)

@Serializable
internal data class SubTaskResults(val results: List<SubTaskResult>)

internal data class SubAgentRolePrompt(val description: String, val prompt: String)

internal data class SubTaskProgress(
    val id: Uuid,
    val conversationId: Uuid,
    val callId: String,
    val slot: Int,
    val title: String,
    val task: SubTask,
    val status: String,
    val stop: (() -> Unit)?,
)

class SubAgentMonitor {
    private val mutable = MutableStateFlow<List<SubTaskProgress>>(emptyList())
    internal val progress = mutable.asStateFlow()

    internal fun show(item: SubTaskProgress) {
        mutable.update { list ->
            if (list.none { it.id == item.id }) list + item
            else list.map { if (it.id == item.id) item else it }
        }
    }

    internal fun clear(callId: String) {
        mutable.update { items -> items.filterNot { it.callId == callId } }
    }
}

private val taskJson = Json { ignoreUnknownKeys = true }

internal fun parseSubTasks(input: JsonObject): List<SubTask> =
    taskJson.decodeFromJsonElement<List<SubTask>>(input.getValue("tasks"))

internal fun formatSubTaskTitle(slot: Int, task: SubTask): String {
    val rawTitle = task.title?.trim()?.takeIf { it.isNotEmpty() }
        ?: task.task.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    val cleanTitle = rawTitle
        .removePrefix("#")
        .trim()
        .take(40)
        .ifBlank { "子 Agent ${slot + 1}" }
    val rolePrefix = task.role?.trim()?.takeIf { it.isNotEmpty() }
    return if (rolePrefix != null && !cleanTitle.startsWith(rolePrefix)) {
        "$rolePrefix · $cleanTitle"
    } else {
        cleanTitle
    }
}

internal class SubAgents(
    config: SubAgentConfig,
    private val monitor: SubAgentMonitor,
    private val roles: Map<String, SubAgentRolePrompt>,
    private val canRead: Boolean,
    private val onPrepareConversation: suspend (conversationId: Uuid, title: String, task: SubTask) -> Unit = { _, _, _ -> },
    private val execute: suspend (conversationId: Uuid, title: String, task: SubTask, rolePrompt: String?) -> SubTaskResult,
) {
    private val permits = Semaphore(config.parallelism.coerceIn(1, SUB_AGENT_MAX_BATCH))

    fun tool() = Tool(
        name = SUB_AGENT_TOOL,
        description = buildString {
            append("Spawn 1 to $SUB_AGENT_MAX_BATCH parallel sub-agents to investigate, review, or analyze independent subtasks. ")
            append("Each sub-agent runs in its own isolated sub-conversation and all results return together before your next step. ")
            append("Provide a short title and self-contained task context for each sub-agent. ")
            if (canRead) {
                append("Sub-agents have read/search access to workspace files. ")
            } else {
                append("Include necessary code or text excerpts directly in the task description. ")
            }
            roles.forEach { (name, role) ->
                val desc = role.description.ifBlank { "Specialized role" }
                append("\nRole $name: $desc")
            }
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    putJsonObject("tasks") {
                        put("type", "array")
                        put("minItems", 1)
                        put("maxItems", SUB_AGENT_MAX_BATCH)
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("title") {
                                    put("type", "string")
                                    put("description", "Concise display title for the sub-agent conversation")
                                }
                                putJsonObject("task") {
                                    put("type", "string")
                                    put("description", "Self-contained task instructions, context, and expected output")
                                }
                                if (roles.isNotEmpty()) {
                                    putJsonObject("role") {
                                        put("type", "string")
                                        putJsonArray("enum") { roles.keys.forEach { add(JsonPrimitive(it)) } }
                                    }
                                }
                            }
                            putJsonArray("required") { add(JsonPrimitive("task")) }
                        }
                    }
                },
                required = listOf("tasks"),
            )
        },
        execute = { input ->
            val callId = checkNotNull(currentCoroutineContext()[ToolCallId]).id
            val tasks = runCatching { parseSubTasks(input.jsonObject) }.getOrNull()
            when {
                tasks.isNullOrEmpty() || tasks.size > SUB_AGENT_MAX_BATCH || tasks.any { it.task.isBlank() } ->
                    toolError("Provide 1 to $SUB_AGENT_MAX_BATCH non-empty tasks.")
                tasks.any { !it.role.isNullOrBlank() && it.role !in roles } ->
                    toolError("Unknown agent role. Use a listed role or omit it.")
                else -> {
                    val results = runBatch(callId, tasks)
                    listOf(UIMessagePart.Text(Json.encodeToString(SubTaskResults(results))))
                }
            }
        },
    )

    private suspend fun runBatch(callId: String, tasks: List<SubTask>): List<SubTaskResult> =
        try {
            supervisorScope {
                tasks.mapIndexed { slot, task -> async { runTask(callId, slot, task) } }.awaitAll()
            }
        } finally {
            monitor.clear(callId)
        }

    private suspend fun runTask(callId: String, slot: Int, task: SubTask): SubTaskResult = supervisorScope {
        val childConversationId = Uuid.random()
        val displayTitle = formatSubTaskTitle(slot, task)
        runCatching { onPrepareConversation(childConversationId, displayTitle, task) }

        val worker = async(start = CoroutineStart.LAZY) {
            permits.withPermit {
                val job = checkNotNull(currentCoroutineContext()[Job])
                monitor.show(
                    SubTaskProgress(
                        id = childConversationId,
                        conversationId = childConversationId,
                        callId = callId,
                        slot = slot,
                        title = displayTitle,
                        task = task,
                        status = "running",
                        stop = { job.cancel() },
                    )
                )
                withTimeoutOrNull(TASK_TIMEOUT_MS) {
                    execute(childConversationId, displayTitle, task, roles[task.role]?.prompt)
                } ?: SubTaskResult(
                    status = "timeout",
                    conversationId = childConversationId.toString(),
                    title = displayTitle,
                )
            }
        }
        monitor.show(
            SubTaskProgress(
                id = childConversationId,
                conversationId = childConversationId,
                callId = callId,
                slot = slot,
                title = displayTitle,
                task = task,
                status = "queued",
                stop = { worker.cancel() },
            )
        )
        val rawResult = try {
            worker.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            SubTaskResult("cancelled")
        } catch (e: Exception) {
            SubTaskResult("failed", e.message?.take(500) ?: e.javaClass.simpleName)
        }
        val result = rawResult.copy(
            conversationId = rawResult.conversationId ?: childConversationId.toString(),
            title = rawResult.title ?: displayTitle,
        )
        monitor.show(
            SubTaskProgress(
                id = childConversationId,
                conversationId = childConversationId,
                callId = callId,
                slot = slot,
                title = displayTitle,
                task = task,
                status = result.status,
                stop = null,
            )
        )
        result
    }
}

private fun toolError(error: String) =
    listOf(UIMessagePart.Text(buildJsonObject { put("error", error) }.toString()))
