package uk.co.gitwork.foundry.os

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.MessageDigest
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.co.gitwork.foundry.core.database.AudioSegmentEntity
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptLineEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.core.model.sync.Backoff
import uk.co.gitwork.foundry.core.sync.IngestHttpException
import uk.co.gitwork.foundry.core.sync.OsClient
import uk.co.gitwork.foundry.core.sync.OutboxProcessor
import uk.co.gitwork.foundry.core.sync.SecretStore
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.os.ui.InboxScreen
import uk.co.gitwork.foundry.os.ui.MeetingScreen
import uk.co.gitwork.foundry.os.ui.RecordingScreen
import uk.co.gitwork.foundry.os.ui.ScreensTest

/**
 * The phone's own code against a real Foundry: sign-in tokens, upload, transcript, filing under a
 * client, renaming and deleting, and the screens showing it. Needs a Foundry with throwaway data:
 *
 *   FOUNDRY_E2E_URL=http://127.0.0.1:3100 FOUNDRY_E2E_REFRESH=<a refresh token for its phone client>
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreensTest.App::class, qualifiers = "w412dp-h915dp-xhdpi")
class RealFoundryTest {
    @get:Rule val ui = createComposeRule()
    private val app: FoundryApplication get() = ApplicationProvider.getApplicationContext()
    private val container get() = app.container

    private fun waitFor(text: String) = ui.waitUntil(20_000) { ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun picture(name: String) {
        ui.waitForIdle()
        val folder = System.getenv("FOUNDRY_SCREENS") ?: return
        File(folder, "$name.png").outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test fun `a voice note, all the way to a client and gone again`() {
        val url = System.getenv("FOUNDRY_E2E_URL"); val refresh = token
        assumeTrue("FOUNDRY_E2E_URL not set", !url.isNullOrBlank() && !refresh.isNullOrBlank())
        val c = container
        val id = java.util.UUID.randomUUID().toString()
        val dao = c.database.recordings()
        runBlocking {
            Security.addProvider(TestKeyStore)
            SecretStore(app).run { put("foundry_base", url); put("foundry_refresh", refresh) }
            c.syncSettings.useFoundry(url!!); c.refreshSyncConfigCache()
            assertTrue(c.foundryReady)
            assertNotNull("the refresh token gets an access token", c.foundryAuth.accessToken())
            assertEquals("no Google account in a test Foundry", "not_connected", c.osApi.calendar().calendar)
            c.osApi.tasks().tasks.firstOrNull()?.let { t -> // moved and put back
                val moved = c.osApi.moveTask(t.id, "DONE"); assertEquals(t.status, moved.was); assertTrue(c.osApi.tasks().tasks.none { it.id == t.id })
                c.osApi.moveTask(t.id, moved.was); assertTrue(c.osApi.tasks().tasks.any { it.id == t.id })
            }

            note(id, "Voice note")

            // Filed before it's sent: Foundry hears about it once it has the recording.
            val clients = c.osApi.clients()
            val northwind = clients.single { it.name == "Northwind" }
            c.file(id, northwind)
            assertFalse(dao.get(id)!!.clientSent)
            assertFalse(c.isInFoundry(id))
            c.outboxRepository.enqueueRecording(id, AppContainer.DEFAULT_DESTINATION_ID)
            val until = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < until && (dao.get(id)!!.meetingId == null || !dao.get(id)!!.clientSent)) { c.outboxProcessor.runOnce(); c.outboxProcessor.fileClients(); Thread.sleep(500) }
        }
        val sent = runBlocking { dao.get(id)!! }
        assertNull(sent.clientError)
        assertTrue("Foundry was told the client", sent.clientSent)
        val meetingId = runBlocking { c.osApi.meetings() }.single { it.osUpload?.id == sent.remoteId }.id
        runBlocking {
            assertEquals("Northwind", c.osApi.meeting(meetingId).client?.name)
            assertEquals("The homepage hero needs to go. Sam sends new copy by Friday.", c.osApi.meeting(meetingId).transcriptData!!.joinToString(" ") { it.text })
            assertEquals("named before it was sent", setOf("Dana"), c.osApi.meeting(meetingId).transcriptData!!.map { it.speaker }.toSet())
            assertNull(c.nameSpeakers(id, mapOf(1 to "Robin")))
            assertEquals("and changed after", setOf("Robin"), c.osApi.meeting(meetingId).transcriptData!!.map { it.speaker }.toSet())
            c.osApi.nameSpeakers(meetingId, mapOf("SPEAKER_00" to "Alex")) // on the web; the phone picks it up when it looks
            assertNull(c.rename(id, "  Homepage thoughts "))
            assertEquals("Homepage thoughts", c.osApi.meeting(meetingId).title)
            assertEquals("Homepage thoughts", dao.get(id)!!.title)
        }

        // Renamed on the web since: the phone catches up when it next looks.
        runBlocking { c.osApi.renameMeeting(meetingId, "Homepage plan") }

        // The screens, with what Foundry really sends.
        var screen by mutableStateOf("inbox")
        var closed = 0
        ui.setContent {
            FoundryTheme(darkTheme = false) {
                Box(Modifier.fillMaxSize().background(FoundryTheme.colors.canvas)) {
                    when (screen) {
                        "inbox" -> InboxScreen(c, {}, { screen = "meeting" })
                        "meeting" -> MeetingScreen(c, meetingId, onOpenRecording = { screen = "recording" }) { closed++ }
                        else -> RecordingScreen(c, id, onOpenMeeting = { screen = "meeting" }) { closed++ }
                    }
                }
            }
        }
        waitFor("Homepage plan"); picture("e2e-inbox")
        ui.waitUntil(5_000) { runBlocking { dao.get(id)!!.title == "Homepage plan" } }
        ui.onNodeWithText("Homepage plan").performClick()
        waitFor("Who can see it".uppercase()); picture("e2e-meeting")
        for (found in listOf("agreed to drop the homepage hero", "Drop the homepage hero", "Priya", "Send the new homepage copy", "Who signs off the design?")) waitFor(found) // the notes: needs an AI, or a stand-in for one
        ui.waitUntil(5_000) { runBlocking { c.database.transcripts().get(id) }!!.speakerNames == "1=Alex" }
        assertEquals("matched up with the phone's copy", meetingId, runBlocking { dao.get(id)!!.meetingId })

        // Move it to another client from its page, then look at it from the recording.
        ui.onNodeWithText("Northwind").performScrollTo().performClick()
        waitFor("Fabrikam"); ui.waitForIdle()
        ui.onNodeWithText("Fabrikam").performClick()
        ui.waitUntil(20_000) { runBlocking { c.osApi.meeting(meetingId) }.client?.name == "Fabrikam" }
        ui.waitUntil(20_000) { runBlocking { dao.get(id)!! }.clientName == "Fabrikam" }
        ui.onNodeWithText("Listen on this phone").performScrollTo().performClick()
        waitFor("Open the notes"); picture("e2e-recording")

        // Deleted on the web: here it's an unsent recording again, and sending it makes a new one there.
        val again = runBlocking {
            c.osApi.deleteMeeting(meetingId)
            assertNull("a new name still sticks here", c.rename(id, "Homepage, again"))
            dao.get(id)!!.run { assertEquals(SyncState.LOCAL, syncState); assertNull(this.meetingId); assertEquals("Homepage, again", title) }
            c.outboxRepository.enqueueRecording(id, AppContainer.DEFAULT_DESTINATION_ID)
            val until = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < until && (dao.get(id)!!.meetingId == null || !dao.get(id)!!.clientSent)) { c.outboxProcessor.runOnce(); c.outboxProcessor.fileClients(); Thread.sleep(500) }
            dao.get(id)!!.meetingId!!.also { m -> c.osApi.meeting(m).run { assertEquals("Fabrikam", client?.name); assertEquals("Homepage, again", title); assertTrue(transcriptData!!.last().text.endsWith("by Friday.")) } }
        }
        ui.waitForIdle()

        // Delete it here and there, after a pause longer than the server keeps a quiet connection open.
        Thread.sleep(7_000)
        ui.onNodeWithContentDescription("Delete").performClick()
        waitFor("Delete it from Foundry too"); ui.onNodeWithText("Delete it from Foundry too", substring = true).performClick()
        ui.onNodeWithText("Delete").performClick()
        ui.waitUntil(20_000) { closed == 1 }
        runBlocking {
            assertNull(dao.get(id))
            assertFalse(File(c.captureEngine.recordingsDir, id).exists())
            assertEquals(404, runCatching { c.osApi.meeting(again) }.exceptionOrNull().let { (it as IngestHttpException).status })
            assertTrue(c.osApi.meetings().none { it.id == again })
        }
    }

    /** Foundry swaps the refresh token each time it's used, so the next test carries on with the latest. */
    @org.junit.After fun keepToken() { runCatching { SecretStore(app).get("foundry_refresh") }.getOrNull()?.let { token = it } }

    private companion object { var token: String? = System.getenv("FOUNDRY_E2E_REFRESH") }

    /** A note with two pieces of sound and its words, as the phone leaves it. */
    private suspend fun note(id: String, title: String) {
        val c = container; val dao = c.database.recordings()
        dao.upsert(RecordingEntity(id, title, CaptureMode.VOICE_NOTE, null, null, System.currentTimeMillis() - 60_000, 4_000, CaptureState.SAVED, SyncState.LOCAL, "wav", "pcm_s16le", 16_000, 1, 16, null, 0))
        repeat(2) { i ->
            val f = File(c.captureEngine.recordingsDir, "$id/$i.wav").apply { parentFile!!.mkdirs(); writeBytes(tone(2)) }
            val sha = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            dao.upsertSegment(AudioSegmentEntity(id, i, f.relativeTo(app.filesDir).path, f.length(), 2_000, sha, true, false))
        }
        c.database.transcripts().run {
            upsert(TranscriptEntity(id, TranscriptState.READY, 4_000, 900, 1, null, false, 0))
            setSpeakerNames(id, "1=Dana")
            upsertLines(listOf(TranscriptLineEntity(id, 0, 100, 1_900, 1, "The homepage hero needs to go."), TranscriptLineEntity(id, 1, 2_100, 3_800, 1, "Sam sends new copy by Friday.")))
        }
    }

    /** FOUNDRY_E2E_BAD_URL: the same Foundry behind something that cuts calls off, loses answers and says 502. */
    @Test fun `eight notes over a bad connection arrive once each, filed and with their words`() {
        val bad = System.getenv("FOUNDRY_E2E_BAD_URL"); val good = System.getenv("FOUNDRY_E2E_URL"); val refresh = token
        assumeTrue("FOUNDRY_E2E_BAD_URL not set", !bad.isNullOrBlank() && !refresh.isNullOrBlank())
        val c = container; val dao = c.database.recordings()
        runBlocking {
            Security.addProvider(TestKeyStore)
            SecretStore(app).run { put("foundry_base", bad); put("foundry_refresh", refresh); put("foundry_access", null) }
            c.syncSettings.useFoundry(bad!!); c.refreshSyncConfigCache()
            val run = "Bad line ${System.nanoTime()}"
            val ids = List(8) { java.util.UUID.randomUUID().toString() }
            ids.forEachIndexed { i, id -> note(id, "$run $i"); c.outboxRepository.enqueueRecording(id, AppContainer.DEFAULT_DESTINATION_ID) }
            var clients = emptyList<OsClient>()
            while (clients.isEmpty()) clients = runCatching { c.osApi.clients() }.getOrDefault(emptyList())
            ids.forEach { dao.setClient(it, clients.single { k -> k.name == "Acme" }.id, "Acme", 0) }
            val processor = OutboxProcessor(c.database.outbox(), dao, c.database.inbox(), c.database.transcripts(), c.ingestApi, app.filesDir, { "Foundry" }, Backoff(baseMs = 20, capMs = 200, maxAttempts = 40), pollIntervalMs = 50)
            val until = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < until && ids.any { dao.get(it)!!.run { syncState != SyncState.COMPLETED || !clientSent } }) { processor.runOnce(); processor.fileClients(); Thread.sleep(50) }
            ids.forEach { id -> dao.get(id)!!.run { assertEquals(c.database.outbox().latestFor(id, "UPLOAD_RECORDING")?.lastError, SyncState.COMPLETED, syncState); assertTrue(clientSent); assertNull(clientError) } }
            assertTrue("still signed in", c.foundryAuth.isSignedIn)
            assertTrue("Foundry's transcript is the phone's, so names can still be changed", ids.all { c.database.transcripts().get(it)!!.taken })
            c.syncSettings.useFoundry(good!!); SecretStore(app).put("foundry_base", good); c.refreshSyncConfigCache()
            val there = c.osApi.meetings().filter { it.title.startsWith(run) }
            assertEquals("once each", ids.size, there.size)
            there.forEach { m -> c.osApi.meeting(m.id).run { assertEquals("Acme", client?.name); assertTrue(transcriptData!!.single().text.endsWith("by Friday.")); assertEquals("SUMMARISED", status) } }
        }
    }

    private fun tone(seconds: Int): ByteArray {
        val n = 16_000 * seconds
        return ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + n * 2); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(16_000); putInt(32_000); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(n * 2); repeat(n) { putShort((sin(it * 0.17) * 9_000).toInt().toShort()) }
        }.array()
    }

    /** Robolectric has no Android key store: one that keeps a key in memory, enough for [SecretStore]. */
    object TestKeyStore : Provider("AndroidKeyStore", 1.0, "test") {
        private fun readResolve(): Any = TestKeyStore
        val held = HashMap<String, SecretKey>()
        init { put("KeyStore.AndroidKeyStore", Store::class.java.name); put("KeyGenerator.AES", Generator::class.java.name) }
        class Generator : KeyGeneratorSpi() {
            override fun engineInit(r: SecureRandom?) = Unit
            override fun engineInit(p: AlgorithmParameterSpec?, r: SecureRandom?) = Unit
            override fun engineInit(size: Int, r: SecureRandom?) = Unit
            override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES").also { held["foundry.secrets.v1"] = it }
        }
        class Store : KeyStoreSpi() {
            override fun engineGetEntry(a: String, p: KeyStore.ProtectionParameter?): KeyStore.Entry? = held[a]?.let { KeyStore.SecretKeyEntry(it) }
            override fun engineGetKey(a: String, p: CharArray?): Key? = held[a]
            override fun engineContainsAlias(a: String) = a in held
            override fun engineIsKeyEntry(a: String) = a in held
            override fun engineLoad(s: InputStream?, p: CharArray?) = Unit
            override fun engineSize() = held.size
            override fun engineAliases() = Collections.enumeration(held.keys)!!
            override fun engineDeleteEntry(a: String) { held.remove(a) }
            override fun engineGetCertificateChain(a: String?): Array<Certificate>? = null
            override fun engineGetCertificate(a: String?): Certificate? = null
            override fun engineGetCreationDate(a: String?): Date? = null
            override fun engineSetKeyEntry(a: String?, k: Key?, p: CharArray?, c: Array<out Certificate>?) = Unit
            override fun engineSetKeyEntry(a: String?, k: ByteArray?, c: Array<out Certificate>?) = Unit
            override fun engineSetCertificateEntry(a: String?, c: Certificate?) = Unit
            override fun engineIsCertificateEntry(a: String?) = false
            override fun engineGetCertificateAlias(c: Certificate?): String? = null
            override fun engineStore(s: OutputStream?, p: CharArray?) = Unit
        }
    }
}
