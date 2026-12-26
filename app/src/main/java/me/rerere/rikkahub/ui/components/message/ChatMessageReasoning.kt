package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Idea01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.ChainOfThoughtStyle
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.replaceRegexes
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.richtext.SelectableContent
import me.rerere.rikkahub.ui.components.ui.ChainOfThoughtScope
import me.rerere.rikkahub.ui.components.ui.stepIconTint
import me.rerere.rikkahub.ui.components.ui.stepLabelColor
import me.rerere.rikkahub.ui.components.ui.stepLabelTextStyle
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.modifier.shimmer
import me.rerere.rikkahub.utils.extractThinkingTitle
import kotlin.time.Clock

private const val PREVIEW_TAIL_MAX_CHARS = 720
private const val PREVIEW_TAIL_MAX_LINES = 12

enum class ReasoningCardState(val expanded: Boolean) {
    Collapsed(false),
    Preview(true),
    Expanded(true),
}

@Stable
private class ReasoningState(
    initialTenths: Int,
) {
    var expandState by mutableStateOf(ReasoningCardState.Collapsed)
    var durationTenths by mutableIntStateOf(initialTenths)

    fun onExpandedChange(nextExpanded: Boolean, loading: Boolean) {
        expandState = if (loading) {
            if (nextExpanded) ReasoningCardState.Expanded else ReasoningCardState.Preview
        } else {
            if (nextExpanded) ReasoningCardState.Expanded else ReasoningCardState.Collapsed
        }
    }
}

@Composable
private fun rememberReasoningState(
    reasoning: UIMessagePart.Reasoning,
    previewWhileLoading: Boolean,
): Pair<ReasoningState, Boolean> {
    val settings = LocalSettings.current
    val loading = reasoning.finishedAt == null

    val state = remember(reasoning.createdAt) {
        val elapsed = reasoning.finishedAt?.let { it - reasoning.createdAt }
            ?: (Clock.System.now() - reasoning.createdAt)
        ReasoningState(
            initialTenths = (elapsed.inWholeMilliseconds / 100L).coerceAtLeast(0L).toInt(),
        )
    }

    val hasReasoningText = reasoning.reasoning.isNotEmpty()
    LaunchedEffect(hasReasoningText, loading) {
        if (loading) {
            if (hasReasoningText &&
                !state.expandState.expanded &&
                settings.displaySetting.showThinkingContent &&
                previewWhileLoading
            ) {
                state.expandState = ReasoningCardState.Preview
            }
        } else {
            if (state.expandState.expanded) {
                state.expandState = if (settings.displaySetting.autoCloseThinking)
                    ReasoningCardState.Collapsed
                else
                    ReasoningCardState.Expanded
            }
        }
    }

    LaunchedEffect(loading) {
        if (loading) {
            while (isActive) {
                val elapsed = (reasoning.finishedAt ?: Clock.System.now()) - reasoning.createdAt
                state.durationTenths = (elapsed.inWholeMilliseconds / 100L).coerceAtLeast(0L).toInt()
                delay(100)
            }
        } else {
            val elapsed = (reasoning.finishedAt ?: Clock.System.now()) - reasoning.createdAt
            state.durationTenths = (elapsed.inWholeMilliseconds / 100L).coerceAtLeast(0L).toInt()
        }
    }

    return state to loading
}

/**
 * 思考预览视口（上限 [maxHeight]）：
 * - 单次布局直接底对齐放置最新内容，无需挂载 `verticalScroll(scrollState)` 与跨帧 `scrollTo(max)`，
 *   既消除了无限高全量测量，又在尾部滑窗裁掉顶部不可见旧行时保持底部可见行像素坐标 0 偏移；
 * - 渐隐遮罩对短文本高度做安全限幅，防止只有 1~2 行时渐变停靠点反转。
 */
private fun Modifier.reasoningPreviewViewport(
    maxHeight: Dp,
    fadeHeight: Float,
): Modifier = this
    .clipToBounds()
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val stop = if (size.height > 0f) (fadeHeight / size.height).coerceIn(0f, 0.45f) else 0f
        val brush = Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                stop to Color.Black,
                (1f - stop) to Color.Black,
                1.0f to Color.Transparent,
            ),
            startY = 0f,
            endY = size.height.coerceAtLeast(1f),
        )
        onDrawWithContent {
            drawContent()
            if (size.height > 0f && stop > 0f) {
                drawRect(
                    brush = brush,
                    size = Size(size.width, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
    }
    .layout { measurable, constraints ->
        val maxPx = maxHeight.roundToPx().coerceAtMost(constraints.maxHeight)
        val placeable = measurable.measure(
            constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        )
        val height = placeable.height.coerceIn(constraints.minHeight, maxPx)
        layout(placeable.width, height) {
            val y = (height - placeable.height).coerceAtMost(0)
            placeable.placeRelative(0, y)
        }
    }

/**
 * 预览态仅需展示底部 100.dp（约 4~6 行）：按换行边界截取最近尾部窗口，并补齐截点之前未闭合的代码围栏，
 * 使长思考链从第 1 行到第 10000 行的排版耗时恒定为 O(1)。用户点击展开后立即渲染完整思考全文。
 */
internal fun previewReasoningTail(
    text: String,
    maxChars: Int = PREVIEW_TAIL_MAX_CHARS,
    maxLines: Int = PREVIEW_TAIL_MAX_LINES,
): String {
    if (text.length <= maxChars) return text

    var lineCount = 0
    var idx = text.length
    val minStart = (text.length - maxChars).coerceAtLeast(0)
    while (idx > minStart && lineCount < maxLines) {
        val prevNl = text.lastIndexOf('\n', idx - 1)
        if (prevNl < 0) {
            idx = 0
            break
        }
        idx = prevNl + 1
        lineCount++
    }
    if (idx <= 0) return text
    if (idx > minStart) {
        val prevNl = text.lastIndexOf('\n', minStart)
        idx = if (prevNl >= 0) prevNl + 1 else 0
    }
    if (idx <= 0) return text

    val tail = text.substring(idx)
    val openFence = findUnclosedCodeFenceBefore(text, idx)
    return if (openFence != null) "$openFence\n$tail" else tail
}

private fun findUnclosedCodeFenceBefore(text: String, limit: Int): String? {
    val firstBacktick = text.indexOf("```")
    val firstTilde = text.indexOf("~~~")
    if ((firstBacktick < 0 || firstBacktick >= limit) && (firstTilde < 0 || firstTilde >= limit)) {
        return null
    }
    var openFenceChar = '\u0000'
    var openFenceLen = 0
    var openFenceHeader: String? = null
    var lineStart = 0
    while (lineStart < limit) {
        val nl = text.indexOf('\n', lineStart)
        val lineEnd = if (nl < 0 || nl > limit) limit else nl
        var p = lineStart
        var spaces = 0
        while (p < lineEnd && text[p] == ' ' && spaces < 4) {
            p++
            spaces++
        }
        if (spaces < 4 && p + 3 <= lineEnd && (text[p] == '`' || text[p] == '~')) {
            val ch = text[p]
            var run = 0
            while (p + run < lineEnd && text[p + run] == ch) run++
            if (run >= 3) {
                if (openFenceLen == 0) {
                    val info = text.substring(p + run, lineEnd).trimEnd('\r')
                    if (ch != '`' || '`' !in info) {
                        openFenceChar = ch
                        openFenceLen = run
                        openFenceHeader = text.substring(p, lineEnd).trimEnd('\r')
                    }
                } else if (ch == openFenceChar && run >= openFenceLen) {
                    var rest = p + run
                    while (rest < lineEnd && (text[rest] == ' ' || text[rest] == '\t' || text[rest] == '\r')) rest++
                    if (rest == lineEnd) {
                        openFenceChar = '\u0000'
                        openFenceLen = 0
                        openFenceHeader = null
                    }
                }
            }
        }
        lineStart = if (nl < 0 || nl >= limit) limit else nl + 1
    }
    return openFenceHeader
}

@Composable
private fun ReasoningContent(
    reasoning: UIMessagePart.Reasoning,
    assistant: Assistant?,
    expandState: ReasoningCardState,
    fadeHeight: Float,
    loading: Boolean,
) {
    val isPreview = expandState == ReasoningCardState.Preview
    val fontSizeRatio = LocalSettings.current.displaySetting.fontSizeRatio
    val bodySmall = MaterialTheme.typography.bodySmall
    val reasoningTextStyle = bodySmall.copy(
        fontSize = bodySmall.fontSize * fontSizeRatio,
        lineHeight = bodySmall.lineHeight * fontSizeRatio,
        fontFamily = LocalTextStyle.current.fontFamily,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isPreview) {
                    Modifier.reasoningPreviewViewport(maxHeight = 100.dp, fadeHeight = fadeHeight)
                } else {
                    Modifier
                }
            )
    ) {
        val rawReasoning = remember(reasoning.reasoning, assistant) {
            reasoning.reasoning.replaceRegexes(
                assistant = assistant,
                scope = AssistantAffectScope.ASSISTANT,
                visual = true,
            )
        }
        val displayReasoning = if (isPreview) {
            remember(rawReasoning) { previewReasoningTail(rawReasoning) }
        } else {
            rawReasoning
        }
        // 流式思考期间关闭选择容器，避免几十上百个 BetterText 节点每帧触发 onGloballyPositioned；思考结束后立即可选
        SelectableContent(enabled = !loading && !isPreview) {
            MarkdownBlock(
                content = displayReasoning,
                style = reasoningTextStyle,
                streaming = loading,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun ChainOfThoughtScope.ChatMessageReasoningStep(
    reasoning: UIMessagePart.Reasoning,
    model: Model?,
    assistant: Assistant?,
    fadeHeight: Float = 64f,
    collapsedAdaptiveWidth: Boolean = false,
) {
    // 文本样式默认收起，生成中也不自动展开预览
    val previewWhileLoading = style == ChainOfThoughtStyle.CARD
    val (state, loading) = rememberReasoningState(
        reasoning = reasoning,
        previewWhileLoading = previewWhileLoading,
    )
    val thinkingTitle = if (loading) {
        remember(reasoning.reasoning) { reasoning.reasoning.extractThinkingTitle() }
    } else {
        null
    }
    val showThinkingTitle = loading && thinkingTitle != null
    val chatFontFamily = LocalTextStyle.current.fontFamily

    ControlledChainOfThoughtStep(
        expanded = state.expandState == ReasoningCardState.Expanded,
        // 不预览时，生成中收起就直接收起，而不是退回预览
        onExpandedChange = { state.onExpandedChange(it, loading && previewWhileLoading) },
        icon = {
            Icon(
                imageVector = HugeIcons.Idea01,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = stepIconTint(cardTint = MaterialTheme.colorScheme.secondary),
            )
        },
        label = {
            if (showThinkingTitle) {
                ReasoningTitle(
                    title = thinkingTitle!!,
                    style = stepLabelTextStyle.copy(fontFamily = chatFontFamily),
                    color = stepLabelColor(),
                )
            } else {
                Text(
                    text = stringResource(
                        R.string.deep_thinking_seconds,
                        state.durationTenths / 10f
                    ),
                    style = stepLabelTextStyle.copy(fontFamily = chatFontFamily),
                    color = stepLabelColor(),
                    modifier = Modifier.shimmer(isLoading = loading),
                )
            }
        },
        extra = {
            if (showThinkingTitle && state.durationTenths > 0) {
                Text(
                    text = "${state.durationTenths / 10f}s",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = chatFontFamily),
                    color = stepLabelColor(),
                    modifier = Modifier.shimmer(isLoading = loading),
                )
            }
        },
        collapsedAdaptiveWidth = collapsedAdaptiveWidth,
        contentVisible = state.expandState != ReasoningCardState.Collapsed,
        content = {
            ReasoningContent(
                reasoning = reasoning,
                assistant = assistant,
                expandState = state.expandState,
                fadeHeight = fadeHeight,
                loading = loading,
            )
        },
    )
}


@Composable
private fun ReasoningTitle(title: String, style: TextStyle, color: Color) {
    AnimatedContent(
        targetState = title,
        transitionSpec = {
            (slideInVertically { height -> height } + fadeIn()).togetherWith(
                slideOutVertically { height -> -height } + fadeOut()
            )
        }
    ) {
        Text(
            text = it,
            style = style,
            color = color,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .shimmer(true),
        )
    }
}
