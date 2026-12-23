package uk.co.gitwork.foundry.os.speech

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val pack = SpeechPack.VOICE
    private val data = ByteArray(300_000) { (it * 7).toByte() }
    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun file(): PackFile {
        val sha = PackStore.sha256(File.createTempFile("pack", "").apply { writeBytes(data); deleteOnExit() })
        return PackFile("sub/model.onnx", server.url("/model").toString(), data.size.toLong(), sha)
    }
    private fun body(bytes: ByteArray, code: Int = 200) = MockResponse.Builder().code(code).body(Buffer().write(bytes)).build()

    @Test fun `downloads, checks and reports progress`() = runBlocking {
        server.enqueue(body(data))
        val store = PackStore(tmp.root); val seen = ArrayList<Long>()
        store.download(pack, listOf(file())) { seen += it }
        assertArrayEquals(data, File(store.dir(pack), "sub/model.onnx").readBytes())
        assertEquals(data.size.toLong(), seen.last())
        assertTrue(store.has(pack))
        store.download(pack, listOf(file())) // already there: no second request
        assertEquals(1, server.requestCount)
        store.delete(pack)
        assertFalse(store.has(pack)); assertFalse(store.dir(pack).exists())
    }

    @Test fun `carries on from where it stopped`() = runBlocking {
        val store = PackStore(tmp.root)
        File(store.dir(pack), "sub").mkdirs()
        File(store.dir(pack), "sub/model.onnx.part").writeBytes(data.copyOf(100_000))
        server.enqueue(body(data.copyOfRange(100_000, data.size), 206))
        store.download(pack, listOf(file()))
        assertEquals("bytes=100000-", server.takeRequest().headers["Range"])
        assertArrayEquals(data, File(store.dir(pack), "sub/model.onnx").readBytes())
    }

    @Test fun `a file that doesn't match its checksum is thrown away`() = runBlocking {
        server.enqueue(body(ByteArray(data.size)))
        val store = PackStore(tmp.root)
        val e = runCatching { store.download(pack, listOf(file())) }.exceptionOrNull()
        assertTrue("$e", e is SpeechException)
        assertFalse(store.has(pack))
        assertEquals(0, store.dir(pack).walk().count { it.isFile })
    }

    @Test fun `a server error is worth another try`() = runBlocking {
        server.enqueue(body(ByteArray(0), 503))
        assertTrue(runCatching { PackStore(tmp.root).download(pack, listOf(file())) }.exceptionOrNull() is IOException)
    }
}
