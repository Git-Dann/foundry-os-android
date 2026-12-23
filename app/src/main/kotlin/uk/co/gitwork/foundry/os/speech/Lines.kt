package uk.co.gitwork.foundry.os.speech

/** One sentence as spoken. [speaker] is 1-based, or null until speakers are worked out. */
data class SpokenLine(val startMs: Long, val endMs: Long, val text: String, val speaker: Int? = null)

/** Who was talking when, from the diariser. */
data class SpeakerTurn(val startMs: Long, val endMs: Long, val speaker: Int)

object Lines {
    /** A sentence that runs on is broken at the next word after this, so a line stays readable. */
    private const val MAX_WORDS = 45

    /**
     * Turns the recogniser's tokens and their times into sentences. [tokens] are word pieces: one
     * that starts a word begins with a space (or the "▁" some models use).
     */
    fun fromTokens(tokens: Array<String>, startsSec: FloatArray, durationsSec: FloatArray, chunkStartMs: Long, chunkEndMs: Long): List<SpokenLine> {
        val out = ArrayList<SpokenLine>()
        val text = StringBuilder()
        var start = 0L; var words = 0
        fun ms(sec: Float) = (chunkStartMs + (sec * 1000).toLong()).coerceAtMost(chunkEndMs)
        fun flush(end: Long) {
            val t = text.toString().trim().replace(Regex("\\s+"), " ")
            if (t.isNotEmpty()) out += SpokenLine(start, end.coerceAtLeast(start), t)
            text.clear(); words = 0
        }
        for (i in tokens.indices) {
            val piece = tokens[i].replace('▁', ' ')
            val at = startsSec.getOrNull(i)?.let(::ms) ?: chunkStartMs
            val newWord = piece.startsWith(" ")
            if (newWord && text.isNotEmpty()) {
                val ended = text.trimEnd().lastOrNull() in ENDS
                if (ended || words >= MAX_WORDS) flush(at)
            }
            if (text.isEmpty()) start = at
            if (newWord || text.isEmpty()) words++
            text.append(piece)
        }
        val last = tokens.lastIndex
        if (last >= 0) {
            val end = startsSec.getOrNull(last)?.let { ms(it + (durationsSec.getOrNull(last)?.takeIf { d -> d > 0 } ?: 0.3f)) } ?: chunkEndMs
            flush(end)
        }
        return out
    }

    /**
     * Gives each line the speaker who talked most during it. Speakers are renumbered from 1 in
     * the order they first speak. A line no turn touches keeps the speaker before it.
     */
    fun withSpeakers(lines: List<SpokenLine>, turns: List<SpeakerTurn>): List<SpokenLine> {
        if (turns.isEmpty()) return lines
        val sorted = turns.sortedBy { it.startMs }
        val names = HashMap<Int, Int>()
        var previous: Int? = null
        return lines.map { line ->
            val best = sorted.asSequence()
                .takeWhile { it.startMs < line.endMs.coerceAtLeast(line.startMs + 1) }
                .map { it.speaker to minOf(it.endMs, line.endMs) - maxOf(it.startMs, line.startMs) }
                .filter { it.second > 0 }
                .groupingBy { it.first }.fold(0L) { n, p -> n + p.second }
                .maxByOrNull { it.value }?.key
            val who = best?.let { names.getOrPut(it) { names.size + 1 } } ?: previous ?: names.getOrPut(sorted.first().speaker) { names.size + 1 }
            previous = who
            line.copy(speaker = who)
        }
    }

    private val ENDS = setOf('.', '?', '!', '…')
}
