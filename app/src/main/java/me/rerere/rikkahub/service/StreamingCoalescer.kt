package me.rerere.rikkahub.service

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.ui.UIMessagePart
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.uuid.Uuid

/**
 * 在后台协程对亚帧级（默认 16ms 内）连续涌入的纯流式文本/推理增量事件做合并，
 * 避免单个 TCP 包解出十几个 SSE chunk 时连续抢占主线程复制整份会话消息列表；
 * 首包输出、工具执行完成、待审批工具、重试与结束事件均保持零延迟立即下发。
 */
internal fun Flow<AgentEvent>.coalesceStreamingUpdates(
    intervalMs: Long = 16L,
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
                val mustFlushImmediately =
                    intervalMs <= 0L ||
                        seenMessageId != event.message.id ||
                        event.message.parts.lastOrNull()?.let {
                            it is UIMessagePart.Tool && (it.isExecuted || it.isPending)
                        } == true ||
                        event.message.getTools().any { it.isPending }

                mutex.withLock {
                    if (mustFlushImmediately) {
                        emitNowLocked(event)
                    } else {
                        val elapsedMs = lastEmitMark?.elapsedNow()?.inWholeMilliseconds ?: intervalMs
                        if (elapsedMs >= intervalMs && pending == null) {
                            emitNowLocked(event)
                        } else {
                            pending = event
                            if (flushJob == null) {
                                val waitMs = (intervalMs - elapsedMs).coerceIn(1L, intervalMs)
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
