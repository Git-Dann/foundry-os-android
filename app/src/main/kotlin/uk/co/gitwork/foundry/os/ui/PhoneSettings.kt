package uk.co.gitwork.foundry.os.ui

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.DedicatedPhone
import uk.co.gitwork.foundry.os.speech.PackDownloadWorker
import uk.co.gitwork.foundry.os.speech.SpeechPack
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.components.FoundryProgress

private fun holds(context: Context, role: String) = context.getSystemService(RoleManager::class.java)?.isRoleHeld(role) == true

/** Reads the phone's default apps again whenever the screen comes back, as they change elsewhere. */
@Composable
internal fun rememberRole(role: String): Boolean {
    val context = LocalContext.current
    var held by remember { mutableStateOf(holds(context, role)) }
    LifecycleResumeEffect(role) { held = holds(context, role); onPauseOrDispose { } }
    return held
}

@Composable
fun SpeechCard(container: AppContainer) {
    val c = FoundryTheme.colors
    val s = container.speech
    var changed by remember { mutableIntStateOf(0) }
    val installed by container.packs.installed.collectAsStateWithLifecycle()
    WidgetCard(2, "On-phone speech", trailing = { if (SpeechPack.TRANSCRIPTION in installed) StatusBadge("Ready", Tone.SUCCESS) }) {
        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
            Text("Turns recordings into text, and hears what you ask, on this phone. The sound never leaves it for this, and it works with no signal. English only.",
                style = FoundryType.bodySm, color = c.text3)
            Pack(container, SpeechPack.TRANSCRIPTION, "Listening and transcripts", SpeechPack.TRANSCRIPTION in installed)
            Pack(container, SpeechPack.VOICE, "A voice for spoken answers", SpeechPack.VOICE in installed)
            androidx.compose.runtime.key(changed) {
                Toggle("Transcribe new recordings when they end", s.autoTranscribe) { s.autoTranscribe = it; changed++ }
                Toggle("Answer aloud when I ask aloud", s.speakAnswers) { s.speakAnswers = it; changed++ }
                Toggle("Keep new recordings on this phone only", s.localOnly) { s.localOnly = it; changed++ }
                Toggle("Send new recordings to Foundry by themselves", s.autoSend) { s.autoSend = it; changed++ }
            }
            Text("A recording kept on this phone only is never sent, even with sending switched on.", style = FoundryType.caption, color = c.text4)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pack(container: AppContainer, pack: SpeechPack, title: String, installed: Boolean) {
    val c = FoundryTheme.colors
    val context = LocalContext.current
    val state by remember { PackDownloadWorker.observe(context, pack) }.collectAsStateWithLifecycle(PackDownloadWorker.Companion.State.Idle)
    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
        Text("$title · ${pack.bytes / 1_000_000} MB", style = FoundryType.bodyMdMedium, color = c.text1)
        val now = state
        if (installed) FoundryButton("Delete", { container.packs.delete(pack) }, variant = ButtonVariant.TERTIARY)
        else when (now) {
            is PackDownloadWorker.Companion.State.Downloading -> {
                Text("Downloading, ${now.percent}%", style = FoundryType.bodySm, color = c.text2)
                FoundryProgress(now.percent / 100f)
                FoundryButton("Cancel", { PackDownloadWorker.cancel(context, pack) }, variant = ButtonVariant.TERTIARY)
            }
            PackDownloadWorker.Companion.State.Waiting -> {
                Text("Waiting for Wi-Fi.", style = FoundryType.bodySm, color = c.text2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    FoundryButton("Use mobile data", { PackDownloadWorker.start(context, pack, mobileData = true) })
                    FoundryButton("Cancel", { PackDownloadWorker.cancel(context, pack) }, variant = ButtonVariant.TERTIARY)
                }
            }
            else -> {
                (now as? PackDownloadWorker.Companion.State.Failed)?.let { Text(it.why, style = FoundryType.bodySm, color = c.dangerText) }
                FoundryButton("Download", { PackDownloadWorker.start(context, pack, mobileData = false) }, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Download)
            }
        }
    }
}

/** Foundry as the phone: its home screen and its assistant. Both are Android's own settings, so both undo there. */
@Composable
fun PhoneCard(container: AppContainer) {
    val c = FoundryTheme.colors
    val context = LocalContext.current
    val dedicated = remember { DedicatedPhone(context) }
    val isHome = rememberRole(RoleManager.ROLE_HOME)
    val isAssistant = rememberRole(RoleManager.ROLE_ASSISTANT)
    val chooseHome = rememberChooseHome(dedicated)
    WidgetCard(1, "Foundry as your phone") {
        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                Text("Home screen", style = FoundryType.bodyMdMedium, color = c.text1)
                Text(if (isHome) "Foundry is your home screen." else "Your day, your recordings and your apps, whenever you press Home.", style = FoundryType.bodySm, color = c.text3)
                if (isHome) FoundryButton("Change home app", { openSettings(context, Settings.ACTION_HOME_SETTINGS) })
                else FoundryButton("Make Foundry the home screen", chooseHome, variant = ButtonVariant.PRIMARY)
            }
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                Text("Assistant", style = FoundryType.bodyMdMedium, color = c.text1)
                Text(
                    if (isAssistant) "Foundry is your assistant. Hold the power button to talk. If that opens the power menu instead, change it in Android's Settings under System, Gestures, Press and hold power button."
                    else "Android only lets you choose this yourself: under Digital assistant app, pick Foundry. Then holding the power button opens it.",
                    style = FoundryType.bodySm, color = c.text3,
                )
                FoundryButton(if (isAssistant) "Change assistant" else "Choose assistant", { openSettings(context, Settings.ACTION_VOICE_INPUT_SETTINGS) },
                    variant = if (isAssistant) ButtonVariant.SECONDARY else ButtonVariant.PRIMARY)
            }
            val activity = context as? Activity
            if (dedicated.isDeviceOwner && activity != null) Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                Text("Lock", style = FoundryType.bodyMdMedium, color = c.text1)
                Text("Keeps the phone to Foundry and the apps pinned to Home.", style = FoundryType.bodySm, color = c.text3)
                FlowButtons {
                    FoundryButton("Lock to Foundry", {
                        val pinned = container.apps.pinned(container.apps.all.value, container.apps.pins.value).map { it.component.packageName }
                        dedicated.startKiosk(activity, pinned)
                    })
                    FoundryButton("Unlock", { dedicated.stopKiosk(activity) }, variant = ButtonVariant.TERTIARY)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowButtons(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) { content() }

/** Offers Foundry as a home app, then lets Android ask the person. Declining leaves things as they were. */
@Composable
private fun rememberChooseHome(dedicated: DedicatedPhone): () -> Unit {
    val context = LocalContext.current
    var asked by remember { mutableLongStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        when {
            holds(context, RoleManager.ROLE_HOME) -> Unit
            // Android stops asking after being told no twice, and answers at once without showing anything.
            SystemClock.elapsedRealtime() - asked < 700 -> openSettings(context, Settings.ACTION_HOME_SETTINGS)
            else -> dedicated.setLauncherMode(false)
        }
    }
    return {
        asked = SystemClock.elapsedRealtime()
        dedicated.setLauncherMode(true)
        val roles = context.getSystemService(RoleManager::class.java)
        runCatching { ask.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME)) }.onFailure { openSettings(context, Settings.ACTION_HOME_SETTINGS) }
    }
}

private fun openSettings(context: Context, action: String) {
    runCatching { context.startActivity(Intent(action)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }
}

/** What's left to set up, on Home until it's done or dismissed. */
@Composable
fun SetupCard(container: AppContainer, onSettings: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var hidden by remember { mutableStateOf(prefs.getBoolean("setup_hidden", false)) }
    val installed by container.packs.installed.collectAsStateWithLifecycle()
    val left = listOfNotNull(
        "Download on-phone speech".takeIf { SpeechPack.TRANSCRIPTION !in installed },
        "Download a voice for answers".takeIf { SpeechPack.VOICE !in installed },
        "Make Foundry the home screen".takeIf { !rememberRole(RoleManager.ROLE_HOME) },
        "Hold the power button to talk".takeIf { !rememberRole(RoleManager.ROLE_ASSISTANT) },
    )
    if (hidden || left.isEmpty()) return
    val c = FoundryTheme.colors
    WidgetCard(0, "Finish setting up") {
        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            left.forEach { Text("• $it", style = FoundryType.bodySm, color = c.text2) }
            FlowButtons {
                FoundryButton("Open Settings", onSettings, variant = ButtonVariant.PRIMARY)
                FoundryButton("Hide", { hidden = true; prefs.edit().putBoolean("setup_hidden", true).apply() }, variant = ButtonVariant.TERTIARY)
            }
        }
    }
}
