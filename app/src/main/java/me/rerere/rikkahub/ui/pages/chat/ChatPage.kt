package me.rerere.rikkahub.ui.pages.chat

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.currentWindowDpSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.LeftToRightListBullet
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.hugeicons.stroke.Share04
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.ChatScrollMode
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.SubAgentConfig
import me.rerere.rikkahub.data.model.WorkDocument
import me.rerere.rikkahub.data.model.WorkTarget
import me.rerere.rikkahub.ui.components.ai.completion.ChatCompletionProvider
import me.rerere.rikkahub.ui.components.message.LocalSubAgentMonitor
import me.rerere.rikkahub.data.model.workTarget
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.BackgroundShellStatus
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.components.ai.BackgroundTasksSheet
import me.rerere.rikkahub.ui.components.ai.ChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.ai.ChatTopBarCapsule
import me.rerere.rikkahub.ui.components.ai.FilesPicker
import me.rerere.rikkahub.ui.components.ai.SearchMode
import me.rerere.rikkahub.ui.components.ai.completion.WorkspaceCompletionProvider
import me.rerere.rikkahub.ui.components.ai.rememberChatAttachmentPickerActions
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.hooks.EditStateContent
import me.rerere.rikkahub.ui.hooks.useEditState
import me.rerere.rikkahub.ui.pages.home.isHomeTwoPane
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.utils.navigateToChatPage
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.uuid.Uuid

/**
 * 经典模式常驻宿主的会话级 ViewModelStore 管理器：
 * - 同一会话进出二级设置页或旋转屏幕时保留原有 ChatVM；
 * - 切换到新会话后立即清理旧会话的 ViewModelStore（触发旧会话草稿保存与引用释放）。
 */
class ClassicChatScopeVM : ViewModel() {
    private val stores = LinkedHashMap<String, ViewModelStore>()

    @Synchronized
    fun ownerFor(conversationKey: String): ViewModelStoreOwner {
        val store = stores.getOrPut(conversationKey) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    @Synchronized
    fun retainOnly(activeKey: String): List<String> {
        val toEvict = stores.keys.filter { it != activeKey }
        toEvict.forEach { key ->
            stores.remove(key)?.clear()
        }
        return toEvict
    }

    @Synchronized
    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
        super.onCleared()
    }
}

/**
 * 经典模式下的常驻聊天宿主：侧边抽屉（Modal/Permanent）与会话列表始终驻留，
 * 点击会话时抽屉平滑收起、主区域原地切换会话，彻底消除整页销毁重建与分页列表重新挂载带来的卡顿。
 */
@Composable
fun ClassicChatHost(chat: Screen.Chat) {
    val navController = LocalNavController.current
    val setting = LocalSettings.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch {
            drawerState.close()
        }
    }

    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            focusManager.clearFocus(force = true)
            softwareKeyboardController?.hide()
        }
    }

    val windowAdaptiveInfo = currentWindowDpSize()
    val isBigScreen =
        windowAdaptiveInfo.width > windowAdaptiveInfo.height && windowAdaptiveInfo.width >= 1100.dp

    LaunchedEffect(isBigScreen) {
        if (isBigScreen && drawerState.isOpen) {
            drawerState.close()
        }
    }

    val currentId = remember(chat.id) { Uuid.parse(chat.id) }
    val scopeVm: ClassicChatScopeVM = koinViewModel()
    val saveableStateHolder = rememberSaveableStateHolder()
    val owner = remember(scopeVm, chat.id) { scopeVm.ownerFor(chat.id) }

    LaunchedEffect(scopeVm, chat.id) {
        val evicted = scopeVm.retainOnly(chat.id)
        evicted.forEach { saveableStateHolder.removeState(it) }
    }

    val paneContent: @Composable () -> Unit = {
        key(chat.id) {
            saveableStateHolder.SaveableStateProvider(chat.id) {
                ChatConversationPane(
                    id = currentId,
                    text = chat.text,
                    files = remember(chat.files) { chat.files.map { it.toUri() } },
                    nodeId = remember(chat.nodeId) { chat.nodeId?.let { Uuid.parse(it) } },
                    assistantId = remember(chat.assistantId) { chat.assistantId?.let { Uuid.parse(it) } },
                    drawerState = drawerState,
                    bigScreen = isBigScreen,
                    imMode = false,
                    viewModelStoreOwner = owner,
                )
            }
        }
    }

    if (isBigScreen) {
        PermanentNavigationDrawer(
            drawerContent = {
                ChatDrawerContent(
                    navController = navController,
                    currentConversationId = currentId,
                    settings = setting,
                )
            }
        ) {
            paneContent()
        }
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ChatDrawerContent(
                    navController = navController,
                    currentConversationId = currentId,
                    settings = setting,
                    onCloseDrawer = {
                        if (drawerState.isOpen) {
                            scope.launch { drawerState.close() }
                        }
                    },
                )
            }
        ) {
            paneContent()
        }
    }
}

@Composable
fun ChatPage(id: Uuid, text: String?, files: List<Uri>, nodeId: Uuid? = null, assistantId: Uuid? = null) {
    val navController = LocalNavController.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    // IM 模式下聊天页是从 Home 推进来的二级页面，不带抽屉；宽屏时它在首页右侧，不需要返回按钮
    ChatConversationPane(
        id = id,
        text = text,
        files = files,
        nodeId = nodeId,
        assistantId = assistantId,
        drawerState = drawerState,
        bigScreen = if (navController.isImMode) isHomeTwoPane() else false,
        imMode = navController.isImMode,
        viewModelStoreOwner = null,
    )
}

@Composable
private fun ChatConversationPane(
    id: Uuid,
    text: String?,
    files: List<Uri>,
    nodeId: Uuid?,
    assistantId: Uuid?,
    drawerState: DrawerState,
    bigScreen: Boolean,
    imMode: Boolean,
    viewModelStoreOwner: ViewModelStoreOwner?,
) {
    val vm: ChatVM = if (viewModelStoreOwner != null) {
        koinViewModel(
            viewModelStoreOwner = viewModelStoreOwner,
            parameters = { parametersOf(id.toString(), assistantId?.toString()) },
        )
    } else {
        koinViewModel(
            parameters = { parametersOf(id.toString(), assistantId?.toString()) },
        )
    }
    val navController = LocalNavController.current

    val setting by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val loadingJob by vm.conversationJob.collectAsStateWithLifecycle()
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
    val currentChatModel by vm.currentChatModel.collectAsStateWithLifecycle()
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val errors by vm.errors.collectAsStateWithLifecycle()

    // 新会话发出第一条消息前，跟随抽屉当前选中的文件夹（#2133）
    val drawerVm: ChatDrawerVM = koinViewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val selectedFolderId by drawerVm.selectedFolderId.collectAsStateWithLifecycle()
    LaunchedEffect(selectedFolderId, imMode) {
        vm.updateDraftFolder(if (imMode) null else selectedFolderId)
    }

    val startVoiceMode = rememberVoiceModeStarter(vm, setting)
    val inputState = vm.inputState

    // 处理传入的 files 和 text 参数，和草稿的先后由 VM 决定
    LaunchedEffect(files, text) {
        vm.applyIncomingContent(files, text?.base64Decode())
    }

    // 数据库异步加载完成前先不挂载长消息列表，保证抽屉收起首帧零阻塞；
    // 就绪瞬间同步读取 StateFlow 最新值（防止 collectAsStateWithLifecycle 慢一帧发射空列表导致初始索引算成 0），
    // 直接以目标底部（或指定 nodeId）作为初始位置挂载，避免先渲染顶部几条再跳到底部的双重开销。
    val isReady = vm.isConversationReady
    val displayConversation = if (isReady) {
        if (conversation.messageNodes.isEmpty()) vm.conversation.value else conversation
    } else {
        remember(id, conversation.assistantId) {
            Conversation.ofId(id, assistantId = conversation.assistantId, newConversation = true)
        }
    }
    val initialScrollIndex = remember(isReady, nodeId) {
        val nodes = displayConversation.messageNodes
        if (!isReady || nodes.isEmpty()) {
            0
        } else if (nodeId != null) {
            nodes.indexOfFirst { it.id == nodeId }.coerceAtLeast(0)
        } else {
            nodes.size + 5
        }
    }
    val chatListState = key(isReady) {
        rememberLazyListState(initialFirstVisibleItemIndex = initialScrollIndex)
    }
    // 从搜索/收藏跳转到当前已打开会话的指定消息节点时，同步滚动到位
    LaunchedEffect(isReady, nodeId) {
        if (isReady && nodeId != null) {
            val index = displayConversation.messageNodes.indexOfFirst { it.id == nodeId }
            if (index >= 0) {
                chatListState.scrollToItem(index)
            }
        }
    }

    CompositionLocalProvider(LocalSubAgentMonitor provides vm.subAgentMonitor) {
        ChatPageContent(
            onStartVoiceMode = startVoiceMode,
            inputState = inputState,
            loadingJob = loadingJob,
            processingStatus = processingStatus,
            setting = setting,
            conversation = displayConversation,
            isConversationReady = isReady,
            drawerState = drawerState,
            navController = navController,
            vm = vm,
            chatListState = chatListState,
            assistant = assistant,
            currentChatModel = currentChatModel,
            bigScreen = bigScreen,
            imMode = imMode,
            errors = errors,
            onDismissError = { vm.dismissError(it) },
            onClearAllErrors = { vm.clearAllErrors() },
        )
    }
}

@Composable
private fun ChatPageContent(
    onStartVoiceMode: () -> Unit,
    inputState: ChatInputState,
    loadingJob: Job?,
    processingStatus: String? = null,
    setting: Settings,
    bigScreen: Boolean,
    imMode: Boolean = false,
    conversation: Conversation,
    isConversationReady: Boolean = true,
    drawerState: DrawerState,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
    assistant: Assistant,
    currentChatModel: Model?,
    errors: List<ChatError>,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val workspaceRepository: WorkspaceRepository = koinInject()
    val sessionActivity by vm.sessionActivity.collectAsStateWithLifecycle()

    var previewMode by rememberSaveable { mutableStateOf(false) }
    val selectionState = rememberChatSelectionState()
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val hazeState = rememberHazeState()
    var showFilesSheet by remember { mutableStateOf(false) }
    val attachmentPickerActions = rememberChatAttachmentPickerActions(
        inputState = inputState,
        setting = setting,
        onAttachmentAdded = { showFilesSheet = false },
    )
    val allowAudioVideoAttachments =
        currentChatModel?.findProvider(setting.providers) is ProviderSetting.Google

    val workTarget = conversation.workTarget
    val workspaces by remember(workspaceRepository) { workspaceRepository.listFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var choosingProject by rememberSaveable(conversation.id) { mutableStateOf(false) }
    val project = remember(workspaces, workTarget?.workspaceId) {
        val targetId = workTarget?.workspaceId?.toString()
        if (targetId == null) null else workspaces.find { it.id == targetId }
    }
    val storedAssistant = remember(setting.assistants, conversation.assistantId, assistant) {
        setting.assistants.find { it.id == conversation.assistantId } ?: assistant
    }
    val parentConversationId = conversation.config?.parentConversationId
    val conversationStarted = parentConversationId != null ||
        conversation.messageNodes.size > storedAssistant.presetMessages.size ||
        (conversation.messageNodes.isNotEmpty() && !conversation.newConversation)

    val showModeSwitch = isConversationReady && !conversationStarted

    // 新建任务会话时若上次记录的工作区已被删除，自动回退绑定现有首个工作区
    LaunchedEffect(isConversationReady, conversation.id, conversationStarted, workTarget?.workspaceId, workspaces.size) {
        if (showModeSwitch && workTarget != null && workspaces.isNotEmpty() && project == null) {
            vm.setWorkMode(Uuid.parse(workspaces.first().id))
        }
    }
    if (choosingProject) {
        ProjectPicker(
            project = project,
            cwd = workTarget?.cwd,
            onSelectCwd = vm::updateWorkspaceCwd,
            workspaces = workspaces,
            repository = workspaceRepository,
            onSelect = vm::setWorkMode,
            onDismiss = { choosingProject = false },
        )
    }

    val completionProviders = remember(workTarget, workspaceRepository) {
        workTarget?.workspaceId?.let { workspaceId ->
            listOf(
                WorkspaceCompletionProvider(
                    workspaceId = workspaceId.toString(),
                    repository = workspaceRepository,
                    currentCwd = conversation.workspaceCwd,
                )
            )
        }.orEmpty()
    }

    // 列表滚到标题栏下面时才显示胶囊背景，空页面或在顶部时按钮直接浮在背景上
    // 概览页有自己的列表，切过去后跟着它判断
    val previewListState = rememberLazyListState()
    val chatScrollAnchor = remember(setting.displaySetting.chatScrollMode) {
        ChatScrollAnchorState(followReply = setting.displaySetting.chatScrollMode == ChatScrollMode.FOLLOW_REPLY)
    }
    val listScrolledUnderTopBar by remember(chatListState, previewListState) {
        derivedStateOf {
            if (previewMode) previewListState.canScrollBackward else chatListState.canScrollBackward
        }
    }

    TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    BackHandler(enabled = !previewMode && !imMode && !drawerState.isOpen && parentConversationId != null) {
        parentConversationId?.let { navigateToChatPage(navController, it) }
    }

    BackHandler(previewMode) {
        previewMode = false
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        AssistantBackground(
            setting = setting,
            modifier = if (setting.displaySetting.enableBlurEffect) Modifier.hazeSource(hazeState) else Modifier,
        )
        val defaultProjectName = stringResource(R.string.chat_page_local_project)
        val latestConversation by rememberUpdatedState(conversation)
        val latestWorkspaces by rememberUpdatedState(workspaces)
        val latestAssistant by rememberUpdatedState(assistant)
        val latestShowModeSwitch by rememberUpdatedState(showModeSwitch)

        val onMemoryExclusionChange = remember(scope, vm) {
            { excluded: Boolean ->
                scope.launch { vm.setMemoryExclusion(excluded) }
                Unit
            }
        }
        val onModeChange = remember(scope, vm, workspaceRepository, defaultProjectName) {
            modeChange@{ working: Boolean ->
                if (!latestShowModeSwitch) return@modeChange
                val selected = latestAssistant.workspaceId
                val currentWorkspaces = latestWorkspaces
                when {
                    !working -> scope.launch { vm.setWorkMode(null) }
                    selected != null && currentWorkspaces.any { it.id == selected.toString() } -> {
                        scope.launch { vm.setWorkMode(selected) }
                    }
                    currentWorkspaces.isNotEmpty() -> {
                        scope.launch { vm.setWorkMode(Uuid.parse(currentWorkspaces.first().id)) }
                    }
                    else -> {
                        scope.launch {
                            val created = workspaceRepository.createLocalProject(defaultProjectName)
                            vm.setWorkMode(Uuid.parse(created.id))
                        }
                    }
                }
                Unit
            }
        }
        val onBack = remember(parentConversationId, imMode, bigScreen, navController) {
            when {
                parentConversationId != null -> ({ navigateToChatPage(navController, parentConversationId) })
                imMode && !bigScreen -> navController::popBackStack
                else -> null
            }
        }
        val onNewChat = remember(navController) { { navigateToChatPage(navController) } }
        val onShowOverview = remember(selectionState) {
            {
                selectionState.selecting = false
                previewMode = true
            }
        }
        val onExport = remember(selectionState) {
            {
                // 跟消息上的分享一样进入多选，默认全选，用户可以再挑
                previewMode = false
                selectionState.start(latestConversation.messageNodes.map { it.id })
            }
        }
        val onDelete = remember { { showDeleteConfirm = true } }
        val onUpdateTitle = remember(vm) { { newTitle: String -> vm.updateTitle(newTitle) } }
        val onChooseProject = remember { { choosingProject = true } }
        val onShowFilesSheet = remember { { showFilesSheet = true } }
        val onAnchorNextUserMessage = remember(chatScrollAnchor) {
            { chatScrollAnchor.anchorNextUserMessage(latestConversation.messageNodes) }
        }

        val isGenerating = loadingJob != null
        val settledNodes = if (isGenerating) emptyList() else conversation.messageNodes
        val subAgents = conversation.config?.subAgents ?: assistant.defaultSubAgents

        Scaffold(
            topBar = {
                TopBar(
                    settings = setting,
                    assistant = assistant,
                    chatModel = currentChatModel,
                    showModeSwitch = showModeSwitch,
                    workspaceName = if (workTarget != null) project?.name else null,
                    onMemoryExclusionChange = onMemoryExclusionChange,
                    onModeChange = onModeChange,
                    conversationTitle = conversation.title,
                    isWorkMode = workTarget != null,
                    isSubAgentConversation = parentConversationId != null,
                    hasMessages = conversation.messageNodes.isNotEmpty(),
                    excludedFromMemory = conversation.config?.excludeFromMemory == true,
                    bigScreen = bigScreen,
                    drawerState = drawerState,
                    onBack = onBack,
                    hazeState = hazeState,
                    showCapsuleBackground = listScrolledUnderTopBar,
                    onNewChat = onNewChat,
                    onShowOverview = onShowOverview,
                    onExport = onExport,
                    onDelete = onDelete,
                    onUpdateTitle = onUpdateTitle,
                )
            },
            bottomBar = {
                ChatBottomBar(
                    vm = vm,
                    inputState = inputState,
                    toaster = toaster,
                    isGenerating = isGenerating,
                    settledNodes = settledNodes,
                    lastDocument = conversation.config?.lastDocument,
                    workspaceCwd = conversation.workspaceCwd,
                    workTarget = workTarget,
                    project = project,
                    workspaceRepository = workspaceRepository,
                    subAgents = subAgents,
                    parentConversationId = parentConversationId,
                    setting = setting,
                    assistant = assistant,
                    currentChatModel = currentChatModel,
                    hazeState = hazeState,
                    completionProviders = completionProviders,
                    onStartVoiceMode = onStartVoiceMode,
                    onChooseProject = onChooseProject,
                    onShowFilesSheet = onShowFilesSheet,
                    onAnchorNextUserMessage = onAnchorNextUserMessage,
                )
            },
            containerColor = Color.Transparent,
        ) { innerPadding ->
            ChatList(
                innerPadding = innerPadding,
                conversation = conversation,
                state = chatListState,
                previewListState = previewListState,
                selectionState = selectionState,
                scrollAnchor = chatScrollAnchor,
                loading = loadingJob != null,
                compressing = sessionActivity == SessionActivity.Compressing,
                processingStatus = processingStatus,
                previewMode = previewMode,
                onPreviewModeChange = { previewMode = it },
                settings = setting,
                hazeState = hazeState,
                errors = errors,
                onDismissError = onDismissError,
                onClearAllErrors = onClearAllErrors,
                onRegenerate = {
                    chatScrollAnchor.anchorTurnOf(conversation.messageNodes, it.id)
                    vm.regenerateAtMessage(it)
                },
                onEdit = {
                    inputState.editingMessage = it.id
                    inputState.setContents(it.parts)
                },
                onForkMessage = {
                    scope.launch {
                        val fork = vm.forkMessage(message = it)
                        navigateToChatPage(navController, chatId = fork.id)
                    }
                },
                onDelete = {
                    if (loadingJob != null) {
                        vm.showDeleteBlockedWhileGeneratingError()
                    } else {
                        vm.deleteMessage(it)
                    }
                },
                onUpdateMessage = { newNode ->
                    vm.selectMessageNode(newNode.id, newNode.selectIndex)
                },
                onClickSuggestion = { suggestion ->
                    inputState.exitEditing()
                    inputState.setMessageText(suggestion)
                },
                onTranslate = { message, locale ->
                    vm.translateMessage(message, locale)
                },
                onClearTranslation = { message ->
                    vm.clearTranslationField(message.id)
                },
                onJumpToMessage = { index ->
                    previewMode = false
                    scope.launch {
                        chatListState.requestScrollToItem(index)
                    }
                },
                onToolApproval = { toolCallId, approved, reason ->
                    vm.handleToolApproval(toolCallId, approved, reason)
                },
                onToolAnswer = { toolCallId, answer ->
                    vm.handleToolAnswer(toolCallId, answer)
                },
                onToggleFavorite = { node ->
                    vm.toggleMessageFavorite(node)
                },
                onConversationSystemPromptChange = { newPrompt ->
                    vm.updateConversationSystemPrompt(newPrompt)
                },
            )
        }

        RikkaConfirmDialog(
            show = showDeleteConfirm,
            title = stringResource(R.string.confirm_delete),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    val returnParentId = parentConversationId
                    vm.deleteConversation(conversation).join()
                    // 子 Agent 对话删完退回父对话，IM 模式删完回到会话列表，经典模式开一个新会话
                    when {
                        returnParentId != null -> navigateToChatPage(navController, returnParentId)
                        imMode -> navController.popBackStack()
                        else -> navigateToChatPage(navController)
                    }
                }
            },
            onDismiss = { showDeleteConfirm = false },
            text = { Text(stringResource(R.string.chat_page_delete_conversation_confirm)) },
        )

        if (showFilesSheet) {
            ChatFilesPickerSheet(
                inputState = inputState,
                setting = setting,
                conversation = conversation,
                assistant = assistant,
                chatModel = currentChatModel,
                vm = vm,
                attachmentPickerActions = attachmentPickerActions,
                onStartVoiceMode = onStartVoiceMode,
                onDismiss = { showFilesSheet = false },
            )
        }
    }
}

/**
 * 独立于流式消息列表的输入底栏：仅接收稳定配置与生成状态布尔值，不捕获实时变化的 [Conversation]，
 * 从而在流式吐字期间 100% 跳过输入框、工具栏与毛玻璃背景层的无效重组。
 */
@Composable
private fun ChatBottomBar(
    vm: ChatVM,
    inputState: ChatInputState,
    toaster: me.rerere.ui.toast.ToasterState,
    isGenerating: Boolean,
    settledNodes: List<MessageNode>,
    lastDocument: WorkDocument?,
    workspaceCwd: String?,
    workTarget: WorkTarget?,
    project: WorkspaceEntity?,
    workspaceRepository: WorkspaceRepository,
    subAgents: SubAgentConfig,
    parentConversationId: Uuid?,
    setting: Settings,
    assistant: Assistant,
    currentChatModel: Model?,
    hazeState: HazeState,
    completionProviders: List<ChatCompletionProvider>,
    onStartVoiceMode: () -> Unit,
    onChooseProject: () -> Unit,
    onShowFilesSheet: () -> Unit,
    onAnchorNextUserMessage: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val messageQueue by vm.messageQueue.collectAsStateWithLifecycle()
    val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
    val backgroundTasks by vm.backgroundTasks.collectAsStateWithLifecycle()
    var showBackgroundTasks by remember { mutableStateOf(false) }
    if (showBackgroundTasks) {
        BackgroundTasksSheet(
            tasks = backgroundTasks,
            onStop = vm::stopBackgroundTask,
            onDismiss = { showBackgroundTasks = false },
        )
    }
    ChatInput(
        workspaceChip = {
            if (workTarget != null) {
                WorkspaceInlineChip(
                    settledNodes = settledNodes,
                    lastDocument = lastDocument,
                    workspaceCwd = workspaceCwd,
                    workspace = project,
                    repository = workspaceRepository,
                    generating = isGenerating,
                    subAgents = subAgents,
                    supportsTools = currentChatModel?.abilities?.contains(ModelAbility.TOOL) == true,
                    canSetSubAgents = parentConversationId == null && !isGenerating,
                    onSetSubAgents = vm::setSubAgents,
                    scope = scope,
                    onChoose = onChooseProject,
                    onSaved = vm::recordDocument,
                )
            }
        },
        onStartVoiceMode = onStartVoiceMode,
        voiceState = voiceState,
        onStopVoiceMode = vm.voiceSession::stop,
        state = inputState,
        messageQueue = messageQueue,
        onRemoveQueuedMessage = vm::removeQueuedMessage,
        onBeginEditQueuedMessage = vm::beginEditQueuedMessage,
        onFinishEditQueuedMessage = vm::finishEditQueuedMessage,
        onResumeMessageQueue = vm::resumeMessageQueue,
        hasBackgroundTasks = backgroundTasks.isNotEmpty(),
        runningBackgroundTasks = backgroundTasks.count { it.status == BackgroundShellStatus.RUNNING },
        onShowBackgroundTasks = { showBackgroundTasks = true },
        loading = isGenerating,
        settings = setting,
        assistant = assistant,
        chatModel = currentChatModel,
        hazeState = hazeState,
        completionProviders = completionProviders,
        onCancelClick = {
            vm.stopGeneration()
        },
        onSendClick = {
            if (currentChatModel == null) {
                toaster.show("请先选择模型", type = ToastType.Error)
                return@ChatInput
            }
            if (inputState.isEditing()) {
                vm.handleMessageEdit(
                    parts = inputState.getContents(),
                    messageId = inputState.editingMessage!!,
                )
            } else {
                onAnchorNextUserMessage()
                vm.handleMessageSend(inputState.getContents())
            }
            inputState.clearInput()
        },
        onLongSendClick = {
            if (inputState.isEditing()) {
                vm.handleMessageEdit(
                    parts = inputState.getContents(),
                    messageId = inputState.editingMessage!!,
                )
            } else {
                onAnchorNextUserMessage()
                vm.handleMessageSend(content = inputState.getContents(), answer = false)
            }
            inputState.clearInput()
        },
        onUpdateChatModel = vm::setChatModel,
        onUpdateAssistant = vm::updateAssistant,
        onMoreClick = onShowFilesSheet,
    )
}

@Composable
private fun ChatFilesPickerSheet(
    inputState: ChatInputState,
    setting: Settings,
    conversation: Conversation,
    assistant: Assistant,
    chatModel: Model?,
    vm: ChatVM,
    attachmentPickerActions: ChatAttachmentPickerActions,
    onStartVoiceMode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showCompressDialog by remember { mutableStateOf(false) }
    val autoCompressing by vm.autoCompressing.collectAsStateWithLifecycle()

    fun dismissAll() {
        showCompressDialog = false
        onDismiss()
    }

    val filesSheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        sheetState = filesSheetState,
        onDismissRequest = { dismissAll() },
    ) {
        FilesPicker(
            conversation = conversation,
            state = inputState,
            assistant = assistant,
            chatModel = chatModel,
            mcpManager = vm.mcpManager,
            onCompressContext = vm::handleCompressContext,
            onStopCompression = if (autoCompressing) vm::stopAutoCompression else null,
            onUpdateAutoCompress = { enabled, atK ->
                vm.updateSettings { it.copy(enableAutoCompress = enabled, autoCompressAtK = atK) }
            },
            onUpdateAssistant = vm::updateAssistant,
            onSelectPromptPreset = vm::setPromptPreset,
            onUpdateSearchMode = { mode ->
                vm.updateSearch(
                    enableWebSearch = mode == SearchMode.LOCAL,
                    builtInSearch = mode == SearchMode.BUILT_IN,
                )
            },
            onUpdateSearchService = { index ->
                vm.updateSettings { it.copy(searchServiceSelected = index) }
            },
            showCompressDialog = showCompressDialog,
            onShowCompressDialogChange = { showCompressDialog = it },
            onDismiss = { dismissAll() },
            onTakePic = attachmentPickerActions.onTakePicture,
            onPickImage = attachmentPickerActions.onPickImage,
            onPickVideo = attachmentPickerActions.onPickVideo,
            onPickAudio = attachmentPickerActions.onPickAudio,
            onPickFile = attachmentPickerActions.onPickFile,
            onSketch = attachmentPickerActions.onSketch,
            onStartVoiceMode = if (
                setting.getSelectedASRProvider()?.supportsServerVadVoiceMode == true &&
                voiceState.phase == VoicePhase.Off
            ) {
                {
                    dismissAll()
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onStartVoiceMode()
                }
            } else null,
        )
    }
}

@Composable
private fun TopBar(
    settings: Settings,
    assistant: Assistant,
    chatModel: Model?,
    showModeSwitch: Boolean,
    workspaceName: String?,
    onModeChange: (Boolean) -> Unit,
    onMemoryExclusionChange: (Boolean) -> Unit,
    conversationTitle: String,
    isWorkMode: Boolean,
    isSubAgentConversation: Boolean = false,
    hasMessages: Boolean,
    excludedFromMemory: Boolean,
    drawerState: DrawerState,
    bigScreen: Boolean,
    onBack: (() -> Unit)?,
    hazeState: HazeState,
    showCapsuleBackground: Boolean,
    onNewChat: () -> Unit,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onUpdateTitle: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val titleState = useEditState<String> {
        onUpdateTitle(it)
    }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            if (onBack != null) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(onClick = onBack) {
                        Icon(HugeIcons.ArrowLeft01, stringResource(R.string.back))
                    }
                }
            } else if (!bigScreen) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(
                        onClick = {
                            scope.launch { drawerState.open() }
                        }
                    ) {
                        Icon(HugeIcons.Menu03, stringResource(R.string.chat_page_open_conversation_list))
                    }
                }
            }
        },
        title = {
            if (showModeSwitch) {
                ChatModeSwitch(
                    working = isWorkMode,
                    onSwitch = onModeChange,
                )
            } else if (!isConversationTitleReady(showModeSwitch, hasMessages, conversationTitle)) {
                Spacer(Modifier)
            } else {
                Surface(
                    onClick = { titleState.open(conversationTitle) },
                    color = Color.Transparent,
                ) {
                    Column {
                        val provider = remember(chatModel, settings.providers) {
                            chatModel?.findProvider(providers = settings.providers, checkOverwrite = false)
                        }
                        Text(
                            text = conversationTitle.ifBlank {
                                stringResource(
                                    if (isWorkMode) R.string.chat_page_work_mode else R.string.chat_page_new_chat
                                )
                            },
                            maxLines = 1,
                            style = MaterialTheme.typography.bodyMedium,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (chatModel != null && provider != null) {
                            val prefix = when {
                                isSubAgentConversation -> stringResource(R.string.chat_page_subagents)
                                isWorkMode -> {
                                    val wsSuffix = workspaceName?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                                    "${stringResource(R.string.chat_page_work_mode)}$wsSuffix"
                                }
                                else -> assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }
                            }
                            Text(
                                text = "$prefix / ${chatModel.displayName} (${provider.name})",
                                overflow = TextOverflow.Ellipsis,
                                maxLines = 1,
                                color = LocalContentColor.current.copy(0.65f),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 8.sp,
                                ),
                            )
                        }
                    }
                }
            }
        },
        actions = {
            ChatTopBarCapsule(
                hazeState = hazeState,
                displaySetting = settings.displaySetting,
                showBackground = showCapsuleBackground,
                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
            ) {
                IconButton(
                    onClick = {
                        onNewChat()
                    }
                ) {
                    Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_conversation))
                }
                ChatPageMenu(
                    enabled = hasMessages,
                    excludedFromMemory = excludedFromMemory,
                    onMemoryExclusionChange = onMemoryExclusionChange,
                    title = conversationTitle,
                    onRename = { titleState.open(conversationTitle) },
                    onShowOverview = onShowOverview,
                    onExport = onExport,
                    onDelete = onDelete,
                )
            }
        },
    )
    titleState.EditStateContent { title, onUpdate ->
        AlertDialog(
            onDismissRequest = {
                titleState.dismiss()
            },
            title = {
                Text(stringResource(R.string.chat_page_edit_title))
            },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = onUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        titleState.confirm()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        titleState.dismiss()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_cancel))
                }
            }
        )
    }
}

private fun isConversationTitleReady(
    showModeSwitch: Boolean,
    hasMessages: Boolean,
    conversationTitle: String,
): Boolean = !showModeSwitch && (hasMessages || conversationTitle.isNotBlank())

// 第一条消息发送之前也能把会话排除在个性化之外。
@Composable
private fun ChatPageMenu(
    enabled: Boolean,
    excludedFromMemory: Boolean,
    onMemoryExclusionChange: (Boolean) -> Unit,
    title: String,
    onRename: () -> Unit,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun MenuItem(
        text: String,
        icon: ImageVector,
        index: Int,
        count: Int,
        destructive: Boolean = false,
        available: Boolean = enabled,
        onClick: () -> Unit,
    ) {
        DropdownMenuItem(
            text = { Text(text) },
            onClick = {
                expanded = false
                onClick()
            },
            shape = MenuDefaults.itemShape(index = index, count = count).shape,
            leadingIcon = { Icon(icon, contentDescription = null) },
            enabled = available,
            colors = if (destructive) {
                val errorColor = MaterialTheme.colorScheme.error
                MenuDefaults.itemColors(textColor = errorColor, leadingIconColor = errorColor)
            } else {
                MenuDefaults.itemColors()
            },
        )
    }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(HugeIcons.MoreVertical, stringResource(R.string.more_options))
        }
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 2)) {
                MenuItem(
                    text = title.ifBlank { stringResource(R.string.chat_page_edit_title) },
                    icon = HugeIcons.PencilEdit01,
                    index = 0,
                    count = 4,
                    onClick = onRename,
                )
                MenuItem(
                    text = stringResource(R.string.chat_page_conversation_map),
                    icon = HugeIcons.LeftToRightListBullet,
                    index = 1,
                    count = 4,
                    onClick = onShowOverview,
                )
                MenuItem(
                    text = stringResource(
                        if (excludedFromMemory) R.string.chat_page_allow_memory else R.string.chat_page_exclude_memory
                    ),
                    icon = HugeIcons.Brain02,
                    index = 2,
                    count = 4,
                    available = true,
                    onClick = { onMemoryExclusionChange(!excludedFromMemory) },
                )
                MenuItem(
                    text = stringResource(R.string.export_title),
                    icon = HugeIcons.Share04,
                    index = 3,
                    count = 4,
                    onClick = onExport,
                )
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 1, count = 2)) {
                MenuItem(
                    text = stringResource(R.string.delete),
                    icon = HugeIcons.Delete01,
                    index = 0,
                    count = 1,
                    destructive = true,
                    onClick = onDelete,
                )
            }
        }
    }
}
