package uk.co.gitwork.foundry.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundryColors
import uk.co.gitwork.foundry.designsystem.tokens.FoundryRadius
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySize
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType

enum class Tone { INFO, SUCCESS, WARNING, DANGER, NEUTRAL }

private data class ToneColors(val border: Color, val fill: Color, val text: Color)

private fun FoundryColors.tone(t: Tone): ToneColors = when (t) {
    Tone.INFO -> ToneColors(brand.copy(alpha = 0.35f), brandSoft, if (isDark) brand else brandDeep)
    Tone.SUCCESS -> ToneColors(success.copy(alpha = 0.35f), successSoft, success)
    Tone.WARNING -> ToneColors(warning.copy(alpha = 0.35f), warningSoft, warning)
    Tone.DANGER -> ToneColors(danger.copy(alpha = 0.35f), dangerSoft, dangerText)
    Tone.NEUTRAL -> ToneColors(border1, surface1, text3)
}

/**
 * The DESIGN.md badge recipe: 4dp radius (never a pill), 11sp semibold uppercase.
 * Always carries a text label, so state never depends on colour alone (WCAG 1.4.1).
 */
@Composable
fun StatusBadge(label: String, tone: Tone, modifier: Modifier = Modifier) {
    val t = FoundryTheme.colors.tone(tone)
    val shape = RoundedCornerShape(FoundryRadius.sm)
    Box(
        modifier
            .background(t.fill, shape)
            .border(1.dp1(), t.border, shape)
            .padding(horizontal = 8.dp1(), vertical = 2.dp1()),
    ) {
        Text(label.uppercase(), style = FoundryType.microUppercase, color = t.text)
    }
}

/** `widget-status-dot`: the ONLY full-radius element in the system. Decorative; pair it with text. */
@Composable
fun StatusDot(tone: Tone, modifier: Modifier = Modifier) {
    val t = FoundryTheme.colors.tone(tone)
    Box(modifier.size(FoundrySize.statusDot).background(t.text, CircleShape))
}

/** Literal rendering of [SyncState]. Wording is deliberate: nothing implies processing that has not happened. */
fun SyncState.label(): String = when (this) {
    SyncState.LOCAL -> "On device"
    SyncState.QUEUED -> "Queued"
    SyncState.UPLOADING -> "Uploading"
    SyncState.PROCESSING -> "Processing"
    SyncState.COMPLETED -> "Processed"
    SyncState.FAILED -> "Failed"
    SyncState.CANCELLED -> "Cancelled"
}

fun SyncState.tone(): Tone = when (this) {
    SyncState.LOCAL -> Tone.NEUTRAL
    SyncState.QUEUED -> Tone.NEUTRAL
    SyncState.UPLOADING, SyncState.PROCESSING -> Tone.INFO
    SyncState.COMPLETED -> Tone.SUCCESS
    SyncState.FAILED -> Tone.DANGER
    SyncState.CANCELLED -> Tone.WARNING
}

@Composable
fun SyncStateBadge(state: SyncState, modifier: Modifier = Modifier) {
    StatusBadge(
        state.label(),
        state.tone(),
        modifier.semantics { contentDescription = "Sync status: ${state.label()}" },
    )
}
