package uk.co.gitwork.foundry.os.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentSessionsTest {
    @Test fun `round trips newest first, without duplicates, capped`() {
        val ids = (1..30).map { "s$it" } + "s1"
        val back = RecentSessions.decode(RecentSessions.encode(ids))
        assertEquals(RecentSessions.MAX, back.size)
        assertEquals("s1", back.first())
        assertEquals(back.distinct(), back)
    }

    @Test fun `empty and blank input give nothing`() {
        assertEquals(emptyList<String>(), RecentSessions.decode(null))
        assertEquals(emptyList<String>(), RecentSessions.decode(",,"))
    }
}
