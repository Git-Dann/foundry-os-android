package uk.co.gitwork.foundry.core.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
import kotlinx.coroutines.flow.first

/** The processor against the real Room schema and SQL, not fakes: catches query/enum mismatches. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomOutboxIntegrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FoundryDatabase
    private var now = 10_000L

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(context, FoundryDatabase::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    @Test fun `full lifecycle through real database`() = runTest {
        val rec = db.recordings()
        rec.upsert(RecordingEntity("r1", "Idea", CaptureMode.PRODUCT_IDEA, null, null, 0, 2000, CaptureState.SAVED,
            SyncState.LOCAL, "wav", "pcm_s16le", 16_000, 1, 16, null, 0))
        repeat(2) { i ->
            File(context.filesDir, "s$i.wav").writeBytes(ByteArray(64) { i.toByte() })
            rec.upsertSegment(AudioSegmentEntity("r1", i, "s$i.wav", 64, 1000, "h$i", true, false))
        }
        val api = FakeIngestApi().apply { failPutAtCall = 2 }
        val repo = OutboxRepository(db.outbox(), rec) { now }
        val processor = OutboxProcessor(db.outbox(), rec, db.inbox(), db.transcripts(), api, context.filesDir, { "Dev" }, pollIntervalMs = 100) { now }

        assertEquals(EnqueueResult.Queued, repo.enqueueRecording("r1", "dev"))
        assertEquals(1, db.outbox().due(now).size)
        processor.runOnce()                                   // fails on segment 1
        assertEquals("not due until backoff elapses", 0, db.outbox().due(now).size)
        assertEquals(SyncState.QUEUED, rec.get("r1")!!.syncState)

        repeat(10) { now += 120_000; processor.runOnce() }
        assertEquals(SyncState.COMPLETED, rec.get("r1")!!.syncState)
        assertEquals(3, api.putCalls)
        assertEquals(1, db.inbox().observeUnreadBlocking())
        assertEquals(null, db.outbox().nextDueAt())
    }
}

private suspend fun uk.co.gitwork.foundry.core.database.InboxDao.observeUnreadBlocking(): Int =
    observeUnread().first()
