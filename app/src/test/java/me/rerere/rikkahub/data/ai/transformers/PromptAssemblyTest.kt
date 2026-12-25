package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.PromptPlacement
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.PromptSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptAssemblyTest {
    private val assistant = Assistant(systemPrompt = "base", allowConversationSystemPrompt = true)
    private val openAI = ProviderSetting.OpenAI()
    private val history = listOf(UIMessage.user("a"), UIMessage.assistant("b"), UIMessage.user("c"))
    private val marker = PromptBlock(PromptSource.HISTORY)
    private val system = PromptBlock(PromptSource.ASSISTANT)

    private fun text(content: String, role: MessageRole = MessageRole.SYSTEM) = PromptBlock(content = content, role = role)
    private fun preset(vararg blocks: PromptBlock) = PromptPreset(name = "test", blocks = blocks.toList())
    private fun List<UIMessage>.strings() = map { it.toText() }

    @Test
    fun noPresetPreservesSystemOverrideTimeAndOriginalInjections() {
        val mode = PromptInjection.ModeInjection(content = "style")
        val owner = assistant.copy(modeInjectionIds = setOf(mode.id), enableTimeReminder = true)
        val settings = Settings(modeInjections = listOf(mode))
        val original = listOf(UIMessage.system("override\nruntime").copy(isSynthetic = true)) + history
        val expected = transformMessages(
            applyTimeReminder(original, owner.timeReminderIntervalMinutes), owner, listOf(mode), emptyList()
        )
        val result = settings.assemblePrompts(owner, history, "override", "\nruntime", openAI)
        assertEquals(expected.strings(), result.strings())
        assertEquals(expected.map { it.role }, result.map { it.role })
        assertEquals(expected.map { it.isSynthetic }, result.map { it.isSynthetic })
    }

    @Test
    fun listOrderOverridesPriorityAndHistoryAppearsExactlyOnce() {
        val preset = preset(
            text("U1", MessageRole.USER).copy(priority = 1),
            text("A", MessageRole.ASSISTANT),
            text("off").copy(enabled = false),
            text("U2", MessageRole.USER).copy(priority = 999),
            marker.copy(enabled = false),
            text("end"),
            marker.copy(id = "duplicate"),
        )
        val settings = Settings(promptPresets = listOf(preset))
        val result = settings.assemblePrompts(assistant.copy(promptPresetId = preset.id), history, provider = openAI)
        assertEquals(listOf("U1", "A", "U2", "a", "b", "c", "end"), result.strings())
        assertEquals(history, result.filterNot { it.isSynthetic })
        assertEquals(listOf(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.USER), result.take(3).map { it.role })
    }

    @Test
    fun markerPositionsRespectModesLorebookTriggersAndMessageLimits() {
        val mode = PromptInjection.ModeInjection(content = "before", position = InjectionPosition.BEFORE_SYSTEM_PROMPT)
        val lore = Lorebook(entries = listOf(
            PromptInjection.RegexInjection(content = "after", keywords = listOf("c")),
            PromptInjection.RegexInjection(content = "wrong", keywords = listOf("a")),
        ))
        val config = Settings(modeInjections = listOf(mode), lorebooks = listOf(lore))
        val owner = assistant.copy(modeInjectionIds = setOf(mode.id), lorebookIds = setOf(lore.id), contextMessageLimit = 1)
        val preset = preset(PromptBlock(PromptSource.AFTER), system, PromptBlock(PromptSource.BEFORE), marker)
        val result = config.assemblePrompts(owner, history, "override", "\nruntime", openAI, preset)
        assertEquals(listOf("after\n\noverride\n\nbefore\n\nruntime", "c"), result.strings())
    }

    @Test
    fun runtimeInstructionsSurviveDisabledMarkersAndNeverBecomeUserText() {
        val preset = preset(system.copy(enabled = false), marker)
        val result = Settings().assemblePrompts(assistant, history, runtimePrompt = "\nruntime", preset = preset)
        assertEquals("runtime", result.first().toText())
        assertEquals(MessageRole.SYSTEM, result.first().role)
        assertTrue(result.first().isSynthetic)
        assertEquals(history, result.drop(1))
    }

    @Test
    fun singleSystemProvidersReceiveAllSystemTextOnceAtTheFront() {
        val preset = preset(system, text("example", MessageRole.USER), text("middle"), marker, text("tail"))
        for (provider in listOf(ProviderSetting.Google(), ProviderSetting.Claude(), openAI.copy(useResponseApi = true))) {
            val result = Settings().assemblePrompts(assistant, history, provider = provider, preset = preset)
            assertEquals("base\n\nmiddle\n\ntail", result.first().toText())
            assertEquals(1, result.count { it.role == MessageRole.SYSTEM })
            assertEquals(listOf("example", "a", "b", "c"), result.drop(1).strings())
        }
        val result = Settings().assemblePrompts(assistant, history, provider = openAI, preset = preset)
        assertEquals(listOf("base", "example", "middle", "a", "b", "c", "tail"), result.strings())
    }

    @Test
    fun depthCountsOriginalMessagesOnlyAndUsesPriorityAtTheSamePosition() {
        fun at(value: String, depth: Int, priority: Int = 10) =
            text(value, MessageRole.USER).copy(placement = PromptPlacement.DEPTH, depth = depth, priority = priority)
        val preset = preset(at("front", 99), at("tail", 0), at("lower", 1), at("higher", 1, 20), at("near", 2), marker)
        val source = history.take(2) + UIMessage.user("hint").copy(isSynthetic = true) + history.last()
        val result = Settings().assemblePrompts(assistant, source, provider = openAI, preset = preset)
        assertEquals(listOf("front", "a", "near", "b", "hint", "higher", "lower", "c", "tail"), result.strings())
    }

    @Test
    fun attachingTextRespectsFirstLastAndClampedIndicesWithoutEditingTheHistory() {
        fun attach(value: String, index: Int, start: Boolean = false, target: MessageRole = MessageRole.USER) =
            text(value).copy(placement = PromptPlacement.ATTACH, attachIndex = index, attachStart = start, attachRole = target)
        val preset = preset(system, marker, attach("first", 1, true), attach("last", -1),
            attach("also", -99), attach("second", 22, false, MessageRole.ASSISTANT), attach("sys", -1, true, MessageRole.SYSTEM))
        val result = Settings().assemblePrompts(assistant, history, provider = openAI, preset = preset)
        assertEquals(listOf("sys\n\nbase", "first\n\na\n\nalso", "b\n\nsecond", "c\n\nlast"), result.strings())
        assertTrue(result.all { it.parts.size == 1 })
        assertEquals(listOf("a", "b", "c"), history.strings())
        assertEquals(history.map { it.id }, result.drop(1).map { it.id })
        assertEquals(result.strings(), Settings().assemblePrompts(assistant, history, provider = openAI, preset = preset).strings())
    }

    @Test
    fun toolTurnsStayIntactEvenWithDepthZeroAttachmentsAndPostHistoryInstructions() {
        val tool = UIMessagePart.Tool("id", "read", "{}", listOf(UIMessagePart.Text("result")))
        val signed = UIMessage.assistant("").copy(parts = listOf(UIMessagePart.Reasoning("internal"), tool))
        val source = listOf(history.first(), signed)
        val preset = preset(
            text("d0", MessageRole.USER).copy(placement = PromptPlacement.DEPTH, depth = 0),
            text("d1", MessageRole.USER).copy(placement = PromptPlacement.DEPTH, depth = 1),
            text("attached").copy(placement = PromptPlacement.ATTACH, attachRole = MessageRole.ASSISTANT),
            marker, text("tail"),
        )
        val result = Settings().assemblePrompts(assistant, source, provider = openAI, preset = preset)
        assertSame(signed, result.last())
        assertEquals(source, result.takeLast(2))
        assertEquals(listOf("d0", "d1", "attached", "tail"), result.dropLast(2).strings())
        assertTrue(result.dropLast(2).all { it.isSynthetic })
    }

    @Test
    fun roleCardFieldsExamplesAndVariablesFollowTheirSlots() {
        val original = "You are roleplaying as Alex.\n\n## Description of the character\nPilot\n\n" +
            "## Personality of the character\nCalm\n\n## Scenario\nSpace"
        val owner = assistant.copy(systemPrompt = original, dialogueExamples = "Hello pilot")
        val preset = preset(
            PromptBlock(PromptSource.DESCRIPTION), PromptBlock(PromptSource.SCENARIO),
            PromptBlock(PromptSource.PERSONALITY), PromptBlock(PromptSource.EXAMPLES),
            text("{{personality}} in {{scenario}} {{mesExamples}} {{unknown}}"), marker,
        )
        val result = Settings().assemblePrompts(owner, history, preset = preset).first().toText()
        assertEquals("You are roleplaying as Alex.\n\n## Description of the character\nPilot\n\nSpace\n\nCalm\n\n" +
            "Hello pilot\n\nCalm in Space Hello pilot {{unknown}}", result)
    }

    @Test
    fun mainPromptTemplateCanWrapOrReplaceTheOriginalPerPreset() {
        val original = assistant.systemPrompt
        val wrapped = preset(system.copy(content = "Use {{original}} for this task"), marker)
        val replaced = preset(system.copy(content = "independent"), marker)
        assertEquals("Use base for this task", Settings().assemblePrompts(assistant, history, preset = wrapped).first().toText())
        assertEquals("independent", Settings().assemblePrompts(assistant, history, preset = replaced).first().toText())
        assertEquals(original, assistant.systemPrompt)
    }

    @Test
    fun originalMacroDoesNotRepeatAssistantOrOverrideInstructions() {
        val block = text("start {{ORIGINAL}} end")
        val owner = assistant.copy(allowConversationSystemPrompt = false)
        val preset = preset(block, system, marker)
        val one = Settings().assemblePrompts(owner, history, "private", "\nruntime", openAI, preset)
        assertEquals("start base end\n\nruntime", one.first().toText())
        val two = Settings().assemblePrompts(assistant, history, "override", preset = preset)
        assertEquals("start override end", two.first().toText())
        val three = Settings().assemblePrompts(assistant, history, preset = preset(block.copy(enabled = false), system, marker))
        assertEquals("base", three.first().toText())
    }

    @Test
    fun compressionRetainsItsContinuationHintAndNoPreCheckpointHistory() {
        val check = UIMessage.user("summary").copy(isContextCheckpoint = true)
        val source = listOf(history.first(), check, history[1])
        val attach = text("no target").copy(placement = PromptPlacement.ATTACH)
        val result = Settings().assemblePrompts(assistant, source, preset = preset(system, marker, attach))
        assertEquals(3, result.size)
        assertTrue(result[1].isContextCheckpoint)
        assertTrue(result[1].toText().contains("summary"))
        assertTrue(result[1].toText().contains("continue"))
        assertFalse(result[1].toText().contains("no target"))
        assertSame(history[1], result.last())
    }
}
