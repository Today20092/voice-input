package org.futo.voiceinput.tinyasr

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.futo.voiceinput.backend.SpeechBackend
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
    external fun free(handle: Long)
}

/** Joins the runtime's words: one JSON array per line, where "join" means no space before the word. */
internal fun tinyAsrText(pieces: String): String = buildString {
    pieces.lineSequence().filter { it.isNotBlank() }.flatMap { Json.parseToJsonElement(it).jsonArray }.forEach {
        val word = it.jsonObject
        if (isNotEmpty() && word["join"]?.jsonPrimitive?.booleanOrNull != true) append(' ')
        append(word.getValue("text").jsonPrimitive.content)
    }
}.trim()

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

class TinyAsrBackend(private val model: RecognitionModel, private val languageOverride: String? = null) : SpeechBackend {
    private val mutex = Mutex()
    private var handle = 0L

    // TinyASR never detects a language. Report the chosen one so English-only cleanup is applied correctly.
    override var detectedLanguage: String? = null
        private set

    override suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            detectedLanguage = model.languagePolicy.normalizeLanguage(languageOverride ?: context.getModelLanguage(model))
            if (handle == 0L) {
                val store = RecognitionModelStore(context.filesDir)
                check(store.isInstalled(model)) { "${model.displayName} is not installed" }
                handle = model.withUnpackedTinyAsr(store.modelDirectory(model), context.cacheDir) { weights, vad ->
                    TinyAsrNative.load(weights.absolutePath, vad.absolutePath)
                }
                check(handle != 0L) { "Could not load ${model.displayName}" }
            }
        }
    }

    override suspend fun transcribe(samples: FloatArray): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            check(handle != 0L) { "TinyASR is not loaded" }
            if (samples.isEmpty()) ""
            else tinyAsrText(TinyAsrNative.transcribe(handle, samples, requireNotNull(detectedLanguage)).decodeToString())
        }
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (handle != 0L) TinyAsrNative.free(handle)
            handle = 0L
        }
    }
}
