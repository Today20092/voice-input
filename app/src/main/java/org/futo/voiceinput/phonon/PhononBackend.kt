package org.futo.voiceinput.phonon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.futo.voiceinput.backend.SpeechBackend
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.configString

internal object PhononNative {
    init { System.loadLibrary("phonon_jni") }
    external fun load(directory: String, libraryDirectory: String): Long
    external fun transcribe(handle: Long, samples: FloatArray): ByteArray
    external fun free(handle: Long)
}

/** The runtime reads its files by fixed names, so another weights file name cannot load. */
private const val WEIGHTS_FILE = "weights.bin"

class PhononBackend(private val model: RecognitionModel = PhononModel.model) : SpeechBackend {
    override val detectedLanguage: String? = (model.languagePolicy as? LanguagePolicy.Fixed)?.code
    private val mutex = Mutex()
    private var handle = 0L

    override suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (handle == 0L) {
                check((model.configString("modelFile") ?: WEIGHTS_FILE) == WEIGHTS_FILE) { "Unsupported Phonon package" }
                val store = RecognitionModelStore(context.filesDir)
                // Native manifest parsing must only receive the pinned, verified package.
                check(store.isInstalled(model, verifyHashes = true)) { "${model.displayName} is not installed or needs repair" }
                handle = PhononNative.load(
                    store.modelDirectory(model).absolutePath,
                    context.applicationInfo.nativeLibraryDir
                )
                check(handle != 0L) { "Could not load ${model.displayName}" }
            }
        }
    }

    override suspend fun transcribe(samples: FloatArray): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            check(handle != 0L) { "${model.displayName} is not loaded" }
            if (samples.isEmpty()) "" else PhononNative.transcribe(handle, samples).toString(Charsets.UTF_8)
        }
    }

    override suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        mutex.withLock {
            if (handle != 0L) PhononNative.free(handle)
            handle = 0L
        }
    }
}
