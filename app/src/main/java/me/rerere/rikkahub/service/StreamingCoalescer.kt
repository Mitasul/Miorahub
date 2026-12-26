package me.rerere.rikkahub.service

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.uuid.Uuid

/**
 * 根据当前正在流式增长的尾部块体量自适应调整帧合并窗口（绝不拆字延迟，始终直出最新完整文本）：
 * - 短回复 / 刚起步阶段（< 400 字）使用 24ms（~42fps），保证首段丝滑跟手且不与后台 Markdown 解析线程互相踩踏；
 * - 中长正文随体量平滑过渡至 32ms / 40ms / 48ms，为主线程 StaticLayout 测量与渲染预留充裕帧预算，彻底杜绝掉帧。
 */
internal fun adaptiveStreamingIntervalMs(message: UIMessage): Long {
    return when (val tail = message.parts.lastOrNull()) {
        is UIMessagePart.Reasoning -> if (tail.reasoning.length < 1200) 24L else 32L
        is UIMessagePart.Text -> {
            val len = tail.text.length
            when {
                len < 400 -> 24L
                len < 1800 -> 32L
                len < 4500 -> 40L
                else -> 48L
            }
        }
        else -> 24L
    }
}

/**
 * 在后台协程对连续涌入的纯流式文本/推理增量事件做帧对齐合并，
 * 避免高频 SSE chunk（或过短的 8ms 窗口）连续抢占主线程并与 BetterMarkdown 后台解析产生双倍异相重组；
 * 首包输出、慢速间隔到达的分块、工具执行完成、待审批工具、重试与结束事件均保持零延迟立即下发。
 *
 * @param intervalMs 固定合并窗口（毫秒）；默认传 `null` 时启用按消息体量动态调整的 [adaptiveStreamingIntervalMs]。
 */
internal fun Flow<AgentEvent>.coalesceStreamingUpdates(
    intervalMs: Long? = null,
    timeSource: TimeSource = TimeSource.Monotonic,
): Flow<AgentEvent> = channelFlow {
    val mutex = Mutex()
    var pending: AgentEvent.MessageUpdated? = null
    var flushJob: Job? = null
    var lastEmitMark: TimeMark? = null
    var seenMessageId: Uuid? = null

    suspend fun emitNowLocked(event: AgentEvent.MessageUpdated) {
        flushJob?.cancel()
        flushJob = null
        pending = null
        seenMessageId = event.message.id
        lastEmitMark = timeSource.markNow()
        send(event)
    }

    collect { event ->
        when (event) {
            is AgentEvent.MessageUpdated -> {
                val windowMs = intervalMs ?: adaptiveStreamingIntervalMs(event.message)
                val mustFlushImmediately =
                    windowMs <= 0L ||
                        seenMessageId != event.message.id ||
                        event.message.parts.lastOrNull()?.let {
                            it is UIMessagePart.Tool && (it.isExecuted || it.isPending)
                        } == true ||
                        event.message.getTools().any { it.isPending }

                mutex.withLock {
                    if (mustFlushImmediately) {
                        emitNowLocked(event)
                    } else {
                        val elapsedMs = lastEmitMark?.elapsedNow()?.inWholeMilliseconds ?: windowMs
                        if (elapsedMs >= windowMs && pending == null) {
                            emitNowLocked(event)
                        } else {
                            pending = event
                            if (flushJob == null) {
                                val waitMs = (windowMs - elapsedMs).coerceIn(1L, windowMs)
                                flushJob = launch {
                                    delay(waitMs)
                                    mutex.withLock {
                                        val next = pending
                                        flushJob = null
                                        if (next != null) {
                                            pending = null
                                            seenMessageId = next.message.id
                                            lastEmitMark = timeSource.markNow()
                                            send(next)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            is AgentEvent.Retrying,
            is AgentEvent.Finished -> {
                mutex.withLock {
                    flushJob?.cancel()
                    flushJob = null
                    val leftover = pending
                    pending = null
                    if (leftover != null) {
                        seenMessageId = leftover.message.id
                        lastEmitMark = timeSource.markNow()
                        send(leftover)
                    }
                    send(event)
                }
            }
        }
    }

    mutex.withLock {
        flushJob?.cancel()
        flushJob = null
        val leftover = pending
        pending = null
        if (leftover != null) {
            send(leftover)
        }
    }
}
