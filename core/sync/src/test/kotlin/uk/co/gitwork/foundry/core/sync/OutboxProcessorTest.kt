package uk.co.gitwork.foundry.core.sync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uk.co.gitwork.foundry.core.database.AudioSegmentEntity
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.Backoff
import uk.co.gitwork.foundry.core.model.sync.SyncState
import kotlin.random.Random

class OutboxProcessorTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000_000L
    private val recordings = FakeRecordingDao()
    private val outbox = FakeOutboxDao { now }
    private val inbox = FakeInboxDao()
    private val api = FakeIngestApi()
    private lateinit var repo: OutboxRepository
    private lateinit var processor: OutboxProcessor

    @Before fun setUp() = runTest {
        repo = OutboxRepository(outbox, recordings) { now }
        processor = OutboxProcessor(outbox, recordings, inbox, api, tmp.root, { "Fake" },
            Backoff(baseMs = 1_000, capMs = 10_000, maxAttempts = 3, random = Random(1)), pollIntervalMs = 500) { now }
        recordings.upsert(RecordingEntity("r1", "Note", CaptureMode.VOICE_NOTE, null, null, 0, 3_000, CaptureState.SAVED,
            SyncState.LOCAL, "wav", "pcm_s16le", 16_000, 1, 16, null, 0))
        repeat(3) { i ->
            val f = tmp.newFile("seg$i.wav").apply { writeBytes(ByteArray(100) { i.toByte() }) }
            recordings.upsertSegment(AudioSegmentEntity("r1", i, f.name, 100, 1_000, "hash$i", complete = true, uploaded = false))
        }
    }

    private suspend fun drain(maxSteps: Int = 20) { repeat(maxSteps) { processor.runOnce(); now += 60_000 } }

    @Test fun `queued recording uploads, processes and lands in the inbox`() = runTest {
        assertEquals(EnqueueResult.Queued, repo.enqueueRecording("r1", "dev"))
        assertEquals(SyncState.QUEUED, recordings.get("r1")!!.syncState)

        processor.runOnce()
        assertEquals("first poll reports processing, not done", SyncState.PROCESSING, recordings.get("r1")!!.syncState)
        assertTrue(inbox.items.isEmpty())

        now += 1_000
        processor.runOnce()
        assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
        assertEquals(1, inbox.items.size)
        assertEquals("remote-r1", recordings.get("r1")!!.remoteId)
    }

    @Test fun `interrupted upload resumes without re-sending verified segments`() = runTest {
        api.failPutAtCall = 2
        repo.enqueueRecording("r1", "dev")
        processor.runOnce()
        val op = outbox.ops.values.single()
        assertEquals(SyncState.QUEUED, op.state)
        assertEquals(1, op.retryCount)
        assertNotNull(op.lastError)
        assertEquals(SyncState.QUEUED, recordings.get("r1")!!.syncState)

        drain()
        // 1 ok + 1 failed + 2 remaining = 4. Segment 0 was not sent twice.
        assertEquals(4, api.putCalls)
        assertEquals(1, api.sessions.size)
        assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
    }

    @Test fun `enqueue is idempotent and repeated polling never duplicates inbox items`() = runTest {
        repo.enqueueRecording("r1", "dev")
        assertTrue(repo.enqueueRecording("r1", "dev") is EnqueueResult.AlreadyQueued)
        assertEquals(1, outbox.ops.size)
        drain()
        drain()
        assertEquals(1, inbox.items.size)
    }

    @Test fun `auth failure fails without retrying`() = runTest {
        api.httpFailure = IngestHttpException(401, "bad token")
        repo.enqueueRecording("r1", "dev")
        processor.runOnce()
        val op = outbox.ops.values.single()
        assertEquals(SyncState.FAILED, op.state)
        assertTrue(op.lastError!!.contains("Not authorised"))
        assertEquals(SyncState.FAILED, recordings.get("r1")!!.syncState)
        assertTrue("failed op can be re-queued", repo.enqueueRecording("r1", "dev") is EnqueueResult.Requeued)
    }

    @Test fun `server errors back off then give up`() = runTest {
        api.httpFailure = IngestHttpException(503, "down")
        repo.enqueueRecording("r1", "dev")
        drain()
        val op = outbox.ops.values.single()
        assertEquals(SyncState.FAILED, op.state)
        assertTrue(op.lastError!!.startsWith("Gave up after 3 attempts"))
    }

    @Test fun `still-recording audio cannot be queued`() = runTest {
        recordings.upsert(recordings.get("r1")!!.copy(captureState = CaptureState.RECORDING))
        assertEquals(EnqueueResult.StillRecording, repo.enqueueRecording("r1", "dev"))
    }

    @Test fun `missing segment file fails clearly`() = runTest {
        tmp.root.resolve("seg1.wav").delete()
        repo.enqueueRecording("r1", "dev")
        processor.runOnce()
        assertTrue(outbox.ops.values.single().lastError!!.contains("Segment 1 is missing"))
    }
}
