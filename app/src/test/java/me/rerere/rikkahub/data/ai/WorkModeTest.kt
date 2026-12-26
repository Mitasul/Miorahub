package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.WORKSPACE_YOLO_KEY
import me.rerere.rikkahub.data.ai.tools.isWorkspaceToolAutoApproved
import me.rerere.rikkahub.data.ai.tools.isWorkspaceYoloEnabled
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.tools.resolveWorkspaceToolApproval
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.ToolOrigin
import me.rerere.rikkahub.data.model.WorkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class WorkModeTest {
    @Test fun discussionKeepsSearchButDoesNotExposeProjectOrDeviceActions() {
        val prepared = Assistant(
            workspaceId = Uuid.random(),
            enableWebSearch = true,
            mcpServers = setOf(Uuid.random()),
            enabledSkills = setOf("writer"),
            localTools = listOf(
                LocalToolOption.PhoneUse,
                LocalToolOption.PhoneFiles,
                LocalToolOption.Clipboard,
                LocalToolOption.TimeInfo,
            ),
        )
        val chat = prepared.forWorkTarget(null)
        assertTrue(chat.enableWebSearch)
        assertNull(chat.workspaceId)
        assertEquals(prepared.enabledSkills, chat.enabledSkills)
        assertEquals(prepared.mcpServers, chat.mcpServers)
        assertEquals(listOf(LocalToolOption.TimeInfo), chat.localTools)
        val target = WorkTarget(Uuid.random())
        val project = prepared.forWorkTarget(target)
        assertEquals(target.workspaceId, project.workspaceId)
        assertEquals(prepared.localTools, project.localTools)
        assertEquals(prepared.mcpServers, project.mcpServers)
    }

    @Test fun oldApprovalCannotAuthorizeAnotherFolderOrBranch() {
        val id = Uuid.random()
        val target = WorkTarget(Uuid.random(), "/workspace/one")
        val origin = ToolOrigin(id, target)
        assertNull(origin.resume(id, null))
        assertNull(origin.resume(Uuid.random(), target))
        assertNull(origin.resume(id, target.copy(cwd = "/workspace/two")))
        assertNull(origin.resume(id, target.copy(workspaceId = Uuid.random())))
        assertEquals(target, origin.resume(id, target))
        assertFalse(origin.matchesWorkspace(null))
        val bound = origin.copy(workspaceUpdatedAt = 100)
        assertTrue(bound.matchesWorkspace(100))
        assertTrue(bound.matchesWorkspace(101))
        assertFalse(bound.matchesWorkspace(null))
    }

    @Test fun enabledProvidersAllowPersonalizationWithoutPerRouteWhitelist() {
        val gateway = ProviderSetting.OpenAI(name = "OpenAI", baseUrl = "https://gateway.test/v1")
        val model = Model(modelId = "sample", displayName = "Sample", providerOverwrite = gateway)
        val provider = ProviderSetting.OpenAI(models = listOf(model))
        val settings = Settings(providers = listOf(provider))
        assertTrue(settings.allowsPersonalization(provider))
        assertTrue(settings.allowsPersonalization(requireNotNull(model.findProvider(settings.providers))))
        assertTrue(settings.allowsPersonalization(provider.copy(chatCompletionsPath = "/tenant/b")))
        assertFalse(settings.allowsPersonalization(provider.copy(enabled = false)))
        assertTrue(gateway.personalizationEndpoint() in settings.personalizationChoices())
    }

    @Test fun turningOffPersonalizationRemovesPriorToolResultsFromRequests() {
        val original = Assistant(enableMemory = true, enableRecentChatsReference = true)
        val limited = original.withPersonalization(false)
        val text = UIMessagePart.Text("ordinary reply")
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool("a", "memory_read", "{}", listOf(UIMessagePart.Text("private"))),
                UIMessagePart.Tool("b", "conversation_read", "{}", listOf(UIMessagePart.Text("history"))),
                text,
            ),
        )
        assertFalse(limited.enableMemory)
        assertFalse(limited.enableRecentChatsReference)
        assertEquals(listOf(text), listOf(message).filterPersonalTools(limited).single().parts)
        assertEquals(listOf(message), listOf(message).filterPersonalTools(original))
    }

    @Test fun yoloSwitchOverridesAllToolApprovalsAndPreservesIndividualSettingsWhenTurnedOff() {
        val defaults = emptyMap<String, Boolean>()
        assertFalse(isWorkspaceYoloEnabled(defaults))
        assertTrue(isWorkspaceToolAutoApproved("workspace_write_file", defaults))
        assertTrue(isWorkspaceToolAutoApproved("workspace_edit_file", defaults))
        assertFalse(isWorkspaceToolAutoApproved("workspace_shell", defaults))
        assertFalse(isWorkspaceToolAutoApproved("workspace_delete_file", defaults))

        val customized = mapOf("workspace_write_file" to true, "workspace_shell" to false)
        assertFalse(isWorkspaceToolAutoApproved("workspace_write_file", customized))
        assertTrue(isWorkspaceToolAutoApproved("workspace_shell", customized))

        val yoloOn = customized + (WORKSPACE_YOLO_KEY to true)
        assertTrue(isWorkspaceYoloEnabled(yoloOn))
        assertFalse(resolveWorkspaceToolApproval("workspace_write_file", yoloOn))
        assertFalse(resolveWorkspaceToolApproval("workspace_delete_file", yoloOn))
        assertFalse(resolveWorkspaceToolApproval("workspace_shell", yoloOn))

        val yoloOff = yoloOn + (WORKSPACE_YOLO_KEY to false)
        assertFalse(isWorkspaceYoloEnabled(yoloOff))
        assertTrue(resolveWorkspaceToolApproval("workspace_write_file", yoloOff))
        assertFalse(resolveWorkspaceToolApproval("workspace_shell", yoloOff))
    }
}
