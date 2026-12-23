package uk.co.gitwork.foundry.os.speech

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Decides when a spoken request is over: a pause after speech, or nobody spoke at all.
 * Pure, unit-tested.
 */
class EndOfSpeech(private val pauseMs: Int = 1_100, private val giveUpMs: Int = 6_000, private val maxMs: Int = 60_000) {
    enum class Verdict { LISTENING, FINISHED, NOTHING_SAID }
    private var total = 0; private var quiet = 0; private var spoken = 0

    fun heard(speech: Boolean, ms: Int): Verdict {
        total += ms
        if (speech) { spoken += ms; quiet = 0 } else quiet += ms
        return when {
            spoken < MIN_SPEECH_MS && total >= giveUpMs -> Verdict.NOTHING_SAID
            spoken >= MIN_SPEECH_MS && quiet >= pauseMs -> Verdict.FINISHED
            total >= maxMs -> Verdict.FINISHED
            else -> Verdict.LISTENING
        }
    }

    private companion object { const val MIN_SPEECH_MS = 150 }
}

/**
 * Hears one spoken request and turns it into text on the phone. The sound is held in memory only,
 * never written to disk or sent anywhere. Used from a visible screen that shows it is listening.
 */
class VoiceInput(private val context: Context, private val packs: PackStore, private val hub: SpeechHub) {
    val hasPermission get() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    val ready get() = hasPermission && packs.has(SpeechPack.TRANSCRIPTION)

    /** The words, or null if nothing was said. [level] is 0..1. [done] ends it early (the person tapped). */
    @SuppressLint("MissingPermission") // checked first
    suspend fun listen(level: (Float) -> Unit, done: () -> Boolean, onHeard: () -> Unit): String? = coroutineScope {
        if (!hasPermission) throw SpeechException("Foundry needs microphone permission to listen.")
        if (!packs.has(SpeechPack.TRANSCRIPTION)) throw SpeechException("Download on-phone speech in Settings first.")
        val loading = launch { orNull { hub.warmUp() } } // while they talk
        val chunks = withContext(Dispatchers.IO) { record(level, done) }
        onHeard()
        loading.join()
        chunks.flatMap { hub.transcribe(it) }.joinToString(" ") { it.text }.trim().ifEmpty { null }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(level: (Float) -> Unit, done: () -> Boolean): List<Chunker.Chunk> {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, SAMPLE_RATE))
        if (mic.state != AudioRecord.STATE_INITIALIZED) { mic.release(); throw SpeechException("The microphone isn't available.") }
        val out = ArrayList<Chunker.Chunk>()
        try {
            SpeechDetector(packs.dir(SpeechPack.TRANSCRIPTION)).use { detector ->
                var speaking = false
                val chunker = Chunker({ w -> detector.isSpeech(w).also { speaking = it } })
                val end = EndOfSpeech()
                val pcm = ShortArray(Chunker.WINDOW); val window = FloatArray(Chunker.WINDOW)
                mic.startRecording()
                while (!done()) {
                    currentCoroutineContext().ensureActive()
                    var n = 0
                    while (n < pcm.size) {
                        val r = mic.read(pcm, n, pcm.size - n)
                        if (r <= 0) throw SpeechException("The microphone stopped responding.")
                        n += r
                    }
                    var sum = 0f
                    for (i in pcm.indices) { window[i] = pcm[i] / 32768f; sum += window[i] * window[i] }
                    level(((20 * log10(sqrt(sum / pcm.size) + 1e-6f) + 55) / 45).coerceIn(0f, 1f))
                    out += chunker.feed(window)
                    when (end.heard(speaking, Chunker.WINDOW * 1000 / SAMPLE_RATE)) {
                        EndOfSpeech.Verdict.LISTENING -> Unit
                        EndOfSpeech.Verdict.FINISHED -> break
                        EndOfSpeech.Verdict.NOTHING_SAID -> return emptyList()
                    }
                }
                chunker.finish()?.let(out::add)
            }
        } finally {
            runCatching { mic.stop() }
            mic.release()
            level(0f)
        }
        return out
    }
}
