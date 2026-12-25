package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.normalized
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.uuid.Uuid

class PromptPresetTest {
    private val a = Assistant(name = "A", systemPrompt = "original")
    private val b = Assistant(name = "B")
    private val first = PromptPreset(name = "Work")
    private val second = PromptPreset(name = "Chat")
    private val settings = Settings(
        assistantId = a.id,
        assistants = listOf(a, b),
        promptPresets = listOf(first, second),
    )
    private fun chat() = Conversation(assistantId = a.id, messageNodes = emptyList())

    @Test
    fun oldDataHasNoPresetAndKeepsItsOriginalText() {
        val assistant = Json.decodeFromString<Assistant>("""{"systemPrompt":"old"}""")
        assertNull(assistant.promptPresetId)
        assertEquals("old", assistant.systemPrompt)
        assertNull(Json.decodeFromString<ConversationConfig>("{}").promptPresetId)
        assertEquals(emptyList<PromptPreset>(), Json.decodeFromString<Settings>("{}").promptPresets)
    }

    @Test
    fun newConversationsInheritTheSelectedAssistantAndExistingOnesKeepTheirChoice() {
        val inherited = settings.selectPromptPreset(a.id, first.id)
        val saved = chat().bindConfig(inherited)
        val changed = inherited.selectPromptPreset(a.id, second.id)
        assertEquals(first, changed.promptPresetFor(changed.getAssistantOf(saved)))
        assertEquals(second, changed.promptPresetFor(changed.getAssistantOf(chat())))
        assertNull(changed.assistants.last().promptPresetId)
        val off = saved.withAssistantUpdate(changed.getAssistantOf(saved).copy(promptPresetId = null), changed)
        assertNull(changed.promptPresetFor(changed.getAssistantOf(off)))
        assertEquals(first.id, saved.config?.promptPresetId)
        val restored = changed.getAssistantOf(off).withoutConversationFields(saved, changed.assistants.first())
        assertEquals(second.id, restored.promptPresetId)
        assertEquals("original", restored.systemPrompt)
    }

    @Test
    fun userCanMoveHistoryButCannotDeleteDisableOrReplaceIt() {
        val history = first.blocks.last()
        val entry = PromptBlock(name = "style", content = "brief")
        val added = first.saveBlock(entry)
        assertEquals(listOf(entry, history), added.blocks.takeLast(2))
        val moved = added.moveBlock(history.id, entry.id)
        assertEquals(listOf(history, entry), moved.blocks.takeLast(2))
        assertSame(moved, moved.moveBlock("missing", entry.id))
        assertEquals(moved, moved.removeBlock(history.id))
        assertEquals(moved, moved.saveBlock(history.copy(enabled = false)))
        assertEquals(moved, moved.saveBlock(entry.copy(id = history.id)))
        assertEquals(first, moved.removeBlock(entry.id))
        assertEquals("full", moved.saveBlock(entry.copy(content = "full")).blocks.last().content)
    }

    @Test
    fun duplicateCanBeEditedIndependentlyAndDeletionFallsBackToTheOriginal() {
        val preset = first.saveBlock(PromptBlock(content = "one"))
        val duplicate = preset.copy(id = Uuid.random(), name = "Copy")
        val revised = duplicate.saveBlock(duplicate.blocks.first { it.content == "one" }.copy(content = "two"))
        val before = settings.savePromptPreset(preset).savePromptPreset(revised)
            .selectPromptPreset(a.id, first.id).selectPromptPreset(b.id, revised.id)
        val chat = chat().bindConfig(before)
        assertEquals("one", before.promptPresetFor(before.getAssistantOf(chat))?.blocks?.get(3)?.content)
        assertEquals("two", before.promptPresetFor(before.assistants.last())?.blocks?.get(3)?.content)
        val after = before.removePromptPreset(first.id)
        assertNull(after.assistants.first().promptPresetId)
        assertNull(after.getAssistantOf(chat).promptPresetId)
        assertEquals("original", after.getAssistantOf(chat).systemPrompt)
        assertEquals(revised.id, after.assistants.last().promptPresetId)
        assertEquals(after, after.selectPromptPreset(a.id, Uuid.random()))
        assertNull(before.copy(promptPresets = emptyList()).normalized().assistants.first().promptPresetId)
    }

    @Test
    fun settingsAndSessionJsonRetainLibraryAndBindings() {
        val entry = PromptBlock(content = "明天", placement = PromptPlacement.ATTACH, attachIndex = -2)
        val configured = settings.savePromptPreset(first.saveBlock(entry)).selectPromptPreset(a.id, first.id)
        val config = chat().bindConfig(configured).config!!
        val loaded = Json.decodeFromString<Settings>(Json.encodeToString(configured))
        val restoredConfig = Json.decodeFromString<ConversationConfig>(Json.encodeToString(config))
        val restored = loaded.promptPresetFor(loaded.getAssistantOf(chat().copy(config = restoredConfig)))
        assertNotEquals(null, restored)
        assertEquals(first.saveBlock(entry), restored)
    }
}
