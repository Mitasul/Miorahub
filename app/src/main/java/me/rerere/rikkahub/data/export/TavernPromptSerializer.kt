package me.rerere.rikkahub.data.export

import android.content.Context
import android.net.Uri
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptPlacement
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.PromptSource

internal data class PromptFile(val preset: PromptPreset, val skipped: Int = 0)

/** 可读取酒馆完整预设和 Prompt Manager 单独导出的文件，仅导入提示词。 */
internal object TavernPromptSerializer : ExportSerializer<PromptFile> {
    override val type = "full"

    override fun getExportFileName(data: PromptFile): String =
        data.preset.name.replace('/', '_').replace('\\', '_').take(80).ifBlank { "prompts" } + ".json"

    override fun import(context: Context, uri: Uri): Result<PromptFile> = runCatching {
        parse(readUri(context, uri), getUriFileName(context, uri)?.substringBeforeLast('.'))
    }

    fun parse(text: String, fileName: String? = null): PromptFile {
        val root = Json.parseToJsonElement(text.removePrefix("\uFEFF")).jsonObject
        val data = root["data"] as? JsonObject ?: root
        val prompts = data["prompts"] as? JsonArray ?: error("Missing prompts")
        val definitions = prompts.filterIsInstance<JsonObject>().mapNotNull { entry ->
            entry.text("identifier")?.takeIf { it.isNotBlank() }?.let { it to entry }
        }.toMap()
        val references = (data["prompt_order"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val group = references.firstOrNull { it.text("character_id") == "100001" && it["order"] is JsonArray }
            ?: references.firstOrNull { it["order"] is JsonArray }
        val order = (group?.get("order") as? JsonArray)?.filterIsInstance<JsonObject>() ?: references
        val ordered = order.mapNotNull { ref -> ref.text("identifier")?.let { it to ref.enabled() } }
        val sequence = ordered + definitions.keys.map { id ->
            id to (ordered.isEmpty() && definitions.getValue(id).enabled())
        }
        val hasAssistantSlot = sequence.any { (id, _) ->
            id == PromptSource.DESCRIPTION.marker || id == PromptSource.ASSISTANT.marker
        }
        var skipped = prompts.size - definitions.size
        val blocks = sequence.distinctBy { it.first }.mapNotNull { (id, enabled) ->
            val definition = definitions[id]
            val source = PromptSource.entries.find { it.marker == id }
            when {
                source == PromptSource.HISTORY -> PromptBlock(source)
                source != null -> (definition ?: JsonObject(emptyMap())).block(id, enabled, source)
                // 单独导出的排序会引用未导出的内置主提示词，角色描述已承载助手的原文。
                definition == null && id == "main" -> if (hasAssistantSlot) null else PromptBlock(PromptSource.ASSISTANT, enabled = enabled)
                definition == null && id in setOf("nsfw", "jailbreak", "enhanceDefinitions") -> null
                definition != null && definition.supported() -> definition.block(id, enabled, PromptSource.TEXT)
                else -> {
                    skipped++
                    null
                }
            }
        }.distinctBy { it.id }.toMutableList()
        require(blocks.isNotEmpty()) { "No usable prompts" }
        if (blocks.none { it.source == PromptSource.HISTORY }) blocks.add(PromptBlock(PromptSource.HISTORY))
        if (blocks.none { it.source == PromptSource.ASSISTANT || it.source == PromptSource.DESCRIPTION }) {
            blocks.add(blocks.indexOfFirst { it.source == PromptSource.HISTORY }, PromptBlock(PromptSource.ASSISTANT))
        }
        if (blocks.none { it.source == PromptSource.BEFORE }) blocks.add(0, PromptBlock(PromptSource.BEFORE))
        if (blocks.none { it.source == PromptSource.AFTER }) {
            blocks.add(blocks.indexOfFirst { it.source == PromptSource.HISTORY }, PromptBlock(PromptSource.AFTER))
        }
        val name = listOfNotNull(data.text("name"), root.text("name"), fileName).firstOrNull { it.isNotBlank() }
        return PromptFile(PromptPreset(name = name ?: "Tavern", blocks = blocks), skipped)
    }

    private fun JsonObject.supported(): Boolean {
        if (this["fields"] != null && this["fields"] !is JsonNull || flag("marker") == true) return false
        if (text("role")?.lowercase() !in setOf(null, "system", "assistant", "user")) return false
        val triggers = this["injection_trigger"] as? JsonArray
        if (!triggers.isNullOrEmpty() && JsonPrimitive("normal") !in triggers) return false
        return (this["content"] as? JsonPrimitive)?.isString == true
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.enabled() = flag("enabled") ?: (number("enabled") != 0)

    private fun role(value: String?) = when (value?.lowercase()) {
        "user" -> MessageRole.USER
        "assistant" -> MessageRole.ASSISTANT
        else -> MessageRole.SYSTEM
    }

    private fun JsonObject.block(id: String, enabled: Boolean, source: PromptSource) = PromptBlock(
        source = source,
        id = id,
        name = text("name").orEmpty(),
        content = if (source == PromptSource.TEXT || source == PromptSource.ASSISTANT) text("content").orEmpty() else "",
        enabled = enabled,
        role = role(text("role")),
        placement = when (number("injection_position")) {
            1 -> PromptPlacement.DEPTH
            2 -> PromptPlacement.ATTACH
            else -> PromptPlacement.ORDERED
        },
        depth = (number("injection_depth") ?: 4).coerceAtLeast(0),
        priority = number("injection_order") ?: 100,
        attachRole = role(text("attach_role") ?: "user"),
        attachIndex = number("attach_index")?.takeUnless { it == 0 } ?: 1,
        attachStart = text("attach_side") == "start",
    )

    override fun export(data: PromptFile) = ExportData(
        type = type,
        data = buildJsonObject {
            put("name", data.preset.name)
            put("prompts", buildJsonArray {
                data.preset.blocks.forEach { block ->
                    add(buildJsonObject {
                        put("identifier", block.id)
                        put("name", block.name)
                        put("role", block.role.name.lowercase())
                        put("content", block.content)
                        put("marker", block.source != PromptSource.TEXT)
                        put("system_prompt", block.source != PromptSource.TEXT || block.id in builtIns)
                        put("injection_position", when (block.placement) {
                            PromptPlacement.ORDERED -> 0
                            PromptPlacement.DEPTH -> 1
                            PromptPlacement.ATTACH -> 2
                        })
                        put("injection_depth", block.depth)
                        put("injection_order", block.priority)
                        put("attach_role", block.attachRole.name.lowercase())
                        put("attach_index", block.attachIndex)
                        put("attach_side", if (block.attachStart) "start" else "end")
                    })
                }
            })
            put("prompt_order", buildJsonArray {
                data.preset.blocks.forEach { block ->
                    add(buildJsonObject {
                        put("identifier", block.id)
                        put("enabled", block.enabled)
                    })
                }
            })
        },
    )

    private val builtIns = setOf("main", "nsfw", "jailbreak", "enhanceDefinitions")
}
