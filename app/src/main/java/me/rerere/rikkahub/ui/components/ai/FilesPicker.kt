package me.rerere.rikkahub.ui.components.ai

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowTurnBackward
import me.rerere.hugeicons.stroke.Camera01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Files02
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.MusicNote03
import me.rerere.hugeicons.stroke.Package
import me.rerere.hugeicons.stroke.Package01
import me.rerere.hugeicons.stroke.PaintBoard
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.hugeicons.stroke.Tap01
import me.rerere.hugeicons.stroke.Video01
import me.rerere.hugeicons.stroke.Voice
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.tools.local.PhoneFilesEngine
import me.rerere.rikkahub.data.ai.tools.local.PhoneTrashEntry
import me.rerere.rikkahub.data.ai.tools.local.formatPhoneFileSize
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.lastContextTokens
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.phoneuse.isFloatingChatWindowOn
import me.rerere.rikkahub.phoneuse.isPhoneUseCheckedInSystem
import me.rerere.rikkahub.ui.components.ui.ExtensionSelector
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.utils.formatNumber
import me.rerere.rikkahub.utils.hasAllFilesAccessPermission
import me.rerere.rikkahub.utils.isPhoneFilesSupported
import me.rerere.rikkahub.utils.openAccessibilitySettings
import me.rerere.rikkahub.utils.openAllFilesAccessSettings
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.uuid.Uuid

// 顺序决定切换方向：往后是进入下一级，往前是返回
private enum class FilesPickerPage {
    MAIN,
    MCP,
    PHONE_TRASH,
    EXTENSIONS,
    SEARCH,
    SEARCH_PROVIDER,
}

private val FilesPickerPage.parent: FilesPickerPage
    get() = when (this) {
        FilesPickerPage.SEARCH_PROVIDER -> FilesPickerPage.SEARCH
        else -> FilesPickerPage.MAIN
    }

@Composable
internal fun FilesPicker(
    conversation: Conversation,
    // 会话视角下的助手和模型：会话开始后以会话上固定的配置为准
    assistant: Assistant,
    chatModel: Model?,
    state: ChatInputState,
    mcpManager: McpManager,
    onCompressContext: (additionalPrompt: String, keepRecentMessages: Int) -> Unit,
    onStopCompression: (() -> Unit)?,
    onUpdateAutoCompress: (Boolean, Int) -> Unit,
    onUpdateAssistant: (Assistant) -> Unit,
    onSelectPromptPreset: (Uuid?) -> Unit,
    onUpdateSearchMode: (SearchMode) -> Unit,
    onUpdateSearchService: (Int) -> Unit,
    showCompressDialog: Boolean,
    onShowCompressDialogChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onTakePic: () -> Unit,
    onPickImage: () -> Unit,
    onPickVideo: () -> Unit,
    onPickAudio: () -> Unit,
    onPickFile: () -> Unit,
    onSketch: () -> Unit,
    onStartVoiceMode: (() -> Unit)? = null,
) {
    val settings = LocalSettings.current
    val provider = chatModel?.findProvider(providers = settings.providers)

    var page by remember { mutableStateOf(FilesPickerPage.MAIN) }
    // 在子页面时，返回键回到上一级而不是关闭 sheet
    BackHandler(enabled = page != FilesPickerPage.MAIN) {
        page = page.parent
    }
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (targetState > initialState) {
                slideInHorizontally { it } + fadeIn() togetherWith
                    slideOutHorizontally { -it } + fadeOut()
            } else {
                slideInHorizontally { -it } + fadeIn() togetherWith
                    slideOutHorizontally { it } + fadeOut()
            }
        },
        label = "FilesPickerPage"
    ) { currentPage ->
        when (currentPage) {
            FilesPickerPage.MCP -> McpPickerPage(
                assistant = assistant,
                servers = settings.mcpServers,
                mcpManager = mcpManager,
                onUpdateAssistant = onUpdateAssistant,
                onBack = { page = FilesPickerPage.MAIN },
            )

            FilesPickerPage.PHONE_TRASH -> PhoneTrashPickerPage(
                onBack = { page = FilesPickerPage.MAIN },
            )

            FilesPickerPage.EXTENSIONS -> ExtensionPickerPage(
                assistant = assistant,
                conversation = conversation,
                draft = state.textContent.text.toString(),
                onSelectPromptPreset = onSelectPromptPreset,
                settings = settings,
                onUpdateAssistant = onUpdateAssistant,
                onBack = { page = FilesPickerPage.MAIN },
                onDismissAll = onDismiss,
            )

            FilesPickerPage.SEARCH -> SearchPickerPage(
                enableSearch = assistant.enableWebSearch,
                settings = settings,
                model = chatModel,
                onUpdateSearchMode = onUpdateSearchMode,
                onSelectProvider = { page = FilesPickerPage.SEARCH_PROVIDER },
                onBack = { page = FilesPickerPage.MAIN },
                onDismissAll = onDismiss,
            )

            FilesPickerPage.SEARCH_PROVIDER -> SearchProviderPicker(
                settings = settings,
                onUpdateSearchService = { index ->
                    onUpdateSearchService(index)
                    page = FilesPickerPage.SEARCH
                },
                onBack = { page = FilesPickerPage.SEARCH },
            )

            // 矮屏上放不下时可以滚动，避免底部的压缩对话等入口被挤出屏幕
            FilesPickerPage.MAIN -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                AttachmentGrid(
                    actions = buildList {
                        add(AttachmentAction(HugeIcons.Camera01, R.string.take_picture, onTakePic))
                        add(AttachmentAction(HugeIcons.Image02, R.string.photo, onPickImage))
                        add(AttachmentAction(HugeIcons.PaintBoard, R.string.sketch, onSketch))
                        if (provider != null && provider is ProviderSetting.Google) {
                            add(AttachmentAction(HugeIcons.Video01, R.string.video, onPickVideo))
                            add(AttachmentAction(HugeIcons.MusicNote03, R.string.audio, onPickAudio))
                        }
                        add(AttachmentAction(HugeIcons.Files02, R.string.upload_file, onPickFile))
                        onStartVoiceMode?.let { start ->
                            add(AttachmentAction(HugeIcons.Voice, R.string.chat_page_voice_title, start))
                        }
                    }
                )

                // 分段列表：各项按显示条件依次占位，首尾项才有大圆角
                val showMcp = conversation.config?.workMode == true && settings.mcpServers.isNotEmpty()
                val showPhoneFiles = conversation.config?.workMode == true && isPhoneFilesSupported
                val showPhoneUse = conversation.config?.workMode == true && PhoneUseManager.isSupported
                // 限制了上下文消息数就是滚动上下文，旧消息会自动移出，不需要压缩
                val showCompress = assistant.contextMessageLimit <= 0
                val itemCount = 2 + listOf(showMcp, showPhoneFiles, showPhoneUse, showCompress).count { it }
                var itemIndex = 0
                Column(
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    SearchPickerListItem(
                        enableSearch = assistant.enableWebSearch,
                        settings = settings,
                        model = chatModel,
                        shapes = ListItemDefaults.segmentedShapes(index = itemIndex++, count = itemCount),
                        onClick = { page = FilesPickerPage.SEARCH },
                    )

                    if (showMcp) {
                        McpPickerListItem(
                            assistant = assistant,
                            servers = settings.mcpServers,
                            mcpManager = mcpManager,
                            shapes = ListItemDefaults.segmentedShapes(index = itemIndex++, count = itemCount),
                            onClick = { page = FilesPickerPage.MCP },
                        )
                    }

                    if (showPhoneFiles) {
                        PhoneFilesPickerListItem(
                            assistant = assistant,
                            shapes = ListItemDefaults.segmentedShapes(index = itemIndex++, count = itemCount),
                            onUpdateAssistant = onUpdateAssistant,
                            onOpenTrash = { page = FilesPickerPage.PHONE_TRASH },
                        )
                    }

                    if (showPhoneUse) {
                        PhoneUsePickerListItem(
                            assistant = assistant,
                            settings = settings,
                            shapes = ListItemDefaults.segmentedShapes(index = itemIndex++, count = itemCount),
                            onUpdateAssistant = onUpdateAssistant,
                            onDismiss = onDismiss,
                        )
                    }

                    val activeCount =
                        assistant.quickMessageIds.size +
                            (if (assistant.promptPresetId == null) 0 else 1) +
                            assistant.modeInjectionIds.size +
                            assistant.lorebookIds.size +
                            (if (conversation.config?.workMode == true) assistant.enabledSkills.size else 0)
                    SegmentedListItem(
                        onClick = { page = FilesPickerPage.EXTENSIONS },
                        shapes = ListItemDefaults.segmentedShapes(index = itemIndex++, count = itemCount),
                        leadingContent = {
                            Icon(
                                imageVector = HugeIcons.Package,
                                contentDescription = null,
                            )
                        },
                        trailingContent = {
                            if (activeCount > 0) {
                                CountBadge(count = activeCount)
                            }
                        },
                    ) {
                        Text(stringResource(R.string.prompt_preset_extensions))
                    }

                    // Compress History Button
                    if (showCompress) {
                        SegmentedListItem(
                            onClick = { onShowCompressDialogChange(true) },
                            shapes = ListItemDefaults.segmentedShapes(index = itemIndex++, count = itemCount),
                            leadingContent = {
                                Icon(
                                    imageVector = HugeIcons.Package01,
                                    contentDescription = null,
                                )
                            },
                            trailingContent = {
                                val contextTokens = remember(conversation.messageNodes) {
                                    conversation.lastContextTokens()
                                }
                                val contextLength = chatModel?.contextLength?.takeIf { it > 0 }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(horizontalAlignment = Alignment.End) {
                                        if (conversation.messageNodes.isNotEmpty()) {
                                            Text(
                                                text = stringResource(R.string.chat_page_message_count, conversation.messageNodes.size),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (contextTokens != null && contextLength != null) {
                                            Text(
                                                text = "${contextTokens.formatNumber()} / ${contextLength.formatNumber()}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    if (contextTokens != null && contextLength != null) {
                                        ContextUsageRing(fraction = contextTokens.toFloat() / contextLength)
                                    }
                                }
                            },
                        ) {
                            Text(
                                stringResource(
                                    if (onStopCompression != null) R.string.chat_page_compressing
                                    else R.string.chat_page_compress_context
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    // Compress Context Dialog
    if (showCompressDialog) {
        CompressContextDialog(
            autoEnabled = settings.enableAutoCompress,
            autoAtK = settings.autoCompressAtK,
            contextLength = chatModel?.contextLength,
            onUpdateAutoCompress = onUpdateAutoCompress,
            onStop = onStopCompression,
            onDismiss = {
                onShowCompressDialogChange(false)
                onDismiss()
            },
            onConfirm = onCompressContext,
        )
    }
}

// 扩展选择页，作为子页面嵌在加号 sheet 里
@Composable
private fun ExtensionPickerPage(
    assistant: Assistant,
    conversation: Conversation,
    draft: String,
    onSelectPromptPreset: (Uuid?) -> Unit,
    settings: Settings,
    onUpdateAssistant: (Assistant) -> Unit,
    onBack: () -> Unit,
    onDismissAll: () -> Unit,
) {
    val navController = LocalNavController.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.75f)
            .padding(horizontal = 16.dp),
    ) {
        SheetHeader(
            title = stringResource(R.string.prompt_preset_extensions),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(HugeIcons.ArrowLeft01, contentDescription = stringResource(R.string.back))
                }
            },
        )
        ExtensionSelector(
            assistant = assistant,
            conversation = conversation,
            draft = draft,
            onSelectPromptPreset = onSelectPromptPreset,
            showSkills = conversation.config?.workMode == true,
            settings = settings,
            onUpdate = onUpdateAssistant,
            modifier = Modifier.weight(1f),
            onNavigateToQuickMessages = {
                onDismissAll()
                navController.navigate(Screen.QuickMessages)
            },
            onNavigateToPrompts = { tab ->
                onDismissAll()
                navController.navigate(Screen.Prompts(tab, assistant.id.toString()))
            },
            onNavigateToSkills = {
                onDismissAll()
                navController.navigate(Screen.Skills)
            })

        Spacer(modifier = Modifier.height(16.dp))
    }
}

private class AttachmentAction(
    val icon: ImageVector,
    @param:StringRes val label: Int,
    val onClick: () -> Unit,
)

// 附件入口：一行最多四个，再多就均分成两行
@Composable
private fun AttachmentGrid(
    actions: List<AttachmentAction>,
    modifier: Modifier = Modifier,
) {
    val perRow = if (actions.size <= 4) actions.size else (actions.size + 1) / 2
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        actions.chunked(perRow).fastForEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.fastForEach { action ->
                    AttachmentTile(
                        action = action,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentTile(
    action: AttachmentAction,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = action.onClick,
        // 按下时圆角收紧
        shapes = ButtonDefaults.shapes(
            shape = MaterialTheme.shapes.extraLarge,
            pressedShape = MaterialTheme.shapes.medium,
        ),
        modifier = modifier.heightIn(min = 88.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 16.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = action.icon,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = stringResource(action.label),
                // 四个并排时较长的译文放不下，自动缩小字号
                autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val uiPhoneFilesEngine by lazy { PhoneFilesEngine() }

// 工作模式加号 sheet 里的「允许访问全部手机文件」快捷开关与回收站入口
@Composable
private fun PhoneFilesPickerListItem(
    assistant: Assistant,
    shapes: ListItemShapes,
    onUpdateAssistant: (Assistant) -> Unit,
    onOpenTrash: () -> Unit,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    var hasPermission by remember { mutableStateOf(hasAllFilesAccessPermission()) }
    var trashCount by remember { mutableStateOf(0) }

    LaunchedEffect(hasPermission) {
        trashCount = if (hasPermission) uiPhoneFilesEngine.listTrash().size else 0
    }
    LifecycleResumeEffect(Unit) {
        hasPermission = hasAllFilesAccessPermission()
        onPauseOrDispose {}
    }

    val enabled = LocalToolOption.PhoneFiles in assistant.localTools
    val permissionRequiredText = stringResource(R.string.phone_files_access_permission_required)

    fun requestAllFilesPermission() {
        toaster.show(message = permissionRequiredText, type = ToastType.Warning)
        context.openAllFilesAccessSettings()
    }

    fun setPhoneFilesEnabled(wantEnabled: Boolean) {
        if (wantEnabled) {
            if (!hasAllFilesAccessPermission()) {
                requestAllFilesPermission()
            }
            onUpdateAssistant(assistant.copy(localTools = assistant.localTools + LocalToolOption.PhoneFiles))
        } else {
            onUpdateAssistant(assistant.copy(localTools = assistant.localTools - LocalToolOption.PhoneFiles))
        }
    }

    val missingPermission = enabled && !hasPermission
    val supportingText = if (missingPermission) {
        permissionRequiredText
    } else {
        stringResource(R.string.phone_files_access_desc)
    }

    SegmentedListItem(
        onClick = {
            if (missingPermission) {
                requestAllFilesPermission()
            } else {
                setPhoneFilesEnabled(!enabled)
            }
        },
        shapes = shapes,
        leadingContent = {
            Icon(
                imageVector = if (missingPermission) HugeIcons.Alert01 else HugeIcons.SmartPhone01,
                contentDescription = null,
                tint = if (missingPermission) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        supportingContent = {
            Text(
                text = supportingText,
                color = if (missingPermission) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (hasPermission && (enabled || trashCount > 0)) {
                    IconButton(onClick = onOpenTrash) {
                        BadgedBox(
                            badge = {
                                if (trashCount > 0) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ) {
                                        Text(trashCount.toString())
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = HugeIcons.Delete01,
                                contentDescription = stringResource(R.string.phone_files_trash_title),
                            )
                        }
                    }
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = ::setPhoneFilesEnabled,
                )
            }
        },
    ) {
        Text(stringResource(R.string.phone_files_access_title))
    }
}

// 手机文件回收站管理子页面（嵌在加号 sheet 内，支持一键还原或永久清空）
@Composable
private fun PhoneTrashPickerPage(
    onBack: () -> Unit,
) {
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<PhoneTrashEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var showEmptyConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        entries = uiPhoneFilesEngine.listTrash()
        loading = false
    }

    val restoredFormat = stringResource(R.string.phone_files_trash_restored_toast)
    val clearedFormat = stringResource(R.string.phone_files_trash_cleared_toast)
    val errorTitle = stringResource(R.string.error_title_operation)
    val totalBytes = remember(entries) { entries.sumOf { it.sizeBytes } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.75f)
            .padding(horizontal = 16.dp),
    ) {
        SheetHeader(
            title = stringResource(R.string.phone_files_trash_title),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(HugeIcons.ArrowLeft01, contentDescription = stringResource(R.string.back))
                }
            },
            actions = {
                if (entries.isNotEmpty()) {
                    TextButton(onClick = { showEmptyConfirm = true }) {
                        Text(
                            text = "${stringResource(R.string.phone_files_trash_clear_all)} (${formatPhoneFileSize(totalBytes)})",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
        )

        if (!loading && entries.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.phone_files_trash_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                itemsIndexed(entries, key = { _, item -> item.id }) { index, item ->
                    SegmentedListItem(
                        onClick = {},
                        shapes = ListItemDefaults.segmentedShapes(index = index, count = entries.size),
                        supportingContent = {
                            Text(
                                text = "/sdcard/${item.originalPath} · ${formatPhoneFileSize(item.sizeBytes)} · ${dateFmt.format(Date(item.deletedAt))}",
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            FilledTonalButton(
                                onClick = {
                                    scope.launch {
                                        runCatching {
                                            val restored = uiPhoneFilesEngine.restoreFromTrash(listOf(item.id))
                                            entries = uiPhoneFilesEngine.listTrash()
                                            restored.firstOrNull()?.let { r ->
                                                toaster.show(
                                                    String.format(restoredFormat, "/sdcard/${r.originalPath}"),
                                                    type = ToastType.Success,
                                                )
                                            }
                                        }.onFailure { e ->
                                            toaster.show(e.message ?: errorTitle, type = ToastType.Error)
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.ArrowTurnBackward,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.phone_files_trash_restore),
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                            }
                        },
                    ) {
                        Text(
                            text = item.originalPath.substringAfterLast('/'),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            title = { Text(stringResource(R.string.phone_files_trash_clear_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.phone_files_trash_clear_confirm_desc,
                        entries.size,
                        formatPhoneFileSize(totalBytes),
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyConfirm = false
                        scope.launch {
                            runCatching {
                                val (_, freed) = uiPhoneFilesEngine.emptyTrash(emptyAll = true)
                                entries = uiPhoneFilesEngine.listTrash()
                                toaster.show(
                                    String.format(clearedFormat, formatPhoneFileSize(freed)),
                                    type = ToastType.Success,
                                )
                            }.onFailure { e ->
                                toaster.show(e.message ?: errorTitle, type = ToastType.Error)
                            }
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.phone_files_trash_clear_all),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

// 工作模式加号 sheet 里的 Phone Use 快捷开关（与安全边界一致，仅工作模式暴露）
@Composable
private fun PhoneUsePickerListItem(
    assistant: Assistant,
    settings: Settings,
    shapes: ListItemShapes,
    onUpdateAssistant: (Assistant) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val navController = LocalNavController.current
    val phoneUseManager: PhoneUseManager = koinInject()
    val phoneUseServiceOn = phoneUseManager.controller.collectAsStateWithLifecycle().value != null
    var phoneUseCheckedInSystem by remember { mutableStateOf(isPhoneUseCheckedInSystem(context)) }
    var floatingWindowOn by remember(settings) { mutableStateOf(isFloatingChatWindowOn(context, settings)) }
    LifecycleResumeEffect(settings) {
        phoneUseCheckedInSystem = isPhoneUseCheckedInSystem(context)
        floatingWindowOn = isFloatingChatWindowOn(context, settings)
        onPauseOrDispose {}
    }

    val phoneUseServiceStopped = !phoneUseServiceOn && phoneUseCheckedInSystem
    val enabled = LocalToolOption.PhoneUse in assistant.localTools

    val floatingWindowRequiredText =
        stringResource(R.string.assistant_page_local_tools_phone_use_floating_window_required)
    val enableServiceText = stringResource(R.string.assistant_page_local_tools_phone_use_enable_service)
    val restartServiceText = stringResource(R.string.assistant_page_local_tools_phone_use_restart_service)

    fun openFloatingWindowSettings() {
        toaster.show(message = floatingWindowRequiredText, type = ToastType.Warning)
        onDismiss()
        navController.navigate(Screen.SettingPreferencesNotification)
    }

    fun openAccessibility() {
        toaster.show(
            message = if (phoneUseServiceStopped) restartServiceText else enableServiceText,
            type = ToastType.Warning,
        )
        context.openAccessibilitySettings()
    }

    fun setPhoneUseEnabled(wantEnabled: Boolean) {
        if (wantEnabled) {
            if (!isFloatingChatWindowOn(context, settings)) {
                openFloatingWindowSettings()
                return
            }
            if (!phoneUseServiceOn) {
                openAccessibility()
            }
            onUpdateAssistant(assistant.copy(localTools = assistant.localTools + LocalToolOption.PhoneUse))
        } else {
            onUpdateAssistant(assistant.copy(localTools = assistant.localTools - LocalToolOption.PhoneUse))
        }
    }

    val missingFloatingWindow = enabled && !floatingWindowOn
    val missingAccessibility = enabled && floatingWindowOn && !phoneUseServiceOn
    val hasWarning = missingFloatingWindow || missingAccessibility
    val supportingText = when {
        missingFloatingWindow -> floatingWindowRequiredText
        missingAccessibility -> if (phoneUseServiceStopped) restartServiceText else enableServiceText
        else -> stringResource(R.string.assistant_page_local_tools_phone_use_desc)
    }

    SegmentedListItem(
        onClick = {
            when {
                missingFloatingWindow -> openFloatingWindowSettings()
                missingAccessibility -> openAccessibility()
                else -> setPhoneUseEnabled(!enabled)
            }
        },
        shapes = shapes,
        leadingContent = {
            Icon(
                imageVector = if (hasWarning) HugeIcons.Alert01 else HugeIcons.Tap01,
                contentDescription = null,
                tint = if (hasWarning) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        // SegmentedListItem 的 supportingContent 只放单个 Text，避免 Compose UI 1.12 测量基线崩溃
        supportingContent = {
            Text(
                text = supportingText,
                color = if (hasWarning) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Switch(
                checked = enabled,
                onCheckedChange = ::setPhoneUseEnabled,
            )
        },
    ) {
        Text(stringResource(R.string.assistant_page_local_tools_phone_use_title))
    }
}

// 列表项尾部的已启用数量
@Composable
internal fun CountBadge(count: Int) {
    Badge(
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(count.toString())
    }
}

// 上下文使用量进度环，接近上限时变色提醒压缩
@Composable
private fun ContextUsageRing(fraction: Float) {
    val color = when {
        fraction >= 0.9f -> MaterialTheme.colorScheme.error
        fraction >= 0.7f -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    CircularProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) },
        modifier = Modifier.size(24.dp),
        color = color,
        strokeWidth = 3.dp,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )
}

@Preview(showBackground = true)
@Composable
private fun AttachmentGridPreview() {
    AttachmentGrid(
        actions = listOf(
            AttachmentAction(HugeIcons.Camera01, R.string.take_picture) {},
            AttachmentAction(HugeIcons.Image02, R.string.photo) {},
            AttachmentAction(HugeIcons.Video01, R.string.video) {},
            AttachmentAction(HugeIcons.MusicNote03, R.string.audio) {},
            AttachmentAction(HugeIcons.Files02, R.string.upload_file) {},
        ),
        modifier = Modifier.padding(16.dp),
    )
}
