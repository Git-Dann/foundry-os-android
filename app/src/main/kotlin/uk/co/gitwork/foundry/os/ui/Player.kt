package uk.co.gitwork.foundry.os.ui

import android.media.MediaPlayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.delay
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.pressScale
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType

class Clip(val file: File, val durationMs: Long)

/** Which clip [ms] falls in, and how far into it. */
fun clipAt(clips: List<Clip>, ms: Long): Pair<Int, Long> {
    var left = ms.coerceAtLeast(0)
    clips.forEachIndexed { i, c -> if (left < c.durationMs) return i to left; left -= c.durationMs }
    return clips.size to 0
}

/** Plays a recording's segments as one, from anywhere in it. Kept off the capture path. */
class RecordingPlayer(private val clips: List<Clip>) {
    var playing by mutableStateOf(false); private set
    var positionMs by mutableLongStateOf(0); private set
    var problem by mutableStateOf(false); private set
    var speed by mutableFloatStateOf(1f); private set
    val totalMs = clips.sumOf { it.durationMs }
    private var mp: MediaPlayer? = null
    private var index = 0

    fun toggle() { if (playing) { tick(); stop() } else playFrom(if (positionMs >= totalMs) 0 else positionMs) }

    fun playFrom(ms: Long) {
        stop()
        val (i, into) = clipAt(clips, ms)
        if (i >= clips.size) return
        positionMs = ms; problem = false; playing = true
        play(i, into)
    }

    fun seek(ms: Long) { if (playing) playFrom(ms) else positionMs = ms.coerceIn(0, totalMs) }

    fun skip(ms: Long) = seek((positionMs + ms).coerceIn(0, totalMs))

    fun nextSpeed() {
        speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size]
        mp?.let { p -> runCatching { p.playbackParams = p.playbackParams.setSpeed(speed) } }
    }

    fun tick() { mp?.let { p -> runCatching { positionMs = clips.take(index).sumOf { it.durationMs } + p.currentPosition } } }

    private fun play(i: Int, into: Long) {
        if (i >= clips.size) { stop(); positionMs = totalMs; return }
        index = i
        val p = MediaPlayer()
        mp = p
        runCatching {
            p.setDataSource(clips[i].file.path)
            p.setOnCompletionListener { it.release(); if (mp === it) { mp = null; play(i + 1, 0) } }
            p.setOnErrorListener { _, _, _ -> stop(); problem = true; true }
            p.prepare()
            if (into > 0) p.seekTo(into, MediaPlayer.SEEK_CLOSEST)
            p.start()
            if (speed != 1f) p.playbackParams = p.playbackParams.setSpeed(speed)
        }.onFailure { stop(); problem = true }
    }

    fun stop() { mp?.run { runCatching { stop() }; release() }; mp = null; playing = false }

    private companion object { val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f) }
}

@Composable
fun rememberPlayer(clips: List<Clip>): RecordingPlayer {
    val player = remember(clips.size, clips.firstOrNull()?.file) { RecordingPlayer(clips) }
    DisposableEffect(player) { onDispose { player.stop() } }
    LaunchedEffect(player, player.playing) { while (player.playing) { player.tick(); delay(100) } }
    return player
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerBar(player: RecordingPlayer) {
    val c = FoundryTheme.colors
    val source = remember { MutableInteractionSource() }
    val playing = player.playing
    val at = RecordingService.formatElapsed(player.positionMs)
    val total = RecordingService.formatElapsed(player.totalMs)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        Box(
            Modifier.size(56.dp).pressScale(source, 0.9f).clip(CircleShape).background(if (player.totalMs > 0) c.brand else c.text4)
                .clickable(source, LocalIndication.current, enabled = player.totalMs > 0, role = Role.Button, onClick = player::toggle)
                .semantics { contentDescription = if (playing) "Pause" else "Play" },
            contentAlignment = Alignment.Center,
        ) { AnimatedContent(playing, label = "play") { Icon(if (it) FoundryIcons.Pause else FoundryIcons.Play, null, Modifier.size(26.dp), c.onBrand) } }
        Column(Modifier.weight(1f)) {
            val slider = remember(player) { SliderState(0f, 0, 0f..player.totalMs.toFloat().coerceAtLeast(1f)) }
            LaunchedEffect(player.positionMs) { slider.value = player.positionMs.toFloat() }
            Slider(
                slider, { player.seek(it.toLong()) }, enabled = player.totalMs > 0,
                thumb = { Box(Modifier.size(18.dp).background(if (player.totalMs > 0) c.brand else c.text4, CircleShape)) },
                track = {
                    SliderDefaults.Track(
                        it, Modifier.height(4.dp), enabled = player.totalMs > 0, drawStopIndicator = null, thumbTrackGapSize = 0.dp,
                        colors = SliderDefaults.colors(activeTrackColor = c.brand, inactiveTrackColor = c.border1, disabledActiveTrackColor = c.border1, disabledInactiveTrackColor = c.border1),
                    )
                },
                modifier = Modifier.semantics { contentDescription = "Position"; stateDescription = "$at of $total" },
            )
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(if (player.problem) "This part couldn't be played." else at, style = FoundryType.timestamp, color = if (player.problem) c.dangerText else c.text3)
                Text(if (player.totalMs > 0) total else "No audio saved", style = FoundryType.timestamp, color = c.text4)
            }
            if (player.totalMs > 0) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                PlayerKey("−15 s", "Back 15 seconds") { player.skip(-15_000) }
                PlayerKey(speedLabel(player.speed), "Speed ${speedLabel(player.speed)}. Change it", player::nextSpeed)
                PlayerKey("+15 s", "Forward 15 seconds") { player.skip(15_000) }
            }
        }
    }
}

private fun speedLabel(speed: Float) = "${if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()}×"

@Composable
private fun PlayerKey(text: String, says: String, onClick: () -> Unit) {
    val c = FoundryTheme.colors
    Box(
        Modifier.defaultMinSize(64.dp, 48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick).clearAndSetSemantics { contentDescription = says; role = Role.Button; onClick { onClick(); true } },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = FoundryType.bodySm, color = c.brand) }
}
