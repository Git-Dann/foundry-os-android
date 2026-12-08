package uk.co.gitwork.foundry.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoundryPushTest {
    @Test fun `known messages parse`() {
        assertEquals(FoundryPush.Message("meeting_ready", "m1", "Kick-off"),
            FoundryPush.parse("""{"type":"meeting_ready","id":"m1","title":"Kick-off","extra":1}""".toByteArray()))
        assertEquals("a1", FoundryPush.parse("""{"type":"approval_needed","id":"a1"}""".toByteArray())?.id)
    }

    @Test fun `anything else is ignored`() {
        assertNull(FoundryPush.parse("""{"type":"run_this","id":"x"}""".toByteArray()))
        assertNull(FoundryPush.parse("""{"type":"meeting_ready"}""".toByteArray()))
        assertNull(FoundryPush.parse("not json".toByteArray()))
        assertNull(FoundryPush.parse("""{"type":1,"id":"x"}""".toByteArray()))
    }
}
