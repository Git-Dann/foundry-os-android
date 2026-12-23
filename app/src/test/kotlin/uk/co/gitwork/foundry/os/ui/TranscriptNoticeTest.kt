package uk.co.gitwork.foundry.os.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.os.speech.PackDownloadWorker.Companion.State as Download
import uk.co.gitwork.foundry.os.ui.TranscriptNotice.Step

/** Every reason a transcript isn't there says so, and offers the step that would help. */
class TranscriptNoticeTest {
    private val r = RecordingEntity("r", "Note", CaptureMode.VOICE_NOTE, null, null, 0, 60_000, CaptureState.SAVED, SyncState.LOCAL, "wav", "pcm_s16le", 16_000, 1, 16, null, 0)
    private fun t(s: TranscriptState, progress: Long = 0, error: String? = null) = TranscriptEntity("r", s, progress, 0, 0, error, false, 0)
    private fun notice(t: TranscriptEntity?, words: Boolean = false, pack: Boolean = true, download: Download = Download.Idle, low: Boolean = false, recording: Boolean = false, auto: Boolean = true, rec: RecordingEntity = r) =
        transcriptNotice(rec, t, words, pack, download, low, recording, auto)
    private fun check(n: TranscriptNotice?, says: String, step: Step = Step.NONE) { assertTrue(n?.text, n!!.text.contains(says)); assertEquals(step, n.step) }

    @Test fun `each reason has its own words`() {
        check(notice(null, pack = false), "needs on-phone speech", Step.DOWNLOAD)
        check(notice(t(TranscriptState.QUEUED), pack = false, download = Download.Waiting), "Waiting for Wi-Fi", Step.MOBILE_DATA)
        check(notice(null, pack = false, download = Download.Downloading(43)), "43%")
        check(notice(null, pack = false, download = Download.Failed("Not enough space.")), "Not enough space.", Step.DOWNLOAD)
        check(notice(null), "Not written out yet", Step.TRANSCRIBE)
        check(notice(null, auto = false), "off in Settings", Step.TRANSCRIBE)
        check(notice(null, pack = false, auto = false), "tap Transcribe", Step.DOWNLOAD)
        check(notice(t(TranscriptState.QUEUED), low = true), "battery is low")
        check(notice(t(TranscriptState.RUNNING, 10_000), low = true), "battery is low")
        check(notice(t(TranscriptState.QUEUED, 10_000), recording = true), "recording you're making now")
        check(notice(t(TranscriptState.QUEUED)), "Next in line")
        check(notice(t(TranscriptState.RUNNING, 30_000)), "50%")
        check(notice(t(TranscriptState.RUNNING, 60_000)), "who said what")
        check(notice(t(TranscriptState.FAILED, error = "Stopped after 4 tries.")), "4 tries", Step.TRY_AGAIN)
        check(notice(t(TranscriptState.READY)), "Nobody spoke")
        check(notice(null, rec = r.copy(durationMs = 0)), "no sound")
    }

    @Test fun `a finished transcript needs no notice`() { assertNull(notice(t(TranscriptState.READY, 60_000), words = true, pack = false)) }

    @Test fun `playing from a moment finds the right piece`() {
        val clips = listOf(Clip(File("a"), 60_000), Clip(File("b"), 60_000), Clip(File("c"), 5_000))
        assertEquals(0 to 0L, clipAt(clips, -5))
        assertEquals(1 to 0L, clipAt(clips, 60_000))
        assertEquals(2 to 4_000L, clipAt(clips, 124_000))
        assertEquals("past the end", 3, clipAt(clips, 125_000).first)
    }
}
