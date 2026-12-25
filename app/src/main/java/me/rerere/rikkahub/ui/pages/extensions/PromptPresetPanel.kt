package me.rerere.rikkahub.ui.pages.extensions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.DragDropHorizontal
import me.rerere.hugeicons.stroke.Edit03
import me.rerere.hugeicons.stroke.FileDownload
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.hugeicons.stroke.View
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.export.PromptFile
import me.rerere.rikkahub.data.export.TavernPromptSerializer
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.PromptSource
import me.rerere.rikkahub.data.model.promptPresetFor
import me.rerere.rikkahub.data.model.removePromptPreset
import me.rerere.rikkahub.data.model.selectPromptPreset
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.cardGroupItemShape
import me.rerere.rikkahub.ui.components.ui.longPressReorder
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.hooks.rememberExporter
import me.rerere.rikkahub.ui.hooks.rememberImporter
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.uuid.Uuid

private data class PresetEdit(
    val title: Int,
    val preset: PromptPreset,
    val imported: PromptFile? = null,
    val rename: Boolean = false,
)

@Composable
internal fun PromptPresetPanel(
    settings: Settings,
    assistant: Assistant,
    modifier: Modifier = Modifier,
    conversation: Conversation? = null,
    draft: String = "",
    onSelectInChat: ((Uuid?) -> Unit)? = null,
    vm: PromptVM = koinViewModel(),
) {
    val preset = settings.promptPresetFor(assistant)
    var editing by remember { mutableStateOf<PresetEdit?>(null) }
    var preview by remember { mutableStateOf(false) }
    var delete by remember(preset?.id) { mutableStateOf(false) }
    val toast = LocalToaster.current
    val importError by rememberUpdatedState(stringResource(R.string.prompt_preset_import_failed))
    val importer = rememberImporter(TavernPromptSerializer) { result ->
        result.onSuccess { file -> editing = PresetEdit(R.string.prompt_preset_import, file.preset, imported = file) }
            .onFailure { toast.show(importError) }
    }
    val create = { editing = PresetEdit(R.string.prompt_preset_new, PromptPreset(name = "")) }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            PresetSelector(settings.promptPresets, preset, Modifier.weight(1f)) { id ->
                if (onSelectInChat != null) onSelectInChat(id)
                else vm.updateSettings { it.selectPromptPreset(assistant.id, id) }
            }
            IconButton(onClick = { preview = true }) {
                Icon(HugeIcons.View, contentDescription = stringResource(R.string.code_block_preview))
            }
            if (preset != null) {
                val exporter = rememberExporter(PromptFile(preset), TavernPromptSerializer)
                ItemActionMenu(
                    listOf(
                        ItemAction(stringResource(R.string.prompt_preset_new), HugeIcons.Add01, onClick = create),
                        ItemAction(stringResource(R.string.prompt_preset_import), HugeIcons.FileImport) {
                            importer.importFromFile()
                        },
                        ItemAction(stringResource(R.string.prompt_preset_duplicate), HugeIcons.Copy01) {
                            editing = PresetEdit(R.string.prompt_preset_duplicate, preset.copy(id = Uuid.random()))
                        },
                        ItemAction(stringResource(R.string.common_rename), HugeIcons.Edit03) {
                            editing = PresetEdit(R.string.common_rename, preset, rename = true)
                        },
                        ItemAction(stringResource(R.string.export_to_file), HugeIcons.FileDownload) {
                            exporter.exportToFile()
                        },
                        ItemAction(stringResource(R.string.delete), HugeIcons.Delete01, destructive = true) {
                            delete = true
                        },
                    )
                )
            }
        }
        if (preset == null) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                FilledTonalButton(onClick = create) {
                    Icon(HugeIcons.Add01, null)
                    Text(stringResource(R.string.prompt_preset_new), Modifier.padding(start = 8.dp))
                }
                TextButton(onClick = { importer.importFromFile() }) {
                    Icon(HugeIcons.FileImport, null)
                    Text(stringResource(R.string.prompt_preset_import), Modifier.padding(start = 8.dp))
                }
            }
        } else {
            key(preset.id) {
                PromptBlocks(preset) { edit -> vm.editPreset(preset.id, edit) }
            }
            RikkaConfirmDialog(
                show = delete,
                title = stringResource(R.string.confirm_delete),
                confirmText = stringResource(R.string.delete),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    delete = false
                    vm.updateSettings { it.removePromptPreset(preset.id) }
                },
                onDismiss = { delete = false },
            ) { Text(stringResource(R.string.prompt_preset_delete, preset.name)) }
        }
    }
    editing?.let { edit ->
        PresetNameDialog(edit, settings.promptPresets, onDismiss = { editing = null }) { name ->
            if (edit.rename) vm.editPreset(edit.preset.id) { it.copy(name = name) }
            else vm.addPreset(edit.preset.copy(name = name), assistant.id, onSelectInChat)
            editing = null
        }
    }
    if (preview) {
        PromptPreview(settings, assistant, conversation, draft) { preview = false }
    }
}

@Composable
private fun PresetSelector(
    presets: List<PromptPreset>,
    selected: PromptPreset?,
    modifier: Modifier,
    onSelect: (Uuid?) -> Unit,
) {
    val original = stringResource(R.string.prompt_preset_original)
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        FilledTonalButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(selected?.name ?: original, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(HugeIcons.ArrowDown01, null)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(original) },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
            )
            presets.forEach { preset ->
                DropdownMenuItem(
                    text = { Text(preset.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        onSelect(preset.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun PresetNameDialog(
    edit: PresetEdit,
    presets: List<PromptPreset>,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(edit) {
        val name = edit.preset.name
        var candidate = name
        var suffix = 2
        while (presets.any { it.id != edit.preset.id && it.name == candidate }) candidate = "$name (${suffix++})"
        mutableStateOf(candidate)
    }
    val name = text.trim()
    val exists = presets.any { it.id != edit.preset.id && it.name == name }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(edit.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.prompt_page_name)) },
                    isError = exists,
                    singleLine = true,
                )
                if (exists) Text(stringResource(R.string.workspace_page_name_duplicate), color = MaterialTheme.colorScheme.error)
                edit.imported?.let { file ->
                    Text(stringResource(R.string.prompt_preset_import_summary, file.preset.blocks.size, file.skipped))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotEmpty() && !exists) {
                Text(stringResource(if (edit.rename) R.string.common_save else R.string.prompt_preset_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PromptBlocks(preset: PromptPreset, onEdit: ((PromptPreset) -> PromptPreset) -> Unit) {
    var editing by remember { mutableStateOf<PromptBlock?>(null) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        onEdit { it.moveBlock(from.key as String, to.key as String) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.prompt_preset_shared),
                style = MaterialTheme.typography.titleSmallEmphasized,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            TextButton(onClick = { editing = PromptBlock() }) {
                Icon(HugeIcons.Add01, null, Modifier.size(18.dp))
                Text(stringResource(R.string.prompt_page_add_entry), Modifier.padding(start = 6.dp))
            }
        }
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(preset.blocks, key = { _, block -> block.id }) { index, block ->
                ReorderableItem(reorder, key = block.id) { dragging ->
                    val history = block.source == PromptSource.HISTORY
                    Surface(
                        modifier = longPressReorder(dragging).fillMaxWidth(),
                        shape = cardGroupItemShape(index, preset.blocks.size),
                        color = MaterialTheme.colorScheme.surfaceBright,
                    ) {
                        val itemModifier = if (history) Modifier else Modifier.clickable { editing = block }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = itemModifier.padding(horizontal = 16.dp, vertical = if (history) 16.dp else 4.dp),
                        ) {
                            Icon(HugeIcons.DragDropHorizontal, null, Modifier.size(20.dp))
                            Text(
                                block.displayName(),
                                modifier = Modifier.weight(1f),
                                color = if (block.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!history) {
                                Switch(checked = block.enabled, onCheckedChange = { enabled ->
                                    onEdit { latest ->
                                        val current = latest.blocks.find { it.id == block.id }
                                        if (current == null) latest else latest.saveBlock(current.copy(enabled = enabled))
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { block ->
        PromptBlockEditor(
            initial = block,
            canDelete = block.source == PromptSource.TEXT && preset.blocks.any { it.id == block.id },
            onDismiss = { editing = null },
            onSave = { updated ->
                onEdit { it.saveBlock(updated) }
                editing = null
            },
            onDelete = {
                onEdit { it.removeBlock(block.id) }
                editing = null
            },
        )
    }
}
