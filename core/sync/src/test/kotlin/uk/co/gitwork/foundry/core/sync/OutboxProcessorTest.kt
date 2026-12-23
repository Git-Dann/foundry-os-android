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
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptLineEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.Backoff
import uk.co.gitwork.foundry.core.model.sync.SyncState
import java.io.IOException
import kotlin.random.Random

class OutboxProcessorTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000_000L
    private val recordings = FakeRecordingDao()
    private val outbox = FakeOutboxDao { now }
    private val inbox = FakeInboxDao()
    private val transcripts = FakeTranscriptDao()
    private val api = FakeIngestApi()
    private lateinit var repo: OutboxRepository
    private lateinit var processor: OutboxProcessor
    private val told = mutableListOf<String>()

    @Before fun setUp() = runTest {
        repo = OutboxRepository(outbox, recordings) { now }
        processor = OutboxProcessor(outbox, recordings, inbox, transcripts, api, tmp.root, { "Fake" },
            Backoff(baseMs = 1_000, capMs = 10_000, maxAttempts = 3, random = Random(1)), pollIntervalMs = 500, onProcessed = { told += it }) { now }
        recordings.upsert(RecordingEntity("r1", "Note", CaptureMode.VOICE_NOTE, null, null, 0, 3_000, CaptureState.SAVED,
            SyncState.LOCAL, "wav", "pcm_s16le", 16_000, 1, 16, null, 0))
        repeat(3) { i ->
            val f = java.io.File(tmp.root, "seg$i.wav").apply { writeBytes(ByteArray(100) { i.toByte() }) }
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
        drain()
        assertEquals("said once", listOf("r1"), told)
        assertEquals("it knows where its notes are", "m1", recordings.get("r1")!!.meetingId)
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

    @Test fun `signing in again carries on from where it stopped`() = runTest {
        repo.enqueueRecording("r1", "dev")
        processor.runOnce() // uploaded, being worked on
        api.jobFailure = IngestHttpException(401, "Sign in to Foundry again on the phone.")
        now += 60_000; processor.runOnce()
        assertEquals(SyncState.FAILED, recordings.get("r1")!!.syncState)
        api.jobFailure = null
        assertEquals("only an outage", 0, repo.retryGivenUp())
        assertEquals(1, repo.retryRefused())
        drain()
        assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
        assertEquals("nothing sent twice", 3, api.putCalls)
    }

    @Test fun `a long recording on a poor line isn't given up on while it's getting through`() = runTest {
        repeat(20) { i ->
            val f = java.io.File(tmp.root, "long$i.wav").apply { writeBytes(ByteArray(100) { i.toByte() }) }
            recordings.upsertSegment(AudioSegmentEntity("r1", i, f.name, 100, 1_000, "long$i", complete = true, uploaded = false))
        }
        repo.enqueueRecording("r1", "dev")
        repeat(20) { api.failPutAtCall = api.putCalls + 2; processor.runOnce(); now += 60_000 } // one through, one cut off, each time
        api.failPutAtCall = null
        drain()
        assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
    }

    @Test fun `a transcript that couldn't be sent is tried again soon, not when Foundry next suggests`() = runTest {
        phoneTranscript(); api.jobPollsBeforeDone = 10; api.suggestMs = 600_000
        api.transcriptFailure = IngestHttpException(502, "Bad gateway")
        repo.enqueueRecording("r1", "dev"); processor.runOnce()
        api.transcriptFailure = null
        now += 5_000; processor.runOnce()
        assertEquals(1, api.transcripts.size)
    }

    @Test fun `a long outage is tried again another time`() = runTest {
        api.httpFailure = IngestHttpException(502, "Bad gateway")
        repo.enqueueRecording("r1", "dev")
        drain()
        assertEquals(SyncState.FAILED, recordings.get("r1")!!.syncState)
        api.httpFailure = null
        assertEquals(1, repo.retryGivenUp())
        drain()
        assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
    }

    @Test fun `a transcript whose answer was lost is recognised by its words`() = runTest {
        for ((theirs, ours) in listOf("Dana: Morning. Shall we  start?\nSpeaker 2: Yes." to true, "Speaker 1: Mourning. Shall we start?" to false, null to false)) {
            setUp(); phoneTranscript(); outbox.ops.clear(); api.sessions.clear()
            api.transcriptFailure = IOException("timeout"); api.theirTranscript = theirs
            repo.enqueueRecording("r1", "dev")
            drain()
            assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
            assertEquals("so its speakers can still be named", ours, transcripts.get("r1")!!.taken)
        }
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

    private suspend fun phoneTranscript() {
        transcripts.upsert(TranscriptEntity("r1", TranscriptState.READY, 3_000, 500, 1, null, sent = false, updatedAtEpochMs = 0))
        transcripts.upsertLines(listOf(
            TranscriptLineEntity("r1", 0, 0, 1_000, 1, "Morning."),
            TranscriptLineEntity("r1", 1, 1_000, 2_000, 1, "Shall we start?"),
            TranscriptLineEntity("r1", 2, 2_000, 3_000, 2, "Yes."),
        ))
    }

    @Test fun `a local-only recording is never queued`() = runTest {
        recordings.setLocalOnly("r1", true, now)
        assertEquals(EnqueueResult.LocalOnly, repo.enqueueRecording("r1", "dev"))
        drain()
        assertTrue(api.sessions.isEmpty())
    }

    @Test fun `marking a queued recording local-only stops it leaving`() = runTest {
        repo.enqueueRecording("r1", "dev")
        recordings.setLocalOnly("r1", true, now)
        drain()
        assertTrue(api.sessions.isEmpty())
        assertEquals(0, api.putCalls)
        assertEquals(SyncState.CANCELLED, recordings.get("r1")!!.syncState)
    }

    @Test fun `the phone's transcript is sent once, after the audio`() = runTest {
        phoneTranscript()
        api.jobPollsBeforeDone = 3
        repo.enqueueRecording("r1", "dev")
        drain()
        val sent = api.transcripts.single()
        assertEquals(listOf("Morning.", "Shall we start?", "Yes."), sent.segments.map { it.text })
        assertEquals(listOf(SpeakerSpanDto(0.0, 2.0, "SPEAKER_00"), SpeakerSpanDto(2.0, 3.0, "SPEAKER_01")), sent.turns)
        assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
    }

    @Test fun `a refused transcript never fails the upload`() = runTest {
        for (failure in listOf(IngestHttpException(409, "Already transcribed"), IngestHttpException(404, "Not found"), IOException("timeout"))) {
            setUp(); phoneTranscript()
            outbox.ops.clear(); api.sessions.clear()
            api.transcriptFailure = failure
            repo.enqueueRecording("r1", "dev")
            drain()
            assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
            assertEquals("only a final refusal stops it being offered again", failure.message!!.contains("409"), transcripts.get("r1")!!.sent)
        }
    }

    @Test fun `a client chosen before sending is filed once the upload is there`() = runTest {
        recordings.setClient("r1", "c1", "Acme", now)
        processor.fileClients()
        assertTrue("nothing to file until it has been sent", api.filed.isEmpty())
        repo.enqueueRecording("r1", "dev")
        processor.runOnce()
        processor.fileClients()
        processor.fileClients()
        assertEquals(listOf<Pair<String, String?>>("up-1" to "c1"), api.filed)
    }

    @Test fun `filing is tried again until it's settled, and a refusal says so`() = runTest {
        repo.enqueueRecording("r1", "dev")
        drain()
        recordings.setClient("r1", null, null, now)
        for (later in listOf(IOException("offline"), IngestHttpException(404, "Not found"), IngestHttpException(503, "down"))) {
            api.filingFailure = later
            processor.fileClients()
            assertEquals(false, recordings.get("r1")!!.clientSent)
            assertEquals(now + 3_600_000, processor.nextDueAt())
        }
        api.filingFailure = null
        processor.fileClients()
        assertEquals("taking it off a client is sent too", listOf<Pair<String, String?>>("up-1" to null), api.filed)
        assertEquals(null, processor.nextDueAt())

        recordings.setClient("r1", "c2", "Northwind", now)
        api.filingFailure = IngestHttpException(403, "No access")
        processor.fileClients()
        assertTrue(recordings.get("r1")!!.run { clientSent && clientError != null })
        assertEquals("the recording itself is untouched", SyncState.COMPLETED, recordings.get("r1")!!.syncState)
    }

    @Test fun `a recording kept on the phone is never filed`() = runTest {
        repo.enqueueRecording("r1", "dev")
        drain()
        recordings.setClient("r1", "c1", "Acme", now)
        recordings.setLocalOnly("r1", true, now)
        processor.fileClients()
        assertTrue(api.filed.isEmpty())
    }

    @Test fun `deleting a queued recording leaves nothing behind to send`() = runTest {
        repo.enqueueRecording("r1", "dev")
        recordings.delete("r1")
        drain()
        assertTrue(outbox.ops.isEmpty())
        assertTrue(api.sessions.isEmpty())
    }

    @Test fun `cancelling part way sends nothing more`() = runTest {
        repo.enqueueRecording("r1", "dev")
        api.afterPut = { repo.cancel("r1") }
        drain()
        assertEquals(1, api.putCalls)
        assertEquals(0, api.completed)
        assertEquals(SyncState.CANCELLED, recordings.get("r1")!!.syncState)
        assertEquals("what did arrive can still be deleted there", "up-1", repo.uploadId("r1"))
    }

    @Test fun `kept on the phone part way, its transcript doesn't go either`() = runTest {
        transcripts.upsert(TranscriptEntity("r1", TranscriptState.READY, 3_000, 900, 1, null, false, 0))
        transcripts.upsertLines(listOf(TranscriptLineEntity("r1", 0, 0, 1_000, 1, "Hello")))
        repo.enqueueRecording("r1", "dev")
        api.afterPut = { recordings.setLocalOnly("r1", true, now) }
        drain()
        assertEquals(1, api.putCalls)
        assertTrue(api.transcripts.isEmpty())
    }

    @Test fun `speakers named here are named there, even if it was on its way`() = runTest {
        transcripts.upsert(TranscriptEntity("r1", TranscriptState.READY, 3_000, 900, 1, null, false, 0, speakerNames = "1=Sam"))
        transcripts.upsertLines(listOf(TranscriptLineEntity("r1", 0, 0, 1_000, 1, "Hello"), TranscriptLineEntity("r1", 1, 1_000, 2_000, 2, "Hi")))
        api.duringTranscript = { transcripts.setSpeakerNames("r1", "2=Alex") }
        repo.enqueueRecording("r1", "dev")
        drain()
        assertEquals(mapOf("SPEAKER_00" to "Sam"), api.transcripts.single().names)
        assertEquals("what changed meanwhile follows it", listOf(mapOf("SPEAKER_00" to "", "SPEAKER_01" to "Alex")), api.named)
        assertTrue(transcripts.get("r1")!!.taken)
    }

    @Test fun `when Foundry already had a transcript, its speakers aren't taken for ours`() = runTest {
        transcripts.upsert(TranscriptEntity("r1", TranscriptState.READY, 3_000, 900, 1, null, false, 0))
        transcripts.upsertLines(listOf(TranscriptLineEntity("r1", 0, 0, 1_000, 1, "Hello")))
        api.transcriptFailure = IngestHttpException(409, "It has one.")
        repo.enqueueRecording("r1", "dev")
        drain()
        transcripts.get("r1")!!.let { assertTrue(it.sent); assertTrue(!it.taken) }
    }

    @Test fun `a new name given while it was sending follows it`() = runTest {
        repo.enqueueRecording("r1", "dev")
        api.afterPut = { recordings.setTitle("r1", "Kick-off", now) }
        drain()
        assertEquals(listOf("Kick-off"), api.renamed)
    }

    @Test fun `deleted in Foundry, it's an unsent recording again and can be sent again`() = runTest {
        repo.enqueueRecording("r1", "dev")
        processor.runOnce()
        api.jobFailure = IngestHttpException(404, "Unknown job.")
        now += 60_000; processor.runOnce()
        val r = recordings.get("r1")!!
        assertEquals(SyncState.LOCAL, r.syncState)
        assertEquals(null, r.remoteId)
        assertTrue(recordings.segments("r1").none { it.uploaded })
        api.jobFailure = null
        assertEquals(EnqueueResult.Queued, repo.enqueueRecording("r1", "dev"))
        drain()
        assertEquals(SyncState.COMPLETED, recordings.get("r1")!!.syncState)
    }

    @Test fun `deleted while its result was arriving, nothing comes back to the inbox`() = runTest {
        repo.enqueueRecording("r1", "dev")
        api.jobPollsBeforeDone = 0
        api.duringJob = { recordings.delete("r1"); inbox.deleteFor("r1"); outbox.deleteFor("r1") }
        processor.runOnce()
        assertTrue(inbox.items.isEmpty())
    }
}
