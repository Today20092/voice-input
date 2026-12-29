package org.futo.voiceinput.transcribecpp

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.futo.voiceinput.backend.SpeechBackend
import org.futo.voiceinput.cohere.transcribeInChunks
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.configInt
import org.futo.voiceinput.settings.getModelLanguage
import java.io.File

/** transcribe_cpp_jni.cpp throws an IllegalArgumentException with exactly this message. */
private const val INPUT_TOO_LONG = "transcribe_input_too_long"
private const val FALLBACK_CHUNK_SAMPLES = 35 * SAMPLE_RATE
private const val MAX_CHUNK_SECONDS = 86_400

/** Final-only recognition for any GGUF model that transcribe.cpp can run. */
class TranscribeCppBackend internal constructor(
    private val model: RecognitionModel,
    private val languageOverride: String? = null,
    private val sessionFactory: (File, Int) -> TranscribeCppSession = ::NativeTranscribeCppSession
) : SpeechBackend {
    private val lifecycle = Mutex()
    @Volatile private var runner: TranscribeCppRunner? = null
    @Volatile private var requestedLanguage: String? = null
    private val minSamples = model.transcribeCppMinSamples
    private val chunkSamples = model.configInt("chunkSeconds")?.takeIf { it > 0 }
        ?.let { it.coerceAtMost(MAX_CHUNK_SECONDS) * SAMPLE_RATE } ?: Int.MAX_VALUE

    /** What the model reported, else the language it was asked for. Null for an unreported Auto-detect. */
    @Volatile override var detectedLanguage: String? = null
        private set

    override suspend fun load(context: Context): Unit = withContext(Dispatchers.IO) {
        val store = RecognitionModelStore(context.filesDir)
        check(store.isInstalled(model)) { "${model.displayName} is not installed" }
        load(store.modelDirectory(model), languageOverride ?: context.getModelLanguage(model))
    }

    internal suspend fun load(directory: File, language: String): Unit = withContext(Dispatchers.IO) {
        lifecycle.withLock {
            requestedLanguage = model.transcribeCppLanguage(language)
            detectedLanguage = requestedLanguage
            if (runner == null) runner = model.openTranscribeCpp(directory, sessionFactory)
        }
    }

    override suspend fun transcribe(samples: FloatArray): String = withContext(Dispatchers.Default) {
        val active = checkNotNull(runner) { "${model.displayName} is not loaded" }
        detectedLanguage = requestedLanguage
        if (samples.size < minSamples) return@withContext ""
        val audio = samples.withFiniteSamples()
        try {
            decode(active, audio, chunkSamples)
        } catch (failure: IllegalArgumentException) {
            if (failure.message != INPUT_TOO_LONG || minOf(audio.size, chunkSamples) <= FALLBACK_CHUNK_SAMPLES) throw failure
            decode(active, audio, FALLBACK_CHUNK_SAMPLES)
        }
    }

    private suspend fun decode(active: TranscribeCppRunner, audio: FloatArray, maxSamples: Int): String {
        val language = requestedLanguage
        val reported = mutableListOf<String>()
        val text = transcribeInChunks(audio, maxSamples) { chunk ->
            if (chunk.size < minSamples) "" else {
                val result = active.call { it.transcribe(chunk, language) }
                result.language?.let(reported::add)
                result.text
            }
        }
        detectedLanguage = reported.firstOrNull() ?: language
        return text
    }

    override suspend fun close(): Unit = withContext(NonCancellable + Dispatchers.IO) {
        lifecycle.withLock {
            val previous = runner
            runner = null
            previous?.close()
        }
    }
}
