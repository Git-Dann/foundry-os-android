package uk.co.gitwork.foundry.os.ui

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
import kotlinx.coroutines.launch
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
fun SettingsScreen(container: AppContainer) {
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

    LaunchedEffect(Unit) {
        val cfg = container.syncSettings.current()
        endpoint = cfg.endpoint; name = cfg.destinationName; wifiOnly = cfg.wifiOnly; hasToken = cfg.hasToken
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        PageTitle("Settings")

        WidgetCard(1, "Sync destination", trailing = {
            StatusBadge(if (endpoint.isNotBlank() && hasToken) "Configured" else "Not set", if (endpoint.isNotBlank() && hasToken) Tone.SUCCESS else Tone.WARNING)
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                Text("Where queued recordings are sent. Only the dev ingest server implements this contract today; Foundry support is proposed in docs/api.",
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
                    FoundryButton("Sync now", enabled = endpoint.isNotBlank() && hasToken, onClick = {
                        SyncScheduler.schedule(context, wifiOnly, policy = ExistingWorkPolicy.REPLACE)
                        saved = "Sync requested. It runs when the network and battery allow."
                    })
                }
                saved?.let { Text(it, style = FoundryType.bodySm, color = c.text3) }
            }
        }

        WidgetCard(2, "Outbox") {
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

        if (profile != null) WidgetCard(3, "Device capabilities") {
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
                Text("Local inference is reported only after a model is installed and benchmarked. None are installed.",
                    style = FoundryType.caption, color = c.text4, modifier = Modifier.padding(top = 4.dp))
            }
        }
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
