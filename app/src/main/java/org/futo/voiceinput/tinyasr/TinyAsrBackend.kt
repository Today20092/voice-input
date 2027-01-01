package org.futo.voiceinput.tinyasr

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.futo.voiceinput.backend.StreamingSpeechBackend
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.configFile
import org.futo.voiceinput.settings.getModelLanguage
import java.io.File
import java.util.zip.GZIPInputStream

internal object TinyAsrNative {
    init { System.loadLibrary("tinyasr_jni") }
    external fun load(model: String, vad: String): Long
    external fun transcribe(handle: Long, samples: FloatArray, language: String): ByteArray
    external fun sessionNew(handle: Long, language: String): Long
    external fun sessionPush(session: Long, samples: FloatArray): ByteArray
    external fun sessionFinish(session: Long): ByteArray
    external fun sessionFree(session: Long)
    external fun free(handle: Long)
}

/** One loaded pack. Calls must not overlap. */
internal interface TinyAsrEngine {
    /** One JSON array of words per line. */
    fun transcribe(samples: FloatArray, language: String): String
    fun startSession(language: String)
    /** A JSON array of events, also from [finishSession]. */
    fun push(samples: FloatArray): String
    fun finishSession(): String
    fun endSession()
    fun close()
}

private class NativeTinyAsrEngine(private val handle: Long) : TinyAsrEngine {
    private var session = 0L

    override fun transcribe(samples: FloatArray, language: String) =
        TinyAsrNative.transcribe(handle, samples, language).decodeToString()

    override fun startSession(language: String) {
        endSession()
        session = TinyAsrNative.sessionNew(handle, language)
    }

    override fun push(samples: FloatArray) = TinyAsrNative.sessionPush(openSession(), samples).decodeToString()
    override fun finishSession() = TinyAsrNative.sessionFinish(openSession()).decodeToString()

    override fun endSession() {
        if (session != 0L) TinyAsrNative.sessionFree(session)
        session = 0L
    }

    override fun close() {
        endSession()
        TinyAsrNative.free(handle)
    }

    private fun openSession() = session.also { check(it != 0L) { "TinyASR streaming has not started" } }
}

/** Joins the runtime's words, where "join" means no space before the word. */
private fun StringBuilder.appendWords(words: JsonArray) = words.forEach {
    val word = it.jsonObject
    if (isNotEmpty() && word["join"]?.jsonPrimitive?.booleanOrNull != true) append(' ')
    append(word.getValue("text").jsonPrimitive.content)
}

/** The text of a whole recording: one JSON array of words per line. */
internal fun tinyAsrText(pieces: String): String = buildString {
    pieces.lineSequence().filter { it.isNotBlank() }.forEach { appendWords(Json.parseToJsonElement(it).jsonArray) }
}.trim()

/** Follows a live session: "commit" words are final, and each "partial" replaces the one before it. */
internal class TinyAsrTranscript {
    private val committed = StringBuilder()
    private var partial = listOf<JsonArray>()

    fun accept(events: String) = Json.parseToJsonElement(events).jsonArray.map { it.jsonObject }.forEach { event ->
        when (event["type"]?.jsonPrimitive?.content) {
            "commit" -> committed.appendWords(event.getValue("words").jsonArray)
            "partial" -> partial = listOf(event.getValue("open").jsonArray, event.getValue("tail").jsonArray)
        }
    }

    val finalText get() = committed.trim().toString()
    val liveText get() = StringBuilder(committed).apply { partial.forEach { appendWords(it) } }.trim().toString()
}

/** The runtime reads unpacked files once, so they only exist while [load] runs. */
internal fun <T> RecognitionModel.withUnpackedTinyAsr(
    directory: File, cacheDirectory: File, load: (model: File, vad: File) -> T
): T {
    val unpacked = mutableListOf<File>()
    fun unpack(key: String): File {
        val target = File.createTempFile("tinyasr", null, cacheDirectory).also(unpacked::add)
        GZIPInputStream(File(directory, configFile(key)).inputStream().buffered())
            .use { input -> target.outputStream().use { input.copyTo(it) } }
        return target
    }
    try {
        return load(unpack("modelFile"), unpack("vadFile"))
    } finally {
        unpacked.forEach { it.delete() }
    }
}

class TinyAsrBackend(
    private val model: RecognitionModel,
    private val languageOverride: String? = null
) : StreamingSpeechBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // Held for every engine call, so close() cannot free the engine under a running one.
    private val mutex = Mutex()
    private var engine: TinyAsrEngine? = null
    @Volatile private var audio: Channel<FloatArray>? = null
    @Volatile private var worker: Deferred<TinyAsrTranscript>? = null

    // TinyASR never detects a language. Report the chosen one so English-only cleanup is applied correctly.
    @Volatile override var detectedLanguage: String? = null
        private set

    override suspend fun load(context: Context): Unit = load(languageOverride ?: context.getModelLanguage(model)) {
        val store = RecognitionModelStore(context.filesDir)
        check(store.isInstalled(model)) { "${model.displayName} is not installed" }
        val handle = model.withUnpackedTinyAsr(store.modelDirectory(model), context.cacheDir) { weights, vad ->
            TinyAsrNative.load(weights.absolutePath, vad.absolutePath)
        }
        check(handle != 0L) { "Could not load ${model.displayName}" }
        NativeTinyAsrEngine(handle)
    }

    internal suspend fun load(language: String, open: () -> TinyAsrEngine): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            detectedLanguage = model.languagePolicy.normalizeLanguage(language)
            if (engine == null) engine = open()
        }
    }

    override suspend fun transcribe(samples: FloatArray): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            val active = engineOrThrow()
            if (samples.isEmpty()) "" else tinyAsrText(active.transcribe(samples, requireNotNull(detectedLanguage)))
        }
    }

    override fun startStreaming(onPartial: (String) -> Unit, onCatchingUp: (Boolean) -> Unit) {
        check(worker == null) { "TinyASR streaming has already started" }
        val language = checkNotNull(detectedLanguage) { "TinyASR is not loaded" }
        val queue = Channel<FloatArray>(Channel.UNLIMITED)
        audio = queue
        worker = scope.async {
            try {
                mutex.withLock { engineOrThrow().startSession(language) }
                val transcript = TinyAsrTranscript()
                var shown = ""
                for (chunk in queue) {
                    transcript.accept(mutex.withLock { engineOrThrow().push(chunk) })
                    val text = transcript.liveText
                    if (text.isNotEmpty() && text != shown) {
                        shown = text
                        onPartial(text)
                    }
                }
                transcript
            } catch (failure: Throwable) {
                // Stops queueing audio that nothing will read; acceptAudio then throws this failure.
                queue.close(failure)
                throw failure
            }
        }
    }

    override fun acceptAudio(samples: FloatArray) {
        checkNotNull(audio) { "TinyASR streaming has not started" }.trySend(samples).getOrThrow()
    }

    override suspend fun finishStreaming(): String = withContext(Dispatchers.Default) {
        val decoding = checkNotNull(worker) { "TinyASR streaming has not started" }
        audio?.close()
        try {
            val transcript = decoding.await()
            transcript.accept(mutex.withLock { engineOrThrow().finishSession() })
            transcript.finalText
        } finally {
            stopStreaming()
        }
    }

    override suspend fun close(): Unit = withContext(NonCancellable + Dispatchers.IO) {
        stopStreaming()
        mutex.withLock {
            engine?.close()
            engine = null
        }
    }

    private suspend fun stopStreaming() = withContext(NonCancellable) {
        audio?.close()
        worker?.cancelAndJoin()
        mutex.withLock { engine?.endSession() }
        audio = null
        worker = null
    }

    private fun engineOrThrow() = checkNotNull(engine) { "TinyASR is not loaded" }
}
