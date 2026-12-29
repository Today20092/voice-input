package org.futo.voiceinput.cohere

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.futo.voiceinput.backend.SpeechBackend
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.settings.COHERE_NANO_LANGUAGE
import org.futo.voiceinput.settings.getSetting
import java.io.File

/** The runtime refuses audio shorter than two 10 ms steps. */
private const val MIN_SAMPLES = 320

/** The faster library needs dot-product and half-precision instructions, which older ARM64 phones lack. */
internal fun cohereNanoLibrary(cpuInfo: String): String {
    val features = cpuInfo.lineSequence().firstOrNull { it.startsWith("Features") }.orEmpty().split(' ', '\t')
    return if ("asimddp" in features && "asimdhp" in features) "cohere_nano_dotprod" else "cohere_nano_baseline"
}

internal object CohereNanoNative {
    init { System.loadLibrary(cohereNanoLibrary(runCatching { File("/proc/cpuinfo").readText() }.getOrDefault(""))) }
    external fun load(path: String): Long
    external fun transcribe(handle: Long, samples: FloatArray, language: String?): ByteArray
    external fun free(handle: Long)
}

class CohereNanoBackend(private val languageOverride: String? = null) : SpeechBackend {
    private val mutex = Mutex()
    private var handle = 0L

    // The model does not report what it detected, so this stays null for Auto-detect.
    override var detectedLanguage: String? = null
        private set

    override suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            detectedLanguage = CohereNanoModel.requestedLanguage(
                languageOverride ?: context.getSetting(COHERE_NANO_LANGUAGE))
            if (handle == 0L) {
                val store = RecognitionModelStore(context.filesDir)
                check(store.isInstalled(CohereNanoModel.model)) { "Cohere Transcribe 2.0 Nano is not installed" }
                handle = CohereNanoNative.load(
                    File(store.modelDirectory(CohereNanoModel.model), CohereNanoModel.FILE_NAME).absolutePath)
                check(handle != 0L) { "Could not load Cohere Transcribe 2.0 Nano" }
            }
        }
    }

    override suspend fun transcribe(samples: FloatArray): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            check(handle != 0L) { "Cohere Transcribe 2.0 Nano is not loaded" }
            if (samples.size < MIN_SAMPLES) ""
            else CohereNanoNative.transcribe(handle, samples, detectedLanguage).decodeToString().trim()
        }
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (handle != 0L) CohereNanoNative.free(handle)
            handle = 0L
        }
    }
}
