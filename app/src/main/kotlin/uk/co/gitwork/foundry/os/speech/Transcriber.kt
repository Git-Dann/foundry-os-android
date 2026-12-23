package uk.co.gitwork.foundry.os.speech

import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import uk.co.gitwork.foundry.core.database.RecordingDao
import uk.co.gitwork.foundry.core.database.TranscriptDao
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptLineEntity
import uk.co.gitwork.foundry.core.database.TranscriptState

/** What a transcription needs from the models, so the bookkeeping is tested without them. */
interface SpeechModels {
    /** Speech detection for one run, always closed. */
    suspend fun <T> detecting(block: suspend ((FloatArray) -> Boolean) -> T): T
    suspend fun transcribe(chunk: Chunker.Chunk): List<SpokenLine>
    fun speakers(audio: RecordingAudio): List<SpeakerTurn>
}

/**
 * Makes one recording's transcript, saving as it goes. If Android stops it (or a new recording
 * starts), the next run carries on from the last saved chunk. Text comes first, then speakers, so
 * there is something to read as early as possible.
 */
class Transcriber(
    private val recordings: RecordingDao,
    private val transcripts: TranscriptDao,
    private val filesRoot: File,
    private val models: SpeechModels,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun queue(recordingId: String, again: Boolean = false) {
        val old = transcripts.get(recordingId)
        if (old != null && !again && old.state != TranscriptState.FAILED) return
        if (again) transcripts.deleteLines(recordingId)
        val from = if (again) null else old
        transcripts.upsert(TranscriptEntity(recordingId, TranscriptState.QUEUED, from?.progressMs ?: 0, from?.workMs ?: 0, 0, null, sent = false, clock()))
    }

    /**
     * Works on [t] until done, failed, or [keepGoing] says to stop for now (it is then left
     * QUEUED). Returns true when a transcript was finished.
     */
    suspend fun run(t: TranscriptEntity, keepGoing: () -> Boolean): Boolean {
        val id = t.recordingId
        var row = t.copy(state = TranscriptState.RUNNING, attempts = t.attempts + 1, error = null)
        if (row.attempts > MAX_ATTEMPTS) {
            // It keeps dying at the same place. Whatever text there is stays readable.
            transcripts.upsert(row.copy(state = TranscriptState.FAILED, error = "Stopped after ${MAX_ATTEMPTS} tries. Try again while the phone is charging."))
            return false
        }
        transcripts.upsert(row)
        val began = clock()
        fun worked() = t.workMs + clock() - began
        try {
            val segments = recordings.segments(id).filter { it.complete && it.bytes > 0 }
            if (segments.isEmpty()) throw SpeechException("This recording has no audio.")
            val audio = RecordingAudio(segments.map { File(filesRoot, it.relativePath) }, segments.map { it.durationMs })
            var lines = transcripts.lines(id).size

            val textDone = row.progressMs >= audio.totalMs || models.detecting { isSpeech ->
                val chunker = Chunker(isSpeech, row.progressMs)
                suspend fun save(chunk: Chunker.Chunk) {
                    val said = models.transcribe(chunk)
                    // Progress resets the attempt count: only a run that gets nowhere counts against it.
                    row = row.copy(progressMs = chunk.endMs, workMs = worked(), attempts = 1, updatedAtEpochMs = clock())
                    transcripts.save(row, said.mapIndexed { i, l -> TranscriptLineEntity(id, lines + i, l.startMs, l.endMs, null, l.text) })
                    lines += said.size
                }
                for ((_, block) in audio.blocks(row.progressMs)) {
                    for (chunk in chunker.feed(block)) {
                        currentCoroutineContext().ensureActive()
                        if (!keepGoing()) return@detecting false
                        save(chunk)
                    }
                }
                chunker.finish()?.let { save(it) }
                true
            }
            if (!textDone || !keepGoing()) {
                transcripts.upsert(row.copy(state = TranscriptState.QUEUED, attempts = 0, workMs = worked()))
                return false
            }
            row = row.copy(progressMs = audio.totalMs, workMs = worked())
            transcripts.upsert(row)

            val text = transcripts.lines(id)
            // Speakers are a bonus: if working them out keeps failing, the words still stand.
            if (text.isNotEmpty() && row.attempts < MAX_ATTEMPTS) {
                orNull { models.speakers(audio) }?.takeIf { it.isNotEmpty() }?.let { turns ->
                    val named = Lines.withSpeakers(text.map { SpokenLine(it.startMs, it.endMs, it.text) }, turns)
                    transcripts.upsertLines(text.mapIndexed { i, l -> l.copy(speaker = named[i].speaker) })
                }
            }
            transcripts.upsert(row.copy(state = TranscriptState.READY, workMs = worked(), updatedAtEpochMs = clock()))
            return true
        } catch (e: SpeechException) {
            transcripts.upsert(row.copy(state = TranscriptState.FAILED, error = e.message, workMs = worked()))
            return false
        }
    }

    companion object { const val MAX_ATTEMPTS = 4 }
}
