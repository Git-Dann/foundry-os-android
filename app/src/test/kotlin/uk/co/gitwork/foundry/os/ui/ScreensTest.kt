package uk.co.gitwork.foundry.os.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasText
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptLineEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.core.sync.DayActionItem
import uk.co.gitwork.foundry.core.sync.DayEvent
import uk.co.gitwork.foundry.core.sync.DayFeed
import uk.co.gitwork.foundry.core.sync.DayTask
import uk.co.gitwork.foundry.core.sync.OsDay
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.FoundryApplication

/** The real app and its screens, drawn off-device. FOUNDRY_SCREENS=<folder> also saves a picture of each. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreensTest.App::class, qualifiers = "w412dp-h915dp-xhdpi")
class ScreensTest {
    /** Robolectric doesn't start WorkManager the way a phone does. */
    class App : FoundryApplication() {
        override fun onCreate() {
            WorkManagerTestInitHelper.initializeTestWorkManager(this)
            super.onCreate()
        }
    }

    @get:Rule val ui = createComposeRule()
    private val container: AppContainer get() = ApplicationProvider.getApplicationContext<FoundryApplication>().container

    private fun show(name: String, dark: Boolean = false, until: String? = null, content: @Composable () -> Unit) {
        ui.setContent { FoundryTheme(darkTheme = dark) { Box(Modifier.fillMaxSize().background(FoundryTheme.colors.canvas)) { content() } } }
        until?.let { ui.waitUntil(10_000) { ui.onAllNodes(hasText(it, substring = true)).fetchSemanticsNodes().isNotEmpty() } }
        ui.waitForIdle()
        picture(name)
    }
    private fun picture(name: String) {
        val folder = System.getenv("FOUNDRY_SCREENS") ?: return
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun recordings() = runBlocking {
        val now = System.currentTimeMillis()
        val r = RecordingEntity("r1", "Website kick-off with Sam", CaptureMode.MEETING, null, null, now - 3_600_000, 1_860_000, CaptureState.SAVED, SyncState.COMPLETED, "wav", "pcm_s16le", 16_000, 1, 16, null, now)
        container.database.recordings().upsert(r)
        container.database.recordings().upsert(r.copy(id = "r2", title = "Voice note · 09:12", mode = CaptureMode.VOICE_NOTE, durationMs = 95_000, startedAtEpochMs = now - 7_200_000, syncState = SyncState.LOCAL, localOnly = true))
        val t = container.database.transcripts()
        t.upsert(TranscriptEntity("r1", TranscriptState.READY, 1_860_000, 214_000, 1, null, false, now))
        t.upsert(TranscriptEntity("r2", TranscriptState.RUNNING, 40_000, 5_000, 1, null, false, now))
        t.upsertLines(listOf(
            TranscriptLineEntity("r1", 0, 400, 5_500, 1, "Right, shall we start with the homepage?"),
            TranscriptLineEntity("r1", 1, 5_600, 9_100, 1, "I think the hero needs to go."),
            TranscriptLineEntity("r1", 2, 9_800, 14_000, 2, "Agreed. I'll send the new copy over by Friday."),
        ))
    }

    private fun day() = runBlocking {
        val now = OffsetDateTime.now().withNano(0)
        val day = OsDay(
            events = listOf(
                DayEvent("e1", "Website kick-off", now.minusMinutes(5).toString(), now.plusMinutes(25).toString(), joinUrl = "https://meet.example.com/abc"),
                DayEvent("e2", "Team holiday", now.toLocalDate().toString(), now.toLocalDate().plusDays(1).toString(), allDay = true),
            ),
            tasks = listOf(DayTask("t1", "Send the revised proposal", "Acme", now.minusDays(2).toLocalDate().toString(), "https://foundry.example.com/t1"), DayTask("t2", "Review homepage copy", "Northwind", now.toLocalDate().toString())),
            overdue = 1, actionItems = listOf(DayActionItem("a1", "Share the brand files with Sam", "m1", "Website kick-off")),
        )
        // The real feed reads this cache when Foundry can't be reached, as here.
        val app = ApplicationProvider.getApplicationContext<FoundryApplication>()
        DayFeed({ day }, File(app.noBackupFilesDir, "day.json")).refresh()
        container.dayFeed.refresh()
    }

    private val nowhere = HomeActions({}, {}, {}, {}, {}, {}, {}, {}, {})

    @Test fun `home as the launcher`() {
        recordings(); day()
        show("home") { HomeScreen(container, launcher = true, nowhere) }
        ui.onNodeWithText("Team holiday").assertExists()
        ui.onNodeWithText("Record this").assertExists()
        ui.onNodeWithText("2 days late").assertExists()
    }
    @Test fun `home in the dark, new phone`() = show("home-empty-dark", dark = true) { HomeScreen(container, launcher = false, nowhere) }
    @Test fun assistant() = show("assistant") { AssistantScreen(container) {} }
    @Test fun `assistant panel answers a phone command with no sign-in`() {
        show("assist-panel-empty") { AssistPanel(container, {}, {}) }
        container.conversation.send("stop recording")
        ui.waitUntil(5_000) { container.conversation.state.value.turns.size == 2 }
        container.conversation.send("what's overdue?")
        ui.waitUntil(5_000) { container.conversation.state.value.turns.size == 4 }
        ui.waitForIdle(); picture("assist-panel")
        assertEquals("Nothing is recording.", container.conversation.state.value.turns[1].text)
        assertEquals(null, container.conversation.state.value.error)
    }
    @Test fun capture() = show("capture") { CaptureScreen(container) {} }
    @Test fun recording() { recordings(); show("recording", until = "Speaker 2") { RecordingScreen(container, "r1") {} }; ui.onNodeWithText("Speaker 2", substring = true).assertExists() }
    @Test fun `recording kept on the phone can't be queued`() {
        recordings(); show("recording-local", until = "Kept on this phone.") { RecordingScreen(container, "r2") {} }
                ui.onNodeWithText("Queue for sync").assertDoesNotExist()
    }
    @Test fun `search finds what was said, and asks Foundry otherwise`() {
        recordings()
        show("search") { SearchScreen(container, {}, {}, {}) }
        ui.onNodeWithContentDescription("Search").performTextInput("new copy")
        ui.waitUntil(10_000) { ui.onAllNodes(hasText("send the new copy", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Ask Foundry “new copy”").assertExists()
        picture("search")
    }
    @Test fun settings() {
        show("settings") { SettingsScreen(container) {} }
        ui.onNodeWithText("Transcribe new recordings when they end").performScrollTo().performClick()
        assertEquals(false, container.speech.autoTranscribe)
        picture("settings-speech")
    }
}
