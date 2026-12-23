package uk.co.gitwork.foundry.os.speech

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Speech packs on disk. A file only takes its real name once its hash has been checked, so a file
 * that exists is a file that is right; [installed] then needs only names and sizes.
 */
class PackStore(
    private val root: File,
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build(),
) {
    private val _installed = MutableStateFlow(SpeechPack.entries.filterTo(HashSet()) { complete(it, it.files) }.toSet())
    val installed: StateFlow<Set<SpeechPack>> = _installed

    fun has(pack: SpeechPack) = pack in _installed.value
    fun dir(pack: SpeechPack) = File(root, pack.dir)

    private fun complete(pack: SpeechPack, files: List<PackFile>) = files.all { File(dir(pack), it.path).length() == it.bytes }

    /** Downloads what is missing, carrying on from a part-finished file. [progress] is bytes held of the whole pack. */
    suspend fun download(pack: SpeechPack, files: List<PackFile> = pack.files, progress: suspend (Long) -> Unit = {}) = withContext(Dispatchers.IO) {
        var done = 0L
        for (f in files) {
            val target = File(dir(pack), f.path)
            if (target.length() != f.bytes) fetch(f, target) { progress(done + it) }
            done += f.bytes
            progress(done)
        }
        if (complete(pack, files)) _installed.value += pack
    }

    fun delete(pack: SpeechPack) {
        _installed.value -= pack
        dir(pack).deleteRecursively()
    }

    private suspend fun fetch(f: PackFile, target: File, progress: suspend (Long) -> Unit) {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        if (part.length() > f.bytes) part.delete()
        if (part.length() < f.bytes) {
            val have = part.length()
            val req = Request.Builder().url(f.url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IOException("The download server answered ${res.code}.")
                val resuming = have > 0 && res.code == 206
                var held = if (resuming) have else 0L
                FileOutputStream(part, resuming).use { out ->
                    val input = res.body.byteStream()
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        held += n
                        if (held > f.bytes) break // not the file we asked for; the hash below refuses it
                        out.write(buf, 0, n)
                        progress(held)
                    }
                }
            }
            if (part.length() < f.bytes) throw IOException("The download stopped early.")
        }
        if (sha256(part) != f.sha256) {
            part.delete()
            throw SpeechException("${f.path} didn't match its checksum, so it was thrown away.")
        }
        if (!part.renameTo(target)) throw IOException("Couldn't save ${f.path}.")
    }

    companion object {
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** Runs [block], turning anything but cancellation into null and [onError]. */
internal inline fun <T> orNull(onError: (Exception) -> Unit = {}, block: () -> T): T? =
    try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { onError(e); null }
