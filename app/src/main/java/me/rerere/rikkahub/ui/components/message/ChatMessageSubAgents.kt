package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiBrain01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.SubAgentMonitor
import me.rerere.rikkahub.data.ai.SubTaskResults
import me.rerere.rikkahub.data.ai.formatSubTaskTitle
import me.rerere.rikkahub.data.ai.parseSubTasks
import me.rerere.rikkahub.ui.components.ui.ChainOfThoughtScope
import me.rerere.rikkahub.ui.components.ui.StepContentBlock
import me.rerere.rikkahub.ui.components.ui.stepIconTint
import me.rerere.rikkahub.ui.components.ui.stepLabelColor
import me.rerere.rikkahub.ui.components.ui.stepLabelTextStyle
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.navigateToChatPage
import me.rerere.ui.components.DotLoading
import kotlin.uuid.Uuid

private val subAgentOutputJson = Json { ignoreUnknownKeys = true }

internal val LocalSubAgentMonitor = compositionLocalOf<SubAgentMonitor?> { null }

@Composable
internal fun activeAgentLabel(tool: UIMessagePart.Tool): String {
    val live = LocalSubAgentMonitor.current?.progress?.collectAsStateWithLifecycle()?.value.orEmpty()
        .filter { it.callId == tool.toolCallId }
    return if (live.isEmpty()) stringResource(R.string.chat_page_subagents)
    else stringResource(R.string.chat_page_agent_progress, live.count { it.status == "completed" }, live.size)
}

@Composable
internal fun ChainOfThoughtScope.SubAgentStep(tool: UIMessagePart.Tool, loading: Boolean) {
    val navController = LocalNavController.current
    val tasks = remember(tool.input) {
        runCatching { parseSubTasks(tool.inputAsJson().jsonObject) }.getOrDefault(emptyList())
    }
    val results = remember(tool.output) {
        val output = (tool.output.firstOrNull() as? UIMessagePart.Text)?.text
        output?.let { runCatching { subAgentOutputJson.decodeFromString<SubTaskResults>(it).results }.getOrNull() }
    }
    val live = if (tool.isExecuted) emptyList() else {
        LocalSubAgentMonitor.current?.progress?.collectAsStateWithLifecycle()?.value.orEmpty()
            .filter { it.callId == tool.toolCallId }
    }
    val active = !tool.isExecuted && (loading || live.isNotEmpty())
    val successful = results?.count { it.status == "completed" } ?: live.count { it.status == "completed" }
    val failed = !active && (results == null || successful < tasks.size)
    var expanded by remember(tool.toolCallId) { mutableStateOf(false) }

    ControlledChainOfThoughtStep(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        icon = {
            if (active) DotLoading(size = 10.dp)
            else Icon(HugeIcons.AiBrain01, null, Modifier.size(16.dp), tint = stepIconTint(failed = failed))
        },
        label = {
            Text(
                if (tasks.isEmpty()) stringResource(R.string.chat_page_subagents)
                else stringResource(R.string.chat_page_agent_progress, successful, tasks.size),
                style = stepLabelTextStyle,
                color = stepLabelColor(failed = failed),
            )
        },
        content = {
            StepContentBlock {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tasks.forEachIndexed { index, task ->
                        val progress = live.find { it.slot == index }
                        val result = results?.getOrNull(index)
                        val status = result?.status ?: progress?.status ?: if (active) "queued" else "interrupted"
                        val displayTitle = result?.title ?: progress?.title ?: formatSubTaskTitle(index, task)
                        val childChatId = remember(result?.conversationId, progress?.conversationId) {
                            result?.conversationId?.let { runCatching { Uuid.parse(it) }.getOrNull() }
                                ?: progress?.conversationId
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .then(
                                    if (childChatId != null) {
                                        Modifier.clickable {
                                            navigateToChatPage(navController, childChatId)
                                        }
                                    } else {
                                        Modifier
                                    }
                                ),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = displayTitle,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = stringResource(agentStatusLabel(status)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    progress?.stop?.let { stop ->
                                        TextButton(onClick = stop) {
                                            Text(stringResource(R.string.asr_button_stop))
                                        }
                                    }
                                    if (childChatId != null) {
                                        Icon(
                                            imageVector = HugeIcons.ArrowRight01,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (!result?.summary.isNullOrBlank()) {
                                    Text(
                                        text = result.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

private fun agentStatusLabel(status: String) = when (status) {
    "completed" -> R.string.chat_page_agent_done
    "queued" -> R.string.chat_page_agent_queued
    "running" -> R.string.chat_page_agent_running
    "cancelled", "interrupted" -> R.string.chat_page_agent_stopped
    "timeout" -> R.string.chat_page_agent_timeout
    "step_limit" -> R.string.chat_page_agent_limit
    "approval_required" -> R.string.chat_page_agent_approval
    "model_unavailable" -> R.string.chat_page_agent_unavailable
    else -> R.string.chat_page_agent_failed
}
