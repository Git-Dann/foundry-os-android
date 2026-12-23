package uk.co.gitwork.foundry.os.speech

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import kotlin.math.sqrt

/**
 * Speech to text on the phone's own processor: NVIDIA Parakeet through sherpa-onnx. Holds native
 * memory (about 1 GB), so it is opened for a job and closed after. Not thread-safe.
 */
class Recogniser(dir: File, threads: Int = 4) : AutoCloseable {
    private val r = OfflineRecognizer(
        config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(dir, "encoder.int8.onnx").path, decoder = File(dir, "decoder.int8.onnx").path, joiner = File(dir, "joiner.int8.onnx").path,
                ),
                tokens = File(dir, "tokens.txt").path, numThreads = threads, modelType = "nemo_transducer",
            ),
        ),
    )

    fun lines(chunk: Chunker.Chunk): List<SpokenLine> {
        val s = r.createStream()
        try {
            s.acceptWaveform(chunk.samples, SAMPLE_RATE)
            r.decode(s)
            val out = r.getResult(s)
            return Lines.fromTokens(out.tokens, out.timestamps, out.durations, chunk.startMs, chunk.endMs)
        } finally { s.release() }
    }

    override fun close() = r.release()
}

/** Tells speech from silence, one [Chunker.WINDOW] at a time. */
class SpeechDetector(dir: File) : AutoCloseable {
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = File(dir, "silero_vad.onnx").path, threshold = 0.4f, minSilenceDuration = 0.1f, minSpeechDuration = 0.1f,
                windowSize = Chunker.WINDOW, maxSpeechDuration = 30f,
            ),
            sampleRate = SAMPLE_RATE, numThreads = 1,
        ),
    )

    fun isSpeech(window: FloatArray): Boolean {
        vad.acceptWaveform(window)
        while (!vad.empty()) vad.pop() // only the live answer is used; don't let finished pieces pile up
        return vad.isSpeechDetected()
    }

    override fun close() = vad.release()
}

/**
 * Works out who spoke when. A long meeting is done in [blockMs] pieces to keep memory flat, so
 * each piece names its own speakers; a voice print links them back into the same people.
 */
class Diariser(dir: File, threads: Int = 4, private val blockMs: Long = 10 * 60_000L) : AutoCloseable {
    private val embedding = SpeakerEmbeddingExtractorConfig(model = File(dir, "speaker.onnx").path, numThreads = threads)
    private val diariser = OfflineSpeakerDiarization(
        config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = File(dir, "segmentation.onnx").path), numThreads = threads,
            ),
            embedding = embedding,
            clustering = FastClusteringConfig(numClusters = -1, threshold = CLUSTER_THRESHOLD),
            minDurationOn = 0.3f, minDurationOff = 0.5f,
        ),
    )
    private val extractor = SpeakerEmbeddingExtractor(config = embedding)

    fun turns(audio: RecordingAudio, progress: (Float) -> Unit = {}): List<SpeakerTurn> {
        val out = ArrayList<SpeakerTurn>()
        val voices = Voices()
        val total = audio.totalMs.coerceAtLeast(1)
        var block = ArrayList<FloatArray>(); var blockStart = 0L; var len = 0L
        fun run() {
            if (len == 0L) return
            val samples = FloatArray(block.sumOf { it.size })
            var i = 0
            block.forEach { it.copyInto(samples, i); i += it.size }
            block = ArrayList()
            val segs = diariser.process(samples)
            val local = segs.groupBy { it.speaker }.mapValues { (_, own) -> voices.idFor(print(samples, own.map { it.start to it.end })) }
            segs.forEach { s -> local[s.speaker]?.let { out += SpeakerTurn(blockStart + (s.start * 1000).toLong(), blockStart + (s.end * 1000).toLong(), it) } }
            progress(((blockStart + len).toFloat() / total).coerceAtMost(1f))
            blockStart += len; len = 0
        }
        for ((start, samples) in audio.blocks()) {
            if (len == 0L) blockStart = start
            block.add(samples); len += samples.size * 1000L / SAMPLE_RATE
            if (len >= blockMs) run()
        }
        run()
        return voices.dropPassing(out)
    }

    /** A voice print from up to 30 s of one speaker, longest stretches first. Null if they barely spoke. */
    private fun print(samples: FloatArray, stretches: List<Pair<Float, Float>>): FloatArray? {
        val s = extractor.createStream()
        try {
            var left = 30f
            for ((a, b) in stretches.sortedByDescending { it.second - it.first }) {
                if (left <= 0) break
                val from = (a * SAMPLE_RATE).toInt().coerceIn(0, samples.size)
                val to = (minOf(b, a + left) * SAMPLE_RATE).toInt().coerceIn(from, samples.size)
                s.acceptWaveform(samples.copyOfRange(from, to), SAMPLE_RATE)
                left -= b - a
            }
            s.inputFinished()
            return if (extractor.isReady(s)) extractor.compute(s) else null
        } finally { s.release() }
    }

    override fun close() { diariser.release(); extractor.release() }

    companion object { const val CLUSTER_THRESHOLD = 0.7f }
}

/** Links the same voice across blocks by comparing voice prints. Pure, unit-tested. */
class Voices(private val sameVoice: Float = 0.5f) {
    private class Known(var print: FloatArray, var seen: Int)
    private val known = ArrayList<Known>()

    fun idFor(print: FloatArray?): Int {
        if (print == null) return UNKNOWN
        val best = known.indices.maxByOrNull { similarity(known[it].print, print) }
        if (best != null && similarity(known[best].print, print) >= sameVoice) {
            val k = known[best]
            for (i in k.print.indices) k.print[i] = (k.print[i] * k.seen + print[i]) / (k.seen + 1)
            k.seen++
            return best
        }
        known += Known(print.copyOf(), 1)
        return known.lastIndex
    }

    /** Removes "speakers" who are really a cough or a passer-by: under [minMs] in the whole recording. */
    fun dropPassing(turns: List<SpeakerTurn>, minMs: Long = 2_000): List<SpeakerTurn> {
        val spoke = turns.groupingBy { it.speaker }.fold(0L) { n, t -> n + t.endMs - t.startMs }
        val kept = turns.filter { it.speaker != UNKNOWN && spoke.getValue(it.speaker) >= minMs }
        return kept.ifEmpty { turns.filter { it.speaker != UNKNOWN } }
    }

    companion object {
        const val UNKNOWN = -1
        fun similarity(a: FloatArray, b: FloatArray): Float {
            var dot = 0f; var na = 0f; var nb = 0f
            for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
            return if (na == 0f || nb == 0f) 0f else dot / sqrt(na * nb)
        }
    }
}
