package uk.co.gitwork.foundry.os

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Steps 7 and 16: how fast can this phone transcribe on its own? Runs a Whisper model through
 * sherpa-onnx (CPU, on-device, nothing leaves the phone) over a real recording and reports the
 * real-time factor. The model is one you copy onto the phone; nothing is downloaded here.
 */
object LocalTranscriptionBench {
    data class Model(val name: String, val encoder: File, val decoder: File, val tokens: File)
    data class Result(
        val model: String, val threads: Int, val audioSeconds: Double, val wallSeconds: Double,
        val peakNativeMb: Long, val batteryTempStartC: Float?, val batteryTempEndC: Float?, val sample: String,
    ) {
        val realTimeFactor get() = if (audioSeconds > 0) wallSeconds / audioSeconds else 0.0
        fun report(device: String) = buildString {
            appendLine("Foundry OS on-phone transcription benchmark")
            appendLine("Device: $device")
            appendLine("Model: $model · $threads threads")
            appendLine("Audio: %.0f s · took %.0f s · RTF %.2f (below 1 is faster than real time)".format(audioSeconds, wallSeconds, realTimeFactor))
            appendLine("Peak native memory: $peakNativeMb MB")
            if (batteryTempStartC != null && batteryTempEndC != null) appendLine("Battery: %.1f °C → %.1f °C".format(batteryTempStartC, batteryTempEndC))
            append("Sample: ${sample.take(200)}")
        }
    }

    fun modelsDir(context: Context): File = File(context.getExternalFilesDir(null), "models").apply { mkdirs() }

    /** A folder holding a Whisper export: *encoder*.onnx, *decoder*.onnx, *tokens*.txt (int8 preferred). */
    fun findModels(root: File): List<Model> = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { dir ->
        val files = dir.listFiles().orEmpty()
        fun pick(part: String, ext: String) = files.filter { it.name.contains(part) && it.name.endsWith(ext) }
            .sortedByDescending { it.name.contains("int8") }.firstOrNull()
        val enc = pick("encoder", ".onnx"); val dec = pick("decoder", ".onnx"); val tok = pick("tokens", ".txt")
        if (enc != null && dec != null && tok != null) Model(dir.name, enc, dec, tok) else null
    }.sortedBy { it.name }

    fun run(context: Context, model: Model, wavs: List<File>, maxSeconds: Int = 300, threads: Int = 4, progress: (Double) -> Unit = {}): Result {
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(encoder = model.encoder.path, decoder = model.decoder.path, language = "en", task = "transcribe"),
                tokens = model.tokens.path, numThreads = threads, modelType = "whisper",
            ),
        )
        val tempStart = batteryTemp(context)
        val recognizer = OfflineRecognizer(config = config)
        var audio = 0.0; var peak = 0L; val sample = StringBuilder()
        val started = System.nanoTime()
        try {
            for (pcm in chunks(wavs, maxSeconds)) {
                val stream = recognizer.createStream()
                stream.acceptWaveform(pcm.samples, pcm.sampleRate)
                recognizer.decode(stream)
                if (sample.length < 200) sample.append(recognizer.getResult(stream).text).append(' ')
                stream.release()
                audio += pcm.samples.size.toDouble() / pcm.sampleRate
                peak = maxOf(peak, Debug.getNativeHeapAllocatedSize())
                progress(audio / maxSeconds)
            }
        } finally { recognizer.release() }
        val wall = (System.nanoTime() - started) / 1e9
        return Result(model.name, threads, audio, wall, peak / (1024 * 1024), tempStart, batteryTemp(context), sample.toString().trim())
    }

    data class Pcm(val samples: FloatArray, val sampleRate: Int)

    /** Whisper takes at most 30 s at a time, so audio is fed in 30 s windows across segment files. */
    fun chunks(wavs: List<File>, maxSeconds: Int, windowSeconds: Int = 30): Sequence<Pcm> = sequence {
        var left = maxSeconds.toDouble()
        for (f in wavs) {
            if (left <= 0) break
            val wav = readWav(f) ?: continue
            val win = wav.sampleRate * windowSeconds
            var i = 0
            while (i < wav.samples.size && left > 0) {
                val end = minOf(wav.samples.size, i + win, i + (left * wav.sampleRate).toInt())
                yield(Pcm(wav.samples.copyOfRange(i, end), wav.sampleRate))
                left -= (end - i).toDouble() / wav.sampleRate
                i = end
            }
        }
    }

    /** 16-bit PCM WAV to mono floats in [-1, 1]. Null for anything else. Pure, unit-tested. */
    fun readWav(f: File): Pcm? = runCatching {
        val bytes = RandomAccessFile(f, "r").use { r -> ByteArray(r.length().toInt()).also { r.readFully(it) } }
        decodeWav(bytes)
    }.getOrNull()

    fun decodeWav(bytes: ByteArray): Pcm? {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
        var pos = 12; var channels = 0; var rate = 0; var bits = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4); val size = b.getInt(pos + 4)
            if (id == "fmt ") { channels = b.getShort(pos + 10).toInt(); rate = b.getInt(pos + 12); bits = b.getShort(pos + 22).toInt() }
            if (id == "data") {
                if (bits != 16 || channels < 1) return null
                val n = minOf(size, bytes.size - pos - 8) / 2 / channels
                val out = FloatArray(n)
                for (i in 0 until n) {
                    var sum = 0f
                    for (c in 0 until channels) sum += b.getShort(pos + 8 + (i * channels + c) * 2) / 32768f
                    out[i] = sum / channels
                }
                return Pcm(out, rate)
            }
            pos += 8 + size + (size and 1)
        }
        return null
    }

    private fun batteryTemp(context: Context): Float? =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.div(10f)
}
