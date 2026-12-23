package uk.co.gitwork.foundry.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundryMotion
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing

/** Rises and fades in the first time it's shown, each [index] a moment after the last. Never again on the way back. */
@Composable
fun Appear(index: Int = 0, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var seen by rememberSaveable { mutableStateOf(false) }
    val still = FoundryTheme.preferences.reducedMotion
    val shown = remember { Animatable(if (seen || still) 1f else 0f) }
    LaunchedEffect(Unit) {
        seen = true
        shown.animateTo(1f, tween(FoundryMotion.emphasisedMillis, if (index > 8) 0 else index * 45 /* one you scroll to doesn't queue */, FastOutSlowInEasing))
    }
    Box(modifier.graphicsLayer { alpha = shown.value; translationY = (1f - shown.value) * 20.dp.toPx() }) { content() }
}

/** Gives slightly under a finger. */
@Composable
fun Modifier.pressScale(source: InteractionSource, to: Float = 0.97f): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !FoundryTheme.preferences.reducedMotion) to else 1f, tween(FoundryMotion.quickMillis), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/** How far along something is, from 0 to 1, or null while that isn't known. Say it in words as well. */
@Composable
fun FoundryProgress(fraction: Float?, modifier: Modifier = Modifier) {
    val c = FoundryTheme.colors
    val filled by animateFloatAsState((fraction ?: 0f).coerceIn(0f, 1f), tween(FoundryMotion.emphasisedMillis), label = "progress")
    val slide = pulse(1200)
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.border2).clearAndSetSemantics { }) {
        if (fraction != null) Box(Modifier.fillMaxWidth(filled).fillMaxHeight().background(c.brand, RoundedCornerShape(2.dp)))
        else Box(Modifier.fillMaxWidth(0.35f).fillMaxHeight().graphicsLayer { translationX = slide() * size.width / 0.35f * 0.65f }.background(c.brand, RoundedCornerShape(2.dp)))
    }
}

/** Three dots taking turns, for something being thought about. */
@Composable
fun TypingDots(modifier: Modifier = Modifier) {
    val c = FoundryTheme.colors
    val time = rememberInfiniteTransition(label = "dots").animateFloat(0f, 3f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "dots")
    Row(modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(7.dp).graphicsLayer {
                val d = kotlin.math.abs(((time.value - i + 4.5f) % 3f) - 1.5f) // 0 when it's this dot's turn
                alpha = 1f - 0.7f * (d / 1.5f); translationY = -(1f - (d / 0.75f).coerceAtMost(1f)) * 4.dp.toPx()
            }.background(c.brand, CircleShape))
        }
    }
}

/** Where words are about to be. */
@Composable
fun Skeleton(lines: Int, modifier: Modifier = Modifier) {
    val c = FoundryTheme.colors
    val glow = pulse(800)
    Column(modifier.fillMaxWidth().graphicsLayer { alpha = 0.45f + 0.55f * glow() }.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
        repeat(lines) { i -> Box(Modifier.fillMaxWidth(if (i == lines - 1) 0.55f else if (i % 2 == 0) 1f else 0.85f).height(12.dp).background(c.surface2, RoundedCornerShape(4.dp))) }
    }
}

/** There and back between 0 and 1 for ever. Read it while drawing, so nothing is laid out again for it. */
@Composable
internal fun pulse(ms: Int): () -> Float {
    val v = rememberInfiniteTransition(label = "pulse").animateFloat(0f, 1f, infiniteRepeatable(tween(ms, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    return { v.value }
}
