package me.rerere.rikkahub.ui.pages.chat

import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiBrain01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Pin
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Context
import androidx.paging.PagingData
import androidx.paging.compose.LazyPagingItems
import androidx.paging.insertSeparators
import androidx.paging.map
import androidx.paging.compose.itemKey
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.ConversationSortOrder
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.theme.extendColors
import me.rerere.rikkahub.utils.toLocalString
import java.time.LocalDate
import java.time.ZoneId
import kotlin.uuid.Uuid

/**
 * Represents different types of items in the conversation list
 */
sealed class ConversationListItem {
    data class DateHeader(
        val date: LocalDate,
        val label: String,
        val sortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
    ) : ConversationListItem()
    data object PinnedHeader : ConversationListItem()
    data class Item(
        val conversation: Conversation
    ) : ConversationListItem()
}

/** 会话在列表里归入哪一天：按创建时间排序时以创建日期分组，否则以更新日期分组 */
fun Conversation.sortDate(sortOrder: ConversationSortOrder): LocalDate {
    val instant = when (sortOrder) {
        ConversationSortOrder.UPDATE_TIME -> updateAt
        ConversationSortOrder.CREATE_TIME -> createAt
    }
    return instant.atZone(ZoneId.systemDefault()).toLocalDate()
}

/** 日期分组标题：今天、昨天，更早的显示日期（跨年时带年份） */
fun Context.conversationDateLabel(date: LocalDate): String {
    val today = LocalDate.now()
    return when (date) {
        today -> getString(R.string.chat_page_today)
        today.minusDays(1) -> getString(R.string.chat_page_yesterday)
        else -> date.toLocalString(date.year != today.year)
    }
}

/** 给按「置顶优先、再按时间」排好序的会话插入置顶标题和日期分组标题 */
fun PagingData<Conversation>.withConversationHeaders(
    sortOrder: ConversationSortOrder,
    dateLabel: (LocalDate) -> String,
): PagingData<ConversationListItem> = map { ConversationListItem.Item(it) }
    .insertSeparators<ConversationListItem.Item, ConversationListItem> { before, after ->
        when {
            after == null -> null
            after.conversation.isPinned -> {
                if (before == null) ConversationListItem.PinnedHeader else null
            }

            else -> {
                val afterDate = after.conversation.sortDate(sortOrder)
                val sameGroup = before != null &&
                    !before.conversation.isPinned &&
                    before.conversation.sortDate(sortOrder) == afterDate
                if (sameGroup) {
                    null
                } else {
                    ConversationListItem.DateHeader(
                        date = afterDate,
                        label = dateLabel(afterDate),
                        sortOrder = sortOrder,
                    )
                }
            }
        }
    }

@Composable
fun ColumnScope.ConversationList(
    currentConversationId: Uuid,
    conversations: LazyPagingItems<ConversationListItem>,
    subAgentsByParent: Map<Uuid, List<Conversation>> = emptyMap(),
    conversationJobs: Collection<Uuid>,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
    selectedIds: Set<Uuid> = emptySet(),
    onToggleSelect: (Conversation) -> Unit = {},
    onEnterSelectionMode: (Conversation) -> Unit = {},
    header: (@Composable () -> Unit)? = null,
    onClick: (Conversation) -> Unit = {},
) {
    var hasScrolledToCurrent by remember(currentConversationId) { mutableStateOf(false) }
    val expandedOverrides = remember { mutableStateMapOf<Uuid, Boolean>() }
    // 列表顶部若放了 header，会话项在 LazyColumn 中的位置要往后挪一位
    val headerCount = if (header != null) 1 else 0

    LaunchedEffect(currentConversationId, conversations.itemCount, hasScrolledToCurrent) {
        if (hasScrolledToCurrent) return@LaunchedEffect
        val itemIndex = conversations.itemSnapshotList.items.indexOfFirst { entry ->
            val conv = (entry as? ConversationListItem.Item)?.conversation ?: return@indexOfFirst false
            conv.id == currentConversationId ||
                subAgentsByParent[conv.id]?.any { it.id == currentConversationId } == true
        }
        if (itemIndex >= 0) {
            val currentIndex = itemIndex + headerCount
            val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == currentIndex }
            if (!isVisible) {
                listState.scrollToItem(currentIndex)
            }
            hasScrolledToCurrent = true
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (header != null) {
            item(key = "header", contentType = "header") {
                header()
            }
        }

        if (conversations.itemCount == 0) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Text(
                        text = stringResource(id = R.string.chat_page_no_conversations),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }

        items(
            count = conversations.itemCount,
            key = conversations.itemKey { item ->
                when (item) {
                    // key 带上排序方式，避免切换排序后列表锚定到另一种排序下的同日期分组而发生跳动
                    is ConversationListItem.DateHeader -> "date_${item.sortOrder}_${item.date}"
                    is ConversationListItem.PinnedHeader -> "pinned_header"
                    is ConversationListItem.Item -> item.conversation.id.toString()
                }
            },
            contentType = { index ->
                when (conversations.peek(index)) {
                    is ConversationListItem.DateHeader -> "date_header"
                    is ConversationListItem.PinnedHeader -> "pinned_header"
                    is ConversationListItem.Item -> "conversation_item"
                    null -> "placeholder"
                }
            },
        ) { index ->
            when (val item = conversations[index]) {
                is ConversationListItem.DateHeader -> {
                    DateHeaderItem(
                        label = item.label,
                        modifier = Modifier.animateItem()
                    )
                }

                is ConversationListItem.PinnedHeader -> {
                    PinnedHeader(
                        modifier = Modifier.animateItem()
                    )
                }

                is ConversationListItem.Item -> {
                    val parent = item.conversation
                    val children = subAgentsByParent[parent.id].orEmpty()
                    val anyChildGenerating = children.any { it.id in conversationJobs }
                    val anyChildSelected = children.any { it.id == currentConversationId }
                    // 有新的子 Agent 正在运行时自动展开，让用户第一时间看到新产生的小对话
                    LaunchedEffect(parent.id, children.size, anyChildGenerating) {
                        if (anyChildGenerating) {
                            expandedOverrides[parent.id] = true
                        }
                    }
                    val defaultExpanded = parent.id == currentConversationId || anyChildSelected || anyChildGenerating
                    val expanded = expandedOverrides[parent.id] ?: defaultExpanded

                    Column(modifier = Modifier.animateItem()) {
                        ConversationItem(
                            conversation = parent,
                            selected = parent.id == currentConversationId,
                            selectionMode = selectionMode,
                            checked = parent.id in selectedIds,
                            onToggleSelect = onToggleSelect,
                            onEnterSelectionMode = onEnterSelectionMode,
                            loading = parent.id in conversationJobs,
                            subAgentCount = children.size,
                            subAgentsExpanded = expanded,
                            subAgentsGenerating = anyChildGenerating,
                            onToggleSubAgents = if (children.isNotEmpty()) {
                                { expandedOverrides[parent.id] = !expanded }
                            } else {
                                null
                            },
                            onClick = onClick,
                        )
                        if (children.isNotEmpty()) {
                            AnimatedVisibility(visible = expanded) {
                                val guideColor = MaterialTheme.colorScheme.outlineVariant
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 18.dp, top = 3.dp, bottom = 2.dp)
                                        .drawBehind {
                                            val strokeWidth = 1.5.dp.toPx()
                                            drawRoundRect(
                                                color = guideColor,
                                                topLeft = Offset(2.dp.toPx(), 4.dp.toPx()),
                                                size = Size(strokeWidth, (size.height - 8.dp.toPx()).coerceAtLeast(0f)),
                                                cornerRadius = CornerRadius(strokeWidth, strokeWidth),
                                            )
                                        }
                                        .padding(start = 10.dp),
                                ) {
                                    children.forEach { child ->
                                        SubAgentConversationItem(
                                            conversation = child,
                                            selected = child.id == currentConversationId,
                                            selectionMode = selectionMode,
                                            checked = child.id in selectedIds,
                                            loading = child.id in conversationJobs,
                                            onToggleSelect = onToggleSelect,
                                            onEnterSelectionMode = onEnterSelectionMode,
                                            onClick = onClick,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                null -> {
                    // Placeholder for loading state
                }
            }
        }
    }
}

@Composable
private fun DateHeaderItem(
    label: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun PinnedHeader(
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = HugeIcons.Pin,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = stringResource(R.string.pinned_chats),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun ConversationItem(
    conversation: Conversation,
    selected: Boolean,
    selectionMode: Boolean = false,
    checked: Boolean = false,
    onToggleSelect: (Conversation) -> Unit = {},
    onEnterSelectionMode: (Conversation) -> Unit = {},
    loading: Boolean,
    subAgentCount: Int = 0,
    subAgentsExpanded: Boolean = false,
    subAgentsGenerating: Boolean = false,
    onToggleSubAgents: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: (Conversation) -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focusManager = LocalFocusManager.current
    val backgroundColor = when {
        selectionMode && checked -> MaterialTheme.colorScheme.secondaryContainer
        !selectionMode && selected -> MaterialTheme.colorScheme.surfaceColorAtElevation(8.dp)
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50f))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = {
                    if (selectionMode) {
                        onToggleSelect(conversation)
                    } else {
                        onClick(conversation)
                    }
                },
                onLongClick = {
                    // 长按直接跳出选择模式（若已在选择模式则切换勾选）
                    focusManager.clearFocus(force = true)
                    if (selectionMode) {
                        onToggleSelect(conversation)
                    } else {
                        onEnterSelectionMode(conversation)
                    }
                }
            )
            .background(backgroundColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = conversation.title.ifBlank { stringResource(id = R.string.chat_page_new_message) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            // 子 Agent 子对话折叠/展开胶囊按钮
            if (subAgentCount > 0 && onToggleSubAgents != null) {
                val chevronRotation by animateFloatAsState(
                    targetValue = if (subAgentsExpanded) 90f else 0f,
                    label = "SubAgentsChevron",
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.75f))
                        .clickable(onClick = onToggleSubAgents)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Icon(
                        imageVector = HugeIcons.AiBrain01,
                        contentDescription = stringResource(R.string.chat_page_subagents),
                        modifier = Modifier.size(11.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = subAgentCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!subAgentsExpanded && subAgentsGenerating) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.extendColors.green6)
                                .size(4.dp)
                        )
                    }
                    Icon(
                        imageVector = HugeIcons.ArrowRight01,
                        contentDescription = null,
                        modifier = Modifier
                            .size(11.dp)
                            .graphicsLayer { rotationZ = chevronRotation },
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 置顶图标
            AnimatedVisibility(conversation.isPinned) {
                Icon(
                    imageVector = HugeIcons.Pin,
                    contentDescription = stringResource(R.string.conversation_list_pinned),
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            AnimatedVisibility(loading) {
                val generatingLabel = stringResource(R.string.conversation_list_generating)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.extendColors.green6)
                        .size(4.dp)
                        .semantics {
                            contentDescription = generatingLabel
                        }
                )
            }
            if (selectionMode) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun SubAgentConversationItem(
    conversation: Conversation,
    selected: Boolean,
    selectionMode: Boolean,
    checked: Boolean,
    loading: Boolean,
    onToggleSelect: (Conversation) -> Unit,
    onEnterSelectionMode: (Conversation) -> Unit,
    onClick: (Conversation) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focusManager = LocalFocusManager.current
    val backgroundColor = when {
        selectionMode && checked -> MaterialTheme.colorScheme.secondaryContainer
        !selectionMode && selected -> MaterialTheme.colorScheme.surfaceColorAtElevation(8.dp)
        else -> Color.Transparent
    }
    val textColor = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50f))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = {
                    if (selectionMode) {
                        onToggleSelect(conversation)
                    } else {
                        onClick(conversation)
                    }
                },
                onLongClick = {
                    focusManager.clearFocus(force = true)
                    if (selectionMode) {
                        onToggleSelect(conversation)
                    } else {
                        onEnterSelectionMode(conversation)
                    }
                },
            )
            .background(backgroundColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = HugeIcons.AiBrain01,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = if (selected) MaterialTheme.colorScheme.primary else textColor,
            )
            Text(
                text = conversation.title.ifBlank { stringResource(R.string.chat_page_subagents) },
                style = MaterialTheme.typography.bodySmall,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AnimatedVisibility(loading) {
                val generatingLabel = stringResource(R.string.conversation_list_generating)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.extendColors.green6)
                        .size(4.dp)
                        .semantics {
                            contentDescription = generatingLabel
                        }
                )
            }
            if (selectionMode) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
