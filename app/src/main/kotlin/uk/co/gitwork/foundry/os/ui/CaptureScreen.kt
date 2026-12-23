package uk.co.gitwork.foundry.os.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.audio.CaptureEngine
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.core.audio.StartResult
import uk.co.gitwork.foundry.core.audio.StopReason
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.RecordControl
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.style.TextOverflow
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.components.Appear
import uk.co.gitwork.foundry.designsystem.components.SyncStateBadge
import uk.co.gitwork.foundry.designsystem.components.Waveform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

class CaptureViewModel(private val engine: CaptureEngine, localOnlyByDefault: Boolean) : ViewModel() {
    val status: StateFlow<CaptureStatus> = engine.status
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    val mode = MutableStateFlow(CaptureMode.VOICE_NOTE)
    val localOnly = MutableStateFlow(localOnlyByDefault)
    /** A name for the next recording, when it was started from a meeting. */
    var title: String? = null

    fun start(onStarted: () -> Unit) = viewModelScope.launch {
        _message.value = when (val r = engine.start(mode.value, title = title, localOnly = localOnly.value)) {
            is StartResult.Started -> { title = null; onStarted(); null }
            StartResult.AlreadyRecording -> null
            StartResult.NoPermission -> "Microphone permission is needed to record."
            is StartResult.InsufficientStorage -> "Not enough free storage to start (${r.freeBytes / 1_048_576} MB free, 200 MB needed)."
            is StartResult.MicrophoneUnavailable -> "Microphone unavailable: ${r.detail}"
        }
    }

    fun stop() = viewModelScope.launch { engine.stop(StopReason.USER) }
    fun pause() = engine.pause()
    fun resume() = engine.resume()
    fun bookmark() = viewModelScope.launch { engine.addBookmark() }
}

@Composable
fun CaptureScreen(container: AppContainer, onOpenRecording: (String) -> Unit) {
    val vm: CaptureViewModel = viewModel { CaptureViewModel(container.captureEngine, container.speech.localOnly) }
    val status by vm.status.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val localOnly by vm.localOnly.collectAsStateWithLifecycle()
    val request by container.captureRequest.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val c = FoundryTheme.colors
    var permissionDenied by remember { mutableStateOf(false) }

    val startRecording = { vm.start { RecordingService.startForeground(context) } }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        // Notification permission is optional: capture still works, the notification is just hidden.
        if (granted[Manifest.permission.RECORD_AUDIO] == true) { permissionDenied = false; startRecording() }
        else permissionDenied = true
    }
    var askConsent by remember { mutableStateOf(false) }
    val requestPermsAndStart = {
        val needed = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) startRecording() else permissions.launch(needed.toTypedArray())
    }
    // Recording other people: confirm everyone knows before the mic opens.
    val requestAndStart = { val mode = vm.mode.value; if (mode == CaptureMode.MEETING || mode == CaptureMode.INTERVIEW) askConsent = true else requestPermsAndStart() }
    if (askConsent) AlertDialog(
        onDismissRequest = { askConsent = false; vm.title = null },
        title = { Text("Everyone OK with recording?", style = FoundryType.heading5) },
        text = { Text("Tell the people you're with that this is being recorded and will be transcribed. Only start if they agree.", style = FoundryType.bodySm) },
        confirmButton = { FoundryButton("They've agreed", variant = ButtonVariant.PRIMARY, onClick = { askConsent = false; requestPermsAndStart() }) },
        dismissButton = { FoundryButton("Cancel", variant = ButtonVariant.TERTIARY, onClick = { askConsent = false; vm.title = null }) },
    )

    // Taken once: coming back to this screen later must never start another recording.
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        container.captureRequest.value = null
        if (container.captureEngine.status.value is CaptureStatus.Active) return@LaunchedEffect
        vm.mode.value = r.mode; vm.title = r.title
        requestAndStart()
    }

    val active = status as? CaptureStatus.Active
    val haptics = LocalHapticFeedback.current
    var marked by remember(active?.recordingId) { mutableIntStateOf(0) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(FoundrySpacing.md),
        verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm),
    ) {
        PageTitle("Record", subtitle = if (active == null) "Saved on this phone. Works with no signal." else active.title)

        WidgetCard(1, "Recorder", trailing = {
            when {
                active?.silencedBySystem == true -> StatusBadge("Mic in use elsewhere", Tone.WARNING)
                active?.paused == true -> StatusBadge("Paused", Tone.WARNING)
                active != null -> StatusBadge("Recording", Tone.DANGER)
                else -> StatusBadge("Ready", Tone.NEUTRAL)
            }
        }) {
            val level = if (active != null && !active.paused) ((active.levelDb + 60f) / 60f).coerceIn(0f, 1f) else 0f
            val elapsed = RecordingService.formatElapsed(active?.elapsedMs ?: 0)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                Text(
                    elapsed,
                    style = FoundryType.statLarge.copy(fontFamily = FoundryType.timestamp.fontFamily, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
                    color = c.text1, modifier = Modifier.semantics { contentDescription = "Elapsed $elapsed" },
                )
                Waveform(level, active?.elapsedMs ?: 0, live = active != null && !active.paused)
                RecordControl(recording = active != null, onToggle = { if (active != null) vm.stop() else requestAndStart() }, paused = active?.paused == true, level = level)
                AnimatedVisibility(active != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                        FoundryButton(if (active?.paused == true) "Resume" else "Pause", { if (active?.paused == true) vm.resume() else vm.pause() }, icon = if (active?.paused == true) FoundryIcons.Play else FoundryIcons.Pause)
                        FoundryButton(if (marked > 0) "Bookmarked ($marked)" else "Bookmark", { vm.bookmark(); marked++; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }, icon = FoundryIcons.Bookmark)
                    }
                }
                AnimatedVisibility(active == null) { Text("Tap to record", style = FoundryType.bodySm, color = c.text3) }
            }
        }

        val problem = message ?: if (permissionDenied) "Microphone permission was denied. Enable it in system settings to record." else null
        problem?.let {
            Text(it, style = FoundryType.bodySm, color = c.dangerText, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }

        (status as? CaptureStatus.Stopped)?.let { Saved(container, it, onOpenRecording) }

        AnimatedVisibility(active == null) {
            WidgetCard(if (status is CaptureStatus.Stopped) 3 else 2, if (status is CaptureStatus.Stopped) "Next time" else "What it is") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                    Chips(CaptureMode.entries, mode, { it.label }) { vm.mode.value = it }
                    Toggle("Keep this one on the phone only", localOnly) { vm.localOnly.value = it }
                }
            }
        }

    }
}

/** What just finished: is it safe, is it being written out, and where should it go. */
@Composable
private fun Saved(container: AppContainer, s: CaptureStatus.Stopped, onOpen: (String) -> Unit) {
    val c = FoundryTheme.colors
    val r by remember(s.recordingId) { container.database.recordings().observe(s.recordingId) }.collectAsStateWithLifecycle(null)
    val t by remember(s.recordingId) { container.database.transcripts().observe(s.recordingId) }.collectAsStateWithLifecycle(null)
    val lines by remember(s.recordingId) { container.database.transcripts().observeLines(s.recordingId) }.collectAsStateWithLifecycle(emptyList())
    val rec = r ?: return // deleted since
    var renaming by remember { mutableStateOf(false) }
    Appear {
        WidgetCard(2, "Just recorded", contentPadding = PaddingValues(0.dp), trailing = { if (rec.localOnly) StatusBadge("Phone only", Tone.NEUTRAL) else SyncStateBadge(rec.syncState) }) {
            Column {
                Column(Modifier.padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                    Text(rec.title, style = FoundryType.heading5, color = c.text1)
                    Text(
                        when (s.reason) {
                            StopReason.USER -> "Saved on this phone, ${RecordingService.formatElapsed(rec.durationMs)}."
                            StopReason.STORAGE_LOW -> "Stopped: storage nearly full. Everything up to this point is saved."
                            StopReason.MICROPHONE_ERROR -> "Stopped: the microphone stopped responding. Audio up to this point is saved."
                            StopReason.PERMISSION_REVOKED -> "Stopped: microphone permission was revoked."
                        },
                        style = FoundryType.bodySm, color = c.text2,
                    )
                    TranscriptStatus(container, rec, t, hasWords = lines.isNotEmpty())
                    if (lines.isNotEmpty()) Text("“${lines.joinToString(" ") { it.text }}”", style = FoundryType.bodyMd, color = c.text1, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                        FoundryButton("Open", { onOpen(rec.id) }, icon = FoundryIcons.Notes)
                        FoundryButton("Rename", { renaming = true }, icon = FoundryIcons.Pencil)
                    }
                }
                if (!rec.localOnly && container.foundryReady) { HorizontalDivider(color = c.border3); RecordingClient(container, rec) }
            }
        }
    }
    if (renaming) RenameDialog(rec.title, { renaming = false }) { container.rename(rec.id, it) }
}
