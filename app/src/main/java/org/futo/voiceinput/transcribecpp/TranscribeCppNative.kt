package org.futo.voiceinput.transcribecpp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.futo.voiceinput.recognition.AUTO_LANGUAGE
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.catalogJson
import org.futo.voiceinput.recognition.configFile
import org.futo.voiceinput.recognition.configInt
import java.io.File

internal const val SAMPLE_RATE = 16_000
private const val DEFAULT_MIN_SAMPLES = 320
private const val DEFAULT_MAX_THREADS = 4

/** The faster library needs dot-product and half-precision instructions, which older ARM64 phones lack. */
internal fun transcribeCppLibrary(cpuInfo: String): String {
    val features = cpuInfo.lineSequence().firstOrNull { it.startsWith("Features") }.orEmpty().split(' ', '\t')
    return if ("asimddp" in features && "asimdhp" in features) "transcribe_cpp_dotprod" else "transcribe_cpp_baseline"
}

/** What a GGUF file says about itself. A file that is not a supported speech model has [isAsr] false. */
@Serializable
data class TranscribeCppMetadata(
    val isAsr: Boolean,
    val arch: String = "",
    val variant: String = "",
    val name: String = "",
    val license: String = "",
    val repoUrl: String = "",
    val languages: List<String> = emptyList(),
    val supportsStreaming: Boolean = false,
    val supportsLanguageDetect: Boolean = false,
    val maxAudioMs: Long = 0L
) {
    companion object {
        fun fromJson(json: String): TranscribeCppMetadata = catalogJson.decodeFromString(serializer(), json)
    }
}

/** Signatures must match transcribe_cpp_jni.cpp. */
internal object TranscribeCppNative {
    init { System.loadLibrary(transcribeCppLibrary(runCatching { File("/proc/cpuinfo").readText() }.getOrDefault(""))) }
    external fun load(path: String, numThreads: Int): Long
    external fun transcribe(handle: Long, samples: FloatArray, language: String?): Array<ByteArray>
    external fun cancel(handle: Long)
    external fun streamBegin(handle: Long, language: String?)
    external fun streamFeed(handle: Long, samples: FloatArray): ByteArray
    external fun streamFinalize(handle: Long): Array<ByteArray>
    external fun streamReset(handle: Long)
    external fun probeMetadata(path: String): ByteArray
    external fun free(handle: Long)
}

/** [language] is null when the model did not report one. */
internal data class TranscribeCppResult(val text: String, val language: String?)

/** One native session. It has no locking of its own: use it through [TranscribeCppRunner]. */
internal interface TranscribeCppSession {
    fun transcribe(samples: FloatArray, language: String?): TranscribeCppResult
    fun cancel()
    fun streamBegin(language: String?)
    /** Returns the whole text of the stream so far. */
    fun streamFeed(samples: FloatArray): String
    fun streamFinalize(): TranscribeCppResult
    fun streamReset()
    fun free()
}

internal class NativeTranscribeCppSession(modelFile: File, threads: Int) : TranscribeCppSession {
    private val handle = TranscribeCppNative.load(modelFile.absolutePath, threads)
        .also { check(it != 0L) { "Could not load the speech model" } }

    override fun transcribe(samples: FloatArray, language: String?) =
        TranscribeCppNative.transcribe(handle, samples, language).toResult()
    override fun cancel() = TranscribeCppNative.cancel(handle)
    override fun streamBegin(language: String?) = TranscribeCppNative.streamBegin(handle, language)
    override fun streamFeed(samples: FloatArray) = TranscribeCppNative.streamFeed(handle, samples).decodeToString()
    override fun streamFinalize() = TranscribeCppNative.streamFinalize(handle).toResult()
    override fun streamReset() = TranscribeCppNative.streamReset(handle)
    override fun free() = TranscribeCppNative.free(handle)

    private fun Array<ByteArray>.toResult() =
        TranscribeCppResult(this[0].decodeToString(), this[1].decodeToString().ifBlank { null })
}

/**
 * Runs one native call at a time. Cancelling the calling coroutine aborts the call. The session is
 * freed only when no call and no abort can still be using it.
 */
internal class TranscribeCppRunner(private val session: TranscribeCppSession) {
    private val calls = Mutex()
    private val freeLock = Any()
    private var freed = false
    @Volatile private var closing = false

    /** Blocks the current thread for the whole native call, so call it from a background dispatcher. */
    suspend fun <T> call(block: (TranscribeCppSession) -> T): T = calls.withLock {
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            // A call that was cancelled meanwhile ignores this result and throws the cancellation.
            continuation.resumeWith(runCatching {
                if (closing || !continuation.isActive) throw CancellationException("Transcription cancelled")
                block(session)
            })
        }
    }

    /** Safe at any time, also while a call runs. */
    fun cancel(): Unit = synchronized(freeLock) { if (!freed) session.cancel() }

    suspend fun close(): Unit = withContext(NonCancellable) {
        closing = true
        // Repeated because a native run clears the abort flag when it starts.
        while (!calls.tryLock()) {
            cancel()
            delay(10)
        }
        try {
            synchronized(freeLock) {
                if (!freed) {
                    freed = true
                    session.free()
                }
            }
        } finally {
            calls.unlock()
        }
    }
}

internal fun RecognitionModel.openTranscribeCpp(
    directory: File,
    sessionFactory: (File, Int) -> TranscribeCppSession
): TranscribeCppRunner {
    val threads = Runtime.getRuntime().availableProcessors()
        .coerceIn(1, (configInt("maxThreads") ?: DEFAULT_MAX_THREADS).coerceAtLeast(1))
    return TranscribeCppRunner(sessionFactory(File(directory, configFile("modelFile")), threads))
}

/** The language to ask the model for, or null to let it choose. */
internal fun RecognitionModel.transcribeCppLanguage(saved: String?): String? =
    languagePolicy.normalizeLanguage(saved).takeUnless { it == AUTO_LANGUAGE }

internal val RecognitionModel.transcribeCppMinSamples: Int get() = configInt("minSamples") ?: DEFAULT_MIN_SAMPLES

/** The runtime refuses a whole recording for one NaN or infinite sample. Silence replaces those. */
internal fun FloatArray.withFiniteSamples(): FloatArray =
    if (all { it.isFinite() }) this else FloatArray(size) { index -> this[index].takeIf { it.isFinite() } ?: 0f }
