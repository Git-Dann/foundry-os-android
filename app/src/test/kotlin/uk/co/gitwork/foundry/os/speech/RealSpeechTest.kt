package uk.co.gitwork.foundry.os.speech

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The real models on real speech. Skipped unless FOUNDRY_SPEECH_MODELS (a folder laid out like the
 * phone's) and FOUNDRY_SPEECH_WAVS are set, with sherpa-onnx's desktop JNI on java.library.path:
 * see docs/guides/on-phone-speech.md.
 */
class RealSpeechTest {
    private val models = System.getenv("FOUNDRY_SPEECH_MODELS")?.let(::File)
    private val wavs = System.getenv("FOUNDRY_SPEECH_WAVS")?.split(':')?.map(::File).orEmpty()

    @Test fun `transcribes and separates speakers`() {
        assumeTrue(models != null && wavs.isNotEmpty())
        val dir = File(models!!, "transcription")
        for (f in wavs) {
            val pcm = Wav.read(f)!!
            val audio = RecordingAudio(listOf(f), listOf(pcm.samples.size * 1000L / SAMPLE_RATE))
            val t0 = System.nanoTime()
            val lines = ArrayList<SpokenLine>()
            Recogniser(dir).use { r -> SpeechDetector(dir).use { d ->
                val load = System.nanoTime()
                val ch = Chunker(d::isSpeech)
                val chunks = audio.blocks().flatMap { ch.feed(it.second) } + generateSequence { ch.finish() }.take(1)
                chunks.forEach { lines += r.lines(it) }
                println("load %.1fs asr %.1fs".format((load - t0) / 1e9, (System.nanoTime() - load) / 1e9))
            } }
            val t1 = System.nanoTime()
            val turns = Diariser(dir).use { it.turns(audio) }
            println("== ${f.name} ${audio.totalMs / 1000}s, speakers ${turns.map { it.speaker }.toSet().size}, diarise %.1fs".format((System.nanoTime() - t1) / 1e9))
            Lines.withSpeakers(lines, turns).forEach { println("${it.startMs / 1000.0}-${it.endMs / 1000.0} S${it.speaker}: ${it.text}") }
            assertTrue(lines.isNotEmpty())
        }
    }

    @Test fun `the same people are recognised from one block to the next`() {
        assumeTrue(models != null && wavs.isNotEmpty())
        val f = wavs.last()
        val audio = RecordingAudio(listOf(f), listOf(Wav.read(f)!!.samples.size * 1000L / SAMPLE_RATE))
        // Cut into pieces first: a block only ends where a segment does.
        val pcm = Wav.read(f)!!.samples
        val parts = pcm.toList().chunked(SAMPLE_RATE * 10).mapIndexed { i, p -> File.createTempFile("part$i", ".wav").apply { writeBytes(pcm16(p.toFloatArray())); deleteOnExit() } }
        val cut = RecordingAudio(parts, parts.map { Wav.read(it)!!.samples.size * 1000L / SAMPLE_RATE })
        val whole = Diariser(File(models!!, "transcription")).use { it.turns(audio) }.map { it.speaker }.toSet().size
        val linked = Diariser(File(models, "transcription"), blockMs = 20_000).use { it.turns(cut) }.map { it.speaker }.toSet().size
        println("speakers whole=$whole linked=$linked")
        assertTrue("whole=$whole linked=$linked", linked in whole..whole + 1)
    }

    /** What the voice says, the recogniser must hear back: proves the pack is complete. */
    @Test fun `the voice is understandable`() {
        assumeTrue(models != null)
        val said = "You have three tasks overdue. The first is due on Tuesday at half past two, for Gitwork."
        val t0 = System.nanoTime()
        val (rate, samples) = Voice(File(models!!, "voice")).use { v -> v.sampleRate to v.say(said) }
        println("voice: %.1fs of speech in %.1fs".format(samples.size / rate.toDouble(), (System.nanoTime() - t0) / 1e9))
        val at16k = FloatArray((samples.size.toLong() * SAMPLE_RATE / rate).toInt()) { samples[(it.toLong() * rate / SAMPLE_RATE).toInt()] }
        System.getenv("FOUNDRY_SPEECH_OUT")?.let { File(it).writeBytes(pcm16(at16k)) }
        val heard = Recogniser(File(models, "transcription")).use { r -> r.lines(Chunker.Chunk(0, at16k)).joinToString(" ") { it.text } }
        println("heard: $heard")
        val words = { t: String -> t.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() } }
        assertTrue(heard, words(said).count { it in words(heard) } >= words(said).size - 1)
    }
}

internal fun pcm16(samples: FloatArray): ByteArray {
    val b = java.nio.ByteBuffer.allocate(44 + samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        .putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples.size * 2)
    samples.forEach { b.putShort((it * 32767).toInt().coerceIn(-32768, 32767).toShort()) }
    return b.array()
}
