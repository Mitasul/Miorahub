package me.rerere.rikkahub.service

// 只在后台有活跃请求时短时保持 CPU 运转。没有新进展就由系统到期释放。
internal class GenerationPower(
    private val hold: (Long) -> Unit,
    private val release: () -> Unit,
) {
    private var renewAt: Long? = null

    fun update(running: Boolean, visible: Boolean, now: Long) {
        val next = renewAt
        if (!running || visible) {
            if (next != null) release()
            renewAt = null
        } else if (next == null || now >= next) {
            hold(TIMEOUT_MS)
            renewAt = now + TIMEOUT_MS / 2
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10 * 60_000L
    }
}
