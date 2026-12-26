package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
enum class SubAgentScope {
    Off,
    // 兼容旧配置反序列化，Once 与 Conversation 均视为开启
    Once,
    Conversation;

    val isEnabled: Boolean
        get() = this != Off
}

@Serializable
data class SubAgentRole(val assistantId: Uuid, val description: String = "")

@Serializable
data class SubAgentConfig(
    val scope: SubAgentScope = SubAgentScope.Off,
    val modelId: Uuid? = null,
    val parallelism: Int = 2,
    val roles: List<SubAgentRole> = emptyList(),
) {
    val isEnabled: Boolean
        get() = scope.isEnabled

    fun disabled() = if (!isEnabled) this else copy(scope = SubAgentScope.Off)
}

/**
 * 当前会话激活的子 Agent 配置：仅顶层任务模式会话可派发子 Agent，子 Agent 自身的子对话不递归套娃。
 */
internal fun Conversation.activeSubAgents(target: WorkTarget? = workTarget): SubAgentConfig? {
    val current = config ?: return null
    if (target == null || target != workTarget || current.parentConversationId != null) return null
    return current.subAgents.takeIf { it.isEnabled }
}
