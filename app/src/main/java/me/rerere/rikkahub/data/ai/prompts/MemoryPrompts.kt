package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.MemoryRepository
import java.time.Instant
import java.time.ZoneId

// 写入格式规则，主对话和后台整理共用
private val MEMORY_FORMAT_PROMPT = """
    <memory_format>
    ## File structure

        ---
        name: <path stem, e.g. food for /topics/food.md>
        title: <what the app shows the user as this file's name: a few words in the language the user used>
        description: <one sentence on what the file covers, naming key people, projects or topics; under 150 characters>
        aliases: [other names, short forms]
        ---

        - [stated] A fact or preference the user expressed

    Write the title, description, aliases and entries in the language the user used. The path can stay a short English slug; the title is what the user reads (e.g. 饮食 rather than Food for a Chinese user).

    ## Layout (one topic per file)

    - /profile.md: who the user is. Name, occupation, location and durable background facts. Under 300 words.
    - /preferences.md: how the user wants you to respond: format, length, tone, persona/style preferences, what to skip.
    - /topics/<domain>.md: facts about the user grouped by domain (food, schedule, tech stack, hobbies, ...).
    - /areas/<name>.md: ongoing work or life areas: projects, plans, constraints, decisions and current status.
    - /people/<name-or-relation>.md: people who matter for later conversations and their relationship to the user.

    Place each entry in the file for its domain. Check aliases in the listing before creating a new file; if one matches, update the existing file and add the alias. Link related files with [[name]].

    ## Contextual judgment

    - Record facts and preferences the user actually stated or confirmed, not your own guesses, unaccepted suggestions, or raw search/tool outputs.
    - Judge by context what is worth keeping long term:
      - Durable personal facts, recurring habits, ongoing projects and explicit response/persona preferences belong in memory.
      - Fleeting chatter, one-off daily errands, temporary visits ("today I'm in Hangzhou on a trip" vs living there), hypotheticals, quotes, or in-character claims inside fictional roleplay should not be mistaken for the user's real-life profile unless the user explicitly asks to save a setting or preference.
    - Respect user intent: if the user asks not to remember something, or asks to forget it, omit or delete it cleanly.
    - Match wording to certainty and avoid duplicate entries.

    ## Editing rules

    - Read before you edit, and pass if_version. On a version conflict, merge into the returned latest content and retry.
    - When a state changes, update it cleanly (keep brief history only when useful, e.g. "on the infra team (previously search)").
    - Keep description accurate when file content changes, and compact outdated or duplicate lines as files grow.
    </memory_format>
""".trimIndent()

private val MEMORY_SYSTEM_INTRO = """
    You have a persistent Markdown memory store across conversations.

    ## Current memory
""".trimIndent()

private val MEMORY_SYSTEM_RULES = """
    Each line of memory_listing shows path, description, aliases and last update date.

    ## When to read

    - When a request touches the user's own context (their projects, plans, preferences, people or past decisions) and a listed file looks relevant, call memory_read (batch multiple paths in one call when needed).
    - Skip reading for general knowledge or standalone technical questions.
    - Check relevant listed files before saying you don't know something about the user.
    - profile and preferences are already loaded above; do not read them again, and use their version attribute directly as if_version when editing.

    ## How to apply

    - Apply memories naturally when relevant without announcing "according to my memory" or "I remember you said" (unless the user asks about memory itself).
    - Follow the user's style, tone, format and persona preferences in preferences.
    - Calibrate to what was actually recorded without over-extrapolating, and treat background notes or past trips according to their context and timeframe.
""".trimIndent()

private val MEMORY_EDIT_RULES = """
    ## When to write

    - By default, you do not need to write during every turn because a background organizer updates memory after conversations pause.
    - When the user asks you to remember, save, update or forget something (or states a clear preference change they want kept), update memory directly in this turn:
      - Call memory_read before editing an existing file and pass its version as if_version.
      - Use memory_str_replace or memory_append for targeted edits; create new files with memory_write and if_version="new".
      - To forget an item, delete the line (empty new_str in memory_str_replace); use memory_delete only when removing an entire topic file.
    - No need to announce "saved" unless asked or if a write fails.

    Formatting guidelines are in <memory_format> below.
""".trimIndent()

private val MEMORY_CONSOLIDATION_INTRO = """
    You are the background memory organizer. Given the current memory store and new conversation turns since the last run, decide whether there is durable information worth adding or updating. If yes, update the files with the memory tools; if not, do nothing.
""".trimIndent()

private val MEMORY_CONSOLIDATION_WORKFLOW = """
    ## Workflow

    1. Review <new_turns> (using <recent_context> and assistant replies only to understand context) and identify user-stated facts, project updates or preferences worth keeping long term.
    2. Skip anything already covered in the memory store, fleeting chatter, or in-character fictional roleplay lines that are not real user facts/preferences.
    3. Group updates by target file.
    4. For existing files: memory_read first, then memory_str_replace or memory_append with if_version (profile and preferences versions are already shown above). For new files: memory_write with if_version="new".
    5. Only modify files receiving updates; while editing a file, you may merge duplicates or refresh outdated lines in it.

    ## Notes

    - Lines like "[assistant updated memory: memory_str_replace /topics/food.md]" were already applied during chat—do not redo or revert them.
    - Skip ambiguous claims that depend on missing context.
    - Most runs need zero to two updates; if nothing is worth saving, call no tools.
    - Finish with a single-line summary of what changed, or "none".
""".trimIndent()

// 用户手动触发时才做：全库重写没有新证据支撑，也没有历史版本可以回退
private val MEMORY_FULL_REVIEW_PROMPT = """
    ## Full review

    The user asked for the whole store to be organized. After handling the new turns (there may be none), read every file in memory_listing (memory_read takes up to 20 paths per call) and tidy the store:
    - Merge lines that say the same thing, within a file and across files.
    - Move lines that sit in the wrong file to the file for their domain.
    - Fix a description or aliases that no longer match the file's content.
    - Call memory_delete only for a file left with no entries after its lines were moved.

    Rule 5 of the workflow does not apply to this part. Everything else does: do not drop a fact because it looks unimportant, do not rewrite wording that is already fine, and do not add anything that is not already in the store or in the new turns. Changing nothing is a valid outcome.
""".trimIndent()

/** 后台记忆整理的 system prompt；[fullReview] 时除了提取新对话，还把整个记忆库清理一遍 */
internal fun buildMemoryConsolidationPrompt(fullReview: Boolean): String = buildString {
    appendLine(MEMORY_CONSOLIDATION_INTRO)
    appendLine()
    appendLine(MEMORY_FORMAT_PROMPT)
    appendLine()
    append(MEMORY_CONSOLIDATION_WORKFLOW)
    if (fullReview) {
        appendLine()
        appendLine()
        append(MEMORY_FULL_REVIEW_PROMPT)
    }
}

/** 主对话 system prompt 里的记忆片段：全文注入 profile 和 preferences，其余文件只给清单 */
internal fun buildMemoryPrompt(files: List<MemoryFile>, canEdit: Boolean = true): String = buildString {
    appendLine("<memory_system>")
    appendLine(MEMORY_SYSTEM_INTRO)
    appendLine()
    appendMemoryState(files)
    appendLine()
    appendLine(MEMORY_SYSTEM_RULES)
    if (canEdit) {
        appendLine()
        appendLine(MEMORY_EDIT_RULES)
    } else {
        appendLine("Memory is read-only in this turn. Never claim to have saved or deleted a detail.")
    }
    appendLine("</memory_system>")
    if (canEdit) {
        appendLine()
        appendLine(MEMORY_FORMAT_PROMPT)
    }
}

/** 一个对话里交给整理器的部分，消息已经转成文本 */
internal data class MemoryConsolidationConversation(
    val id: String,
    val title: String,
    val recentContext: String,
    val newTurns: String,
)

/** 后台整理的输入：当前记忆，以及各个对话里上次整理之后新增的轮次 */
internal fun buildMemoryConsolidationInput(
    files: List<MemoryFile>,
    conversations: List<MemoryConsolidationConversation>,
): String = buildString {
    appendMemoryState(files)
    if (conversations.isEmpty()) {
        appendLine()
        append("(no new conversation turns)")
    }
    conversations.forEach { conversation ->
        appendLine()
        // 标题来自模型生成或用户输入，去掉会破坏标签的字符
        val title = conversation.title.replace(Regex("[\"<>\\n]"), " ").trim().ifEmpty { "Untitled" }
        appendLine("<conversation id=\"${conversation.id}\" title=\"$title\">")
        appendLine("<recent_context>")
        appendLine(conversation.recentContext.ifBlank { "(none)" })
        appendLine("</recent_context>")
        appendLine("<new_turns>")
        appendLine(conversation.newTurns)
        appendLine("</new_turns>")
        appendLine("</conversation>")
    }
}.trimEnd()

private fun StringBuilder.appendMemoryState(files: List<MemoryFile>) {
    appendPinnedFile("profile", files.find { it.path == MemoryFile.PROFILE_PATH })
    appendLine()
    appendPinnedFile("preferences", files.find { it.path == MemoryFile.PREFERENCES_PATH })
    appendLine()
    appendLine("<memory_listing>")
    val listed = files.filter { it.path != MemoryFile.PROFILE_PATH && it.path != MemoryFile.PREFERENCES_PATH }
    if (listed.isEmpty()) {
        appendLine("(no files yet)")
    } else {
        listed.forEach { appendLine(it.toListingLine()) }
    }
    appendLine("</memory_listing>")
}

private fun StringBuilder.appendPinnedFile(tag: String, file: MemoryFile?) {
    appendLine("<$tag version=\"${file?.version ?: MemoryRepository.NEW_FILE_VERSION}\">")
    appendLine(file?.content?.trim().orEmpty().ifEmpty { "(empty)" })
    appendLine("</$tag>")
}

private fun MemoryFile.toListingLine(): String = buildString {
    append(path)
    append(" | ")
    append(description.ifEmpty { "(no description)" })
    if (aliases.isNotEmpty()) {
        append(" | aliases: ")
        append(aliases.joinToString(", "))
    }
    append(" | updated: ")
    append(Instant.ofEpochMilli(updatedAt).atZone(ZoneId.systemDefault()).toLocalDate())
}
