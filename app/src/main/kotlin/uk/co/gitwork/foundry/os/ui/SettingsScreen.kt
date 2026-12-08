package uk.co.gitwork.foundry.os.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import android.os.StatFs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.ExistingWorkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.core.sync.Memory
import uk.co.gitwork.foundry.os.BriefingWorker
import uk.co.gitwork.foundry.os.DedicatedPhone
import uk.co.gitwork.foundry.os.FoundryPush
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

@Composable
fun SettingsScreen(container: AppContainer, signInResult: MutableStateFlow<String?>, onAgents: () -> Unit, onBenchmark: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = FoundryTheme.colors
    var endpoint by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var wifiOnly by remember { mutableStateOf(false) }
    var hasToken by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }
    val ops by container.database.outbox().observeAll().collectAsStateWithLifecycle(emptyList())
    val profile = remember { runCatching { container.deviceProfiler.profile() }.getOrNull() }
    val freeBytes = remember { StatFs(context.filesDir.path).availableBytes }

    var foundry by remember { mutableStateOf(false) }
    var notReady by remember { mutableStateOf<String?>(null) }
    var foundryUrl by remember { mutableStateOf(DEFAULT_FOUNDRY) }
    val signIn by signInResult.collectAsStateWithLifecycle()
    val dedicated = remember { DedicatedPhone(context) }
    var launcher by remember { mutableStateOf(dedicated.launcherMode) }
    var briefing by remember { mutableStateOf(BriefingWorker.isOn(context)) }
    var push by remember { mutableStateOf(FoundryPush.isOn(context)) }
    var pushNote by remember { mutableStateOf<String?>(null) }
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var memories by remember { mutableStateOf<List<Memory>>(emptyList()) }
    var newMemory by remember { mutableStateOf("") }

    suspend fun load() {
        val cfg = container.syncSettings.current()
        endpoint = cfg.endpoint; name = cfg.destinationName; wifiOnly = cfg.wifiOnly; hasToken = cfg.hasToken
        foundry = cfg.foundry; notReady = cfg.notReadyReason
        if (cfg.foundry) foundryUrl = cfg.endpoint
        if (container.foundryReady) runCatching { container.osApi.memories() }.onSuccess { memories = it }
    }
    LaunchedEffect(signIn) { load() }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        PageTitle("Settings")

        Section("Account")
        WidgetCard(1, "Foundry", trailing = { StatusBadge(if (foundry) "Signed in" else "Not signed in", if (foundry) Tone.SUCCESS else Tone.NEUTRAL) }) {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                signIn?.let { Text(it, style = FoundryType.bodySm, color = c.text2) }
                if (foundry) {
                    Text("Recordings sync to $foundryUrl. The assistant, meetings and briefings use this account.", style = FoundryType.bodySm, color = c.text3)
                    Toggle("Notify me when notes are ready or a machine needs my OK", push) { on ->
                        scope.launch {
                            if (on) {
                                if (android.os.Build.VERSION.SDK_INT >= 33) notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                FoundryPush.enable(context, container) { ok ->
                                    push = ok
                                    pushNote = if (ok) null else "Install a UnifiedPush app such as ntfy, then try again. Google's push isn't used."
                                }
                            } else { FoundryPush.disable(context, container); push = false }
                        }
                    }
                    pushNote?.let { Text(it, style = FoundryType.bodySm, color = c.text3) }
                    FoundryButton("Sign out", onClick = {
                        scope.launch {
                            FoundryPush.disable(context, container); push = false
                            withContext(Dispatchers.IO) { container.foundryAuth.signOut() }
                            container.syncSettings.leaveFoundry(); container.refreshSyncConfigCache()
                            signInResult.value = "Signed out."
                        }
                    })
                } else {
                    Text("Sign in with your Foundry account. The app gets a short-lived token; no password or API key is stored.", style = FoundryType.bodySm, color = c.text3)
                    Field("Foundry address", foundryUrl, { foundryUrl = it }, DEFAULT_FOUNDRY, KeyboardType.Uri)
                    FoundryButton("Sign in with Foundry", variant = ButtonVariant.PRIMARY, enabled = foundryUrl.startsWith("https://"), onClick = {
                        val url = container.foundryAuth.beginSignIn(foundryUrl.trim())
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            .onFailure { signInResult.value = "No browser available to sign in." }
                    })
                }
            }
        }

        Section("Sync")

        if (!foundry) WidgetCard(2, "Developer server", trailing = {
            StatusBadge(if (endpoint.isNotBlank() && hasToken) "Configured" else "Not set", if (endpoint.isNotBlank() && hasToken) Tone.SUCCESS else Tone.WARNING)
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                Text("For testing against tools/dev-ingest instead of Foundry.",
                    style = FoundryType.bodySm, color = c.text3)
                Field("Endpoint", endpoint, { endpoint = it }, "https://… or http://192.168.x.x:8787 (debug builds only)", KeyboardType.Uri)
                Field("Name", name, { name = it }, "Dev ingest server")
                Field(if (hasToken) "Access token (saved, enter to replace)" else "Access token", token, { token = it }, "Bearer token", KeyboardType.Password, secret = true)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Sync on Wi-Fi only", style = FoundryType.bodyMd, color = c.text1)
                    Switch(wifiOnly, { wifiOnly = it },
                        modifier = Modifier.semantics { stateDescription = if (wifiOnly) "On" else "Off" },
                        colors = SwitchDefaults.colors(checkedTrackColor = c.brand))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    FoundryButton("Save", variant = ButtonVariant.PRIMARY, onClick = {
                        scope.launch {
                            container.syncSettings.update(endpoint, name, wifiOnly, token.ifBlank { null })
                            container.refreshSyncConfigCache()
                            if (token.isNotBlank()) hasToken = true
                            token = ""
                            saved = "Saved."
                        }
                    })
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            FoundryButton("Sync now", enabled = notReady == null, onClick = {
                SyncScheduler.schedule(context, wifiOnly, policy = ExistingWorkPolicy.REPLACE)
                saved = "Sync requested. It runs when the network and battery allow."
            })
            Text(saved ?: notReady ?: "", style = FoundryType.bodySm, color = c.text3, modifier = Modifier.weight(1f))
        }

        WidgetCard(3, "Outbox") {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                if (ops.isEmpty()) Text("Empty.", style = FoundryType.bodySm, color = c.text3)
                ops.take(20).forEach { op ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${op.type.name.lowercase().replace('_', ' ')} · ${op.subjectId?.take(8)}", style = FoundryType.timestamp, color = c.text2)
                            op.lastError?.let { Text(it, style = FoundryType.caption, color = c.dangerText, maxLines = 2) }
                        }
                        SyncStateBadge(op.state)
                    }
                }
            }
        }

        if (foundry) {
            Section("Assistant")
            WidgetCard(4, "Morning briefing") {
                Toggle("A daily summary at 7:30 of what's due and what changed", briefing) { briefing = it; BriefingWorker.set(context, it) }
            }
            WidgetCard(5, "What Foundry remembers about you") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    if (memories.isEmpty()) Text("Nothing yet. Say “remember …” to the assistant, or add one here.", style = FoundryType.bodySm, color = c.text3)
                    memories.forEach { m ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(m.text, style = FoundryType.bodySm, color = c.text1, modifier = Modifier.weight(1f))
                            FoundryButton("Forget", variant = ButtonVariant.TERTIARY, onClick = {
                                scope.launch { runCatching { container.osApi.deleteMemory(m.id) }.onSuccess { memories = memories - m } }
                            })
                        }
                    }
                    Field("Add a memory", newMemory, { newMemory = it }, "I prefer calls in the morning")
                    FoundryButton("Add", enabled = newMemory.isNotBlank(), onClick = {
                        scope.launch { runCatching { container.osApi.addMemory(newMemory.trim()) }.onSuccess { memories = listOf(it) + memories; newMemory = "" } }
                    })
                }
            }
            Section("Remote agents")
            WidgetCard(6, "Your machines") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    Text("Ask your own computers to do named jobs. Nothing runs until you approve the exact command.", style = FoundryType.bodySm, color = c.text3)
                    FoundryButton("Open agents", onClick = onAgents)
                }
            }
        }

        Section("Dedicated phone")
        WidgetCard(7, "Foundry as the home screen") {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                Toggle("Offer Foundry as a launcher. Pick it when Android asks.", launcher) { dedicated.setLauncherMode(it); launcher = it }
                val activity = context as? android.app.Activity
                if (dedicated.isDeviceOwner && activity != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                        FoundryButton("Lock to Foundry", onClick = { dedicated.startKiosk(activity) })
                        FoundryButton("Unlock", variant = ButtonVariant.TERTIARY, onClick = { dedicated.stopKiosk(activity) })
                    }
                } else Text("Kiosk lock needs Foundry set as device owner over adb on a freshly reset phone. See docs/guides/dedicated-phone.md.",
                    style = FoundryType.caption, color = c.text4)
            }
        }

        Section("Device")
        if (profile != null) WidgetCard(8, "Device capabilities") {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                Text("${profile.manufacturer} ${profile.model} · ${profile.platformVersion}", style = FoundryType.bodyMdMedium, color = c.text1)
                Text("Class ${profile.deviceClass} · ${profile.abis.joinToString()} · RAM ${formatBytes(profile.totalRamBytes)}", style = FoundryType.dataLabel, color = c.text4)
                profile.display?.let {
                    Text("Display ${it.widthPx}×${it.heightPx} @ ${it.densityDpi}dpi · up to ${"%.0f".format(it.maxRefreshRateHz)} Hz · ${it.shape}",
                        style = FoundryType.dataLabel, color = c.text4)
                }
                Text("Free storage ${formatBytes(freeBytes)}", style = FoundryType.dataLabel, color = c.text4)
                Text(profile.capabilities.sortedBy { it.name }.joinToString(" · ") { it.name.lowercase().replace('_', ' ') },
                    style = FoundryType.caption, color = c.text3)
                Text("On-phone transcription is measured, not assumed. Copy a model onto the phone, then run the test.",
                    style = FoundryType.caption, color = c.text4, modifier = Modifier.padding(top = 4.dp))
                FoundryButton("Test on-phone transcription", onClick = onBenchmark)
            }
        }
    }
}


private const val DEFAULT_FOUNDRY = "https://foundry.gitwork.co.uk"

@Composable
private fun Section(title: String) {
    Text(title.uppercase(), style = FoundryType.dataLabel, color = FoundryTheme.colors.text4, modifier = Modifier.padding(top = FoundrySpacing.sm))
}

@Composable
private fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = FoundryTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = FoundryType.bodyMd, color = c.text1, modifier = Modifier.weight(1f))
        Switch(on, onChange, modifier = Modifier.semantics { stateDescription = if (on) "On" else "Off" },
            colors = SwitchDefaults.colors(checkedTrackColor = c.brand))
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, placeholder: String, type: KeyboardType = KeyboardType.Text, secret: Boolean = false) {
    val c = FoundryTheme.colors
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(label, style = FoundryType.caption) },
        placeholder = { Text(placeholder, style = FoundryType.bodySm, color = c.text4) },
        singleLine = true,
        textStyle = FoundryType.bodyMd,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.brand, unfocusedBorderColor = c.border1, focusedContainerColor = c.surface0, unfocusedContainerColor = c.surface0),
        modifier = Modifier.fillMaxWidth(),
    )
}
