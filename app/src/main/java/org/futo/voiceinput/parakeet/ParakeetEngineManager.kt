package org.futo.voiceinput.parakeet

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.futo.voiceinput.backend.SpeechBackend
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.loadOrCloseOnFailure

/** One loaded model. A different version has different weights, so it is a different engine. */
internal class ParakeetEngine(val modelId: String, val version: String, val backend: ParakeetBackend) {
    val leases = mutableSetOf<ParakeetEngineLease>()
}

internal class ParakeetEngineLease(internal val engine: ParakeetEngine) : SpeechBackend {
    override suspend fun load(context: Context) = Unit
    override suspend fun transcribe(samples: FloatArray): String = engine.backend.transcribe(samples)
    override suspend fun close() = Unit
}

/** Keeps at most one Sherpa-ONNX offline model warm between recordings. */
object ParakeetEngineManager {
    private val mutex = Mutex()
    @Volatile private var engine: ParakeetEngine? = null
    private var unloadJob: Job? = null

    internal suspend fun acquire(context: Context, model: RecognitionModel): ParakeetEngineLease =
        acquire(model, onReuse = { it.configureDiagnostics(context) }) {
            ParakeetBackend(model).also {
                it.loadOrCloseOnFailure { load(context.applicationContext) }
            }
        }

    internal suspend fun acquire(
        model: RecognitionModel,
        onReuse: suspend (ParakeetBackend) -> Unit = {},
        create: suspend () -> ParakeetBackend
    ): ParakeetEngineLease = mutex.withLock {
        val startedAt = System.nanoTime()
        cancelUnload()
        val warm = engine?.takeIf { it.modelId == model.id && it.version == model.version }
        if (warm != null) onReuse(warm.backend) else {
            // Close first, so that two models do not have to fit in memory. A recording that still
            // uses the previous model keeps it until its lease is released.
            if (engine?.leases?.isEmpty() == true) closeEngine()
            engine = null
        }
        val active = warm ?: ParakeetEngine(model.id, model.version, create()).also { engine = it }
        active.backend.logEngineAcquired(
            warm = warm != null, elapsedMs = (System.nanoTime() - startedAt) / 1_000_000)
        ParakeetEngineLease(active).also { active.leases += it }
    }

    internal suspend fun release(
        lease: ParakeetEngineLease,
        scope: CoroutineScope,
        keepWarm: Boolean,
        timeoutMs: Long = 0L
    ): Unit = mutex.withLock {
        val released = lease.engine
        if (!released.leases.remove(lease) || released.leases.isNotEmpty()) return@withLock
        if (released !== engine) {
            close(released)
            return@withLock
        }
        cancelUnload()
        if (!keepWarm) {
            closeEngine()
            return@withLock
        }
        unloadJob = scope.launch {
            delay(timeoutMs)
            mutex.withLock { if (engine === released && released.leases.isEmpty()) closeEngine() }
        }
    }

    suspend fun forceClose(): Unit = mutex.withLock {
        cancelUnload()
        closeEngine()
    }

    /** Call before the files of a model are replaced or deleted. */
    internal suspend fun releaseIfMatching(modelId: String): Unit = mutex.withLock {
        if (engine?.modelId == modelId) {
            cancelUnload()
            closeEngine()
        }
    }

    /** Frees the warm model unless a recording still uses it. */
    internal suspend fun releaseIdle(): Unit = mutex.withLock {
        if (engine?.leases?.isEmpty() == true) {
            cancelUnload()
            closeEngine()
        }
    }

    fun isWarm(): Boolean = engine != null

    private fun cancelUnload() {
        unloadJob?.cancel()
        unloadJob = null
    }

    private suspend fun closeEngine() {
        val previous = engine ?: return
        previous.leases.clear()
        close(previous)
        engine = null
    }

    // A cancelled caller must not leave native memory that nothing refers to any more.
    private suspend fun close(engine: ParakeetEngine) = withContext(NonCancellable) { engine.backend.close() }
}

internal suspend fun acquireParakeetRuntime(context: Context, model: RecognitionModel): SpeechBackend =
    ParakeetEngineManager.acquire(context, model)

internal suspend fun releaseParakeetRuntime(
    backend: SpeechBackend,
    scope: CoroutineScope,
    keepWarm: Boolean,
    timeoutMs: Long
): Boolean {
    val lease = backend as? ParakeetEngineLease ?: return false
    ParakeetEngineManager.release(lease, scope, keepWarm, timeoutMs)
    return true
}
