package me.rerere.rikkahub.data.ai.transformers

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

private const val OPEN_THINK_TAG = "<think>"
private const val CLOSE_THINK_TAG = "</think>"

// 部分供应商不会返回reasoning parts, 所以需要这个transformer
object ThinkTagTransformer : OutputMessageTransformer {
    // 缓存流式期间某条消息首次闭合 </think> 的时间，避免正文流式阶段每帧生成新的 finishedAt 导致思考卡片反复重组
    private val closedAtCache = ConcurrentHashMap<Uuid, Instant>()

    override suspend fun visualTransform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        return messages.transformThinkTags(
            now = Clock.System.now(),
            generationFinished = false,
            closedAtCache = closedAtCache,
        )
    }

    override suspend fun onGenerationFinish(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        val now = Clock.System.now()
        return messages.transformThinkTags(
            now = now,
            generationFinished = true,
            closedAtCache = closedAtCache,
        ).also {
            messages.forEach { msg -> closedAtCache.remove(msg.id) }
            if (closedAtCache.size > 64) closedAtCache.clear()
        }
    }
}

internal fun List<UIMessage>.transformThinkTags(
    now: Instant,
    generationFinished: Boolean,
    closedAtCache: ConcurrentHashMap<Uuid, Instant>? = null,
): List<UIMessage> = map { message ->
    if (message.role != MessageRole.ASSISTANT) {
        return@map message
    }
    if (message.hasPart<UIMessagePart.Reasoning>()) {
        return@map if (generationFinished) {
            message.copy(
                parts = message.parts.map { part ->
                    if (part is UIMessagePart.Reasoning && part.finishedAt == null) {
                        part.copy(finishedAt = now)
                    } else {
                        part
                    }
                }
            )
        } else {
            message
        }
    }

    val textPartIndex = message.parts.indexOfFirst { part ->
        part is UIMessagePart.Text && part.text.isNotBlank()
    }
    val textPart = message.parts.getOrNull(textPartIndex) as? UIMessagePart.Text
        ?: return@map message
    val text = textPart.text
    var firstNonWs = 0
    while (firstNonWs < text.length && text[firstNonWs].isWhitespace()) firstNonWs++
    if (!text.startsWith(OPEN_THINK_TAG, firstNonWs)) return@map message

    val contentStart = firstNonWs + OPEN_THINK_TAG.length
    val closeIdx = text.indexOf(CLOSE_THINK_TAG, contentStart)
    val hasClosingTag = closeIdx >= 0

    val reasoningText = if (hasClosingTag) {
        text.substring(contentStart, closeIdx).trim()
    } else {
        text.substring(contentStart).trim()
    }
    val finishedAt = when {
        hasClosingTag -> closedAtCache?.getOrPut(message.id) { now } ?: now
        generationFinished -> now
        else -> null
    }
    val reasoning = UIMessagePart.Reasoning(
        reasoning = reasoningText,
        createdAt = message.createdAt.toInstant(timeZone = TimeZone.currentSystemDefault()),
        finishedAt = finishedAt,
    )
    val remainingText = if (hasClosingTag) {
        text.substring(closeIdx + CLOSE_THINK_TAG.length)
    } else {
        ""
    }
    val strippedText = textPart.copy(text = remainingText)

    message.copy(
        parts = buildList {
            addAll(message.parts.subList(0, textPartIndex))
            add(reasoning)
            add(strippedText)
            addAll(message.parts.subList(textPartIndex + 1, message.parts.size))
        }
    )
}
