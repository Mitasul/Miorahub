package me.rerere.rikkahub.ui.pages.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.rerere.ai.core.MessageRole
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.presetVariables
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptPlacement
import me.rerere.rikkahub.data.model.PromptSource
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.TextArea
import me.rerere.rikkahub.utils.insertAtCursor
import me.rerere.ui.components.RikkaConfirmDialog

@Composable
internal fun PromptBlock.displayName(): String = when (source) {
    PromptSource.TEXT -> name.ifBlank { content.trim().take(80) }.ifBlank { stringResource(R.string.prompt_page_unnamed_entry) }
    PromptSource.ASSISTANT -> stringResource(R.string.assistant_page_system_prompt)
    PromptSource.BEFORE -> stringResource(R.string.prompt_preset_before)
    PromptSource.AFTER -> stringResource(R.string.prompt_preset_after)
    PromptSource.HISTORY -> stringResource(R.string.chat_page_history)
    PromptSource.DESCRIPTION -> stringResource(R.string.prompt_preset_description)
    PromptSource.PERSONALITY -> stringResource(R.string.prompt_preset_personality)
    PromptSource.SCENARIO -> stringResource(R.string.prompt_preset_scenario)
    PromptSource.EXAMPLES -> stringResource(R.string.prompt_preset_examples)
    PromptSource.PERSONA -> stringResource(R.string.prompt_preset_persona)
}

@Composable
internal fun MessageRole.promptLabel(): String = stringResource(
    when (this) {
        MessageRole.SYSTEM -> R.string.about_page_system
        MessageRole.USER -> R.string.prompt_page_role_user
        MessageRole.ASSISTANT -> R.string.setting_page_assistant
        MessageRole.TOOL -> R.string.setting_provider_page_tool
    }
)

@Composable
internal fun PromptBlockEditor(
    initial: PromptBlock,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (PromptBlock) -> Unit,
    onDelete: () -> Unit,
) {
    var block by remember { mutableStateOf(initial) }
    val body = remember { TextFieldState(initial.content) }
    var depth by remember { mutableStateOf(initial.depth.toString()) }
    var priority by remember { mutableStateOf(initial.priority.toString()) }
    var index by remember { mutableStateOf(initial.attachIndex.toString()) }
    var delete by remember { mutableStateOf(false) }
    val text = block.source == PromptSource.TEXT
    val attach = block.placement == PromptPlacement.ATTACH
    val valid = (!text || body.text.isNotBlank()) && when (block.placement) {
        PromptPlacement.ORDERED -> true
        PromptPlacement.DEPTH -> (depth.toIntOrNull() ?: -1) >= 0 && priority.toIntOrNull() != null
        PromptPlacement.ATTACH -> (index.toIntOrNull() ?: 0) != 0
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        sheetGesturesEnabled = false,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).imePadding().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (text) stringResource(if (canDelete) R.string.prompt_page_edit_entry else R.string.prompt_page_add_entry)
                    else initial.displayName(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (canDelete) {
                    IconButton(onClick = { delete = true }) {
                        Icon(HugeIcons.Delete01, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (text) {
                    OutlinedTextField(
                        value = block.name,
                        onValueChange = { block = block.copy(name = it) },
                        label = { Text(stringResource(R.string.prompt_page_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (block.acceptsContent) {
                    TextArea(
                        state = body,
                        label = stringResource(R.string.prompt_page_injection_content),
                        placeholder = if (block.source == PromptSource.ASSISTANT) "{{original}}" else "",
                    )
                    VariableMenu(body)
                }
                CardGroup {
                    formItem {
                        ConnectedChoiceButtons(
                            options = PromptPlacement.entries,
                            selected = block.placement,
                            onSelect = { block = block.copy(placement = it) },
                        ) { placement, selected ->
                            val label = when (placement) {
                                PromptPlacement.ORDERED -> R.string.prompt_preset_ordered
                                PromptPlacement.DEPTH -> R.string.prompt_preset_depth
                                PromptPlacement.ATTACH -> R.string.prompt_preset_attach
                            }
                            ConnectedChoiceLabel(stringResource(label), selected)
                        }
                        ConnectedChoiceButtons(
                            options = listOf(MessageRole.SYSTEM, MessageRole.USER, MessageRole.ASSISTANT),
                            selected = if (attach) block.attachRole else block.role,
                            onSelect = { block = if (attach) block.copy(attachRole = it) else block.copy(role = it) },
                        ) { role, selected -> ConnectedChoiceLabel(role.promptLabel(), selected) }
                    }
                    if (block.placement == PromptPlacement.DEPTH) {
                        formItem {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PromptNumber(depth, R.string.prompt_page_inject_depth, Modifier.weight(1f), signed = false) { depth = it }
                                PromptNumber(priority, R.string.prompt_page_priority_label, Modifier.weight(1f)) { priority = it }
                            }
                        }
                    }
                    if (attach) {
                        formItem {
                            PromptNumber(index, R.string.prompt_preset_index, Modifier.fillMaxWidth()) { index = it }
                            ConnectedChoiceButtons(
                                options = listOf(true, false),
                                selected = block.attachStart,
                                onSelect = { block = block.copy(attachStart = it) },
                            ) { start, selected ->
                                ConnectedChoiceLabel(
                                    stringResource(if (start) R.string.prompt_preset_start else R.string.prompt_preset_end),
                                    selected,
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(
                    enabled = valid,
                    onClick = {
                        onSave(
                            block.copy(
                                name = block.name.trim(),
                                content = body.text.toString(),
                                depth = depth.toIntOrNull()?.coerceAtLeast(0) ?: block.depth,
                                priority = priority.toIntOrNull() ?: block.priority,
                                attachIndex = index.toIntOrNull()?.takeIf { it != 0 } ?: block.attachIndex,
                            )
                        )
                    }
                ) { Text(stringResource(R.string.common_save)) }
            }
        }
    }
    RikkaConfirmDialog(
        show = delete,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = onDelete,
        onDismiss = { delete = false },
    ) { Text(stringResource(R.string.common_delete_confirm_message, initial.displayName())) }
}

@Composable
private fun VariableMenu(body: TextFieldState) {
    var expanded by remember { mutableStateOf(false) }
    val options = remember { (DefaultPlaceholderProvider.placeholders.keys + presetVariables).distinct() }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(stringResource(R.string.assistant_page_available_variables))
            Icon(HugeIcons.ArrowDown01, null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { name ->
                val token = "{{$name}}"
                DropdownMenuItem(
                    text = { Text(token) },
                    onClick = {
                        expanded = false
                        body.insertAtCursor(token)
                    },
                )
            }
        }
    }
}

@Composable
private fun PromptNumber(
    value: String,
    label: Int,
    modifier: Modifier,
    signed: Boolean = true,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = {
            if (it.isEmpty() || (signed && it == "-") || (it.toIntOrNull() != null && (signed || !it.startsWith("-")))) {
                onChange(it)
            }
        },
        label = { Text(stringResource(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Text else KeyboardType.Number),
        singleLine = true,
        modifier = modifier,
    )
}
