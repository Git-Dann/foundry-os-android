package uk.co.gitwork.foundry.os

import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class BriefingScheduleTest {
    private val at = LocalTime.of(7, 30)

    @Test fun `before the time it runs later today`() =
        assertEquals(Duration.ofMinutes(90), BriefingWorker.delayUntil(at, LocalDateTime.of(2026, 12, 7, 6, 0)))

    @Test fun `at or after the time it runs tomorrow`() {
        assertEquals(Duration.ofDays(1), BriefingWorker.delayUntil(at, LocalDateTime.of(2026, 12, 7, 7, 30)))
        assertEquals(Duration.ofHours(23), BriefingWorker.delayUntil(at, LocalDateTime.of(2026, 12, 7, 8, 30)))
    }
}
