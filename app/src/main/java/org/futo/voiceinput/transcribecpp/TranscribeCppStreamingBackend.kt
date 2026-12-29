package org.futo.voiceinput.transcribecpp

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.futo.voiceinput.backend.StreamingSpeechBackend
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.settings.getModelLanguage
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** Live recognition for GGUF models that transcribe.cpp can stream. */
class TranscribeCppStreamingBackend internal constructor(
    private val model: RecognitionModel,
    private val languageOverride: String? = null,
    private val catchingUpSamples: Int = SAMPLE_RATE,
    private val sessionFactory: (File, Int) -> TranscribeCppSession = ::NativeTranscribeCppSession
) : StreamingSpeechBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycle = Mutex()
    private val receivedSamples = AtomicLong()
    private val queuedSamples = AtomicLong()
    @Volatile private var runner: TranscribeCppRunner? = null
    @Volatile private var requestedLanguage: String? = null
    @Volatile private var audio: Channel<FloatArray>? = null
    @Volatile private var worker: Deferred<Unit>? = null
    @Volatile private var onCatchingUp: (Boolean) -> Unit = {}
    @Volatile private var catchingUp = false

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

    override fun startStreaming(onPartial: (String) -> Unit, onCatchingUp: (Boolean) -> Unit) {
        check(worker == null) { "${model.displayName} streaming has already started" }
        val active = runnerOrThrow()
        val language = requestedLanguage
        this.onCatchingUp = onCatchingUp
        receivedSamples.set(0)
        queuedSamples.set(0)
        catchingUp = false
        detectedLanguage = language
        val queue = Channel<FloatArray>(Channel.UNLIMITED)
        audio = queue
        worker = scope.async {
            try {
                active.call {
                    it.streamReset()
                    it.streamBegin(language)
                }
                var shown = ""
                for (chunk in queue) {
                    // This is the whole text so far, so it replaces the last partial.
                    val text = active.call { it.streamFeed(chunk) }.trim()
                    updateCatchingUp(queuedSamples.addAndGet(-chunk.size.toLong()) > catchingUpSamples)
                    if (!catchingUp && text.isNotEmpty() && text != shown) {
                        shown = text
                        onPartial(text)
                    }
                }
            } catch (failure: Throwable) {
                // Stops queueing audio that nothing will read; acceptAudio then throws this failure.
                queue.close(failure)
                throw failure
            }
        }
    }

    override fun acceptAudio(samples: FloatArray) {
        val queue = checkNotNull(audio) { "${model.displayName} streaming has not started" }
        if (samples.isEmpty()) return
        receivedSamples.addAndGet(samples.size.toLong())
        updateCatchingUp(queuedSamples.addAndGet(samples.size.toLong()) > catchingUpSamples)
        queue.trySend(samples.withFiniteSamples()).getOrThrow()
    }

    override suspend fun finishStreaming(): String = withContext(Dispatchers.Default) {
        val active = runnerOrThrow()
        val decoding = checkNotNull(worker) { "${model.displayName} streaming has not started" }
        audio?.close()
        try {
            decoding.await()
            if (receivedSamples.get() < model.transcribeCppMinSamples) "" else {
                val result = active.call { it.streamFinalize() }
                detectedLanguage = result.language ?: requestedLanguage
                result.text.trim()
            }
        } finally {
            withContext(NonCancellable) {
                decoding.cancelAndJoin()
                // Clears a failed or cancelled stream too. After close() there is nothing left to clear.
                runCatching { active.call { it.streamReset() } }
            }
            audio = null
            worker = null
            updateCatchingUp(false)
        }
    }

    override suspend fun transcribe(samples: FloatArray): String {
        startStreaming({}, {})
        acceptAudio(samples)
        return finishStreaming()
    }

    override suspend fun close(): Unit = withContext(NonCancellable + Dispatchers.IO) {
        lifecycle.withLock {
            val active = runner
            runner = null
            audio?.close()
            active?.cancel()
            worker?.let {
                it.cancelAndJoin()
                runCatching { active?.call { session -> session.streamReset() } }
            }
            audio = null
            worker = null
            active?.close()
            scope.cancel()
        }
    }

    private fun updateCatchingUp(value: Boolean) {
        val changed = synchronized(this) {
            if (catchingUp == value) false else {
                catchingUp = value
                true
            }
        }
        if (changed) onCatchingUp(value)
    }

    private fun runnerOrThrow() = checkNotNull(runner) { "${model.displayName} is not loaded" }
}
