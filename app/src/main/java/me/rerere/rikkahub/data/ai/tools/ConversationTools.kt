package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.excludesFromMemory
import me.rerere.rikkahub.data.ai.isUserStatement
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.fts.MessageSearchResult
import me.rerere.rikkahub.data.db.fts.MessageSearchSort
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import java.time.LocalDate
import kotlin.uuid.Uuid

private const val MAX_EXCERPTS = 16
private const val MAX_EXCERPT_LENGTH = 400
private const val READ_DEFAULT_LIMIT = 20
private const val READ_MAX_LIMIT = 40
private const val READ_MESSAGE_LENGTH = 12_000

internal fun createConversationTools(
    conversationRepo: ConversationRepository,
    assistantId: Uuid,
    currentId: Uuid,
    settingsStore: SettingsStore,
): List<Tool> = listOf(
    Tool(
        name = "recent_chats",
        description = """
            List other recent chats with this assistant. Set include_user_messages=true for dated user
            excerpts when the user asks about a recent event, place or conversation.
            Resolve relative dates against each excerpt's local timestamp.
        """.trimIndent(),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "Maximum conversations to return (default: 10, max: 30)")
                    })
                    put("include_user_messages", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Include brief dated user statements for personal recall (default: false)")
                    })
                }
            )
        },
        execute = {
            val limit = (it.jsonObject["limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 30)
            val excerpts = it.jsonObject["include_user_messages"]?.jsonPrimitive?.booleanOrNull == true
            val recent = conversationRepo.getRecentConversations(assistantId, limit + 1)
            val payload = settingsStore.awaitLoaded().recentHistory(recent, assistantId, currentId, limit, excerpts)
            listOf(UIMessagePart.Text(payload.toString()))
        }
    ),
    Tool(
        name = "conversation_search",
        description = """
            Search other conversations with this assistant by keyword. Results include the original timestamp and speaker.
        """.trimIndent(),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "Keywords to search for in past conversations")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "Maximum results (default: 15, max: 50)")
                    })
                },
                required = listOf("query")
            )
        },
        execute = {
            val query = it.jsonObject["query"]?.jsonPrimitive?.contentOrNull ?: error("query is required")
            val limit = (it.jsonObject["limit"]?.jsonPrimitive?.intOrNull ?: 15).coerceIn(1, 50)
            val hits = conversationRepo.searchMessages(query, MessageSearchSort.RELEVANCE, assistantId)
            val results = settingsStore.awaitLoaded().searchHistory(
                hits, assistantId, currentId, limit, conversationRepo::getConversationById
            )
            listOf(UIMessagePart.Text(results.toString()))
        }
    ),
    Tool(
        name = "conversation_read",
        description = """
            Read the messages of one past conversation by conversation_id and position when search snippets or excerpts need full context.
        """.trimIndent(),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("conversation_id", buildJsonObject {
                        put("type", "string")
                        put("description", "Id of the conversation")
                    })
                    put("offset", buildJsonObject {
                        put("type", "integer")
                        put("description", "Position of the first message to return (default: 0)")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "Maximum messages to return (default: $READ_DEFAULT_LIMIT, max: $READ_MAX_LIMIT)")
                    })
                },
                required = listOf("conversation_id")
            )
        },
        execute = {
            val args = it.jsonObject
            val settings = settingsStore.awaitLoaded()
            val conversation = args["conversation_id"]?.jsonPrimitive?.contentOrNull
                ?.let(Uuid::parseOrNull)
                ?.let { id -> conversationRepo.getConversationById(id) }
                ?.takeIf { chat -> settings.canReference(chat, assistantId, currentId) }
                ?: error("conversation not found")
            val offset = (args["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
            val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: READ_DEFAULT_LIMIT).coerceIn(1, READ_MAX_LIMIT)
            val messages = conversation.dialogueMessages().filter { msg ->
                !msg.isContextCheckpoint && !msg.isSynthetic && !msg.isNoticeOnly
            }
            val payload = buildJsonObject {
                put("title", conversation.title.ifBlank { "Untitled" })
                put("total", messages.size)
                put("messages", buildJsonArray {
                    messages.drop(offset).take(limit).forEachIndexed { index, message ->
                        add(buildJsonObject {
                            put("position", offset + index)
                            put("role", message.role.name)
                            put("local_time", message.createdAt.toString())
                            put("text", message.toText().take(READ_MESSAGE_LENGTH))
                        })
                    }
                })
            }
            listOf(UIMessagePart.Text(payload.toString()))
        }
    ),
)

internal fun Settings.canReference(chat: Conversation, assistantId: Uuid, currentId: Uuid): Boolean =
    chat.id != currentId && chat.assistantId == assistantId && !excludesFromMemory(chat)

internal fun Settings.recentHistory(
    chats: List<Conversation>,
    assistantId: Uuid,
    currentId: Uuid,
    limit: Int,
    excerpts: Boolean,
): JsonObject = buildJsonObject {
    put("today", LocalDate.now().toString())
    val visible = chats.filter { canReference(it, assistantId, currentId) }.take(limit)
    put("chats", buildJsonArray {
        visible.forEach { chat ->
            add(buildJsonObject {
                put("id", chat.id.toString())
                put("title", chat.title.ifBlank { "Untitled" })
                put("last_chat", chat.updateAt.toString())
            })
        }
    })
    if (excerpts) {
        val statements = visible.flatMap { chat ->
            chat.currentMessages.asReversed().asSequence()
                .filter { it.isUserStatement }
                .mapNotNull { msg ->
                    val text = msg.toText()
                    if (text.isNotBlank()) Triple(chat.id, msg, text) else null
                }
                .take(MAX_EXCERPTS)
                .toList()
        }.sortedByDescending { it.second.createdAt }.take(MAX_EXCERPTS)
        put("user_messages", buildJsonArray {
            statements.forEach { (id, message, text) ->
                add(buildJsonObject {
                    put("conversation_id", id.toString())
                    put("local_time", message.createdAt.toString())
                    put("text", text.take(MAX_EXCERPT_LENGTH))
                })
            }
        })
    }
}

// 全文索引含旧分支和压缩摘要。仅让助手引用当前分支上仍可见的原始消息。
internal suspend fun Settings.searchHistory(
    hits: List<MessageSearchResult>,
    assistantId: Uuid,
    currentId: Uuid,
    limit: Int,
    load: suspend (Uuid) -> Conversation?,
): JsonArray {
    val selected = mutableMapOf<Uuid, Map<String, UIMessage>>()
    val matchedIds = hits.mapTo(mutableSetOf()) { it.messageId }
    val results = mutableListOf<JsonObject>()
    for (hit in hits) {
        if (results.size == limit) break
        val id = Uuid.parseOrNull(hit.conversationId) ?: continue
        if (id == currentId) continue
        val messages = selected.getOrPut(id) {
            load(id)?.takeIf { it.id == id && canReference(it, assistantId, currentId) }
                ?.dialogueMessages()?.filter {
                    it.id.toString() in matchedIds && !it.isContextCheckpoint && !it.isSynthetic && !it.isNoticeOnly
                }
                ?.associateBy { it.id.toString() }.orEmpty()
        }
        val message = messages[hit.messageId] ?: continue
        results += buildJsonObject {
            put("conversation_id", hit.conversationId)
            put("title", hit.title.ifBlank { "Untitled" })
            put("snippet", hit.snippet)
            put("role", message.role.name)
            put("local_time", message.createdAt.toString())
        }
    }
    return JsonArray(results)
}

internal fun Conversation.dialogueMessages(): List<UIMessage> =
    currentMessages.filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
