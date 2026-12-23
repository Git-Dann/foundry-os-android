package uk.co.gitwork.foundry.os.speech

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The one recogniser in the process. It takes about 1 GB, so the transcriber and the voice
 * assistant share it a chunk at a time (a question asked mid-transcription waits seconds, not
 * minutes), and it is dropped once nobody has used it for a while.
 */
class SpeechHub(private val packs: PackStore, private val scope: CoroutineScope) {
    private val lock = Mutex()
    private var recogniser: Recogniser? = null
    private var idle: Job? = null

    /** Loads the model ahead of need (a few seconds), e.g. while someone is still talking. */
    suspend fun warmUp() { use { } }

    suspend fun transcribe(chunk: Chunker.Chunk): List<SpokenLine> = use { it.lines(chunk) }

    private suspend fun <T> use(block: (Recogniser) -> T): T = withContext(Dispatchers.Default) {
        lock.withLock {
            if (!packs.has(SpeechPack.TRANSCRIPTION)) throw SpeechException("On-phone speech isn't downloaded yet.")
            idle?.cancel()
            try {
                block(recogniser ?: Recogniser(packs.dir(SpeechPack.TRANSCRIPTION)).also { recogniser = it })
            } finally {
                idle = scope.launch { delay(IDLE_MS); release() }
            }
        }
    }

    suspend fun release() = lock.withLock { recogniser?.close(); recogniser = null }

    private companion object { const val IDLE_MS = 90_000L }
}

/** What the person chose about speech. Read on every use, so a change applies at once. */
class SpeechSettings(context: Context) {
    private val prefs = context.getSharedPreferences("speech", Context.MODE_PRIVATE)

    /** Transcribe each recording on the phone when it ends (once the pack is there). */
    var autoTranscribe by flag("auto_transcribe", true)
    /** New recordings start as "only on this phone". */
    var localOnly by flag("local_only", false)
    /** Queue each new recording for Foundry when it ends. Off until chosen: nothing leaves unasked. */
    var autoSend by flag("auto_send", false)
    /** Answer aloud when asked aloud. */
    var speakAnswers by flag("speak_answers", true)

    private fun flag(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    }
}
