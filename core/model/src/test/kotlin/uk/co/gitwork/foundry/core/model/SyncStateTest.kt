package uk.co.gitwork.foundry.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.gitwork.foundry.core.model.sync.IllegalSyncTransition
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.core.model.sync.SyncState.*
import uk.co.gitwork.foundry.core.model.sync.transition

class SyncStateTest {
    @Test fun `happy path reaches completed`() {
        val end = LOCAL.transition(QUEUED).transition(UPLOADING).transition(PROCESSING).transition(COMPLETED)
        assertEquals(COMPLETED, end)
    }

    @Test fun `cannot claim completion without processing`() {
        assertFalse(QUEUED.canTransitionTo(COMPLETED))
        assertFalse(UPLOADING.canTransitionTo(COMPLETED))
        assertFalse(LOCAL.canTransitionTo(COMPLETED))
        assertThrows(IllegalSyncTransition::class.java) { UPLOADING.transition(COMPLETED) }
    }

    @Test fun `completed is terminal`() {
        SyncState.entries.forEach { assertFalse("COMPLETED -> $it", COMPLETED.canTransitionTo(it)) }
        assertTrue(COMPLETED.isTerminal)
    }

    @Test fun `interrupted upload returns to queue and failed can be retried`() {
        assertTrue(UPLOADING.canTransitionTo(QUEUED))
        assertTrue(FAILED.canTransitionTo(QUEUED))
        assertTrue(CANCELLED.canTransitionTo(QUEUED))
    }
}
