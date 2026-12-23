package uk.co.gitwork.foundry.core.audio

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.gitwork.foundry.core.database.FoundryDatabase

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioImporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dao = FoundryDatabase.create(context).recordings()
    private val dir = File(context.filesDir, "recordings").apply { mkdirs() }
    private val shared = Uri.parse("content://com.example.chat/voice/1")
    private var free = Long.MAX_VALUE

    private fun importer(decoder: AudioDecoder) = AudioImporter(context, dao, { dir }, { free }, decoder, segmentMillis = 1_000, clock = { 42 })
    private fun tone(hz: Int, rate: Int, seconds: Double, channels: Int = 1) =
        ShortArray((rate * seconds).toInt() * channels) { (sin(2 * PI * hz * (it / channels) / rate) * 10_000).toInt().toShort() }
    private fun loudness(s: ShortArray) = sqrt(s.sumOf { it.toDouble() * it } / s.size)

    @Test fun `becomes a recording like the phone's own`() = runTest {
        val sound = tone(440, 48_000, 2.5, channels = 2)
        val seen = mutableListOf<Float?>()
        val id = importer { _, sink ->
            sink.format(48_000, 2, 2_500)
            sound.toList().chunked(2_048).forEach { sink.write(it.toShortArray(), it.size) }
        }.import(shared) { seen += it }
        val r = dao.get(id)!!
        val parts = dao.segments(id)
        assertEquals("three pieces of up to a second", listOf(1_000L, 1_000L, 500L), parts.map { it.durationMs })
        assertEquals(2_500L, r.durationMs)
        assertTrue(parts.all { p -> File(context.filesDir, p.relativePath).let { it.length() == p.bytes && Wav.sha256(it) == p.sha256 } && p.complete })
        assertEquals(1f, seen.last())
        assertTrue("nothing left behind", File(context.cacheDir, "import").list().orEmpty().isEmpty())
    }

    @Test fun `nothing is kept of one that fails part way`() = runTest {
        val before = dir.list().orEmpty().size
        val e = runCatching {
            importer { _, sink -> sink.format(16_000, 1, 0); sink.write(tone(440, 16_000, 1.5), 24_000); throw IllegalStateException("bad frame") }.import(shared)
        }.exceptionOrNull()
        assertEquals("That file couldn't be read as sound.", (e as ImportException).message)
        assertEquals(before, dir.list().orEmpty().size)
        assertTrue(File(context.cacheDir, "import").list().orEmpty().isEmpty())
    }

    @Test fun `never reads a file of our own, or a bare path`() = runTest {
        var asked = 0
        for (u in listOf("file:///data/data/${context.packageName}/databases/foundry.db", "content://${context.packageName}.files/x", "content://0@${context.packageName}.files/x", "https://example.com/a.mp3")) {
            assertTrue(u, runCatching { importer { _, _ -> asked++ }.import(Uri.parse(u)) }.exceptionOrNull() is ImportException)
        }
        assertEquals(0, asked)
    }

    @Test fun `empty, too long and no room are each said plainly`() = runTest {
        suspend fun why(d: AudioDecoder) = runCatching { importer(d).import(shared) }.exceptionOrNull()!!.message!!
        assertTrue(why { _, sink -> sink.format(16_000, 1, 0) }.contains("no sound"))
        assertTrue(why { _, sink -> sink.format(16_000, 1, 7 * 3_600_000L) }.contains("longer than 6 hours"))
        free = 1_000
        assertTrue(why { _, sink -> sink.format(16_000, 1, 1_000) }.contains("enough room"))
    }

    @Test fun `sound keeps its length and level at any rate, however it's cut up`() {
        for (rate in listOf(8_000, 11_025, 16_000, 22_050, 44_100, 48_000, 96_000)) {
            val whole = tone(440, rate, 1.0)
            val all = Resampler(rate, 1, 16_000).push(whole, whole.size)
            assertTrue("$rate Hz gave ${all.size}", abs(all.size - 16_000) <= 3)
            assertEquals("$rate Hz level", 7_071.0, loudness(all), 120.0)
            val r = Resampler(rate, 1, 16_000)
            val cut = whole.toList().chunked(777).flatMap { r.push(it.toShortArray(), it.size).toList() }
            assertEquals("$rate Hz in bits", all.toList(), cut)
        }
    }

    @Test fun `a sound too high to keep is turned down, not folded into speech`() {
        val whistle = tone(16_000, 48_000, 1.0) // would come out as a steady hum if every third sample were simply taken
        assertTrue(loudness(Resampler(48_000, 1, 16_000).push(whistle, whistle.size)) < 200)
    }
}
