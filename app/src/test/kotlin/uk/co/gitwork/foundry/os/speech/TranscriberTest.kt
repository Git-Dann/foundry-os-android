package uk.co.gitwork.foundry.os.speech

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.gitwork.foundry.core.database.AudioSegmentEntity
import uk.co.gitwork.foundry.core.database.FoundryDatabase
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.os.ui.likePattern

/** The bookkeeping around the models, on the real database: resuming, giving up, redoing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TranscriberTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FoundryDatabase
    private lateinit var transcriber: Transcriber
    private val models = FakeModels()
    private var now = 1_000L

    /** Loud means speech; each chunk becomes one line naming where it started. */
    private class FakeModels : SpeechModels {
        val starts = ArrayList<Long>()
        var crash: Exception? = null
        var speakersFail = false
        override suspend fun <T> detecting(block: suspend ((FloatArray) -> Boolean) -> T): T = block { w -> w.any { it > 0.1f } }
        override suspend fun transcribe(chunk: Chunker.Chunk): List<SpokenLine> {
            crash?.let { throw it }
            starts += chunk.startMs
            return listOf(SpokenLine(chunk.startMs, chunk.endMs, "said at ${chunk.startMs}"))
        }
        override fun speakers(audio: RecordingAudio): List<SpeakerTurn> {
            if (speakersFail) throw IllegalStateException("model broke")
            return listOf(SpeakerTurn(0, 10_000, 5), SpeakerTurn(10_000, 60_000, 2))
        }
    }

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(context, FoundryDatabase::class.java).allowMainThreadQueries().build()
        transcriber = Transcriber(db.recordings(), db.transcripts(), context.filesDir, models) { now++ }
    }
    @After fun close() = db.close()

    /** Three 10 s segments: 5 s of sound, then 5 s of quiet, in each. */
    private suspend fun recording(id: String = "r1") {
        db.recordings().upsert(RecordingEntity(id, "Weekly catch-up", CaptureMode.MEETING, null, null, 0, 30_000, CaptureState.SAVED, SyncState.LOCAL, "wav", "pcm_s16le", SAMPLE_RATE, 1, 16, null, 0))
        repeat(3) { i ->
            File(context.filesDir, "$id-$i.wav").writeBytes(pcm16(FloatArray(SAMPLE_RATE * 10) { if (it < SAMPLE_RATE * 5) 0.5f else 0f }))
            db.recordings().upsertSegment(AudioSegmentEntity(id, i, "$id-$i.wav", 64, 10_000, "h$i", true, false))
        }
    }
    private suspend fun work(keepGoing: () -> Boolean = { true }) = transcriber.run(db.transcripts().next()!!, keepGoing)

    @Test fun `makes a transcript with speakers, and it can be searched`() = runTest {
        recording(); transcriber.queue("r1")
        assertTrue(work())
        val t = db.transcripts().get("r1")!!
        assertEquals(TranscriptState.READY, t.state)
        assertEquals(30_000L, t.progressMs)
        val lines = db.transcripts().lines("r1")
        assertEquals(3, lines.size)
        assertEquals("numbered as they first speak", listOf(1, 2, 2), lines.map { it.speaker })
        assertEquals(null, db.transcripts().next())
        assertEquals("Weekly catch-up", db.transcripts().search(likePattern("SAID AT")).first().title)
        assertEquals(0, db.transcripts().search(likePattern("%")).size)
    }

    @Test fun `stopping part-way carries on from there without repeating a line`() = runTest {
        recording(); transcriber.queue("r1")
        assertFalse(work { models.starts.size < 2 })
        assertEquals(TranscriptState.QUEUED, db.transcripts().get("r1")!!.state)
        assertEquals(2, db.transcripts().lines("r1").size)
        assertTrue(work())
        assertEquals(3, models.starts.size)
        val lines = db.transcripts().lines("r1")
        assertEquals(listOf(0, 1, 2), lines.map { it.lineIndex })
        assertEquals(lines.map { it.startMs }.sorted(), lines.map { it.startMs })
        assertTrue("the last line starts in the last segment, was ${lines.last().startMs}", lines.last().startMs in 19_500..20_100)
    }

    @Test fun `a run that keeps dying in the same place is given up on, then can be tried again`() = runTest {
        recording(); transcriber.queue("r1")
        models.crash = kotlinx.coroutines.CancellationException("the phone stopped it")
        repeat(Transcriber.MAX_ATTEMPTS) { runCatching { work() } }
        assertEquals(TranscriptState.RUNNING, db.transcripts().get("r1")!!.state)
        assertFalse(work())
        assertEquals(TranscriptState.FAILED, db.transcripts().get("r1")!!.state)
        assertEquals("one bad recording doesn't hold up the rest", null, db.transcripts().next())
        models.crash = null
        transcriber.queue("r1")
        assertTrue(work())
    }

    @Test fun `words survive when speakers can't be told apart`() = runTest {
        recording(); models.speakersFail = true; transcriber.queue("r1")
        assertTrue(work())
        assertEquals(listOf(null, null, null), db.transcripts().lines("r1").map { it.speaker })
    }

    @Test fun `unreadable audio says so`() = runTest {
        recording(); File(context.filesDir, "r1-1.wav").writeText("not audio"); transcriber.queue("r1")
        assertFalse(work())
        assertEquals("Part 2 of the audio couldn't be read.", db.transcripts().get("r1")!!.error)
    }

    @Test fun `queueing twice does nothing, making again starts afresh`() = runTest {
        recording(); transcriber.queue("r1"); work()
        transcriber.queue("r1")
        assertEquals(TranscriptState.READY, db.transcripts().get("r1")!!.state)
        transcriber.queue("r1", again = true)
        assertEquals(0, db.transcripts().lines("r1").size)
        assertTrue(work())
        assertEquals(3, db.transcripts().lines("r1").size)
    }
}
