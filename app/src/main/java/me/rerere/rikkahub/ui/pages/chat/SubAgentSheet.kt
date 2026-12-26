package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.SUB_AGENT_MAX_BATCH
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.SubAgentConfig
import me.rerere.rikkahub.data.model.SubAgentRole
import me.rerere.rikkahub.data.model.SubAgentScope
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalSettings

@Composable
internal fun SubAgentSheet(
    initial: SubAgentConfig,
    supportsTools: Boolean,
    onDismiss: () -> Unit,
    onSave: (SubAgentConfig) -> Unit,
) {
    val settings = LocalSettings.current
    val providers = settings.providers.filter { it.enabled }
    val assistants = settings.assistants.filter { it.name.isNotBlank() }
    var config by remember(initial) {
        mutableStateOf(
            if (initial.isEnabled) initial.copy(scope = SubAgentScope.Conversation) else initial
        )
    }
    var choosingRoles by remember { mutableStateOf(config.roles.isNotEmpty()) }
    val selector = rememberModelListState(config.modelId, providers, ModelType.CHAT)
    val model = settings.findModelById(config.modelId)
    val provider = model?.findProvider(providers)
    val invalid = config.modelId != null && (provider?.enabled != true || model?.type != ModelType.CHAT)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.chat_page_subagents), style = MaterialTheme.typography.titleLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val options = listOf(false to R.string.chat_page_agent_off, true to R.string.chat_page_agent_on)
                options.forEachIndexed { index, (enabledOption, labelRes) ->
                    val selected = config.isEnabled == enabledOption
                    SegmentedButton(
                        selected = selected,
                        onClick = {
                            config = config.copy(
                                scope = if (enabledOption) SubAgentScope.Conversation else SubAgentScope.Off
                            )
                        },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        icon = {},
                    ) {
                        Text(stringResource(labelRes))
                    }
                }
            }
            if (!supportsTools) {
                Text(stringResource(R.string.tools_warning), color = MaterialTheme.colorScheme.error)
            } else if (config.isEnabled) {
                CardGroup {
                    item(
                        onClick = selector::open,
                        supportingContent = {
                            Text(
                                when {
                                    invalid -> stringResource(R.string.chat_page_agent_unavailable)
                                    model == null -> stringResource(R.string.chat_page_agent_follow)
                                    else -> "${provider?.name} · ${model.displayName}"
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            if (config.modelId != null) {
                                TextButton(onClick = { config = config.copy(modelId = null) }) {
                                    Text(stringResource(R.string.chat_page_agent_follow))
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.chat_page_agent_model)) }

                    item(
                        trailingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (count in 1..SUB_AGENT_MAX_BATCH) {
                                    FilterChip(
                                        selected = count == config.parallelism,
                                        onClick = { config = config.copy(parallelism = count) },
                                        label = { Text(count.toString()) },
                                    )
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.chat_page_agent_parallel)) }

                    if (assistants.isNotEmpty()) {
                        item(
                            onClick = { choosingRoles = !choosingRoles },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(config.roles.size.toString())
                                    Icon(if (choosingRoles) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01, null)
                                }
                            },
                        ) { Text(stringResource(R.string.chat_page_agent_roles)) }
                    }
                }
                if (choosingRoles && assistants.isNotEmpty()) {
                    CardGroup {
                        assistants.forEach { assistant ->
                            val selected = config.roles.find { it.assistantId == assistant.id }
                            item(
                                onClick = {
                                    val roles = if (selected != null) config.roles - selected
                                    else config.roles + SubAgentRole(assistant.id)
                                    config = config.copy(roles = roles)
                                },
                                leadingContent = { Checkbox(checked = selected != null, onCheckedChange = null) },
                            ) { Text(assistant.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            if (selected != null) {
                                formItem {
                                    OutlinedTextField(
                                        value = selected.description,
                                        onValueChange = { input ->
                                            config = config.copy(roles = config.roles.map {
                                                if (it.assistantId == assistant.id) it.copy(description = input.take(240)) else it
                                            })
                                        },
                                        label = { Text(stringResource(R.string.chat_page_agent_specialty)) },
                                        modifier = Modifier.fillMaxWidth(),
                                        maxLines = 3,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
                Button(
                    onClick = {
                        onSave(
                            config.copy(
                                roles = config.roles.filter { role -> assistants.any { it.id == role.assistantId } }
                            )
                        )
                    },
                    enabled = !config.isEnabled || (supportsTools && !invalid),
                ) { Text(stringResource(R.string.common_save)) }
            }
        }
    }
    ModelListSheet(selector) { config = config.copy(modelId = it.id) }
}
