package uk.co.gitwork.foundry.os.ui

import uk.co.gitwork.foundry.os.speech.SpeechPack
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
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
import uk.co.gitwork.foundry.designsystem.tokens.FoundryRadius
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer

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

@OptIn(ExperimentalLayoutApi::class)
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
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(FoundrySpacing.md),
        verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm),
    ) {
        PageTitle("Capture", subtitle = "Recorded on this device. Works offline.")

        WidgetCard(1, "Mode", trailing = { if (active != null) StatusBadge("Locked while recording", Tone.NEUTRAL) }) {
            Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                CaptureMode.entries.forEach { m -> ModeChip(m.label, m == mode, enabled = active == null) { vm.mode.value = m } }
            }
            if (active == null) Column(Modifier.padding(top = FoundrySpacing.sm)) { Toggle("Keep this one on the phone only", localOnly) { vm.localOnly.value = it } }
            }
        }

        WidgetCard(2, "Recorder", trailing = {
            when {
                active?.silencedBySystem == true -> StatusBadge("Mic in use elsewhere", Tone.WARNING)
                active?.paused == true -> StatusBadge("Paused", Tone.WARNING)
                active != null -> StatusBadge("Recording", Tone.DANGER)
                else -> StatusBadge("Ready", Tone.NEUTRAL)
            }
        }) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FoundrySpacing.md)) {
                Text(
                    RecordingService.formatElapsed(active?.elapsedMs ?: 0),
                    style = FoundryType.statDisplay.copy(fontFamily = FoundryType.timestamp.fontFamily, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
                    color = c.text1,
                    modifier = Modifier.semantics { contentDescription = "Elapsed ${RecordingService.formatElapsed(active?.elapsedMs ?: 0)}" },
                )
                LevelMeter(if (active != null && !active.paused) active.levelDb else -90f)
                RecordControl(recording = active != null, onToggle = { if (active != null) vm.stop() else requestAndStart() })
                if (active != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                        FoundryButton(if (active.paused) "Resume" else "Pause", onClick = { if (active.paused) vm.resume() else vm.pause() })
                        FoundryButton("Bookmark", onClick = { vm.bookmark() })
                    }
                }
            }
        }

        val problem = message ?: if (permissionDenied) "Microphone permission was denied. Enable it in system settings to record." else null
        problem?.let {
            Text(it, style = FoundryType.bodySm, color = c.dangerText, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }

        (status as? CaptureStatus.Stopped)?.let { s ->
            WidgetCard(3, "Saved", onClick = { onOpenRecording(s.recordingId) }) {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                    Text(
                        when (s.reason) {
                            StopReason.USER -> "Saved on this device."
                            StopReason.STORAGE_LOW -> "Stopped: storage nearly full. Everything up to this point is saved."
                            StopReason.MICROPHONE_ERROR -> "Stopped: the microphone stopped responding. Audio up to this point is saved."
                            StopReason.PERMISSION_REVOKED -> "Stopped: microphone permission was revoked."
                        },
                        style = FoundryType.bodyMd, color = c.text1,
                    )
                    Text(if (container.speech.autoTranscribe && container.packs.has(SpeechPack.TRANSCRIPTION)) "Transcribing now. Open to follow along." else "Open to review, play back or queue for sync.", style = FoundryType.bodySm, color = c.text3)
                }
            }
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = FoundryTheme.colors
    val shape = RoundedCornerShape(FoundryRadius.md)
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .border(1.dp, if (selected) c.brand else c.border1, shape)
            .background(if (selected) c.brandSoft else c.surface0, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = FoundrySpacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FoundryType.bodySm, color = if (selected) c.brandDeep.takeIf { !c.isDark } ?: c.brand else if (enabled) c.text2 else c.text4)
    }
}

/** Input level bar. Decorative for screen readers: the badge and timer carry the state. */
@Composable
private fun LevelMeter(levelDb: Float) {
    val c = FoundryTheme.colors
    val fraction = ((levelDb + 60f) / 60f).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(4.dp).background(c.border2, RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(c.brand, RoundedCornerShape(2.dp)))
    }
    Spacer(Modifier.height(0.dp))
}
