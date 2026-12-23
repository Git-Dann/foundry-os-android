package uk.co.gitwork.foundry.core.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
import java.security.MessageDigest
import kotlin.random.Random

/**
 * Cross-implementation contract test: real HttpIngestApi + OutboxProcessor + Room against the
 * real dev ingest server. Skipped unless DEV_INGEST_URL and DEV_INGEST_TOKEN are set:
 *
 *   DEV_INGEST_TOKEN=t node tools/dev-ingest-server/server.mjs --port 8787 &
 *   DEV_INGEST_URL=http://127.0.0.1:8787 DEV_INGEST_TOKEN=t ./gradlew :core:sync:testDebugUnitTest
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DevServerEndToEndTest {
    @Test fun `recording syncs to the dev server and the receipt lands in the inbox`() = runBlocking {
        val url = System.getenv("DEV_INGEST_URL")
        val token = System.getenv("DEV_INGEST_TOKEN")
        assumeTrue("DEV_INGEST_URL not set", !url.isNullOrBlank() && !token.isNullOrBlank())

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FoundryDatabase::class.java).build()
        val id = "e2e-${System.nanoTime()}"
        db.recordings().upsert(RecordingEntity(id, "E2E voice note", CaptureMode.VOICE_NOTE, null, null, 0, 3_000,
            CaptureState.SAVED, SyncState.LOCAL, "wav", "pcm_s16le", 16_000, 1, 16, null, 0))
        repeat(3) { i ->
            val bytes = Random(i).nextBytes(32_044)
            File(context.filesDir, "$id-$i.wav").writeBytes(bytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            db.recordings().upsertSegment(AudioSegmentEntity(id, i, "$id-$i.wav", bytes.size.toLong(), 1_000, sha, true, false))
        }
        val api = HttpIngestApi({ url!! }, { token })
        val repo = OutboxRepository(db.outbox(), db.recordings())
        val processor = OutboxProcessor(db.outbox(), db.recordings(), db.inbox(), db.transcripts(), api, context.filesDir, { "Dev ingest server" }, pollIntervalMs = 300)

        repo.enqueueRecording(id, "dev-ingest")
        val deadline = System.currentTimeMillis() + 20_000
        while (db.recordings().get(id)!!.syncState != SyncState.COMPLETED && System.currentTimeMillis() < deadline) {
            processor.runOnce()
            Thread.sleep(300)
        }
        assertEquals(SyncState.COMPLETED, db.recordings().get(id)!!.syncState)
        assertTrue(db.recordings().segments(id).all { it.uploaded })
        val item = db.inbox().observeAll().first().single()
        assertTrue(item.body, item.body.contains("verified 3 segments"))
        assertTrue(item.body.contains("No transcription"))
        db.close()
    }
}
