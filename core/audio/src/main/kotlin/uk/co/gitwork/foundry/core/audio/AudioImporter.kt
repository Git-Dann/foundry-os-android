package uk.co.gitwork.foundry.core.audio

import android.content.ContentResolver
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.core.database.AudioSegmentEntity
import uk.co.gitwork.foundry.core.database.RecordingDao
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.model.FoundryIds
import uk.co.gitwork.foundry.core.model.capture.AudioFormatSpec
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState

/** Why some audio couldn't be brought in, in words for the person. */
class ImportException(message: String) : Exception(message)

/** Gives [PcmSink] the sound in a file, in order. Real files go through Android's decoders ([MediaDecoder]). */
fun interface AudioDecoder {
    suspend fun decode(uri: Uri, sink: PcmSink)
}

interface PcmSink {
    /** Called before any sound, and again if the file changes part way. [durationMs] is 0 when it isn't known. */
    fun format(sampleRate: Int, channels: Int, durationMs: Long)
    suspend fun write(samples: ShortArray, count: Int)
}

/**
 * Turns audio from another app into a recording like the phone's own: the same WAV pieces, so
 * playing, transcribing and sending work on it unchanged. It's written to one side and only
 * becomes a recording once it's all there.
 */
class AudioImporter(
    private val context: Context,
    private val dao: RecordingDao,
    private val recordingsDir: () -> File,
    private val freeBytes: () -> Long,
    private val decoder: AudioDecoder = MediaDecoder(context),
    private val segmentMillis: Long = 60_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val spec = AudioFormatSpec.PCM_16K_MONO

    /** The new recording's id. [progress] is 0 to 1, or null when the length isn't known. */
    suspend fun import(uri: Uri, progress: (Float?) -> Unit = {}): String = withContext(Dispatchers.IO) {
        check(uri)
        val id = FoundryIds.newId()
        val work = File(context.cacheDir, "import/$id")
        if (!work.mkdirs()) throw ImportException("There's nowhere to put it. Is the phone full?")
        try {
            val sink = Segments(id, work, progress)
            try {
                decoder.decode(uri, sink)
            } catch (_: SecurityException) {
                throw ImportException("The app that shared it didn't let Foundry read it.")
            } catch (e: IOException) {
                throw ImportException("That file couldn't be read.")
            } catch (e: IllegalStateException) { // how Android's decoders say a file is broken
                if (e is CancellationException) throw e
                throw ImportException("That file couldn't be read as sound.")
            }
            val pieces = sink.finish()
            if (pieces.isEmpty()) throw ImportException("There's no sound in that file.")
            withContext(NonCancellable) { keep(id, name(uri), work, pieces) }
            id
        } finally {
            work.deleteRecursively()
        }
    }

    /** Another app may name any address: only ever read what it has shared, never one of our own files. */
    private fun check(uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.orEmpty().substringAfterLast('@').startsWith(context.packageName)) {
            throw ImportException("Foundry can only bring in audio another app has shared.")
        }
    }

    private suspend fun keep(id: String, title: String, work: File, pieces: List<AudioSegmentEntity>) {
        val home = File(recordingsDir(), id)
        if (!work.renameTo(home)) throw ImportException("It couldn't be saved. Try again.")
        val now = clock()
        dao.upsert(
            RecordingEntity(
                id = id, title = title, mode = CaptureMode.GENERAL, workspaceId = null, projectId = null, startedAtEpochMs = now,
                durationMs = pieces.sumOf { it.durationMs }, captureState = CaptureState.SAVED, syncState = SyncState.LOCAL,
                container = spec.container, codec = spec.codec, sampleRateHz = spec.sampleRateHz, channels = spec.channels,
                bitsPerSample = spec.bitsPerSample, remoteId = null, updatedAtEpochMs = now,
            ),
        )
        pieces.forEach { dao.upsertSegment(it.copy(relativePath = File(home, it.relativePath).relativeTo(context.filesDir).path)) }
    }

    private fun name(uri: Uri): String {
        val file = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return file?.substringBeforeLast('.')?.replace('_', ' ')?.trim()?.take(120)?.ifEmpty { null } ?: "Shared audio"
    }

    private inner class Segments(private val id: String, private val dir: File, private val progress: (Float?) -> Unit) : PcmSink {
        private val done = ArrayList<AudioSegmentEntity>()
        private var writer: WavSegmentWriter? = null
        private var resampler: Resampler? = null
        private var totalMs = 0L
        private val limit = spec.bytesPerSecond.toLong() * segmentMillis / 1000

        override fun format(sampleRate: Int, channels: Int, durationMs: Long) {
            if (sampleRate !in 4_000..384_000 || channels !in 1..8) throw ImportException("That kind of sound isn't supported.")
            if (durationMs > MAX_MS) throw ImportException("That's longer than ${MAX_MS / 3_600_000} hours. Split it first.")
            if (durationMs * spec.bytesPerSecond / 1000 + SPARE_BYTES > freeBytes()) throw ImportException("There isn't enough room on the phone for it.")
            resampler = Resampler(sampleRate, channels, spec.sampleRateHz)
            totalMs = durationMs
        }

        override suspend fun write(samples: ShortArray, count: Int) {
            currentCoroutineContext().ensureActive()
            val out = (resampler ?: throw ImportException("That file couldn't be read as sound.")).push(samples, count)
            var at = 0
            while (at < out.size) {
                val w = writer ?: WavSegmentWriter(File(dir, "segment-%05d.wav".format(done.size)), spec.sampleRateHz, spec.channels, spec.bitsPerSample, syncEveryBytes = Long.MAX_VALUE).also { writer = it }
                val n = minOf(out.size - at, ((limit - w.dataBytes) / 2).toInt())
                val bytes = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(out, at, n)
                w.write(bytes.array(), n * 2)
                at += n
                if (w.dataBytes >= limit) close(w)
            }
        }

        private fun close(w: WavSegmentWriter) {
            w.close(); writer = null
            if (w.dataBytes > 0) done += AudioSegmentEntity(id, done.size, w.file.name, w.file.length(), w.durationMs, Wav.sha256(w.file), complete = true, uploaded = false)
            val held = done.sumOf { it.durationMs }
            if (held > MAX_MS) throw ImportException("That's longer than ${MAX_MS / 3_600_000} hours. Split it first.")
            if (freeBytes() < SPARE_BYTES) throw ImportException("There isn't enough room on the phone for it.")
            progress(if (totalMs > 0) (held.toFloat() / totalMs).coerceAtMost(1f) else null)
        }

        fun finish(): List<AudioSegmentEntity> { writer?.let(::close); return done }
    }

    private companion object {
        const val MAX_MS = 6 * 3_600_000L
        const val SPARE_BYTES = 200L * 1024 * 1024
    }
}

/**
 * Mixes to mono and changes the sample rate as the sound streams through. Going down it averages
 * everything each new sample covers, which keeps higher sounds from folding into speech; going up
 * it draws a line between neighbours.
 */
class Resampler(from: Int, private val channels: Int, to: Int) {
    private val step = from.toDouble() / to
    private var held = FloatArray(0) // mono samples not used up yet; held[0] is sample number [base]
    private var base = 0L
    private var next = 0L // the next output sample

    fun push(samples: ShortArray, count: Int): ShortArray {
        val frames = count / channels
        val mono = held.copyOf(held.size + frames)
        for (f in 0 until frames) { var sum = 0; for (c in 0 until channels) sum += samples[f * channels + c]; mono[held.size + f] = sum.toFloat() / channels }
        val end = base + mono.size
        val out = ShortArray(((end / step) - next).toInt().coerceAtLeast(0) + 1)
        var n = 0
        while (true) {
            val at = next * step
            val value = if (step > 1) { if (at + step > end) break; average(mono, at - base, at - base + step) } else { if (at + 1 >= end) break; between(mono, at - base) }
            out[n++] = Math.round(value).coerceIn(-32768, 32767).toShort()
            next++
        }
        val used = ((next * step).toLong() - base).toInt().coerceIn(0, mono.size)
        held = mono.copyOfRange(used, mono.size); base += used
        return out.copyOf(n)
    }

    private fun average(m: FloatArray, a: Double, b: Double): Float {
        var i = a.toInt(); var sum = 0.0
        while (i < b && i < m.size) { sum += m[i] * (minOf(b, i + 1.0) - maxOf(a, i.toDouble())); i++ }
        return (sum / (b - a)).toFloat()
    }

    private fun between(m: FloatArray, a: Double): Float { val i = a.toInt(); val t = (a - i).toFloat(); return if (t == 0f) m[i] else m[i] * (1 - t) + m[i + 1] * t }
}

/** Android's own decoders: whatever the phone can play. */
class MediaDecoder(private val context: Context) : AudioDecoder {
    override suspend fun decode(uri: Uri, sink: PcmSink) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                ?: throw ImportException("There's no sound in that file.")
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                run(ex, codec, sink, if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000 else 0)
            } finally {
                codec.release()
            }
        } finally {
            ex.release()
        }
    }

    private suspend fun run(ex: MediaExtractor, codec: MediaCodec, sink: PcmSink, durationMs: Long) {
        val info = MediaCodec.BufferInfo()
        var fed = false; var told = false; var idle = 0
        fun tell(f: MediaFormat) {
            if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT) throw ImportException("That kind of sound isn't supported.")
            sink.format(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), durationMs); told = true
        }
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!fed) codec.dequeueInputBuffer(WAIT_US).takeIf { it >= 0 }?.let { i ->
                val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
            }
            val o = codec.dequeueOutputBuffer(info, WAIT_US)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) tell(codec.outputFormat)
            if (o < 0) { if (fed && ++idle > GIVE_UP) throw IllegalStateException("The decoder stopped"); continue }
            idle = 0
            if (info.size > 0) {
                if (!told) tell(codec.outputFormat)
                val pcm = codec.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.nativeOrder()).asShortBuffer()
                val samples = ShortArray(pcm.remaining()); pcm.get(samples)
                sink.write(samples, samples.size)
            }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    private companion object { const val WAIT_US = 10_000L; const val GIVE_UP = 500 }
}
