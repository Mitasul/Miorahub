package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Conversation

/** 是否将某段对话排除在记忆与跨会话引用之外，仅由用户手动开关（excludeFromMemory）决定，不对任何内容做本地拦截。 */
internal fun Settings.excludesFromMemory(conversation: Conversation): Boolean =
    conversation.config?.excludeFromMemory == true

internal val UIMessage.isUserStatement: Boolean
    get() = role == MessageRole.USER && !isContextCheckpoint && !isSynthetic && !isNoticeOnly
