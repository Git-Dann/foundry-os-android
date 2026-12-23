package uk.co.gitwork.foundry.core.sync

import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DayFeedTest {
    @get:Rule val tmp = TemporaryFolder()
    private val london = ZoneId.of("Europe/London")
    private fun event(id: String, start: String, end: String, allDay: Boolean = false) = DayEvent(id, id, start, end, allDay)

    @Test fun `shows what is on now and next, in the phone's timezone`() {
        val day = OsDay(events = listOf(
            event("later", "2026-07-01T15:00:00Z", "2026-07-01T16:00:00Z"),
            event("done", "2026-07-01T07:00:00Z", "2026-07-01T08:00:00Z"),
            event("now", "2026-07-01T10:30:00+02:00", "2026-07-01T12:00:00+02:00"),
            event("leave", "2026-06-30", "2026-07-02", allDay = true),
            event("over", "2026-06-30", "2026-07-01", allDay = true),
            event("tomorrow", "2026-07-02T09:00:00Z", "2026-07-02T10:00:00Z"),
        ))
        val v = DayView.of(day, Instant.parse("2026-07-01T09:00:00Z"), london)
        assertEquals(listOf("leave", "now", "later"), v.events.map { it.event.id })
        assertEquals(listOf("All day", "09:30", "16:00"), v.events.map { it.time })
        assertEquals(listOf(false, true, false), v.events.map { it.now })
        assertFalse(v.tomorrow)
    }

    @Test fun `the days ahead, leaving out empty ones and what's over`() {
        val day = OsDay(events = listOf(
            event("over", "2026-12-23T09:00:00Z", "2026-12-23T10:00:00Z"), event("tonight", "2026-12-23T19:00:00Z", "2026-12-23T20:00:00Z"),
            event("break", "2026-12-25", "2026-12-27", allDay = true), event("call", "2026-12-26T09:00:00Z", "2026-12-26T10:00:00Z"),
            event("next month", "2027-01-20T09:00:00Z", "2027-01-20T10:00:00Z"),
        ))
        val days = DayView.agenda(day, Instant.parse("2026-12-23T18:00:00Z"), london)
        assertEquals(listOf("2026-12-23" to listOf("tonight"), "2026-12-25" to listOf("break"), "2026-12-26" to listOf("break", "call")), days.map { (d, e) -> "$d" to e.map { it.event.id } })
    }

    @Test fun `when today is done it looks at tomorrow`() {
        val day = OsDay(events = listOf(event("a", "2026-12-23T09:00:00Z", "2026-12-23T10:00:00Z"), event("b", "2026-12-24T09:00:00Z", "2026-12-24T10:00:00Z")))
        val v = DayView.of(day, Instant.parse("2026-12-23T18:00:00Z"), london)
        assertTrue(v.tomorrow)
        assertEquals("b", v.events.single().event.id)
    }

    @Test fun `tasks say how late they are`() {
        val day = OsDay(tasks = listOf("2026-12-21", "2026-12-22T12:00:00.000Z", "2026-12-23", "2026-12-24", "2026-12-28", null).mapIndexed { i, d -> DayTask("$i", "$i", dueDate = d) })
        val v = DayView.of(day, Instant.parse("2026-12-23T09:00:00Z"), london)
        assertEquals(listOf("2 days late", "1 day late", "Today", "Tomorrow", "Mon 28", ""), v.tasks.map { it.due })
        assertEquals(2, v.tasks.count { it.late })
    }

    @Test fun `keeps the last day when offline, and forgets it on sign-out`() = runTest {
        val cache = tmp.newFile("day.json"); var now = 1_000L
        var answer: () -> OsDay = { OsDay(overdue = 3) }
        DayFeed({ answer() }, cache) { now }.refresh()

        answer = { throw IOException("no signal") }
        now += 3_600_000
        val restarted = DayFeed({ answer() }, cache) { now }
        restarted.refresh()
        val s = restarted.state.value as DayFeed.State.Loaded
        assertEquals(3, s.day.overdue); assertTrue(s.offline); assertEquals(1_000L, s.fetchedAt)

        restarted.clear()
        val next = DayFeed({ answer() }, cache) { now }
        next.refresh()
        assertEquals(DayFeed.State.Empty, next.state.value)
    }

    @Test fun `an older Foundry without the route hides the card`() = runTest {
        val feed = DayFeed({ throw IngestHttpException(404, "Not found") }, tmp.newFile())
        feed.refresh()
        assertEquals(DayFeed.State.Unsupported, feed.state.value)
    }
}
