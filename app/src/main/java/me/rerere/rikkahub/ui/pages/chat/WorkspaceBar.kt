package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiBrain01
import me.rerere.hugeicons.stroke.ArrowDataTransferVertical
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.SubAgentConfig
import me.rerere.rikkahub.data.model.SubAgentScope
import me.rerere.rikkahub.data.model.WorkDocument
import me.rerere.rikkahub.data.model.htmlOutputs
import me.rerere.rikkahub.data.model.relativeProjectFolder
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.components.ai.WorkspaceCwdPickerSheet
import me.rerere.rikkahub.ui.components.ai.WorkspaceSelectSheet
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.components.ToggleSurface
import me.rerere.ui.toast.ToastType
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.workspace.WorkspaceStorageArea
import kotlin.uuid.Uuid

@Composable
internal fun ChatModeSwitch(working: Boolean, onSwitch: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.widthIn(max = 216.dp)) {
        listOf(R.string.chat_page_chat_mode, R.string.chat_page_work_mode).forEachIndexed { index, label ->
            val selected = working == (index == 1)
            SegmentedButton(
                selected = selected,
                onClick = { if (!selected) onSwitch(index == 1) },
                shape = SegmentedButtonDefaults.itemShape(index, 2),
                icon = {},
            ) {
                Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ProjectPicker(
    project: WorkspaceEntity?,
    cwd: String?,
    onSelectCwd: (String?) -> Unit,
    workspaces: List<WorkspaceEntity>,
    repository: WorkspaceRepository,
    onSelect: suspend (Uuid) -> Unit,
    onDismiss: () -> Unit,
) {
    val navigator = LocalNavController.current
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val defaultName = stringResource(R.string.chat_page_local_project)
    val failure = stringResource(R.string.error_title_operation)
    var busy by remember { mutableStateOf(false) }

    fun select(id: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val selected = id ?: repository.createLocalProject(defaultName).id
                onSelect(Uuid.parse(selected))
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toaster.show(e.message ?: failure, type = ToastType.Error)
            } finally {
                busy = false
            }
        }
    }

    var choosingFolder by remember(project?.id) { mutableStateOf(false) }
    if (choosingFolder && project != null) {
        WorkspaceCwdPickerSheet(
            workspaceId = project.id,
            workspaceDir = project.workspaceDir(),
            currentCwd = cwd,
            onSelectCwd = onSelectCwd,
            onDismiss = onDismiss,
        )
        return
    }

    WorkspaceSelectSheet(
        project = project,
        workspaces = workspaces,
        onSelect = ::select,
        onPickDirectory = { if (!busy) choosingFolder = true },
        onCreateLocal = { select(null) },
        onCreateSsh = {
            onDismiss()
            navigator.navigate(Screen.WorkspaceSshEditor())
        },
        onManage = {
            onDismiss()
            navigator.navigate(Screen.Workspaces)
        },
        onDismiss = { if (!busy) onDismiss() },
    )
}

private data class HtmlSource(val messageId: Uuid, val parts: List<String>)

private fun List<MessageNode>.latestHtml(): HtmlSource? {
    for (node in asReversed()) {
        val message = node.currentMessage
        if (message.role != MessageRole.ASSISTANT) continue
        val snippets = message.parts.filterIsInstance<UIMessagePart.Text>().flatMap { htmlOutputs(it.text) }
        if (snippets.isNotEmpty()) return HtmlSource(message.id, snippets)
    }
    return null
}

/**
 * 内嵌于 ChatInput 底栏的紧凑工作区胶囊按钮，替代原先外挂在输入框上方的厚重横栏。
 * 流式生成期间只传入空 settledNodes 与稳定字段，避免任务模式下每收到一个 token 都重组整个输入框底栏。
 */
@Composable
internal fun WorkspaceInlineChip(
    settledNodes: List<MessageNode>,
    lastDocument: WorkDocument?,
    workspaceCwd: String?,
    workspace: WorkspaceEntity?,
    repository: WorkspaceRepository,
    generating: Boolean,
    subAgents: SubAgentConfig,
    supportsTools: Boolean,
    canSetSubAgents: Boolean,
    onSetSubAgents: suspend (SubAgentConfig) -> Unit,
    scope: CoroutineScope,
    onChoose: () -> Unit,
    onSaved: suspend (WorkDocument) -> Unit,
) {
    val navigator = LocalNavController.current
    val toaster = LocalToaster.current
    val failure = stringResource(R.string.error_title_operation)
    val source by produceState<HtmlSource?>(null, generating, settledNodes) {
        value = if (generating) null else withContext(Dispatchers.Default) { settledNodes.latestHtml() }
    }
    val document = remember(lastDocument, workspace?.id, generating, settledNodes) {
        lastDocument?.takeIf { saved ->
            saved.workspaceId.toString() == workspace?.id &&
                (generating || settledNodes.any { it.currentMessage.id == saved.messageId })
        }
    }
    val cwd = remember(workspace?.id, workspace?.type, workspaceCwd) {
        workspace?.let { relativeProjectFolder(it.workspaceDir(), workspaceCwd) }
    }
    var menuExpanded by remember { mutableStateOf(false) }
    var showAgents by remember(workspace?.id, canSetSubAgents) { mutableStateOf(false) }
    var pickingHtml by remember(source, workspace?.id) { mutableStateOf(false) }
    var saving by remember(workspace?.id) { mutableStateOf(false) }

    fun save(html: HtmlSource, part: Int) {
        if (workspace == null || saving) return
        saving = true
        pickingHtml = false
        scope.launch {
            try {
                val entry = repository.saveHtml(workspace.id, workspaceCwd, html.parts[part])
                onSaved(WorkDocument(Uuid.parse(workspace.id), html.messageId, entry.path, part))
                navigator.navigate(Screen.WorkspaceFileEditor(workspace.id, WorkspaceStorageArea.FILES.name, entry.path))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toaster.show(e.message ?: failure, type = ToastType.Error)
            } finally {
                saving = false
            }
        }
    }

    val yolo = workspace?.isYoloEnabled() == true
    val currentLabel = when {
        workspace == null -> stringResource(R.string.workspace_select)
        !cwd.isNullOrEmpty() -> "${workspace.name}/$cwd"
        else -> workspace.name
    }

    Box {
        ToggleSurface(
            checked = yolo,
            onClick = {
                if (workspace == null) {
                    onChoose()
                } else {
                    menuExpanded = true
                }
            },
        ) {
            Box(
                modifier = Modifier
                    .padding(vertical = 8.dp, horizontal = 8.dp)
                    .size(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when {
                        workspace?.isSsh() == true -> HugeIcons.CloudServer
                        yolo -> HugeIcons.Zap
                        else -> HugeIcons.Folder01
                    },
                    contentDescription = currentLabel,
                )
            }
        }

        if (workspace != null) {
            val html = source
            val canSaveHtml = workspace.shellStatus != WorkspaceShellStatus.FILES_MISSING.name &&
                html != null && !generating && cwd != null &&
                (html.messageId != document?.messageId || html.parts.size > 1)
            val hasHtmlGroup = canSaveHtml || document != null
            val groupCount = if (hasHtmlGroup) 2 else 1

            val showTerminal = workspace.supportsTerminal()
            val primaryCount = if (showTerminal) 5 else 4
            val yoloEnabledToast = stringResource(R.string.workspace_yolo_enabled_toast)
            val yoloDisabledToast = stringResource(R.string.workspace_yolo_disabled_toast)

            DropdownMenuPopup(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = groupCount)) {
                    var idx = 0
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "${stringResource(R.string.workspace_select)} ($currentLabel)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = { Icon(HugeIcons.ArrowDataTransferVertical, null) },
                        shape = MenuDefaults.itemShape(index = idx++, count = primaryCount).shape,
                        onClick = {
                            menuExpanded = false
                            onChoose()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.workspace_detail_tab_files)) },
                        leadingIcon = { Icon(HugeIcons.FolderOpen, null) },
                        shape = MenuDefaults.itemShape(index = idx++, count = primaryCount).shape,
                        onClick = {
                            menuExpanded = false
                            navigator.navigate(Screen.WorkspaceDetail(workspace.id, showFiles = true))
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            val label = stringResource(R.string.chat_page_subagents)
                            val stateText = stringResource(
                                if (subAgents.isEnabled) R.string.chat_page_agent_on else R.string.chat_page_agent_off
                            )
                            Text("$label ($stateText)")
                        },
                        enabled = canSetSubAgents,
                        leadingIcon = { Icon(HugeIcons.AiBrain01, null) },
                        shape = MenuDefaults.itemShape(index = idx++, count = primaryCount).shape,
                        onClick = {
                            menuExpanded = false
                            showAgents = true
                        },
                    )
                    if (showTerminal) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.workspace_terminal)) },
                            leadingIcon = { Icon(HugeIcons.ComputerTerminal01, null) },
                            shape = MenuDefaults.itemShape(index = idx++, count = primaryCount).shape,
                            onClick = {
                                menuExpanded = false
                                navigator.navigate(Screen.WorkspaceTerminal(workspace.id))
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                "${stringResource(R.string.workspace_detail_yolo_mode)} (${
                                    if (yolo) "ON" else "OFF"
                                })"
                            )
                        },
                        leadingIcon = { Icon(HugeIcons.Zap, null) },
                        shape = MenuDefaults.itemShape(index = idx, count = primaryCount).shape,
                        onClick = {
                            menuExpanded = false
                            val next = !yolo
                            scope.launch {
                                repository.setWorkspaceYolo(workspace.id, next)
                                toaster.show(
                                    if (next) yoloEnabledToast else yoloDisabledToast,
                                    type = ToastType.Success,
                                )
                            }
                        },
                    )
                }

                if (hasHtmlGroup) {
                    Spacer(Modifier.height(MenuDefaults.GroupSpacing))
                    val htmlCount = listOf(canSaveHtml, document != null).count { it }
                    var hIdx = 0
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 1, count = groupCount)) {
                        if (canSaveHtml) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_page_save_html)) },
                                leadingIcon = { Icon(HugeIcons.FileEdit, null) },
                                enabled = !saving,
                                shape = MenuDefaults.itemShape(index = hIdx++, count = htmlCount).shape,
                                onClick = {
                                    menuExpanded = false
                                    if (html.parts.size == 1) save(html, 0) else pickingHtml = true
                                },
                            )
                        }
                        if (document != null) {
                            val docName = document.path.substringAfterLast('/')
                            DropdownMenuItem(
                                text = { Text(docName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(HugeIcons.FileEdit, null) },
                                shape = MenuDefaults.itemShape(index = hIdx, count = htmlCount).shape,
                                onClick = {
                                    menuExpanded = false
                                    navigator.navigate(
                                        Screen.WorkspaceFileEditor(
                                            document.workspaceId.toString(),
                                            WorkspaceStorageArea.FILES.name,
                                            document.path,
                                        )
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAgents) {
        SubAgentSheet(subAgents, supportsTools, onDismiss = { showAgents = false }) { config ->
            scope.launch {
                onSetSubAgents(config)
                showAgents = false
            }
        }
    }
    val html = source
    if (pickingHtml && html != null) {
        AlertDialog(
            onDismissRequest = { pickingHtml = false },
            title = { Text(stringResource(R.string.chat_page_save_html)) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(html.parts.size) { index ->
                        TextButton(
                            enabled = document?.messageId != html.messageId || document.part != index,
                            onClick = { save(html, index) },
                        ) {
                            Text(
                                text = "${index + 1}. ${html.parts[index].trimStart().take(140)}",
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingHtml = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}
