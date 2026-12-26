package me.rerere.rikkahub.service

import org.junit.Assert.assertEquals
import org.junit.Test

class GenerationPowerTest {
    @Test
    fun lockIsLimitedToActiveBackgroundGenerationsAndRenewalRequiresProgress() {
        val held = mutableListOf<Long>()
        var released = 0
        val power = GenerationPower({ held.add(it) }, { released++ })
        power.update(running = false, visible = false, now = 0)
        power.update(running = true, visible = true, now = 1)
        assertEquals(emptyList<Long>(), held)
        power.update(running = true, visible = false, now = 2)
        repeat(100) { power.update(running = true, visible = false, now = 3L + it) }
        assertEquals(listOf(600_000L), held)
        power.update(running = true, visible = false, now = 305_000)
        assertEquals(listOf(600_000L, 600_000L), held)
        power.update(running = true, visible = true, now = 305_001)
        power.update(running = false, visible = true, now = 305_002)
        assertEquals(1, released)
        power.update(running = true, visible = false, now = 309_000)
        power.update(running = false, visible = false, now = 311_000)
        assertEquals(3, held.size)
        assertEquals(2, released)
    }
}
