package uk.co.gitwork.foundry.os.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Makes speech from text, on the phone. */
class Voice(dir: File, private val sid: Int = 0) : AutoCloseable {
    private val tts = OfflineTts(
        config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = File(dir, "duration_predictor.int8.onnx").path, textEncoder = File(dir, "text_encoder.int8.onnx").path,
                    vectorEstimator = File(dir, "vector_estimator.int8.onnx").path, vocoder = File(dir, "vocoder.int8.onnx").path,
                    ttsJson = File(dir, "tts.json").path, unicodeIndexer = File(dir, "unicode_indexer.bin").path, voiceStyle = File(dir, "voice.bin").path,
                ),
                numThreads = 2,
            ),
        ),
    )
    val sampleRate = tts.sampleRate()
    fun say(sentence: String): FloatArray = tts.generateWithConfig(sentence, GenerationConfig(sid = sid, speed = 1.05f, numSteps = 5, extra = mapOf("lang" to "en"))).samples
    override fun close() = tts.release()
}

/**
 * Reads answers aloud: each sentence is made while the one before it plays, so a long answer
 * starts at once. GrapheneOS ships no speech engine, so this doesn't rely on one.
 */
class VoiceOutput(context: Context, private val packs: PackStore, private val scope: CoroutineScope) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var job: Job? = null
    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking

    val available get() = packs.has(SpeechPack.VOICE)

    fun speak(text: String) {
        val sentences = Spoken.sentences(text)
        val before = job
        before?.cancel()
        if (sentences.isEmpty() || !available) return
        job = scope.launch(Dispatchers.Default) {
            before?.join()
            _speaking.value = true
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
            audio.requestAudioFocus(focus)
            try { orNull { play(sentences) } } finally {
                audio.abandonAudioFocusRequest(focus)
                _speaking.value = false
            }
        }
    }

    fun stop() { job?.cancel() }

    private suspend fun play(sentences: List<String>) = Voice(packs.dir(SpeechPack.VOICE)).use { voice ->
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(voice.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(voice.sampleRate) // a quarter of a second, so Stop is quick
            .build()
        try {
            track.play()
            coroutineScope {
                val ready = Channel<FloatArray>(1)
                launch { sentences.forEach { ready.send(voice.say(it)) }; ready.close() }
                var written = 0L
                for (samples in ready) {
                    var i = 0
                    while (i < samples.size) {
                        val n = track.write(samples, i, minOf(samples.size - i, voice.sampleRate / 10), AudioTrack.WRITE_NON_BLOCKING)
                        if (n < 0) return@coroutineScope
                        i += n; written += n
                        if (n == 0) delay(20) // also where Stop takes effect
                    }
                }
                while (track.playbackHeadPosition < written) delay(30)
            }
        } finally {
            track.pause(); track.flush(); track.release()
        }
    }
}

/** Turns an answer written for the screen into something that sounds right. Pure, unit-tested. */
object Spoken {
    fun clean(text: String): String = text
        .replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("!?\\[([^]]*)]\\([^)]*\\)"), "$1") // links: the words, not the address
        .replace(Regex("https?://\\S+"), "a link")
        .replace(Regex("(?m)^\\s*(#+|>|[-*•]|\\d+[.)])\\s+"), "")
        .replace(Regex("[*_`|]+"), "")
        .replace(Regex("\\s*[—–]\\s+"), ", ")
        .replace(Regex("[\\p{So}\\p{Cs}\\uFE0F]"), "") // emoji
        .lines().map { it.trim() }.filter { it.isNotEmpty() }
        .joinToString(" ") { if (it.last() in ".?!:;,") it else "$it." }

    /** Whole sentences, long ones broken at a comma so the first sound comes quickly. */
    fun sentences(text: String): List<String> = clean(text)
        .split(Regex("(?<=[.?!:;])\\s+"))
        .flatMap { if (it.length <= 220) listOf(it) else it.split(Regex("(?<=,)\\s+")) }
        .map { it.trim() }.filter { s -> s.any { it.isLetterOrDigit() } }
}
