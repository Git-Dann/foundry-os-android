package uk.co.gitwork.foundry.os.speech

/**
 * Cuts a stream of audio into pieces the recogniser can take whole, always at a pause unless
 * someone talks for [maxMs] without one. Silence is dropped, not transcribed: recognisers invent
 * words in it. [isSpeech] is told about every [WINDOW] samples, in order.
 */
class Chunker(
    private val isSpeech: (FloatArray) -> Boolean,
    startMs: Long = 0,
    private val softMs: Int = 12_000,
    private val maxMs: Int = 28_000,
    private val pauseMs: Int = 300,
    private val longPauseMs: Int = 1_200,
    private val preRollMs: Int = 400,
) {
    class Chunk(val startMs: Long, val samples: FloatArray) {
        val endMs: Long get() = startMs + samples.size * 1000L / SAMPLE_RATE
    }

    private val base = startMs
    private var consumed = 0L // samples handed over so far, in whole windows
    private var pending = FloatArray(0) // a partial window
    private val buf = FloatArray(samples(maxMs) + samples(preRollMs) + WINDOW)
    private var size = 0
    private var hasSpeech = false
    private var quiet = 0 // samples since the last speech

    fun feed(audio: FloatArray): List<Chunk> {
        val all = if (pending.isEmpty()) audio else pending + audio
        val out = ArrayList<Chunk>()
        var i = 0
        while (i + WINDOW <= all.size) {
            window(all.copyOfRange(i, i + WINDOW))?.let(out::add)
            i += WINDOW
        }
        pending = all.copyOfRange(i, all.size)
        return out
    }

    /** The last piece, once the audio has ended. */
    fun finish(): Chunk? {
        if (pending.isNotEmpty() && hasSpeech) {
            pending.copyInto(buf, size); size += pending.size; consumed += pending.size
        }
        pending = FloatArray(0)
        return if (hasSpeech) cut() else null
    }

    private fun window(w: FloatArray): Chunk? {
        val speech = isSpeech(w)
        w.copyInto(buf, size); size += WINDOW; consumed += WINDOW
        if (speech) { hasSpeech = true; quiet = 0 } else quiet += WINDOW
        if (!hasSpeech) {
            // Keep only a short run-up, so the first word isn't clipped.
            val keep = samples(preRollMs)
            if (size > keep) { buf.copyInto(buf, 0, size - keep, size); size = keep }
            return null
        }
        val paused = quiet >= samples(pauseMs) && size >= samples(softMs)
        return if (paused || quiet >= samples(longPauseMs) || size >= samples(maxMs)) cut() else null
    }

    private fun cut(): Chunk {
        val chunk = Chunk(base + (consumed - size) * 1000 / SAMPLE_RATE, buf.copyOf(size))
        size = 0; hasSpeech = false; quiet = 0
        return chunk
    }

    companion object {
        /** What Silero VAD takes at 16 kHz. */
        const val WINDOW = 512
        private fun samples(ms: Int) = ms * (SAMPLE_RATE / 1000)
    }
}
