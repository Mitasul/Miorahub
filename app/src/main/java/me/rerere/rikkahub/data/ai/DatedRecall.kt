package me.rerere.rikkahub.data.ai

import kotlinx.datetime.toJavaLocalDate
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.canReference
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import java.time.LocalDate
import kotlin.uuid.Uuid

private val recallQuestion = Regex(
    """(?i)(?:我|咱)[^\n。！？?!]{0,18}(?:在哪|去[了過过的]?哪|到[了過过]?哪|""" +
        """(?:吃|[干幹]|做|[说說]|提|去|[买買])(?:了|[过過]|的)?(?:什[么麼]|[啥谁誰])|有什[么麼]安排)""" +
        """|(?:[还還]?[记記]得|回[顾顧]一下|回想一下)[^\n。！？?!]{0,8}我(?:今|昨|前|早|[刚剛]|上次|之前)""" +
        """|\b(?:where (?:was i|did i go|am i)|what (?:did i (?:do|eat|say|buy|tell you)|have i done))\b"""
)
private val planning = Regex(
    """(?i)[应應][该該]|[该該]去|打算|[计計][划劃]|建[议議]|推荐|推薦|明天|假如|假[设設]|如果|怎[么麼]去|\b(?:tomorrow|should|could|suppose|imagine)\b"""
)
private val todayWords = Regex("""(?i)今天|今日|今早|今晚|[刚剛]才|早上|上午|下午|晚上|\b(?:today|this morning|this afternoon|tonight)\b""")
private val yesterdayWords = Regex("""(?i)昨天|昨日|昨晚|\byesterday\b""")
private val locationQuestion = Regex("""(?i)在哪|[去到][了過过的]?哪|\bwhere\b""")
private val locationStatement = Regex(
    """(?i)(?:我|今[天早晚]|[刚剛]才|[现現]在|下午|上午|早上|晚上|昨天|昨日|目前).{0,12}(?:在|到|去|位[于於]|出差|[来來]了|回到|身[处處])""" +
        """|^[刚剛]到|\b(?:i|i['’]m|we)\b.{0,18}\b(?:at|in|visited|arrived|went|traveled|staying|near)\b"""
)
private val eventStatement = Regex(
    """(?i)我|咱|出差|[刚剛]到|[刚剛]才|[这這]会[儿兒]|前天|\b(?:i|i['’]m|my|we)\b"""
)
internal fun isRecallQuestion(text: String): Boolean =
    text.length <= 160 && recallQuestion.containsMatchIn(text) && !planning.containsMatchIn(text)

/** 只在组装当前请求时给提问附上原话，不修改原消息或记忆文件。 */
class DatedRecall internal constructor(private val questionId: Uuid, private val excerpt: String) {
    internal fun attachTo(messages: List<UIMessage>): List<UIMessage> = messages.map { message ->
        if (message.id != questionId || !message.isUserStatement) message else message.copy(
            parts = listOf(UIMessagePart.Text(excerpt)) + message.parts
        )
    }
}

internal suspend fun Settings.recallFor(
    assistant: Assistant,
    conversation: Conversation,
    question: UIMessage?,
    today: LocalDate = LocalDate.now(),
    recent: suspend () -> List<Conversation>,
): DatedRecall? {
    if (!assistant.enableRecentChatsReference || question == null || !question.isUserStatement) return null
    val query = question.toText()
    if (!isRecallQuestion(query) || excludesFromMemory(conversation)) return null
    val day = when {
        "前天" in query -> today.minusDays(2)
        yesterdayWords.containsMatchIn(query) -> today.minusDays(1)
        todayWords.containsMatchIn(query) -> today
        else -> null
    }
    val where = locationQuestion.containsMatchIn(query)
    val samples = recent().asSequence()
        .filter { canReference(it, assistant.id, conversation.id) }
        .flatMap { it.currentMessages.asSequence() }
        .filter { it.isUserStatement }
        .filter {
            val date = it.createdAt.date.toJavaLocalDate()
            if (day != null) date == day else !date.isBefore(today.minusDays(6)) && !date.isAfter(today)
        }
        .mapNotNull {
            val text = it.toText()
            val trimmed = text.trimEnd()
            val matches = trimmed.isNotEmpty() && text.length <= 400 && !isRecallQuestion(text) &&
                !trimmed.endsWith('?') && !trimmed.endsWith('？') && if (where) {
                    locationStatement.containsMatchIn(text)
                } else {
                    eventStatement.containsMatchIn(text) || todayWords.containsMatchIn(text) ||
                        yesterdayWords.containsMatchIn(text)
                }
            if (matches) it to text else null
        }
        .sortedByDescending { it.first.createdAt }
        .take(6)
        .toList()
    if (samples.isEmpty()) return null
    val evidence = buildJsonArray {
        samples.forEach { (sample, text) ->
            add(buildJsonObject {
                put("local_time", sample.createdAt.toString())
                put("text", text)
            })
        }
    }
    return DatedRecall(
        question.id,
        "Today is $today. Earlier user messages with local timestamps for temporal context:\n$evidence\n\n",
    )
}
