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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import uk.co.gitwork.foundry.designsystem.tokens.FoundryMotion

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
    paused: Boolean = false,
    /** How loud it is now, from 0 to 1. The ring moves with it. */
    level: Float = 0f,
) {
    val c = FoundryTheme.colors
    val haptics = LocalHapticFeedback.current
    val hapticsOn = FoundryTheme.preferences.hapticsEnabled
    val still = FoundryTheme.preferences.reducedMotion
    val morph = spring<Dp>(dampingRatio = 0.6f, stiffness = 500f)
    val size by animateDpAsState(if (recording) 34.dp else 68.dp, morph, label = "size")
    val corner by animateDpAsState(if (recording) 8.dp else 34.dp, tween(FoundryMotion.standardMillis), label = "corner")
    val live = recording && !paused
    val loud by animateFloatAsState(if (live) level.coerceIn(0f, 1f) else 0f, tween(FoundryMotion.quickMillis), label = "level")
    val breath = pulse(1100)
    val source = remember { MutableInteractionSource() }
    Box(modifier.size(128.dp), contentAlignment = Alignment.Center) {
    if (live) Box(
        Modifier.size(96.dp).graphicsLayer {
            val s = 1f + loud * 0.3f + if (still) 0f else breath() * 0.04f
            scaleX = s; scaleY = s; alpha = 0.18f + loud * 0.2f
        }.background(c.danger, CircleShape),
    )
    Box(
        Modifier
            .size(96.dp)
            .pressScale(source, 0.94f)
            .clip(CircleShape)
            .border(2.dp, if (enabled) c.border1 else c.border3, CircleShape)
            .background(c.surface0)
            .clickable(source, LocalIndication.current, enabled = enabled) {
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
        Box(Modifier.size(size).background(if (enabled) c.danger else c.text4, RoundedCornerShape(corner)))
    }
    }
}

/**
 * The last few seconds of sound, newest on the right. [level] is from 0 to 1 and [tick] changes with
 * each reading. Decorative for screen readers: the timer and badge beside it carry the state.
 */
@Composable
fun Waveform(level: Float, tick: Long, live: Boolean, modifier: Modifier = Modifier) {
    val c = FoundryTheme.colors
    val bars = remember { mutableStateListOf<Float>().apply { repeat(BARS) { add(0f) } } }
    LaunchedEffect(tick, live) {
        if (live) { bars.removeAt(0); bars.add(level.coerceIn(0f, 1f)) }
        else if (tick == 0L) bars.indices.forEach { bars[it] = 0f }
    }
    Canvas(modifier.fillMaxWidth().height(56.dp).clearAndSetSemantics { }) {
        val step = size.width / BARS
        val wide = step * 0.5f
        bars.forEachIndexed { i, v ->
            val tall = (v * size.height).coerceAtLeast(wide)
            drawRoundRect(
                if (v > 0f && live) c.brand else c.border1, Offset(i * step + (step - wide) / 2, (size.height - tall) / 2), Size(wide, tall), CornerRadius(wide / 2),
                alpha = 0.35f + 0.65f * i / BARS,
            )
        }
    }
}

private const val BARS = 44
