package me.rerere.rikkahub.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.limitContext
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.editMessage
import me.rerere.rikkahub.data.model.insertContextCheckpoint
import me.rerere.rikkahub.data.model.lastContextTokens
import me.rerere.rikkahub.data.model.selectBranch
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.model.withTranslation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class AutoCompressionTest {
    private val model = Model(modelId = "chat", contextLength = 128_000)
    private val assistant = Assistant(chatModelId = model.id)
    private val provider = ProviderSetting.OpenAI(models = listOf(model))
    private val settings = Settings(
        chatModelId = model.id,
        assistantId = assistant.id,
        assistants = listOf(assistant),
        providers = listOf(provider),
        autoCompressAtK = 37,
    )

    private fun reply(tokens: Int = 37_000) = UIMessage.assistant("answer").copy(
        modelId = model.id,
        lastUsage = TokenUsage(promptTokens = tokens - 100, completionTokens = 100),
    )

    private fun conversation(vararg messages: UIMessage) = Conversation(
        assistantId = assistant.id,
        config = ConversationConfig(chatModelId = model.id),
        messageNodes = messages.map { it.toMessageNode() },
    )

    private inner class Fixture(val scope: TestScope, val original: Conversation) {
        var current = settings
        val store = FakeConversationStore(original)
        val session = ConversationSession(original.id, original, scope.backgroundScope, store, {})
        val compression = session.autoCompression
        val failures = mutableListOf<Throwable>()
        val messages get() = session.state.value.currentMessages

        fun start(midTurn: Boolean = false, summarize: suspend (CompressionSnapshot) -> String): Boolean =
            compression.start(
                settings = { current },
                midTurn = midTurn,
                launchLazy = { block -> scope.launch(start = CoroutineStart.LAZY) { block() } },
                summarize = summarize,
                onFailure = { failures += it },
            )
    }

    private suspend fun TestScope.fixture(chat: Conversation = conversation(UIMessage.user("hi"), reply())) =
        Fixture(this, chat).also { it.session.initialize(load = { chat }) }

    @Test
    fun `the exact K count triggers without a percentage or speculative request`() = runTest {
        val f = fixture()
        for (window in listOf(0, 40_000, 1_000_000)) {
            val active = settings.copy(providers = listOf(provider.copy(models = listOf(model.copy(contextLength = window)))))
            assertFalse(f.compression.shouldStart(active, reply(36_999)))
            assertTrue(f.compression.shouldStart(active, reply()))
            assertTrue(f.compression.shouldStart(active, reply(37_001)))
        }
        assertFalse(f.compression.shouldStart(settings.copy(enableAutoCompress = false), reply()))
        assertFalse(f.compression.shouldStart(settings, UIMessage.assistant("no usage")))
        assertFalse(f.compression.shouldStart(settings.copy(assistants = listOf(assistant.copy(contextMessageLimit = 8))), reply()))
        assertFalse(nearContextLimit(37_000, 128_000, null))
        assertTrue(nearContextLimit(127_000, 128_000, 2048))
        assertFalse(nearContextLimit(37_000, 0, null))
        assertFalse(nearContextLimit(1_000, 4_096, null))
    }

    @Test
    fun `a single oversized turn is summarized when keeping it would fill the context again`() {
        val shortPrefix = conversation(UIMessage.user("hi"), reply(400), UIMessage.user("large file"), reply(40_000))
        assertEquals(4, shortPrefix.autoCompressionEnd(midTurn = false, limit = 37_000))
        val longPrefix = conversation(UIMessage.user("before"), reply(28_000), UIMessage.user("latest"), reply(40_000))
        assertEquals(2, longPrefix.autoCompressionEnd(midTurn = false, limit = 37_000))
        assertEquals(4, longPrefix.autoCompressionEnd(midTurn = true, limit = 37_000))
        assertEquals(512, summaryBudget(1_000))
        assertEquals(4096, summaryBudget(1_000_000))
    }

    @Test
    fun `slow summary leaves replies voice inbox and conversation lifetime independent`() = runTest {
        val old = listOf(UIMessage.user("first"), reply(25_000))
        val recent = listOf(UIMessage.user("second"), reply())
        val f = fixture(conversation(*(old + recent).toTypedArray()))
        val result = CompletableDeferred<String>()
        var requests = 0
        assertTrue(f.start {
            requests++
            assertEquals(old, it.messages)
            result.await()
        })
        runCurrent()
        assertFalse(f.start { error("duplicate") })
        assertTrue(f.compression.active.value)
        assertTrue(f.session.isInUse)
        assertTrue(f.session.canStartNextTurn)
        assertNull(f.session.getJob())
        assertNull(f.session.activity.value)
        val voice = CompletableDeferred<String?>()
        f.session.inbox.enqueue(listOf(UIMessagePart.Text("next")), reply = voice)
        val next = f.session.inbox.takeNext() as InboxTurn.Message
        val additional = listOf(UIMessage.user("next"), UIMessage.assistant("already answered"))
        f.session.update { it.copy(title = "changed", messageNodes = it.messageNodes + additional.map(UIMessage::toMessageNode)) }
        next.message.reply?.complete("already answered")
        assertEquals("already answered", voice.await())
        advanceTimeBy(6_000)
        assertTrue(f.session.isInUse)
        result.complete("summary")
        runCurrent()
        assertEquals(1, requests)
        assertEquals("changed", f.store.persisted?.title)
        assertEquals(old + recent + additional, f.messages.filterNot { it.isContextCheckpoint })
        assertEquals(recent + additional, f.messages.limitContext(0).drop(1))
        assertEquals("summary", f.messages.limitContext(0).first().toText())
        assertEquals(1, f.store.writes.size)
        assertFalse(f.session.isInUse)
        assertFalse(f.compression.active.value)
    }

    @Test
    fun `tool continuation preserves the active branch and starts a fresh node only when needed`() {
        val user = UIMessage.user("start")
        val previous = UIMessage.assistant("partial")
        val completed = previous.copy(parts = previous.parts + UIMessagePart.Tool(
            "step", "lookup", "{}", output = listOf(UIMessagePart.Text("result")),
        ))
        val target = ChatService.ReplyTarget(listOf(user, previous), Uuid.random())
        val resumed = target.afterTools(completed, startNewReply = false)
        assertEquals(listOf(user, completed), resumed.history)
        assertEquals(previous.id, resumed.continuedMessageId)
        assertEquals(target.nodeId, resumed.nodeId)

        val frozen = target.afterTools(completed, startNewReply = true)
        assertEquals(listOf(user, completed), frozen.history)
        assertNull(frozen.continuedMessageId)
        assertFalse(frozen.nodeId == target.nodeId)
        val next = UIMessage.assistant("new step")
        val continued = frozen.afterTools(next, startNewReply = false)
        assertEquals(listOf(user, completed, next), continued.history)
        assertEquals(next.id, continued.continuedMessageId)
        assertEquals(frozen.nodeId, continued.nodeId)
    }

    @Test
    fun `a ready result waits for a tool boundary and is consumed only once`() = runTest {
        val finishedTool = UIMessagePart.Tool("id", "search", "{}", output = listOf(UIMessagePart.Text("found")))
        val f = fixture(conversation(UIMessage.user("do work"), reply().copy(parts = listOf(finishedTool))))
        val main = Job()
        f.session.setJob(main)
        assertTrue(f.start(midTurn = true) {
            assertTrue(it.midTurn)
            assertEquals(finishedTool, it.messages.last().getTools().single())
            "already searched"
        })
        val tail = UIMessage.assistant("new step")
        f.session.update { it.copy(messageNodes = it.messageNodes + tail.toMessageNode()) }
        runCurrent()
        assertTrue(f.compression.ready)
        assertFalse(f.messages.any { it.isContextCheckpoint })
        assertTrue(f.compression.applyReady(settings))
        assertFalse(f.compression.applyReady(settings))
        assertEquals(tail, f.messages.last())
        assertEquals("already searched", f.messages.limitContext(0).first().toText())
        assertEquals(main, f.session.getJob())
        main.complete()
    }

    @Test
    fun `edited prefix branch changes and newer checkpoints discard stale summaries`() = runTest {
        val f = fixture()
        val chat = f.original
        val plan = CompressionSnapshot(chat, settings, 0, chat.messageNodes.size)
        val first = chat.messageNodes.first()
        val edited = chat.editMessage(first.currentMessage.id, listOf(UIMessagePart.Text("changed")))
        assertFalse(plan.matches(edited, settings, 0))
        assertTrue(plan.matches(edited.selectBranch(first.id, 0), settings, 0))
        val inPlace = chat.upsertMessage(first.id, first.currentMessage.copy(parts = listOf(UIMessagePart.Text("edited"))))
        assertFalse(plan.matches(inPlace, settings, 0))
        assertFalse(plan.matches(chat.copy(messageNodes = chat.messageNodes.drop(1)), settings, 0))
        assertFalse(plan.matches(chat.insertContextCheckpoint(first.id, "new")!!, settings, 0))
        assertFalse(plan.matches(chat, settings, 1))
        assertTrue(plan.matches(chat.withTranslation(first.currentMessage.id, "translation")!!, settings, 0))
        assertTrue(f.start { "stale" })
        f.session.update { edited }
        runCurrent()
        assertEquals(edited, f.session.state.value)
        assertTrue(f.store.writes.isEmpty())
    }

    @Test
    fun `editing the retained turn while a summary runs does not replace the new branch`() = runTest {
        val f = fixture(conversation(UIMessage.user("old"), reply(25_000), UIMessage.user("new"), reply()))
        val id = f.messages.last().id
        assertTrue(f.start { "summary" })
        f.session.update { it.editMessage(id, listOf(UIMessagePart.Text("edited"))) }
        runCurrent()
        assertEquals("edited", f.messages.last().toText())
        assertFalse(f.messages.any { it.isContextCheckpoint })
        assertTrue(f.store.writes.isEmpty())
    }

    @Test
    fun `provider model and workspace changes invalidate the original request`() = runTest {
        val f = fixture()
        val chat = f.original
        val plan = CompressionSnapshot(chat, settings, 0, chat.messageNodes.size)
        val otherProvider = provider.copy(baseUrl = "https://example.org")
        assertFalse(plan.matches(chat, settings.copy(providers = listOf(otherProvider)), 0))
        val otherModel = model.copy(modelId = "other")
        assertFalse(plan.matches(chat, settings.copy(providers = listOf(provider.copy(models = listOf(otherModel)))), 0))
        assertFalse(plan.matches(chat.copy(config = chat.config!!.copy(workMode = true, workspaceId = Uuid.random())), settings, 0))
        assertFalse(plan.matches(chat.copy(config = chat.config.copy(excludeFromMemory = true)), settings, 0))
    }

    @Test
    fun `only changes to the active prompt preset invalidate a running summary`() = runTest {
        val original = fixture().original
        val preset = PromptPreset(name = "Current")
        val chat = original.copy(config = original.config!!.copy(promptPresetId = preset.id))
        val configured = settings.copy(promptPresets = listOf(preset))
        val plan = CompressionSnapshot(chat, configured, 0, chat.messageNodes.size)
        assertTrue(plan.matches(chat, configured.copy(promptPresets = listOf(preset, PromptPreset(name = "Second"))), 0))
        val edited = preset.saveBlock(PromptBlock(content = "updated"))
        assertFalse(plan.matches(chat, configured.copy(promptPresets = listOf(edited)), 0))
        assertFalse(plan.matches(chat, settings, 0))
        assertFalse(plan.matches(original, configured, 0))
    }

    @Test
    fun `a delayed summary never reuses the previous uncompressed token count`() = runTest {
        val old = UIMessage.user("old").copy(isContextCheckpoint = true)
        val last = reply().copy(createdAt = old.createdAt, usageCheckpointId = old.id)
        val f = fixture(conversation(UIMessage.user("outside"), old, UIMessage.user("first"), reply(), UIMessage.user("last"), last))
        assertEquals(37_000, f.original.lastContextTokens())
        assertTrue(f.start {
            assertEquals(old, it.messages.first())
            assertEquals(3, it.messages.size)
            "new"
        })
        runCurrent()
        assertNull(f.session.state.value.lastContextTokens())
        assertEquals(2, f.messages.count { it.isContextCheckpoint })
        assertEquals(listOf("new", "last", "answer"), f.messages.limitContext(0).map { it.toText() })
    }

    @Test
    fun `pending tool approvals are neither submitted nor hidden`() = runTest {
        val pending = UIMessagePart.Tool("id", "write", "{}", approvalState = ToolApprovalState.Pending)
        val chat = conversation(UIMessage.user("first"), reply(), UIMessage.user("edit"), reply().copy(parts = listOf(pending)))
        val f = fixture(chat)
        assertFalse(f.start(midTurn = true) { error("must not run") })
        assertTrue(CompressionSnapshot(chat, settings, 0, 4).hasUnfinishedTools)
        assertFalse(CompressionSnapshot(chat, settings, 0, 2).hasUnfinishedTools)
        assertFalse(f.session.canStartNextTurn)
        assertEquals(chat, f.session.state.value)
    }

    @Test
    fun `stopping a ready summary leaves the reply and pending inbox untouched`() = runTest {
        val f = fixture()
        val main = Job()
        f.session.setJob(main)
        f.session.inbox.enqueue(listOf(UIMessagePart.Text("next")))
        assertTrue(f.start { "unused" })
        runCurrent()
        assertTrue(f.compression.ready)
        f.compression.cancel()
        assertFalse(f.compression.active.value)
        assertFalse(f.compression.applyReady(settings))
        assertTrue(main.isActive)
        assertFalse(f.session.inbox.state.value.paused)
        assertEquals(1, f.session.inbox.state.value.messages.size)
        assertTrue(f.store.writes.isEmpty())
        main.complete()
    }

    @Test
    fun `switching workspaces cancels a live request but renaming the chat does not`() = runTest {
        val f = fixture()
        assertTrue(f.start { awaitCancellation() })
        runCurrent()
        val background = checkNotNull(f.compression.job)
        f.session.updateMetadata(transform = { it.copy(title = "new title") }, persist = {})
        assertTrue(background.isActive)
        f.session.updateMetadata(
            transform = { it.copy(config = it.config!!.copy(workMode = true, workspaceId = Uuid.random())) },
            persist = {},
        )
        runCurrent()
        assertTrue(background.isCancelled)
        assertFalse(f.compression.active.value)
        assertTrue(f.store.writes.isEmpty())
    }

    @Test
    fun `disabling or changing K cancels work and preserves the chat`() = runTest {
        for (updated in listOf(settings.copy(enableAutoCompress = false), settings.copy(autoCompressAtK = 128))) {
            val f = fixture()
            assertTrue(f.start { awaitCancellation() })
            runCurrent()
            val background = checkNotNull(f.compression.job)
            f.current = updated
            f.compression.cancelIfChanged(updated)
            runCurrent()
            assertTrue(background.isCancelled)
            assertFalse(f.session.isInUse)
            assertTrue(f.failures.isEmpty())
            assertTrue(f.store.writes.isEmpty())
        }
    }

    @Test
    fun `deleting a chat cancels even a side request that has not started`() = runTest {
        for (entered in listOf(true, false)) {
            val f = fixture()
            assertTrue(f.start { awaitCancellation() })
            if (entered) runCurrent()
            val background = checkNotNull(f.compression.job)
            val empty = Conversation.ofId(f.original.id)
            f.session.replace(empty, existsInDatabase = false) { f.store.persisted = null }
            assertTrue(background.isCancelled)
            assertNull(f.store.persisted)
            assertFalse(f.session.existsInDatabase)
            assertEquals(empty, f.session.state.value)
            assertTrue(f.store.writes.isEmpty())
        }
    }

    @Test
    fun `a failure does not pause the inbox or retry the same reply`() = runTest {
        val f = fixture()
        assertTrue(f.start { error("offline") })
        runCurrent()
        assertEquals("offline", f.failures.single().message)
        assertTrue(f.session.canStartNextTurn)
        assertFalse(f.session.inbox.state.value.paused)
        assertFalse(f.start { error("duplicate") })
        assertTrue(f.store.writes.isEmpty())
        f.session.update { it.copy(messageNodes = it.messageNodes + UIMessage.user("more").toMessageNode() + reply().toMessageNode()) }
        assertTrue(f.start { "recovered" })
        runCurrent()
        assertEquals(1, f.store.writes.size)
    }
}
