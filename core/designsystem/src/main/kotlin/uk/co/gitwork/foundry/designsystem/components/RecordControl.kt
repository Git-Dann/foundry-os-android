package uk.co.gitwork.foundry.designsystem.components

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundryRadius

/**
 * PROVISIONAL Foundry OS component (not yet in DESIGN.md): the primary capture control.
 *
 * A circle that becomes a 6dp-radius square while recording. This is a deliberate,
 * documented exception to "full radius only for status dots": a round record control is a
 * near-universal affordance and matters more here than geometric purity. Flagged for
 * design review in docs/design/design-system.md.
 */
@Composable
fun RecordControl(
    recording: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = FoundryTheme.colors
    val haptics = LocalHapticFeedback.current
    val hapticsOn = FoundryTheme.preferences.hapticsEnabled
    Box(
        modifier
            .size(88.dp)
            .clip(CircleShape)
            .border(2.dp, if (enabled) c.border1 else c.border3, CircleShape)
            .clickable(enabled = enabled) {
                if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onToggle()
            }
            .semantics {
                role = Role.Button
                contentDescription = if (recording) "Stop recording" else "Start recording"
                stateDescription = if (recording) "Recording" else "Not recording"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (recording) {
            Box(Modifier.size(32.dp).background(c.danger, RoundedCornerShape(FoundryRadius.md)))
        } else {
            Box(Modifier.size(64.dp).background(if (enabled) c.danger else c.text4, CircleShape))
        }
    }
}
