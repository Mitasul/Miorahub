package me.rerere.rikkahub.ui.pages.backup.tabs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.toast.ToastType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.FileExport
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.WebDavConfig
import me.rerere.rikkahub.data.sync.importer.DeepSeekImportResult
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.backup.BackupVM
import me.rerere.rikkahub.ui.pages.backup.components.BackupActionIcon
import me.rerere.rikkahub.ui.pages.backup.components.backupContentItem
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun ImportExportTab(
    vm: BackupVM,
    onShowRestartDialog: () -> Unit
) {
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val selectedBackupItems by vm.localBackupItems.collectAsStateWithLifecycle()
    var isExporting by remember { mutableStateOf(false) }
    var isRestoring by remember { mutableStateOf(false) }
    var showImportConfirmDialog by remember { mutableStateOf(false) }
    var deepSeekImportResult by remember { mutableStateOf<DeepSeekImportResult?>(null) }

    var importType by rememberSaveable { mutableStateOf("local") }
    var hasRecovery by remember { mutableStateOf(false) }
    var missing by remember { mutableStateOf(emptyList<String>()) }
    var showMissing by remember { mutableStateOf(false) }
    LaunchedEffect(vm, isRestoring) {
        if (!isRestoring) {
            hasRecovery = vm.hasRecovery()
            missing = vm.missingAfterImport()
        }
    }

    // 创建文件保存的launcher
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let { targetUri ->
            scope.launch {
                isExporting = true
                try {
                    runCatching {
                        val exportFile = vm.exportToFile()
                        try {
                            withContext(Dispatchers.IO) {
                                checkNotNull(context.contentResolver.openOutputStream(targetUri)).use { out ->
                                    FileInputStream(exportFile).use { it.copyTo(out) }
                                }
                            }
                        } finally {
                            exportFile.delete()
                        }

                        toaster.show(
                            context.getString(R.string.backup_page_backup_success),
                            type = ToastType.Success
                        )
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        e.printStackTrace()
                        toaster.show(
                            context.getString(R.string.backup_page_restore_failed, e.message ?: ""),
                            type = ToastType.Error
                        )
                    }
                } finally {
                    isExporting = false
                }
            }
        }
    }

    // 创建文件选择的launcher
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { sourceUri ->
            scope.launch {
                isRestoring = true
                try {
                    runCatching {
                        when (importType) {
                            "local", "rikkahub" -> withContext(Dispatchers.IO) {
                                val tempFile = File.createTempFile("local-import-", ".zip", context.cacheDir)
                                try {
                                    checkNotNull(context.contentResolver.openInputStream(sourceUri)).use { input ->
                                        tempFile.outputStream().use { input.copyTo(it) }
                                    }
                                    vm.restoreFromLocalFile(tempFile, fromRikkaHub = importType == "rikkahub")
                                } finally {
                                    tempFile.delete()
                                }
                            }

                            "chatbox" -> withContext(Dispatchers.IO) {
                                // Chatbox Backup v2：处理 ZIP 文件
                                val tempFile = File.createTempFile("temp_chatbox_", ".zip", context.cacheDir)
                                try {
                                    context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                                        FileOutputStream(tempFile).use { outputStream ->
                                            inputStream.copyTo(outputStream)
                                        }
                                    }
                                    vm.restoreFromChatBox(tempFile)
                                } finally {
                                    tempFile.delete()
                                }
                            }

                            "deepseek" -> {
                                deepSeekImportResult = vm.restoreFromDeepSeek(sourceUri)
                            }

                            "cherry" -> withContext(Dispatchers.IO) {
                                // Cherry Studio导入：处理zip文件
                                val tempFile = File.createTempFile("temp_cherry_", ".zip", context.cacheDir)
                                try {
                                    context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                                        FileOutputStream(tempFile).use { outputStream ->
                                            inputStream.copyTo(outputStream)
                                        }
                                    }
                                    vm.restoreFromCherryStudio(tempFile)
                                } finally {
                                    tempFile.delete()
                                }
                            }
                        }

                        if (importType != "deepseek") {
                            toaster.show(
                                context.getString(
                                    if (importType == "rikkahub" || importType == "local") R.string.backup_page_import_pending
                                    else R.string.backup_page_restore_success
                                ),
                                type = ToastType.Success
                            )
                            onShowRestartDialog()
                        }
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        e.printStackTrace()
                        toaster.show(
                            context.getString(R.string.backup_page_restore_failed, e.message ?: ""),
                            type = ToastType.Error
                        )
                    }
                } finally {
                    isRestoring = false
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CardGroup(
            title = { Text(stringResource(R.string.backup_page_local_backup_export)) },
        ) {
            backupContentItem(
                options = WebDavConfig.BackupItem.entries,
                selected = selectedBackupItems,
                onChange = { vm.updateLocalBackupItems(it) },
            ) { item ->
                when (item) {
                    WebDavConfig.BackupItem.DATABASE -> stringResource(R.string.backup_page_chat_records)
                    WebDavConfig.BackupItem.FILES -> stringResource(R.string.backup_page_local_files)
                }
            }
            item(
                onClick = if (!isExporting) {
                    {
                        val timestamp = LocalDateTime.now()
                            .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                        createDocumentLauncher.launch("miorahub_backup_$timestamp.zip")
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_local_backup_export)) },
                supportingContent = {
                    Text(
                        if (isExporting) {
                            stringResource(R.string.backup_page_exporting)
                        } else {
                            stringResource(R.string.backup_page_export_desc)
                        }
                    )
                },
                leadingContent = { BackupActionIcon(HugeIcons.FileExport, loading = isExporting) },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "local"
                        showImportConfirmDialog = true
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_local_backup_import)) },
                supportingContent = {
                    Text(
                        if (isRestoring && importType == "local") {
                            stringResource(R.string.backup_page_importing)
                        } else {
                            stringResource(R.string.backup_page_import_desc)
                        }
                    )
                },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "local")
                },
            )
            if (hasRecovery) {
                item(
                    onClick = if (isRestoring) null else {
                        {
                            importType = "recovery"
                            showImportConfirmDialog = true
                        }
                    },
                    headlineContent = { Text(stringResource(R.string.backup_page_rollback)) },
                    leadingContent = {
                        BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "recovery")
                    },
                )
            }
            if (missing.isNotEmpty()) {
                item(
                    onClick = { showMissing = true },
                    headlineContent = { Text(stringResource(R.string.backup_page_missing_items, missing.size)) },
                )
            }
        }

        CardGroup(
            title = { Text(stringResource(R.string.backup_page_import_from_other_app)) },
        ) {
            item(
                onClick = if (isRestoring) null else {
                    {
                        importType = "rikkahub"
                        showImportConfirmDialog = true
                    }
                },
                headlineContent = { Text(stringResource(R.string.backup_page_import_rikka)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "rikkahub")
                },
            )
            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "deepseek"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_deepseek)) },
                supportingContent = {
                    Text(stringResource(R.string.backup_page_import_deepseek_desc))
                },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "deepseek")
                },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "chatbox"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_chatbox)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_chatbox_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "chatbox")
                },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "cherry"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_cherry_studio)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_cherry_studio_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "cherry")
                },
            )
        }
    }

    deepSeekImportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { deepSeekImportResult = null },
            title = { Text(stringResource(R.string.backup_page_import_deepseek_complete)) },
            text = {
                Text(
                    stringResource(
                        R.string.backup_page_import_deepseek_summary,
                        result.importedConversations,
                        result.skippedExistingConversations,
                        result.skippedEmptyConversations,
                        result.missingAttachments,
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { deepSeekImportResult = null }) {
                    Text(stringResource(R.string.confirm))
                }
            },
        )
    }

    if (showMissing) {
        AlertDialog(
            onDismissRequest = { showMissing = false },
            title = { Text(stringResource(R.string.backup_page_missing_items, missing.size)) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(missing.size) { Text(missing[it]) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMissing = false }) { Text(stringResource(R.string.confirm)) }
            },
        )
    }

    if (showImportConfirmDialog) {
        val recovery = importType == "recovery"
        val title = when (importType) {
            "rikkahub" -> R.string.backup_page_import_rikka
            "recovery" -> R.string.backup_page_rollback
            else -> R.string.backup_page_local_backup_import
        }
        AlertDialog(
            onDismissRequest = { showImportConfirmDialog = false },
            title = { Text(stringResource(title)) },
            text = {
                Text(stringResource(if (recovery) R.string.backup_page_rollback_confirm else R.string.backup_page_import_keep_copy))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showImportConfirmDialog = false
                        if (recovery) {
                            isRestoring = true
                            scope.launch {
                                try {
                                    vm.restoreRecovery()
                                    onShowRestartDialog()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    toaster.show(
                                        context.getString(R.string.backup_page_restore_failed, e.message.orEmpty()),
                                        type = ToastType.Error,
                                    )
                                } finally {
                                    isRestoring = false
                                }
                            }
                        } else {
                            openDocumentLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                        }
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfirmDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
