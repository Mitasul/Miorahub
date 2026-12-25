package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.limitContext
import me.rerere.rikkahub.data.ai.withContinuationHint
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptPlacement
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.PromptSource
import me.rerere.rikkahub.data.model.promptPresetFor

/** 预览与聊天共用这一层，预览不请求记忆、工作区或工具。 */
internal fun Settings.assemblePrompts(
    assistant: Assistant,
    history: List<UIMessage>,
    conversationPrompt: String? = null,
    runtimePrompt: String = "",
    provider: ProviderSetting? = null,
    preset: PromptPreset? = promptPresetFor(assistant),
): List<UIMessage> {
    val base = conversationPrompt?.takeIf { assistant.allowConversationSystemPrompt && it.isNotBlank() }
        ?: assistant.systemPrompt
    val limited = history.limitContext(assistant.contextMessageLimit).withContinuationHint()
    fun reminders(messages: List<UIMessage>) = if (assistant.enableTimeReminder) {
        applyTimeReminder(messages, assistant.timeReminderIntervalMinutes)
    } else messages
    if (preset == null) {
        val system = base.takeIf { it.isNotBlank() }.orEmpty() + runtimePrompt
        val original = if (system.isBlank()) limited else listOf(systemMessage(system)) + limited
        return transformMessages(reminders(original), assistant, modeInjections, lorebooks)
    }

    val injections = collectInjections(limited, assistant, modeInjections, lorebooks)
        .sortedByDescending { it.priority }
    val before = injections.filter { it.position == InjectionPosition.BEFORE_SYSTEM_PROMPT }
    val after = injections.filter { it.position == InjectionPosition.AFTER_SYSTEM_PROMPT }
    val card = CardSections(base)
    val persona = displaySetting.userNickname
    val blocks = preset.blocks.distinctBy { it.id }
    val embedsOriginal = blocks.any {
        it.enabled && it.source == PromptSource.TEXT && it.role != MessageRole.TOOL &&
            it.placement != PromptPlacement.ATTACH && card.embedsOriginal(it.content)
    }
    val historyIndex = blocks.indexOfFirst { it.source == PromptSource.HISTORY }.let { if (it < 0) blocks.size else it }
    val prefix = mutableListOf<UIMessage>()
    val suffix = mutableListOf<UIMessage>()
    val messages = reminders(limited).toMutableList()
    val depths = mutableListOf<DepthPrompt>()
    val edges = mutableListOf<Pair<Int, UIMessage>>()
    val attachments = mutableListOf<Pair<PromptBlock, String>>()

    blocks.forEachIndexed { index, block ->
        if (!block.enabled || block.source == PromptSource.HISTORY) return@forEachIndexed
        if (embedsOriginal && block.source in cardSources && block.content.isBlank()) return@forEachIndexed
        val content = when (block.source) {
            PromptSource.TEXT -> card.expand(block.content, persona, assistant.dialogueExamples)
            PromptSource.ASSISTANT -> if (block.content.isBlank()) base else card.expand(block.content, persona, assistant.dialogueExamples)
            PromptSource.BEFORE -> before.joinToString("\n") { it.content }
            PromptSource.AFTER -> after.joinToString("\n") { it.content }
            PromptSource.DESCRIPTION -> card.description
            PromptSource.PERSONALITY -> card.personality
            PromptSource.SCENARIO -> card.scenario
            PromptSource.EXAMPLES -> assistant.dialogueExamples
            PromptSource.PERSONA -> persona
            PromptSource.HISTORY -> return@forEachIndexed
        }
        if (content.isBlank() || block.role == MessageRole.TOOL) return@forEachIndexed
        when (block.placement) {
            PromptPlacement.ORDERED -> {
                val target = if (index < historyIndex) prefix else suffix
                target += promptMessage(block.role, content)
            }
            PromptPlacement.DEPTH -> depths += DepthPrompt(block.depth, block.priority, promptMessage(block.role, content))
            PromptPlacement.ATTACH -> attachments += block to content
        }
    }
    // 用户独立配置的模式和世界书仍按其原来指定的位置插入。
    injections.forEach { injection ->
        val depth = when (injection.position) {
            InjectionPosition.TOP_OF_CHAT -> limited.size
            InjectionPosition.BOTTOM_OF_CHAT -> 1
            InjectionPosition.AT_DEPTH -> injection.injectDepth.coerceAtLeast(1)
            else -> return@forEach
        }
        if (injection.content.isNotBlank()) {
            depths += DepthPrompt(depth, injection.priority, promptMessage(injection.role, injection.content))
        }
    }
    for ((block, text) in attachments) {
        if (block.attachRole == MessageRole.SYSTEM) {
            prefix.attach(block, text, synthetic = true)
        } else {
            messages.attach(block, text, synthetic = false)?.let { edges += it }
        }
    }
    // 动态指令由应用和用户的权限设置决定，预设不能删除或改写它们。
    if (runtimePrompt.isNotBlank()) prefix += systemMessage(runtimePrompt.trimStart())
    suffix.forEach { edges += messages.size to it }
    val ordered = prefix + messages.insertAtDepths(depths, edges)
    val singleSystem = provider !is ProviderSetting.OpenAI || provider.useResponseApi
    return ordered.mergeSystemMessages(singleSystem)
}

private fun promptMessage(role: MessageRole, text: String) =
    UIMessage(role = role, parts = listOf(UIMessagePart.Text(text)), isSynthetic = true)

private fun systemMessage(text: String) = promptMessage(MessageRole.SYSTEM, text)

private data class DepthPrompt(val depth: Int, val priority: Int, val message: UIMessage)

private fun List<UIMessage>.insertAtDepths(
    prompts: List<DepthPrompt>,
    edges: List<Pair<Int, UIMessage>>,
): List<UIMessage> {
    if (prompts.isEmpty() && edges.isEmpty()) return this
    val positions = indices.filterNot { this[it].isSynthetic || this[it].isNoticeOnly }
    val groups = mutableMapOf<Int, MutableList<UIMessage>>()
    fun insert(index: Int, message: UIMessage) {
        groups.getOrPut(safePromptIndex(index)) { mutableListOf() }.add(message)
    }
    prompts.sortedByDescending { it.priority }.forEach { prompt ->
        val depth = prompt.depth.coerceIn(0, positions.size)
        val target = positions.getOrNull(positions.size - depth) ?: size
        insert(if (depth == positions.size && depth > 0) 0 else target, prompt.message)
    }
    edges.forEach { (index, message) -> insert(index, message) }
    return buildList {
        for (index in 0..this@insertAtDepths.size) {
            groups[index]?.let { addAll(it) }
            this@insertAtDepths.getOrNull(index)?.let { add(it) }
        }
    }
}

// 工具调用和结果可能在同一条助手消息中。不要把新指令插进这一轮的调用链。
private fun List<UIMessage>.safePromptIndex(target: Int): Int {
    var index = target
    if (index == size && lastOrNull()?.endsInTool() == true) index--
    while (index > 0 && getOrNull(index)?.let { it.role == MessageRole.TOOL || it.hasTool() } == true) {
        val previous = this[index - 1]
        if (previous.role != MessageRole.USER && !previous.endsInTool()) break
        index--
    }
    return findSafeInsertIndex(this, index)
}

private fun UIMessage.hasTool() = parts.any { it is UIMessagePart.Tool || it is UIMessagePart.ServerTool }

private fun UIMessage.endsInTool(): Boolean =
    role == MessageRole.TOOL || parts.lastOrNull() is UIMessagePart.Tool || parts.lastOrNull() is UIMessagePart.ServerTool

private fun MutableList<UIMessage>.attach(
    block: PromptBlock,
    text: String,
    synthetic: Boolean,
): Pair<Int, UIMessage>? {
    val matches = indices.filter { index ->
        val message = this[index]
        message.role == block.attachRole && message.isSynthetic == synthetic &&
            !message.isNoticeOnly && !message.isContextCheckpoint
    }
    if (matches.isEmpty()) return null
    val target = if (block.attachIndex > 0) block.attachIndex - 1 else matches.size + block.attachIndex
    val index = matches[target.coerceIn(matches.indices)]
    val original = this[index]
    if (original.hasTool() || original.parts.any { it is UIMessagePart.Reasoning }) {
        val edge = if (block.attachStart) index else index + 1
        return edge to promptMessage(original.role, text)
    }
    val parts = original.parts.toMutableList()
    val edge = if (block.attachStart) 0 else parts.lastIndex
    val part = parts.getOrNull(edge) as? UIMessagePart.Text
    if (part == null) {
        parts.add(if (block.attachStart) 0 else parts.size, UIMessagePart.Text(text))
    } else {
        val joined = if (block.attachStart) text + "\n\n" + part.text else part.text + "\n\n" + text
        parts[edge] = part.copy(text = joined)
    }
    this[index] = original.copy(parts = parts)
    return null
}

private fun List<UIMessage>.mergeSystemMessages(singleSystem: Boolean): List<UIMessage> {
    val systems = if (singleSystem) filter { it.role == MessageRole.SYSTEM } else takeWhile { it.role == MessageRole.SYSTEM }
    if (systems.isEmpty()) return this
    val header = systemMessage(systems.joinToString("\n\n") { it.toText() })
    return listOf(header) + if (singleSystem) filterNot { it.role == MessageRole.SYSTEM } else drop(systems.size)
}

private val cardSources = setOf(
    PromptSource.ASSISTANT, PromptSource.DESCRIPTION, PromptSource.PERSONALITY, PromptSource.SCENARIO,
)

internal val presetVariables = listOf("original", "description", "personality", "scenario", "persona", "mesExamples", "mesExamplesRaw")

// 兼容助手导入器已保存的 V2 / V3 角色卡。普通助手的系统提示词整体放在角色描述位置。
private class CardSections(private val original: String) {
    private val card = original.startsWith("You are roleplaying as ") &&
        original.contains(DESCRIPTION) && original.contains(PERSONALITY) && original.contains(SCENARIO)
    val description = if (card) original.substringBefore(PERSONALITY).trimEnd() else original
    val personality = if (card) original.substringAfter(PERSONALITY).substringBefore(SCENARIO).trim() else ""
    val scenario = if (card) original.substringAfter(SCENARIO).trim() else ""

    fun embedsOriginal(text: String) = "{{" in text && originalVariable.containsMatchIn(text)

    fun expand(text: String, persona: String, examples: String): String {
        if ("{{" !in text) return text
        return variables.replace(text) { match ->
            when (match.groupValues[1].lowercase()) {
                "original" -> original
                "description" -> description
                "personality" -> personality
                "scenario" -> scenario
                "persona" -> persona
                "mesexamples", "mesexamplesraw" -> examples
                else -> match.value
            }
        }
    }

    private companion object {
        const val DESCRIPTION = "## Description of the character\n"
        const val PERSONALITY = "\n## Personality of the character\n"
        const val SCENARIO = "\n## Scenario\n"
        val originalVariable = Regex("""\{\{original}}""", RegexOption.IGNORE_CASE)
        val variables = Regex("""\{\{(${presetVariables.joinToString("|")})}}""", RegexOption.IGNORE_CASE)
    }
}
