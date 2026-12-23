package uk.co.gitwork.foundry.os.ui

import uk.co.gitwork.foundry.core.sync.OsTask
import uk.co.gitwork.foundry.core.sync.OsTasks
import uk.co.gitwork.foundry.core.sync.OsTaskMoved
import uk.co.gitwork.foundry.core.sync.IngestHttpException
import uk.co.gitwork.foundry.os.CaptureRequest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.foundation.layout.Column
import uk.co.gitwork.foundry.os.BringingIn
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.isDialog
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
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import uk.co.gitwork.foundry.core.database.InboxEntity
import uk.co.gitwork.foundry.core.sync.OsActionItem
import uk.co.gitwork.foundry.core.sync.OsAnalysis
import uk.co.gitwork.foundry.core.sync.OsClient
import uk.co.gitwork.foundry.core.sync.OsDate
import uk.co.gitwork.foundry.core.sync.OsMeeting
import uk.co.gitwork.foundry.core.sync.OsPerson
import uk.co.gitwork.foundry.core.sync.OsTranscriptLine
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.audio.StopReason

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
        if (name.isEmpty()) return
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
    @Test fun recording() {
        recordings()
        var back = 0
        show("recording", until = "Speaker 2") { RecordingScreen(container, "r1") { back++ } }
        ui.onNodeWithText("Speaker 2", substring = true).assertExists()
        // The way back is at the top of the screen, and stays there however far down you read.
        ui.onRoot().performTouchInput { swipeUp() }
        ui.onNodeWithContentDescription("Back").assertIsDisplayed().assert(SemanticsMatcher("near the top") { it.boundsInRoot.top < 60 }).performClick()
        assertEquals(1, back)
    }
    @Test fun `a named speaker, everywhere they speak`() { // the box itself is RenameDialogTest
        recordings()
        assertEquals(null, runBlocking { container.nameSpeakers("r1", mapOf(1 to "", 2 to " Sam ")) })
        assertEquals("2=Sam", runBlocking { container.database.transcripts().get("r1") }!!.speakerNames)
        show("speakers", until = "Agreed") { RecordingScreen(container, "r1") {} }
        ui.onNodeWithText("Sam").assertExists()
        ui.onNodeWithText("Speaker 1").assertExists()
        ui.onNodeWithText("Speaker 2").assertDoesNotExist()
        ui.onNodeWithText("Name the speakers").assertExists()
        ui.onNodeWithContentDescription("Forward 15 seconds").assertDoesNotExist() // no sound saved for this one
    }
    @Test fun `finding words in a long transcript`() {
        recordings()
        runBlocking { container.database.transcripts().upsertLines((3..12).map { TranscriptLineEntity("r1", it, it * 10_000L, it * 10_000L + 4_000, it % 2 + 1, if (it == 9) "The Homepage copy is the last thing." else "Line number $it.") }) }
        show("", until = "Speaker 2") { RecordingScreen(container, "r1") {} }
        ui.onNodeWithContentDescription("Find in this transcript").performTextInput("homepage")
        ui.waitUntil(5_000) { ui.onAllNodes(hasText("2 places")).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Line number 5.", substring = true).assertDoesNotExist()
        ui.onNodeWithText("The Homepage copy is the last thing.").assertExists()
        ui.waitForIdle(); picture("find")
    }
    @Test fun `audio coming in, and one that couldn't`() {
        show("incoming") { Column { IncomingBar(BringingIn.Working(0.4f)) {}; IncomingBar(BringingIn.Failed("There's no sound in that file.")) {} } }
        ui.onNodeWithContentDescription("Cancel").assertExists()
        ui.onNodeWithContentDescription("Dismiss").assertExists()
    }
    @Test fun `recording in the dark, with nothing to write it out with`() {
        recordings(); runBlocking { container.database.transcripts().upsert(TranscriptEntity("r1", TranscriptState.QUEUED, 0, 0, 0, null, false, 1)); container.database.transcripts().deleteLines("r1") }
        show("recording-waiting-dark", dark = true, until = "needs on-phone speech") { RecordingScreen(container, "r1") {} }
        ui.onNodeWithText("Download").assertIsDisplayed()
    }
    @Test fun `renaming and deleting a recording`() {
        recordings()
        val sound = File(container.captureEngine.recordingsDir, "r1").apply { mkdirs() }
        File(sound, "0.wav").writeBytes(ByteArray(64))
        var back = 0
        show("", until = "Speaker 2") { RecordingScreen(container, "r1") { back++ } }
        assertEquals(null, runBlocking { container.rename("r1", " Kick-off ") }) // the box itself is RenameDialogTest
        assertEquals("Give it a name.", runBlocking { container.rename("r1", " ") })
        ui.waitUntil(5_000) { ui.onAllNodes(hasText("Kick-off")).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Delete").performClick()
        ui.onNodeWithText("Delete this recording?").assertIsDisplayed()
        ui.onNodeWithText("Keep it").performClick()
        ui.waitForIdle()
        assertTrue(sound.exists())
        ui.onNodeWithContentDescription("Delete").performClick()
        ui.onNodeWithText("Delete").performClick()
        ui.waitUntil(5_000) { back == 1 }
        assertEquals(null, runBlocking { container.database.recordings().get("r1") })
        assertEquals(0, runBlocking { container.database.transcripts().lines("r1").size })
        assertFalse(sound.exists())
    }
    @Test fun `all recordings, filtered and slid away`() {
        recordings()
        var opened: String? = null
        show("recordings", until = "Website kick-off") { RecordingsScreen(container, { opened = it }) {} }
        ui.onNodeWithText("Not sent").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Website kick-off with Sam").assertDoesNotExist()
        ui.onNodeWithText("All").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Website kick-off with Sam").performTouchInput { swipeLeft() }
        ui.waitForIdle()
        ui.onNodeWithText("Delete this recording?").assertIsDisplayed()
        ui.onNodeWithText("Keep it").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Website kick-off with Sam").performClick()
        assertEquals("r1", opened)
    }
    @Test fun `a meeting's notes`() {
        val m = OsMeeting(
            "m1", "Website kick-off with Sam", "2026-12-23T09:30:00Z", 1_860_000, "SUMMARISED",
            "The homepage hero goes. Sam sends new copy by Friday, and the launch stays in January.", listOf("Drop the homepage hero", "Launch in January"),
            OsAnalysis(people = listOf(OsPerson("Sam", "Speaker 2", "Client")), dates = listOf(OsDate("2027-01-14", "mid January", "Launch"))),
            listOf(OsTranscriptLine("Speaker 1", "Right, shall we start with the homepage?", 0.4)), null,
            listOf(OsActionItem("a1", "Send the new homepage copy", "Send the new copy", "Sam", "2026-12-25"), OsActionItem("a2", "Book the launch call", "Book it", null, null, true)), OsClient("c1", "Northwind"),
        )
        show("meeting") { SubScreen("Notes", {}) { MeetingNotes(container, m, null, {}, onFile = {}) } }
        ui.onNodeWithText("Northwind").assertExists()
        ui.onNodeWithText("summarised", substring = true, ignoreCase = true).assertDoesNotExist()
    }
    @Test fun `choosing a client`() {
        container.knownClients = listOf("Acme", "Northwind", "Fabrikam").mapIndexed { i, n -> OsClient("c$i", n) }
        var picked: OsClient? = null
        show("clients") { Box(Modifier.background(FoundryTheme.colors.surface0)) { ClientList(container, "c1") { picked = it } } }
        // Signed out here, so it says so; the list itself is covered end to end.
        ui.onNodeWithText("Sign in to Foundry", substring = true).assertExists()
    }
    @Test fun inbox() {
        recordings()
        runBlocking { container.database.inbox().insert(InboxEntity("job:1", "PROCESSING_RESULT", "Website kick-off with Sam", "The homepage hero goes. Sam sends new copy by Friday.", "r1", "Foundry", System.currentTimeMillis(), false)) }
        show("inbox", until = "homepage hero") { InboxScreen(container, {}, {}) }
        ui.onNodeWithText("The homepage hero", substring = true).performClick(); ui.waitForIdle()
        ui.onNodeWithText("Open recording").assertExists()
    }
    @Test fun `recording other people asks whether they've agreed first`() {
        show("", until = "Tap to record") { CaptureScreen(container) {} }
        ui.onNodeWithText("Interview").performClick(); ui.waitForIdle()
        ui.onNodeWithContentDescription("Start recording").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Everyone OK with recording?").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick(); ui.waitForIdle()
        assertTrue(container.captureEngine.status.value !is CaptureStatus.Active)
    }

    /** Someone who needs big text still gets every word and button. */
    @Composable private fun Big(content: @Composable () -> Unit) {
        val d = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 2f), content = content)
    }

    @Test fun `with text at twice the size`() {
        recordings()
        show("big-text", until = "Speaker 2") { Big { RecordingScreen(container, "r1") {} } }
        ui.onNodeWithContentDescription("Delete").assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").assertIsDisplayed()
    }
    @Test fun `big text, the app`() { recordings(); show("big-app", until = "Recent recordings".uppercase()) { Big { FoundryRoot(container, MutableStateFlow(null)) } } }
    @Test fun `big text, recording`() = show("big-capture") { Big { CaptureScreen(container) {} } }
    @Test fun `big text, the list`() { recordings(); show("big-list", until = "Website kick-off") { Big { RecordingsScreen(container, {}) {} } } }
    @Test fun `big text, settings`() = show("big-settings") { Big { SettingsScreen(container) {} } }

    /** Puts the recorder in [s] without a microphone. */
    @Suppress("UNCHECKED_CAST")
    private fun recorder(s: CaptureStatus) {
        val f = container.captureEngine.javaClass.getDeclaredField("_status").apply { isAccessible = true }
        (f.get(container.captureEngine) as MutableStateFlow<CaptureStatus>).value = s
    }

    @Test fun `while recording, and just after`() {
        recordings()
        recorder(CaptureStatus.Active("r9", "Walking home, pricing ideas", false, 42_000, -14f, false))
        show("recording-home", until = "00:42") { FoundryRoot(container, MutableStateFlow(null)) }
        ui.onNodeWithText("Walking home, pricing ideas").assertIsDisplayed().performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Bookmark").assertIsDisplayed()
        ui.onNodeWithText("What it is".uppercase(), substring = true).assertDoesNotExist()
        repeat(40) { i -> recorder(CaptureStatus.Active("r9", "Walking home, pricing ideas", false, 42_000L + i * 100, -40f + (i * 13 % 35), false)); ui.mainClock.advanceTimeBy(100) }
        picture("recording-live")
        recorder(CaptureStatus.Stopped("r2", StopReason.USER))
        ui.waitUntil(5_000) { ui.onAllNodes(hasText("Saved on this phone, 01:35.")).fetchSemanticsNodes().isNotEmpty() }
        picture("recording-saved")
        recorder(CaptureStatus.Idle)
    }
    @Test fun `the whole app, from tab to tab and back`() {
        recordings()
        show("app", until = "Recent recordings".uppercase()) { FoundryRoot(container, MutableStateFlow(null)) }
        ui.onNodeWithText("Website kick-off with Sam").performScrollTo().performClick()
        ui.waitUntil(5_000) { ui.onAllNodes(hasText("Speaker 2", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        picture("app-recording")
        ui.onNodeWithContentDescription("Back").performClick(); ui.waitForIdle()
        for (tab in listOf("Record", "Inbox", "Assistant", "Settings", "Home")) { ui.onAllNodes(hasText(tab) and isSelectable()).onLast().performClick(); ui.waitForIdle() }
        ui.onNodeWithText("Search recordings and apps").assertExists()
    }
    @Test fun `recording kept on the phone can't be queued`() {
        recordings(); show("recording-local", until = "Kept on this phone.") { RecordingScreen(container, "r2") {} }
        ui.onNodeWithText("Send to Foundry").assertDoesNotExist()
    }
    @Test fun `search finds what was said, and asks Foundry otherwise`() {
        recordings()
        show("search") { SearchScreen(container, { _, _ -> }, {}, {}) }
        ui.onNodeWithContentDescription("Search").performTextInput("new copy")
        ui.waitUntil(10_000) { ui.onAllNodes(hasText("send the new copy", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Ask Foundry “new copy”").assertExists()
        picture("search")
    }
    @Test fun `tasks, one ticked and brought back`() {
        val today = java.time.LocalDate.now(); val moved = mutableListOf<Pair<String, String>>(); var refuse = false
        val list = OsTasks(listOf(
            OsTask("1", "Send the homepage copy", "Northwind", "DOING", "HIGH", dueDate = "${today.minusDays(2)}"),
            OsTask("2", "Check the booking form on a phone", "Acme", "TODO", blocked = true, dueDate = "$today"),
            OsTask("3", "Write up pricing ideas from the walk home, with the yearly price first", "Fabrikam", "IN_REVIEW", dueDate = "${today.plusDays(3)}"),
            OsTask("4", "Tidy the image library", "Acme", "BACKLOG"),
        ))
        show("tasks", until = "Tidy the image library") {
            TasksScreen({ list }, { id, to -> if (refuse) throw IngestHttpException(404, "That task isn't on your list any more."); moved += id to to; OsTaskMoved(id, to, "DOING") }, {}) {}
        }
        ui.onNodeWithContentDescription("Mark Send the homepage copy done").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Done: Send the homepage copy").fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle(); picture("tasks-undo")
        ui.onNodeWithText("Undo").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Send the homepage copy").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("1" to "DONE", "1" to "DOING"), moved)
        refuse = true
        ui.onNodeWithContentDescription("Mark Tidy the image library done").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("That task isn't on your list any more.").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Tidy the image library").assertExists()
    }
    @Test fun `tasks from a Foundry that hasn't got them`() = show("tasks-older", until = "This Foundry doesn't offer this to the phone yet.") {
        TasksScreen({ throw IngestHttpException(404, "") }, { _, _ -> error("not asked") }, {}) {}
    }
    @Test fun `calendar, busy and not connected`() {
        val now = java.time.OffsetDateTime.now(); fun at(h: Long) = "${now.plusHours(h)}"
        var record: CaptureRequest? = null
        val day = OsDay("connected", listOf(
            DayEvent("0", "Homepage review", at(-1), at(1), joinUrl = "https://meet.google.com/x"),
            DayEvent("1", "Acme kick-off", at(48), at(49)), DayEvent("2", "Bank holiday", "${now.toLocalDate().plusDays(2)}", "${now.toLocalDate().plusDays(3)}", allDay = true),
            DayEvent("3", "Quarterly catch-up with everyone at Northwind and their agency", at(200), at(201)),
        ))
        show("calendar", dark = true, until = "Homepage review") { CalendarScreen({ day }, { record = it }) {} }
        ui.onNodeWithText("Record this").performClick()
        assertEquals("Homepage review", record?.title)
    }
    @Test fun `calendar not connected`() = show("calendar-none", until = "No calendar yet") { CalendarScreen({ OsDay("not_connected") }, {}) {} }

    @Test fun settings() {
        show("settings") { SettingsScreen(container) {} }
        ui.onNodeWithText("Transcribe new recordings when they end").performScrollTo().performClick()
        assertEquals(false, container.speech.autoTranscribe)
        picture("settings-speech")
    }
}
