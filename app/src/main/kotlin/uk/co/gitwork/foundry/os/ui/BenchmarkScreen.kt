package uk.co.gitwork.foundry.os.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.LocalTranscriptionBench

/** Steps 7 and 16: time on-phone transcription on a real recording. Nothing leaves the phone. */
@Composable
fun BenchmarkScreen(container: AppContainer, onBack: () -> Unit) {
    val c = FoundryTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { LocalTranscriptionBench.modelsDir(context) }
    var models by remember { mutableStateOf(LocalTranscriptionBench.findModels(dir)) }
    val recordings by container.database.recordings().observeAll().collectAsStateWithLifecycle(emptyList())
    var model by remember { mutableStateOf(models.firstOrNull()) }
    var recordingId by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Double?>(null) }
    var report by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val longest = recordings.maxByOrNull { it.durationMs }
    val chosen = recordings.firstOrNull { it.id == recordingId } ?: longest

    Column(Modifier.verticalScroll(rememberScrollState()).padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        PageTitle("Transcription test", subtitle = "How fast this phone transcribes on its own. Runs offline, up to 5 minutes of audio.")

        WidgetCard(1, "Model") {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                if (models.isEmpty()) {
                    Text("No model yet. Copy a sherpa-onnx Whisper folder (with encoder, decoder and tokens files) to:", style = FoundryType.bodySm, color = c.text3)
                    Text(dir.path, style = FoundryType.dataLabel, color = c.text1)
                    Text("See docs/guides/phone-benchmark.md for the adb commands.", style = FoundryType.caption, color = c.text4)
                }
                models.forEach { m ->
                    FoundryButton(m.name, { model = m }, variant = if (m == model) ButtonVariant.PRIMARY else ButtonVariant.SECONDARY)
                }
                FoundryButton("Look again", { models = LocalTranscriptionBench.findModels(dir); if (model == null) model = models.firstOrNull() }, variant = ButtonVariant.TERTIARY)
            }
        }

        WidgetCard(2, "Recording") {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                if (recordings.isEmpty()) Text("Record something first (a few minutes of speech works best).", style = FoundryType.bodySm, color = c.text3)
                recordings.take(5).forEach { r ->
                    FoundryButton("${r.title} · ${r.durationMs / 60_000} min", { recordingId = r.id },
                        variant = if (r.id == chosen?.id) ButtonVariant.PRIMARY else ButtonVariant.SECONDARY)
                }
            }
        }

        FoundryButton(progress?.let { "Running… ${(it * 100).toInt()}%" } ?: "Run test", variant = ButtonVariant.PRIMARY,
            enabled = progress == null && model != null && chosen != null, onClick = {
                val m = model ?: return@FoundryButton
                val r = chosen ?: return@FoundryButton
                progress = 0.0; error = null; report = null
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.Default) {
                            val files = container.database.recordings().segments(r.id).sortedBy { it.segmentIndex }
                                .filter { it.complete && it.bytes > 0 }.map { File(context.filesDir, it.relativePath) }
                            LocalTranscriptionBench.run(context, m, files) { p -> progress = p.coerceAtMost(1.0) }
                        }
                    }.onSuccess { report = it.report("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}") }
                        .onFailure { error = "The test failed: ${it.message ?: it.javaClass.simpleName}" }
                    progress = null
                }
            })

        report?.let { text ->
            WidgetCard(3, "Result") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    Text(text, style = FoundryType.dataLabel, color = c.text1)
                    FoundryButton("Copy result", {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Benchmark", text))
                    })
                }
            }
        }
        error?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
        FoundryButton("Back", onClick = onBack, variant = ButtonVariant.TERTIARY)
    }
}
