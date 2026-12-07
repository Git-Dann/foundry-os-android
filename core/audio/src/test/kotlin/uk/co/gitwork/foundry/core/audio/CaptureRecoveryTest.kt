package uk.co.gitwork.foundry.core.audio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.gitwork.foundry.core.database.AudioSegmentEntity
import uk.co.gitwork.foundry.core.database.FoundryDatabase
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import java.io.File
import java.io.RandomAccessFile

/**
 * Simulates the app being killed mid-recording (spec §33 "process terminated", "device
 * restarted") against the real Room schema, then checks the next launch recovers it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CaptureRecoveryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FoundryDatabase

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(context, FoundryDatabase::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    @Test fun `killed recording is repaired, measured and marked recovered`() = runTest {
        val dao = db.recordings()
        dao.upsert(RecordingEntity("r1", "Meeting", CaptureMode.MEETING, null, null, 0, 0, CaptureState.RECORDING,
            SyncState.LOCAL, "wav", "pcm_s16le", 16_000, 1, 16, null, 0))
        val dir = File(context.filesDir, "recordings/r1").apply { mkdirs() }

        // Segment 0 closed cleanly (1 s). Segment 1 was being written when the process died (0.5 s + half a frame).
        val s0 = File(dir, "segment-00000.wav")
        WavSegmentWriter(s0, 16_000, 1, 16).use { it.write(ByteArray(32_000), 32_000) }
        dao.upsertSegment(AudioSegmentEntity("r1", 0, "recordings/r1/segment-00000.wav", s0.length(), 1000, Wav.sha256(s0), true, false))
        val s1 = File(dir, "segment-00001.wav")
        RandomAccessFile(s1, "rw").use { it.write(Wav.header(16_000, 1, 16, 0)); it.write(ByteArray(16_001)) }
        dao.upsertSegment(AudioSegmentEntity("r1", 1, "recordings/r1/segment-00001.wav", 0, 0, null, false, false))
        // Segment 2's row exists but the file was never created.
        dao.upsertSegment(AudioSegmentEntity("r1", 2, "recordings/r1/segment-00002.wav", 0, 0, null, false, false))

        val engine = CaptureEngine(context, dao)
        assertEquals(listOf("r1"), engine.recoverInterrupted())

        val rec = dao.get("r1")!!
        assertEquals(CaptureState.RECOVERED, rec.captureState)
        assertEquals(1_500, rec.durationMs)
        val segs = dao.segments("r1")
        assertEquals("row for the missing file is removed", 2, segs.size)
        assertTrue(segs.all { it.complete && it.sha256 != null })
        assertEquals(44L + 16_000, segs[1].bytes)
        assertEquals(Wav.sha256(s1), segs[1].sha256)

        assertEquals("second launch has nothing left to recover", emptyList<String>(), engine.recoverInterrupted())
    }
}
