package uk.co.gitwork.foundry.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.gitwork.foundry.core.model.sync.Backoff
import kotlin.random.Random

class BackoffTest {
    private val backoff = Backoff(baseMs = 1_000, capMs = 60_000, maxAttempts = 5, random = Random(42))

    @Test fun `ceiling doubles then caps`() {
        assertEquals(1_000, backoff.ceilingMs(0))
        assertEquals(2_000, backoff.ceilingMs(1))
        assertEquals(32_000, backoff.ceilingMs(5))
        assertEquals(60_000, backoff.ceilingMs(6))
        assertEquals(60_000, backoff.ceilingMs(63))
        assertEquals(60_000, backoff.ceilingMs(10_000))
    }

    @Test fun `jittered delay stays within bounds`() {
        repeat(1_000) { attempt ->
            val a = attempt % 20
            val d = backoff.delayMs(a)
            assertTrue(d in 0..backoff.ceilingMs(a))
        }
    }

    @Test fun `gives up at max attempts`() {
        assertEquals(false, backoff.shouldGiveUp(4))
        assertEquals(true, backoff.shouldGiveUp(5))
    }
}
