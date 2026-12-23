package uk.co.gitwork.foundry.os.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.FoundryProgress
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.speech.PackDownloadWorker
import uk.co.gitwork.foundry.os.speech.PackDownloadWorker.Companion.State as Download
import uk.co.gitwork.foundry.os.speech.SpeechPack

/** Why there's no finished transcript, and the one thing that would help. */
data class TranscriptNotice(val text: String, val step: Step = Step.NONE, val fraction: Float? = null, val busy: Boolean = false, val wrong: Boolean = false) {
    enum class Step { NONE, DOWNLOAD, MOBILE_DATA, TRANSCRIBE, TRY_AGAIN }
}

/** Null when the transcript is finished and there is something to read. */
fun transcriptNotice(
    r: RecordingEntity, t: TranscriptEntity?, hasWords: Boolean, hasPack: Boolean, download: Download,
    batteryLow: Boolean, recordingNow: Boolean, automatic: Boolean,
): TranscriptNotice? {
    val size = "${SpeechPack.TRANSCRIPTION.bytes / 1_000_000} MB"
    val next = if (automatic) "This is written out by itself once it arrives." else "Then you can tap Transcribe here."
    return when {
        t?.state == TranscriptState.READY -> if (hasWords) null else TranscriptNotice("Nobody spoke in this recording.")
        r.durationMs <= 0 -> TranscriptNotice("There's no sound in this recording, so there's nothing to write out.")
        !hasPack -> when (download) {
            is Download.Downloading -> TranscriptNotice("Downloading on-phone speech, ${download.percent}%. $next", fraction = download.percent / 100f, busy = true)
            Download.Waiting -> TranscriptNotice("Waiting for Wi-Fi to download on-phone speech ($size). $next", TranscriptNotice.Step.MOBILE_DATA)
            is Download.Failed -> TranscriptNotice(download.why, TranscriptNotice.Step.DOWNLOAD, wrong = true)
            Download.Idle -> TranscriptNotice("This phone can't write recordings out yet. It needs on-phone speech, a one-off $size download. $next", TranscriptNotice.Step.DOWNLOAD)
        }
        t == null -> TranscriptNotice(if (automatic) "Not written out yet." else "Not written out. Automatic transcripts are off in Settings.", TranscriptNotice.Step.TRANSCRIBE)
        t.state == TranscriptState.FAILED -> TranscriptNotice(t.error ?: "Something went wrong while writing this out.", TranscriptNotice.Step.TRY_AGAIN, wrong = true)
        recordingNow -> TranscriptNotice("Waiting for the recording you're making now to finish.")
        batteryLow -> TranscriptNotice("Paused because the battery is low. It carries on by itself once the phone has charged a bit.")
        t.state == TranscriptState.QUEUED && t.progressMs == 0L -> TranscriptNotice("Next in line. It starts by itself in a moment.", busy = true)
        t.progressMs >= r.durationMs -> TranscriptNotice("Working out who said what. Nearly there.", busy = true)
        else -> TranscriptNotice("Writing it out on this phone, ${percent(t, r)}%. The words appear as they're ready.", fraction = percent(t, r) / 100f, busy = true)
    }
}

/** The notice for [r], kept up to date, with its button. Shows nothing once there's a transcript to read. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranscriptStatus(container: AppContainer, r: RecordingEntity, t: TranscriptEntity?, hasWords: Boolean) {
    val c = FoundryTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pack = SpeechPack.TRANSCRIPTION
    val installed by container.packs.installed.collectAsStateWithLifecycle()
    val download by remember { PackDownloadWorker.observe(context, pack) }.collectAsStateWithLifecycle(Download.Idle)
    val capture by container.captureEngine.status.collectAsStateWithLifecycle()
    val n = transcriptNotice(r, t, hasWords, pack in installed, download, rememberBatteryLow(), capture is CaptureStatus.Active, container.speech.autoTranscribe) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            if (n.wrong) Icon(FoundryIcons.Warning, null, Modifier.padding(top = 1.dp).size(18.dp), c.dangerText)
            Text(n.text, style = FoundryType.bodySm, color = if (n.wrong) c.dangerText else c.text2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (n.busy) FoundryProgress(n.fraction)
        when (n.step) {
            TranscriptNotice.Step.NONE -> Unit
            TranscriptNotice.Step.DOWNLOAD -> FoundryButton(if (n.wrong) "Try the download again" else "Download", { PackDownloadWorker.start(context, pack, mobileData = false) }, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Download)
            TranscriptNotice.Step.MOBILE_DATA -> FlowRow(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                FoundryButton("Use mobile data", { PackDownloadWorker.start(context, pack, mobileData = true) }, icon = FoundryIcons.Download)
                FoundryButton("Cancel", { PackDownloadWorker.cancel(context, pack) }, variant = ButtonVariant.TERTIARY)
            }
            TranscriptNotice.Step.TRANSCRIBE -> FoundryButton("Transcribe", { scope.launch { container.transcribe(r.id) } }, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Notes)
            TranscriptNotice.Step.TRY_AGAIN -> FoundryButton("Try again", { scope.launch { container.transcribe(r.id) } }, icon = FoundryIcons.Retry)
        }
    }
}

/** Under the level Android holds background work back at, and not charging. */
@Composable
private fun rememberBatteryLow(): Boolean {
    val context = LocalContext.current
    fun low(i: Intent?): Boolean {
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return level >= 0 && level * 100 / scale.coerceAtLeast(1) <= 15 && i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0
    }
    var now by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { now = low(intent) } }
        now = low(ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return now
}
