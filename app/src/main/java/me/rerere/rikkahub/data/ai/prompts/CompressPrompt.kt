package me.rerere.rikkahub.data.ai.prompts

/**
 * 压缩指令，作为一条 user 消息追加在对话末尾，模型直接总结上方的对话历史。
 * 摘要会替代之前的全部历史，按固定的结构输出，避免遗漏继续对话需要的信息。
 *
 * [midTurn] 表示压缩发生在一轮回复的中途：压缩完模型只凭摘要接着干活，摘要得写清楚做到哪了。
 */
internal fun buildCompressPrompt(
    additionalPrompt: String,
    locale: String,
    midTurn: Boolean = false,
): String = buildString {
    appendLine(
        """
        Write a short handoff for continuing this conversation. Summarize the history above, including any earlier handoff. The reader may also see newer messages after this summary. Those messages take precedence.

        Do not call tools, perform tasks, or answer the user directly. Omit hidden reasoning, redundant logs and obsolete requests.

        Begin with [Summary of previous conversation]. Write in the conversation's language (fallback: $locale). Use short sections only where useful:
        - Current user goal and latest corrections, explicit constraints and limits on actions.
        - Established facts and decisions. Preserve exact names, values, paths and links needed to continue.
        - Work already completed and what was actually checked. Distinguish successful actions from attempts, failures and unverified claims.
        - Open questions, pending approvals, remaining work and the next concrete step.

        Prefer recent, actionable details. For casual chat, a few sentences are enough. Return only the handoff.
        """.trimIndent()
    )
    if (midTurn) {
        appendLine()
        appendLine(
            """
            The last tool batch has finished but the task is still running. Record its important results, side effects and failures so completed actions are not repeated. State the next safe step.
            """.trimIndent()
        )
    }
    if (additionalPrompt.isNotBlank()) {
        appendLine()
        appendLine("Additional instructions from user: $additionalPrompt")
    }
}.trimEnd()
