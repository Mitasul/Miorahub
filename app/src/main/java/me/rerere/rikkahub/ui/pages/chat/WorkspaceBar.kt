package me.rerere.rikkahub.ui.pages.chat

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.FileExport
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.WorkDocument
import me.rerere.rikkahub.data.model.htmlOutputs
import me.rerere.rikkahub.data.model.relativeProjectFolder
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.components.ai.WorkspaceCwdPickerSheet
import me.rerere.rikkahub.ui.components.ai.WorkspaceSelectSheet
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.workspace.WorkspaceStorageArea
import java.io.File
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

private fun Conversation.latestHtml(): HtmlSource? {
    for (node in messageNodes.asReversed()) {
        val message = node.currentMessage
        if (message.role != MessageRole.ASSISTANT) continue
        val snippets = message.parts.filterIsInstance<UIMessagePart.Text>().flatMap { htmlOutputs(it.text) }
        if (snippets.isNotEmpty()) return HtmlSource(message.id, snippets)
    }
    return null
}

@Composable
internal fun WorkspaceBar(
    conversation: Conversation,
    workspace: WorkspaceEntity?,
    repository: WorkspaceRepository,
    generating: Boolean,
    scope: CoroutineScope,
    onChoose: () -> Unit,
    onSaved: suspend (WorkDocument) -> Unit,
) {
    val navigator = LocalNavController.current
    val toaster = LocalToaster.current
    val failure = stringResource(R.string.error_title_operation)
    val source by produceState<HtmlSource?>(null, if (generating) null else conversation.messageNodes) {
        value = if (generating) null else withContext(Dispatchers.Default) { conversation.latestHtml() }
    }
    val lastDoc = conversation.config?.lastDocument
    val document = remember(lastDoc, workspace?.id, conversation.messageNodes) {
        lastDoc?.takeIf { saved ->
            saved.workspaceId.toString() == workspace?.id &&
                conversation.messageNodes.any { it.currentMessage.id == saved.messageId }
        }
    }
    val cwd = remember(workspace?.id, workspace?.type, conversation.workspaceCwd) {
        workspace?.let { relativeProjectFolder(it.workspaceDir(), conversation.workspaceCwd) }
    }
    var picking by remember(source, workspace?.id) { mutableStateOf(false) }
    var saving by remember(workspace?.id) { mutableStateOf(false) }

    fun save(html: HtmlSource, part: Int) {
        if (workspace == null || saving) return
        saving = true
        picking = false
        scope.launch {
            try {
                val entry = repository.saveHtml(workspace.id, conversation.workspaceCwd, html.parts[part])
                onSaved(WorkDocument(Uuid.parse(workspace.id), html.messageId, entry.path, part))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toaster.show(e.message ?: failure, type = ToastType.Error)
            } finally {
                saving = false
            }
        }
    }

    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onChoose, modifier = Modifier.weight(1f)) {
                    val project = when {
                        workspace == null -> stringResource(R.string.workspace_select)
                        workspace.isSsh() -> "SSH · ${workspace.name}"
                        else -> workspace.name
                    }
                    val path = if (cwd.isNullOrEmpty()) project else "$project / $cwd"
                    Text(path, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(HugeIcons.ArrowDown01, null)
                }
                if (workspace != null) {
                    val yolo = workspace.isYoloEnabled()
                    val yoloEnabledToast = stringResource(R.string.workspace_yolo_enabled_toast)
                    val yoloDisabledToast = stringResource(R.string.workspace_yolo_disabled_toast)
                    val toggleYolo: () -> Unit = {
                        val next = !yolo
                        scope.launch {
                            repository.setWorkspaceYolo(workspace.id, next)
                            toaster.show(
                                if (next) yoloEnabledToast else yoloDisabledToast,
                                type = ToastType.Success,
                            )
                        }
                    }
                    if (yolo) {
                        FilledTonalIconButton(
                            onClick = toggleYolo,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        ) {
                            Icon(HugeIcons.Zap, stringResource(R.string.workspace_detail_yolo_mode))
                        }
                    } else {
                        IconButton(onClick = toggleYolo) {
                            Icon(HugeIcons.Zap, stringResource(R.string.workspace_detail_yolo_mode))
                        }
                    }
                    IconButton(onClick = { navigator.navigate(Screen.WorkspaceDetail(workspace.id, showFiles = true)) }) {
                        Icon(HugeIcons.Folder01, stringResource(R.string.workspace_detail_tab_files))
                    }
                    if (workspace.supportsTerminal()) {
                        IconButton(onClick = { navigator.navigate(Screen.WorkspaceTerminal(workspace.id)) }) {
                            Icon(HugeIcons.ComputerTerminal01, stringResource(R.string.workspace_terminal))
                        }
                    }
                    val html = source
                    if (workspace.shellStatus == WorkspaceShellStatus.FILES_MISSING.name) {
                        TextButton(onClick = { navigator.navigate(Screen.WorkspaceDetail(workspace.id, true)) }) {
                            Text(stringResource(R.string.workspace_files_needed))
                        }
                    } else if (html != null && !generating && cwd != null &&
                        (html.messageId != document?.messageId || html.parts.size > 1)
                    ) {
                        FilledTonalButton(
                            enabled = !saving,
                            onClick = { if (html.parts.size == 1) save(html, 0) else picking = true },
                        ) {
                            Text(stringResource(R.string.chat_page_save_html))
                        }
                    }
                }
            }
            if (document != null) DocumentRow(document, repository)
        }
    }

    val html = source
    if (picking && html != null) {
        AlertDialog(
            onDismissRequest = { picking = false },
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
                TextButton(onClick = { picking = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@Composable
private fun DocumentRow(document: WorkDocument, repository: WorkspaceRepository) {
    val navigator = LocalNavController.current
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val id = document.workspaceId.toString()
    val name = document.path.substringAfterLast('/')
    val area = WorkspaceStorageArea.FILES
    val failure = stringResource(R.string.error_title_operation)

    fun transfer(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toaster.show(e.message ?: failure, type = ToastType.Error)
            }
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) transfer {
            withContext(Dispatchers.IO) {
                checkNotNull(context.contentResolver.openOutputStream(uri)).use {
                    repository.exportFile(id, area, document.path, it)
                }
            }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(
            onClick = { navigator.navigate(Screen.WorkspaceFileEditor(id, area.name, document.path)) },
            modifier = Modifier.weight(1f),
        ) {
            Icon(HugeIcons.FileEdit, null)
            Text(name, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { export.launch(name) }) {
            Icon(HugeIcons.FileExport, stringResource(R.string.common_export))
        }
        IconButton(onClick = {
            transfer {
                val file = withContext(Dispatchers.IO) {
                    val shareRoot = File(context.cacheDir, "workspace-share")
                    val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1_000L
                    shareRoot.listFiles()?.forEach { old ->
                        if (old.lastModified() in 1 until cutoff) old.deleteRecursively()
                    }
                    val folder = File(shareRoot, Uuid.random().toString()).apply { mkdirs() }
                    File(folder, name).also { copy ->
                        copy.outputStream().use { repository.exportFile(id, area, document.path, it) }
                    }
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/html"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, null))
            }
        }) {
            Icon(HugeIcons.Share04, stringResource(R.string.common_share))
        }
    }
}
