package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.recentHistory
import me.rerere.rikkahub.data.ai.tools.searchHistory
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.fts.MessageSearchResult
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.fork
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.removePromptPreset
import me.rerere.rikkahub.data.model.savePromptPreset
import me.rerere.rikkahub.data.model.withAssistantUpdate
import me.rerere.rikkahub.data.model.withMemoryExclusion
import me.rerere.rikkahub.data.model.withWorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.uuid.Uuid

class MemoryPrivacyTest {
    private val owner = Assistant(enableMemory = true, enableRecentChatsReference = true)
    private val settings = Settings(assistants = listOf(owner), assistantId = owner.id)
    private val currentId = Uuid.random()
    private val localTime = LocalDateTime(2026, 12, 25, 9, 30)

    private fun chat(vararg texts: String): Conversation = Conversation(
        assistantId = owner.id,
        messageNodes = texts.flatMapIndexed { index, text ->
            val user = UIMessage.user(text).copy(createdAt = LocalDateTime(2026, 12, 25, 9, 30 + index))
            val reply = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("收到")))
            listOf(MessageNode.of(user), MessageNode.of(reply))
        }
    )

    @Test fun presetsAndKeywordsDoNotForceExcludeWithoutManualToggle() {
        val block = PromptBlock(content = "Write the next reply in a fictional chat between {{char}} and {{user}}.")
        val preset = PromptPreset(name = "角色扮演").saveBlock(block)
        val mode = PromptInjection.ModeInjection(name = "NSFW")
        val book = Lorebook(entries = listOf(
            PromptInjection.RegexInjection(keywords = listOf("巴黎"), content = "保持角色扮演")
        ))
        val configured = settings
            .savePromptPreset(preset)
            .copy(modeInjections = listOf(mode), lorebooks = listOf(book))
        val selected = chat("我们来玩角色扮演吧", "我住在巴黎").copy(
            title = "【NSFW】角色扮演",
            config = ConversationConfig(promptPresetId = preset.id),
            modeInjectionIds = setOf(mode.id),
            lorebookIds = setOf(book.id),
        )
        assertFalse(configured.excludesFromMemory(selected))

        val protected = selected.withMemoryExclusion(configured, true)
        val removed = configured.removePromptPreset(preset.id)
        assertNull(removed.getAssistantOf(protected).promptPresetId)
        assertTrue(removed.excludesFromMemory(protected))
    }

    @Test fun manualExclusionSurvivesWorkModeModelChangesForkAndSerialization() {
        val blank = chat().withMemoryExclusion(settings, true)
        val updated = blank.withWorkMode(settings, Uuid.random())
            .withAssistantUpdate(owner.copy(enableWebSearch = true), settings)
            .withWorkMode(settings, null)
            .copy(messageNodes = chat("一条普通消息").messageNodes)
        val fork = requireNotNull(updated.fork(updated.currentMessages.last().id, emptySet()) { it })
        val restored = Json.decodeFromString<Conversation>(Json.encodeToString(fork))
        assertTrue(settings.excludesFromMemory(restored))
        assertFalse(settings.excludesFromMemory(restored.withMemoryExclusion(settings, false)))
        assertFalse(Json.decodeFromString<ConversationConfig>("{}").excludeFromMemory)
    }

    @Test fun dailyRecallHasTheOriginalTimeAndRespectsOnlyManualOptOut() {
        val day = chat("我在杭州出差，Key sk-proj-abcdefghijklmnopqrstuvwxyz123456，身份证 11010519491231002X")
        val checkpoint = UIMessage.user("unverified").copy(isContextCheckpoint = true)
        val regular = day.copy(messageNodes = day.messageNodes + MessageNode.of(checkpoint))
        val excluded = chat("hidden").withMemoryExclusion(settings, true).copy(title = "hidden title")
        val other = chat("other assistant").copy(assistantId = Uuid.random())
        val current = chat("current chat").copy(id = currentId)
        val chats = listOf(regular, excluded, other, current)
        val list = settings.recentHistory(chats, owner.id, currentId, 20, false)
        assertEquals(1, list.getValue("chats").jsonArray.size)
        assertFalse("user_messages" in list)
        assertFalse(list.toString().contains("hidden"))
        val snippets = settings.recentHistory(chats, owner.id, currentId, 20, true)
            .getValue("user_messages").jsonArray
        val actual = snippets.single().jsonObject
        assertTrue(actual.getValue("text").jsonPrimitive.content.contains("11010519491231002X"))
        assertEquals(localTime.toString(), actual.getValue("local_time").jsonPrimitive.content)
    }

    @Test fun fullTextLookupFiltersBranchesManualOptOutAndWrongOwnersWithoutContentCensorship() = runBlocking {
        val first = UIMessage.user("旧分支")
        val selected = UIMessage.user("我去了杭州，sk-proj-abcdefghijklmnopqrstuvwxyz123456").copy(createdAt = localTime)
        val safe = chat().copy(messageNodes = listOf(MessageNode(messages = listOf(first, selected), selectIndex = 1)))
        val excluded = chat("hidden").withMemoryExclusion(settings, true)
        val moved = chat("other assistant").copy(assistantId = Uuid.random())
        val chats = listOf(safe, excluded, moved).associateBy { it.id }
        val hits = chats.values.flatMap { chat ->
            chat.messageNodes.flatMap { node ->
                node.messages.map { message ->
                    MessageSearchResult(
                        node.id.toString(), message.id.toString(), chat.id.toString(),
                        chat.title, Instant.EPOCH, message.toText()
                    )
                }
            }
        }
        val found = settings.searchHistory(hits, owner.id, currentId, 10) { chats[it] }
        val match = found.single().jsonObject
        assertEquals("我去了杭州，sk-proj-abcdefghijklmnopqrstuvwxyz123456", match.getValue("snippet").jsonPrimitive.content)
        assertEquals(localTime.toString(), match.getValue("local_time").jsonPrimitive.content)
        assertEquals("USER", match.getValue("role").jsonPrimitive.content)
    }

    @Test fun pendingConsolidationPreservesFullTurnsWithoutChoppingClauses() {
        val messages = chat(
            "我今天在杭州出差，但明天去深圳。我长期住在广州，以后请用中文回答。",
            "顺便记一下 64K token 与密码学概念",
        ).currentMessages
        val first = pendingMemoryTurns(messages, 0, 0, TimeZone.UTC)
        assertEquals(2, first.turns.size)
        val transcript = first.turns.flatMap { it.messages }.toMemoryTranscript(500, 500)
        assertTrue("我今天在杭州出差" in transcript)
        assertTrue("我长期住在广州" in transcript)
        assertTrue("64K token 与密码学概念" in transcript)
        val second = pendingMemoryTurns(messages, 0, requireNotNull(first.consolidatedThrough), TimeZone.UTC)
        assertTrue(second.turns.isEmpty())
    }

    @Test fun directRecallUsesDatedUserStatementsWithoutFilteringUserContent() = runBlocking {
        val today = LocalDate.of(2026, 12, 25)
        val question = UIMessage.user("我今天去了哪里？")
        val original = chat("早上我到了杭州 11010519491231002X", "我平时喜欢草莓")
        val manual = chat("我今天在深圳").withMemoryExclusion(settings, true)
        val yesterday = chat().copy(messageNodes = listOf(MessageNode.of(
            UIMessage.user("我今天在上海").copy(createdAt = LocalDateTime(2026, 12, 24, 21, 10))
        )))
        val conversations = listOf(original, manual, yesterday)
        val recall = requireNotNull(settings.recallFor(owner, chat(), question, today) { conversations })
        val request = recall.attachTo(listOf(question)).single().toText()
        assertTrue(request.contains("早上我到了杭州 11010519491231002X"))
        assertTrue(request.contains("2026-12-25T09:30"))
        for (filtered in listOf("深圳", "上海", "收到", "草莓")) {
            assertFalse(filtered, request.contains(filtered))
        }
        assertEquals("我今天去了哪里？", question.toText())
        val other = UIMessage.user("我昨天去了哪里？")
        assertEquals(other, recall.attachTo(listOf(other)).single())
        val old = requireNotNull(settings.recallFor(owner, chat(), other, today) { conversations })
            .attachTo(listOf(other)).single().toText()
        assertTrue("上海" in old)
        assertFalse("杭州" in old)
    }

    @Test fun historyIsNotScannedForUnrelatedQuestionsDisabledFeaturesOrExcludedConversations() = runBlocking {
        for (prompt in listOf(
            "今天杭州的天气如何？", "我今天应该去哪里玩？", "我长期住在杭州", "我今天做了拉面", "如何整理文件",
            "Where should I go today?", "我在那里读过书"
        )) {
            assertNull(prompt, settings.recallFor(owner, chat(), UIMessage.user(prompt)) { error("must not read") })
        }
        val query = UIMessage.user("还记得我昨天做了什么吗")
        assertNull(settings.recallFor(owner.copy(enableRecentChatsReference = false), chat(), query) { error("disabled") })
        assertNull(settings.recallFor(owner, chat().withMemoryExclusion(settings, true), query) { error("excluded") })
        assertNull(settings.recallFor(owner, chat(), query.copy(isContextCheckpoint = true)) { error("checkpoint") })
    }

    @Test fun personalizationToggleEnablesFeaturesAndAllowsEnabledProvidersDirectly() {
        val model = Model(modelId = "chat", abilities = listOf(ModelAbility.TOOL))
        val provider = ProviderSetting.OpenAI(baseUrl = "https://chat.test/v1", models = listOf(model))
        val organizer = Model(modelId = "organize", abilities = listOf(ModelAbility.TOOL))
        val fast = provider.copy(baseUrl = "https://organize.test/v1", models = listOf(organizer))
        val original = settings.copy(
            providers = listOf(provider, fast), chatModelId = model.id, fastModelId = organizer.id,
            assistants = listOf(owner.copy(enableMemory = false, autoConsolidateMemory = false))
        )
        assertEquals(2, original.defaultMemoryEndpoints(owner).size)
        assertEquals(fast.personalizationEndpoint(), original.organizerEndpoint(owner))
        assertTrue(original.allowsPersonalization(provider))
        assertFalse(original.allowsPersonalization(provider.copy(enabled = false)))

        val active = original.setPersonalization(owner.id, true)
        assertTrue(active.assistants.single().let { it.enableMemory && it.enableRecentChatsReference && it.autoConsolidateMemory })
        val disabled = active.setPersonalization(owner.id, false)
        assertFalse(disabled.assistants.single().let { it.enableMemory || it.enableRecentChatsReference })
        assertNull(original.copy(providers = listOf(provider.copy(models = listOf(model.copy(abilities = emptyList())))))
            .organizerEndpoint(owner))
    }
}
