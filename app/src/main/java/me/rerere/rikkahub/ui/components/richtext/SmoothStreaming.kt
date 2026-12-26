package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 平滑流式文本状态：
 * @param text 当前帧应当渲染的前缀文本
 * @param isRevealing 是否仍处于流式生成或收尾追赶阶段（为 true 时启用未闭合 Markdown 语法保护与平滑高度过渡）
 */
@Immutable
data class SmoothStreamText(
    val text: String,
    val isRevealing: Boolean,
)

private const val INITIAL_SMOOTH_REVEAL_THRESHOLD = 80
private const val FINISH_SMOOTH_TAIL_LIMIT = 200

/**
 * 计算下一帧应展示到的字符下标（附带剩余小数累加值），保证：
 * 1. 根据待展示缓冲区长度自适应调速：突发分块平滑匀速吐字，高速模型自动提速不积压；
 * 2. 绝不拆散 UTF-16 代理对（Emoji / 扩展汉字）；
 * 3. 连续的 Markdown 边界符（`*`、`` ` ``、`~`、`$`）以及反斜杠转义一次性跨过，避免粗体/代码块围栏在单帧间闪烁。
 */
internal fun computeNextSmoothStep(
    target: String,
    currentLength: Int,
    dtSeconds: Float,
    carry: Float,
    finishing: Boolean,
): Pair<Int, Float> {
    if (currentLength >= target.length) return target.length to 0f
    val remaining = target.length - currentLength
    if (finishing && remaining > FINISH_SMOOTH_TAIL_LIMIT) {
        return target.length to 0f
    }

    val clampedDt = dtSeconds.coerceIn(0.004f, 0.05f)
    val charsPerSecond = if (finishing) {
        maxOf(140f, remaining * 24f)
    } else {
        maxOf(52f, remaining * 15f)
    }

    val totalAdvance = carry + charsPerSecond * clampedDt
    val rawStep = totalAdvance.toInt()
    if (rawStep < 1) {
        return currentLength to totalAdvance
    }

    val nextCarry = (totalAdvance - rawStep).coerceAtLeast(0f)
    val advanced = advanceToSafeBoundary(target, (currentLength + rawStep).coerceAtMost(target.length))
    return advanced to nextCarry
}

internal fun advanceToSafeBoundary(target: String, index: Int): Int {
    var next = index.coerceIn(0, target.length)
    if (next == 0 || next >= target.length) return next

    // 1. 防止拆开 UTF-16 代理对
    if (target[next - 1].isHighSurrogate() && target[next].isLowSurrogate()) {
        next++
        if (next >= target.length) return target.length
    }

    // 2. 防止停在裸反斜杠转义符后一帧
    if (target[next - 1] == '\\' && next < target.length) {
        next++
        if (next < target.length && target[next - 1].isHighSurrogate() && target[next].isLowSurrogate()) {
            next++
        }
        if (next >= target.length) return target.length
    }

    // 3. 连续 Markdown 语法定界符（如 **、```、$$、~~）一次性跨过，避免中间态闪烁
    val lastChar = target[next - 1]
    if (lastChar == '*' || lastChar == '`' || lastChar == '~' || lastChar == '$') {
        var extra = 0
        while (next < target.length && target[next] == lastChar && extra < 4) {
            next++
            extra++
        }
    }

    return next.coerceAtMost(target.length)
}

@Stable
private class SmoothStreamHolder(
    initialContent: String,
    initiallyStreaming: Boolean,
) {
    var everStreamed: Boolean = initiallyStreaming
    var displayedLength by mutableIntStateOf(
        if (initiallyStreaming && initialContent.length in 1..INITIAL_SMOOTH_REVEAL_THRESHOLD) {
            0
        } else {
            initialContent.length
        }
    )
    var lastRevealedPrefix: String = initialContent.substring(0, displayedLength)
}

private fun commonPrefixLength(a: String, b: String): Int {
    val limit = minOf(a.length, b.length)
    var i = 0
    while (i < limit && a[i] == b[i]) i++
    if (i > 0 && i < limit && a[i - 1].isHighSurrogate()) i--
    return i
}

/**
 * 将网络层不均匀到达的流式文本块转换为按帧平滑推进的文本流。
 * - 历史静态消息（初始 `streaming = false`）零状态读取开销、首帧直接完整渲染；
 * - 正在流式生成或刚收尾的最后几个字符按 VSYNC 帧率平滑追赶；
 * - 长文本自动温和降低文本重排频率，兼顾高刷丝滑度与长回复低功耗。
 */
@Composable
fun rememberSmoothStreamingText(
    content: String,
    streaming: Boolean,
): SmoothStreamText {
    val holder = remember { SmoothStreamHolder(content, streaming) }
    if (!streaming && !holder.everStreamed) {
        return SmoothStreamText(text = content, isRevealing = false)
    }

    val currentDisplayed = holder.displayedLength
    val safeLength = when {
        currentDisplayed <= 0 -> 0
        content.length >= currentDisplayed && content.startsWith(holder.lastRevealedPrefix) -> currentDisplayed
        else -> commonPrefixLength(content, holder.lastRevealedPrefix)
    }
    val visibleText = if (safeLength >= content.length) content else content.substring(0, safeLength)
    val isRevealing = streaming || safeLength < content.length

    val currentContent by rememberUpdatedState(content)
    val currentStreaming by rememberUpdatedState(streaming)

    // 常驻单个协程循环，避免高频收到新 chunk 时反复取消 LaunchedEffect 导致 withFrameNanos 中断和 carry 归零冻结
    LaunchedEffect(holder) {
        var lastUpdateNanos = 0L
        var carry = 0f

        snapshotFlow { currentContent to currentStreaming }.collect { ( initialTarget, initialStream ) ->
            if (initialStream) {
                holder.everStreamed = true
            }
            if (!holder.everStreamed) {
                holder.displayedLength = initialTarget.length
                holder.lastRevealedPrefix = initialTarget
                return@collect
            }

            while (true) {
                val target = currentContent
                val isStreamingNow = currentStreaming
                if (isStreamingNow) {
                    holder.everStreamed = true
                }

                // 若正则替换或重试改写了已展示前缀，立即对齐到公共前缀
                if (!target.startsWith(holder.lastRevealedPrefix)) {
                    val aligned = if (isStreamingNow) {
                        advanceToSafeBoundary(target, commonPrefixLength(target, holder.lastRevealedPrefix))
                    } else {
                        target.length
                    }
                    holder.displayedLength = aligned
                    holder.lastRevealedPrefix = target.substring(0, aligned)
                }

                if (!isStreamingNow && target.length - holder.displayedLength > FINISH_SMOOTH_TAIL_LIMIT) {
                    holder.displayedLength = target.length
                    holder.lastRevealedPrefix = target
                    carry = 0f
                    lastUpdateNanos = 0L
                    break
                }

                if (holder.displayedLength >= target.length) {
                    // 已追平当前目标文本：回到外层 snapshotFlow 挂起等待下一批文本到达
                    lastUpdateNanos = 0L
                    break
                }

                val lenSnapshot = holder.displayedLength
                val minIntervalNs = when {
                    lenSnapshot < 1_200 -> 14_000_000L
                    lenSnapshot < 3_500 -> 22_000_000L
                    else -> 30_000_000L
                }

                withFrameNanos { frameNanos ->
                    val frameTarget = currentContent
                    val frameStreaming = currentStreaming
                    if (!frameTarget.startsWith(holder.lastRevealedPrefix)) {
                        val aligned = if (frameStreaming) {
                            advanceToSafeBoundary(frameTarget, commonPrefixLength(frameTarget, holder.lastRevealedPrefix))
                        } else {
                            frameTarget.length
                        }
                        holder.displayedLength = aligned
                        holder.lastRevealedPrefix = frameTarget.substring(0, aligned)
                    }

                    if (holder.displayedLength < frameTarget.length) {
                        val elapsedNs = if (lastUpdateNanos == 0L) minIntervalNs else (frameNanos - lastUpdateNanos)
                        if (elapsedNs >= minIntervalNs) {
                            val dtSeconds = if (lastUpdateNanos == 0L) 0.016f else (elapsedNs / 1_000_000_000f)
                            val (nextLen, nextCarry) = computeNextSmoothStep(
                                target = frameTarget,
                                currentLength = holder.displayedLength,
                                dtSeconds = dtSeconds,
                                carry = carry,
                                finishing = !frameStreaming,
                            )
                            carry = nextCarry
                            lastUpdateNanos = frameNanos
                            if (nextLen != holder.displayedLength) {
                                holder.displayedLength = nextLen
                                holder.lastRevealedPrefix = frameTarget.substring(0, nextLen)
                            }
                        }
                    }
                }
            }
        }
    }

    return SmoothStreamText(text = visibleText, isRevealing = isRevealing)
}

/**
 * 流式输出期间在 Layout 阶段平滑插值容器高度增长，避免换行时整行跳变，
 * 同时不附加 `clipToBounds()`，彻底杜绝末行文字下沿或公式下标被裁切。
 */
fun Modifier.smoothStreamingHeight(active: Boolean): Modifier =
    this then SmoothStreamingHeightElement(active = active)

private data class SmoothStreamingHeightElement(
    val active: Boolean,
) : ModifierNodeElement<SmoothStreamingHeightNode>() {
    override fun create(): SmoothStreamingHeightNode = SmoothStreamingHeightNode(active)

    override fun update(node: SmoothStreamingHeightNode) {
        node.updateActive(active)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "smoothStreamingHeight"
        properties["active"] = active
    }
}

private class SmoothStreamingHeightNode(
    private var active: Boolean,
) : Modifier.Node(), LayoutModifierNode {
    private var targetHeight: Int = -1
    private var heightAnimatable: Animatable<Float, AnimationVector1D>? = null
    private var animJob: Job? = null

    fun updateActive(nextActive: Boolean) {
        active = nextActive
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
        targetHeight = -1
        heightAnimatable = null
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        val measuredHeight = placeable.height
        val anim = heightAnimatable

        if (!active && (anim == null || !anim.isRunning)) {
            targetHeight = measuredHeight
            return layout(placeable.width, measuredHeight) {
                placeable.placeRelative(0, 0)
            }
        }

        if (targetHeight < 0 || !isAttached) {
            targetHeight = measuredHeight
            return layout(placeable.width, measuredHeight) {
                placeable.placeRelative(0, 0)
            }
        }

        if (measuredHeight != targetHeight) {
            val previousTarget = targetHeight
            targetHeight = measuredHeight
            if (active && measuredHeight > previousTarget) {
                val startValue = if (anim != null && anim.isRunning) {
                    anim.value
                } else {
                    previousTarget.toFloat()
                }
                val targetAnim = anim ?: Animatable(startValue).also {
                    heightAnimatable = it
                }
                animJob?.cancel()
                animJob = coroutineScope.launch {
                    if (!targetAnim.isRunning) {
                        targetAnim.snapTo(startValue)
                    }
                    targetAnim.animateTo(
                        targetValue = measuredHeight.toFloat(),
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = 1800f,
                            visibilityThreshold = 0.5f,
                        ),
                    )
                }
            } else {
                animJob?.cancel()
                if (anim != null) {
                    coroutineScope.launch { anim.snapTo(measuredHeight.toFloat()) }
                }
                return layout(placeable.width, measuredHeight) {
                    placeable.placeRelative(0, 0)
                }
            }
        }

        val activeAnim = heightAnimatable
        val currentHeight = if (activeAnim != null && activeAnim.isRunning) {
            activeAnim.value.roundToInt().coerceAtMost(measuredHeight)
        } else {
            measuredHeight
        }
        val layoutHeight = currentHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(placeable.width, layoutHeight) {
            placeable.placeRelative(0, 0)
        }
    }
}
