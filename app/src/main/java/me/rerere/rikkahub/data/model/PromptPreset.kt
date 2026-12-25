package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.datastore.Settings
import kotlin.uuid.Uuid

@Serializable
enum class PromptSource(val marker: String? = null) {
    TEXT,
    ASSISTANT("mioraAssistant"),
    BEFORE("worldInfoBefore"),
    AFTER("worldInfoAfter"),
    HISTORY("chatHistory"),
    DESCRIPTION("charDescription"),
    PERSONALITY("charPersonality"),
    SCENARIO("scenario"),
    EXAMPLES("dialogueExamples"),
    PERSONA("personaDescription"),
}

@Serializable
enum class PromptPlacement { ORDERED, DEPTH, ATTACH }

@Serializable
data class PromptBlock(
    val source: PromptSource = PromptSource.TEXT,
    val id: String = source.marker ?: Uuid.random().toString(),
    val name: String = "",
    val content: String = "",
    val enabled: Boolean = true,
    val role: MessageRole = MessageRole.SYSTEM,
    val placement: PromptPlacement = PromptPlacement.ORDERED,
    val depth: Int = 4,
    val priority: Int = 100,
    val attachRole: MessageRole = MessageRole.USER,
    val attachIndex: Int = -1,
    val attachStart: Boolean = false,
) {
    val acceptsContent: Boolean get() = source == PromptSource.TEXT || source == PromptSource.ASSISTANT
}

@Serializable
data class PromptPreset(
    val id: Uuid = Uuid.random(),
    val name: String,
    val blocks: List<PromptBlock> = listOf(
        PromptBlock(PromptSource.BEFORE),
        PromptBlock(PromptSource.ASSISTANT),
        PromptBlock(PromptSource.AFTER),
        PromptBlock(PromptSource.HISTORY),
    ),
) {
    fun moveBlock(id: String, targetId: String): PromptPreset {
        val from = blocks.indexOfFirst { it.id == id }
        val to = blocks.indexOfFirst { it.id == targetId }
        if (from < 0 || to < 0 || from == to) return this
        return copy(blocks = blocks.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun saveBlock(block: PromptBlock): PromptPreset {
        val index = blocks.indexOfFirst { it.id == block.id }
        if (block.source == PromptSource.HISTORY || blocks.getOrNull(index)?.source == PromptSource.HISTORY) return this
        val updated = blocks.toMutableList()
        if (index < 0) {
            val history = blocks.indexOfFirst { it.source == PromptSource.HISTORY }
            updated.add(if (history < 0) blocks.size else history, block)
        } else {
            updated[index] = block
        }
        return copy(blocks = updated)
    }

    fun removeBlock(id: String) = copy(blocks = blocks.filterNot { it.id == id && it.source == PromptSource.TEXT })
}

internal fun Settings.promptPresetFor(assistant: Assistant): PromptPreset? =
    assistant.promptPresetId?.let { id -> promptPresets.firstOrNull { it.id == id } }

internal fun Settings.savePromptPreset(preset: PromptPreset): Settings {
    val index = promptPresets.indexOfFirst { it.id == preset.id }
    val updated = if (index < 0) promptPresets + preset else promptPresets.toMutableList().apply { set(index, preset) }
    return copy(promptPresets = updated)
}

internal fun Settings.selectPromptPreset(assistantId: Uuid, presetId: Uuid?): Settings {
    if (presetId != null && promptPresets.none { it.id == presetId }) return this
    return copy(assistants = assistants.map {
        if (it.id == assistantId) it.copy(promptPresetId = presetId) else it
    })
}

internal fun Settings.removePromptPreset(presetId: Uuid): Settings = copy(
    promptPresets = promptPresets.filterNot { it.id == presetId },
    assistants = assistants.map { if (it.promptPresetId == presetId) it.copy(promptPresetId = null) else it },
)
