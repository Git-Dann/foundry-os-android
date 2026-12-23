package uk.co.gitwork.foundry.core.sync

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject
import uk.co.gitwork.foundry.core.database.FoundryDatabase
import uk.co.gitwork.foundry.core.database.SpeakerNames
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptLineEntity
import uk.co.gitwork.foundry.core.database.TranscriptState

/**
 * An existing phone's database, built from the committed version 1 schema, opens in this version
 * with its recordings intact. Room itself checks the migrated tables against the entities.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun `version 1 upgrades without losing a recording`() = runTest {
        val schema = JSONObject(File("../database/schemas/uk.co.gitwork.foundry.core.database.FoundryDatabase/1.json").readText()).getJSONObject("database")
        val path = context.getDatabasePath("foundry.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i); val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL(
                "INSERT INTO recordings (id,title,mode,startedAtEpochMs,durationMs,captureState,syncState,container,codec,sampleRateHz,channels,bitsPerSample,updatedAtEpochMs) " +
                    "VALUES ('r1','Kick-off','MEETING',1,60000,'SAVED','LOCAL','wav','pcm_s16le',16000,1,16,1)",
            )
            db.version = 1
        }

        val db = FoundryDatabase.create(context)
        val r = db.recordings().get("r1")!!
        assertEquals("Kick-off", r.title)
        assertFalse("existing recordings keep syncing as they did", r.localOnly)
        assertTrue("and there is no filing to do for them", r.clientSent && db.recordings().toFile().isEmpty())
        db.recordings().setClient("r1", null, null, 2)
        db.recordings().markClientSent("r1", null, null)
        assertTrue("null matches null in the database too", db.recordings().get("r1")!!.clientSent)

        val t = db.transcripts()
        t.save(TranscriptEntity("r1", TranscriptState.RUNNING, 2_000, 10, 1, null, false, 1),
            listOf(TranscriptLineEntity("r1", 0, 0, 2_000, null, "We saved 50% on hosting.")))
        assertEquals("r1", t.next()!!.recordingId)
        t.setSpeakerNames("r1", SpeakerNames.write(mapOf(2 to " Sam: \n", 1 to "")))
        t.markSent("r1", taken = true)
        t.get("r1")!!.let { assertTrue(it.sent && it.taken); assertEquals(mapOf(2 to "Sam"), SpeakerNames.read(it.speakerNames)) }
        assertEquals(1, t.search("%50\\%%").size)
        assertEquals("an escaped % is a character, not a wildcard", 0, t.search("%5\\%%").size)
        db.recordings().delete("r1")
        assertEquals("deleting a recording deletes its words", 0, t.lines("r1").size)
        db.close()
    }
}
