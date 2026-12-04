package uk.co.gitwork.foundry.os.ui

import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.core.sync.EnqueueResult
import uk.co.gitwork.foundry.core.sync.SyncScheduler
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.SyncStateBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordingScreen(container: AppContainer, id: String, onBack: () -> Unit) {
    val dao = container.database.recordings()
    val rec by dao.observe(id).collectAsStateWithLifecycle(null)
    val segments by dao.observeSegments(id).collectAsStateWithLifecycle(emptyList())
    val bookmarks by dao.observeBookmarks(id).collectAsStateWithLifecycle(emptyList())
    val ops by container.database.outbox().observeAll().collectAsStateWithLifecycle(emptyList())
    val op = ops.firstOrNull { it.subjectId == id }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val c = FoundryTheme.colors
    var note by remember { mutableStateOf<String?>(null) }
    val player = remember { SegmentPlayer() }
    var playing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { player.release() } }

    val r = rec ?: run {
        Text("Recording not found.", style = FoundryType.bodyMd, color = c.text3, modifier = Modifier.padding(FoundrySpacing.md))
        return
    }
    val files = segments.filter { it.complete && it.bytes > 0 }.map { File(context.filesDir, it.relativePath) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        PageTitle(r.title, subtitle = "${r.mode.label} · ${formatWhen(r.startedAtEpochMs)}")

        WidgetCard(1, "Status", trailing = { SyncStateBadge(r.syncState) }) {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                Text(statusExplanation(r.syncState), style = FoundryType.bodySm, color = c.text2)
                op?.lastError?.let { Text("Last error: $it", style = FoundryType.bodySm, color = c.dangerText) }
                op?.takeIf { it.retryCount > 0 && it.state != SyncState.FAILED }?.let {
                    Text("Retry ${it.retryCount}. Next attempt ${formatWhen(it.nextAttemptAtEpochMs)}.", style = FoundryType.timestamp, color = c.text4)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    when (r.syncState) {
                        SyncState.LOCAL, SyncState.FAILED, SyncState.CANCELLED ->
                            FoundryButton(if (r.syncState == SyncState.LOCAL) "Queue for sync" else "Retry", variant = ButtonVariant.PRIMARY, onClick = {
                                scope.launch {
                                    note = when (val res = container.outboxRepository.enqueueRecording(id, AppContainer.DEFAULT_DESTINATION_ID)) {
                                        EnqueueResult.Queued, EnqueueResult.Requeued -> {
                                            val cfg = container.syncSettings.current()
                                            if (cfg.isConfigured) { SyncScheduler.schedule(context, cfg.wifiOnly); null }
                                            else "Queued. It will stay queued until a sync destination is set in Settings."
                                        }
                                        EnqueueResult.StillRecording -> "Stop the recording first."
                                        is EnqueueResult.AlreadyQueued -> "Already ${res.state.name.lowercase()}."
                                        EnqueueResult.NotFound -> "Recording not found."
                                    }
                                }
                            })
                        SyncState.QUEUED, SyncState.UPLOADING ->
                            FoundryButton("Cancel upload", variant = ButtonVariant.DANGER, onClick = { scope.launch { container.outboxRepository.cancel(id) } })
                        else -> Unit
                    }
                }
                note?.let { Text(it, style = FoundryType.bodySm, color = c.text3) }
            }
        }

        WidgetCard(2, "Playback", trailing = { Text(RecordingService.formatElapsed(r.durationMs), style = FoundryType.timestamp, color = c.text4) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                FoundryButton(if (playing) "Stop" else "Play", enabled = files.isNotEmpty(), onClick = {
                    if (playing) { player.stop(); playing = false } else { player.play(files) { playing = false }; playing = true }
                })
                if (files.isEmpty()) Text("No audio saved.", style = FoundryType.bodySm, color = c.text3)
            }
        }

        if (bookmarks.isNotEmpty()) {
            WidgetCard(3, "Bookmarks") {
                Column { bookmarks.forEach { Text("${RecordingService.formatElapsed(it.offsetMs)}  ${it.label ?: "Bookmark"}", style = FoundryType.timestamp, color = c.text2) } }
            }
        }

        WidgetCard(4, "Segments", trailing = { if (r.captureState.name == "RECOVERED") StatusBadge("Recovered after interruption", Tone.WARNING) }) {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                Text("${r.codec} · ${r.sampleRateHz / 1000} kHz · ${if (r.channels == 1) "mono" else "stereo"} · ${formatBytes(segments.sumOf { it.bytes })}",
                    style = FoundryType.dataLabel, color = c.text4)
                segments.forEach { s ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("%03d  %s  %s".format(s.segmentIndex, RecordingService.formatElapsed(s.durationMs), s.sha256?.take(10) ?: "unhashed"),
                            style = FoundryType.timestamp, color = c.text2)
                        Text(if (s.uploaded) "verified" else if (s.complete) "local" else "writing", style = FoundryType.dataLabel,
                            color = if (s.uploaded) c.success else c.text4)
                    }
                }
            }
        }
        FoundryButton("Back", onClick = onBack, variant = ButtonVariant.TERTIARY)
    }
}

private fun statusExplanation(s: SyncState): String = when (s) {
    SyncState.LOCAL -> "Stored only on this device."
    SyncState.QUEUED -> "Waiting to upload. Sends when the destination is set and the device is online."
    SyncState.UPLOADING -> "Uploading segments. Safe to close the app; it resumes where it stopped."
    SyncState.PROCESSING -> "Uploaded and verified. Waiting for the destination to finish processing."
    SyncState.COMPLETED -> "Processed. The result is in your inbox."
    SyncState.FAILED -> "Didn't sync. The recording is still safe on this device."
    SyncState.CANCELLED -> "Upload cancelled. The recording is still on this device."
}

/** Plays WAV segments back to back. Kept off the critical capture path. */
private class SegmentPlayer {
    private var mp: MediaPlayer? = null
    fun play(files: List<File>, onDone: () -> Unit) {
        stop()
        fun playAt(i: Int) {
            if (i >= files.size) { onDone(); return }
            mp = MediaPlayer().apply {
                setDataSource(files[i].path)
                setOnCompletionListener { release(); mp = null; playAt(i + 1) }
                setOnErrorListener { _, _, _ -> release(); mp = null; onDone(); true }
                prepare(); start()
            }
        }
        playAt(0)
    }
    fun stop() { mp?.run { runCatching { stop() }; release() }; mp = null }
    fun release() = stop()
}
