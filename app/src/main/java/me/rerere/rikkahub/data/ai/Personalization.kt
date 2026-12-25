package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryFile
import kotlin.uuid.Uuid

internal fun ProviderSetting.personalizationEndpoint(): String? = MemoryPolicy.endpoint(
    when (this) {
        is ProviderSetting.OpenAI -> baseUrl + if (useResponseApi) responsesPath else chatCompletionsPath
        is ProviderSetting.Claude -> "$baseUrl/messages"
        is ProviderSetting.Google -> when {
            !vertexAI -> baseUrl
            useServiceAccount -> "https://aiplatform.googleapis.com/v1/projects/$projectId/locations/$location"
            else -> "https://aiplatform.googleapis.com/v1"
        }
        is ProviderSetting.ChatGPT -> "https://chatgpt.com/backend-api/codex/responses"
        is ProviderSetting.Grok -> "https://api.x.ai/v1/responses"
    }
)

/** 用户自己配置并启用的渠道直接可用，不再强制要求按每个 URL 逐一授权白名单。 */
internal fun Settings.allowsPersonalization(provider: ProviderSetting): Boolean = provider.enabled

internal fun Settings.allowsBackgroundHistory(conversation: Conversation): Boolean {
    val provider = findModelById(fastModelId)?.findProvider(providers) ?: return false
    return allowsPersonalization(provider)
}

internal fun Settings.personalizationChoices(): List<String> = providers
    .filter { it.enabled }
    .flatMap { provider -> listOf(provider) + provider.models.mapNotNull { it.providerOverwrite } }
    .mapNotNull { it.personalizationEndpoint() }
    .distinct()

internal fun Settings.organizerEndpoint(assistant: Assistant): String? =
    consolidationModel(null, assistant)?.first?.findProvider(providers)?.personalizationEndpoint()

internal fun Settings.defaultMemoryEndpoints(assistant: Assistant): Set<String> = setOfNotNull(
    findModelById(assistant.chatModelId ?: chatModelId)?.findProvider(providers)?.personalizationEndpoint(),
    organizerEndpoint(assistant),
)

internal fun Settings.setPersonalization(
    assistantId: Uuid,
    enabled: Boolean,
    approved: Set<String> = emptySet(),
): Settings {
    val target = assistants.find { it.id == assistantId } ?: return this
    val grants = if (enabled) approved.intersect(defaultMemoryEndpoints(target)) else emptySet()
    return copy(
        assistants = assistants.map { assistant ->
            if (assistant.id != assistantId) assistant else assistant.copy(
                enableMemory = enabled,
                autoConsolidateMemory = enabled,
                enableRecentChatsReference = enabled,
            )
        },
        personalizationEndpoints = personalizationEndpoints + grants,
    )
}

internal fun Assistant.withPersonalization(allowed: Boolean): Assistant =
    if (allowed) this else copy(enableMemory = false, enableRecentChatsReference = false)

internal fun List<UIMessage>.filterPersonalTools(assistant: Assistant): List<UIMessage> {
    if (assistant.enableMemory && assistant.enableRecentChatsReference) return this
    return mapNotNull { message ->
        val parts = message.parts.filterNot { part ->
            part is UIMessagePart.Tool && (
                (!assistant.enableMemory && part.toolName.startsWith("memory_")) ||
                    (!assistant.enableRecentChatsReference && part.toolName in historyTools)
                )
        }
        when {
            parts.size == message.parts.size -> message
            parts.isEmpty() -> null
            else -> message.copy(parts = parts)
        }
    }
}

private val historyTools = setOf("recent_chats", "conversation_read", "conversation_search")

internal fun List<MemoryFile>.relevantTo(conversation: Conversation, project: String?): List<MemoryFile> {
    val input = conversation.currentMessages.lastOrNull { it.role == MessageRole.USER }
    val query = input?.parts?.filterIsInstance<UIMessagePart.Text>()?.joinToString(" ") { it.text }.orEmpty().take(4096)
    val context = listOfNotNull(project, query).joinToString(" ")
    return filter { file ->
        file.path == MemoryFile.PREFERENCES_PATH || file.path == MemoryFile.PROFILE_PATH ||
            MemoryPolicy.matches(context, file.aliases + file.name + file.title, file.description)
    }
}
