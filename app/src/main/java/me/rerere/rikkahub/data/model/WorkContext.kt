package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class WorkTarget(val workspaceId: Uuid, val cwd: String? = null)

@Serializable
data class ToolOrigin(
    val messageId: Uuid,
    val target: WorkTarget?,
    val workspaceUpdatedAt: Long? = null,
) {
    fun matchesWorkspace(updatedAt: Long?): Boolean = target == null || updatedAt != null

    fun resume(message: Uuid, selected: WorkTarget?): WorkTarget? =
        target?.takeIf { messageId == message && it == selected }
}

@Serializable
data class WorkDocument(
    val workspaceId: Uuid,
    val messageId: Uuid,
    val path: String,
    val part: Int = 0,
)
