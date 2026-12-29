package org.futo.voiceinput.recognition

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.futo.voiceinput.WhisperGGMLBackend
import org.futo.voiceinput.backend.SpeechBackend
import org.futo.voiceinput.diagnostics.AppDiagnostics
import org.futo.voiceinput.diagnostics.DiagnosticConfiguration
import org.futo.voiceinput.diagnostics.DiagnosticEvent
import org.futo.voiceinput.diagnostics.DiagnosticMetric
import org.futo.voiceinput.ml.RunState
import org.futo.voiceinput.parakeet.ParakeetEngineManager
import org.futo.voiceinput.parakeet.acquireParakeetRuntime
import org.futo.voiceinput.parakeet.releaseParakeetRuntime
import org.futo.voiceinput.settings.dataStore
import org.futo.voiceinput.settings.writeModelSelection
import java.io.File

data class RecognitionModelSelection(
    val runtimeId: String,
    val moonshineVariantId: String? = null,
    val nemotronVariantId: String? = null,
    val asr4allVariantId: String? = null,
    val tinyasrVariantId: String? = null,
    /** Identifies the model by itself. The other fields only resolve selections saved without an id. */
    val modelId: String? = null
)

internal fun List<RecognitionModel>.resolve(selection: RecognitionModelSelection): RecognitionModel? {
    selection.modelId?.let { id -> firstOrNull { it.id == id }?.let { return it } }
    val variantId = when (selection.runtimeId) {
        "moonshine" -> selection.moonshineVariantId
        "nemotron" -> selection.nemotronVariantId
        "asr4all" -> org.futo.voiceinput.asr4all.Asr4allModels.selected(selection.asr4allVariantId ?: "m").variantId
        "tinyasr" -> org.futo.voiceinput.tinyasr.TinyAsrModels.selected(selection.tinyasrVariantId).model.variantId
        else -> null
    }
    return firstOrNull { it.runtimeId == selection.runtimeId && it.variantId == variantId }
}

enum class RecognitionModelRepairReason { MISSING, INVALID_OR_INCOMPATIBLE }

data class RecognitionModelReadiness(
    val model: RecognitionModel,
    val isReady: Boolean,
    val installedModel: RecognitionModel? = null,
    val optionalUpgrade: RecognitionModel? = null,
    val repairReason: RecognitionModelRepairReason? = null
)

data class RecognitionRuntimeCallbacks(
    val onStatusUpdate: (RunState) -> Unit,
    val onPartialDecode: (String) -> Unit,
    val forceLanguageProvider: () -> String?
)

class RecognitionModelLifecycle(
    private val store: RecognitionModelStore,
    /** Null follows the active catalog, which can change while this object is in use. */
    private val fixedModels: List<RecognitionModel>? = null,
    private val isBundled: (RecognitionModel) -> Boolean = { false }
) {
    private val models: List<RecognitionModel> get() = fixedModels ?: RecognitionModelCatalog.models

    fun readiness(
        selection: RecognitionModelSelection,
        verifyHashes: Boolean = false
    ): RecognitionModelReadiness? {
        val model = models.resolve(selection) ?: return null
        val installed = if (isBundled(model)) model else store.installedVersion(model, verifyHashes)
        return RecognitionModelReadiness(
            model = model,
            isReady = installed != null,
            installedModel = installed,
            optionalUpgrade = installed?.takeIf { it.version != model.version }?.let { model },
            repairReason = if (installed != null) null else if (store.modelDirectory(model).exists())
                RecognitionModelRepairReason.INVALID_OR_INCOMPATIBLE else RecognitionModelRepairReason.MISSING
        )
    }

    fun isReady(model: RecognitionModel, verifyHashes: Boolean = false): Boolean =
        isBundled(model) || store.installedVersion(model, verifyHashes) != null

    fun isIncluded(model: RecognitionModel): Boolean = isBundled(model)

    fun downloadDirectory(model: RecognitionModel): File = store.stagingDirectory(model)

    suspend fun acquireSession(model: RecognitionModel?): AutoCloseable = runtimeMutex.withLock {
        check(!benchmarkOwned) { "Model comparison is running. Cancel it before dictation." }
        val token = Any()
        synchronized(activeSessions) { activeSessions[token] = model?.id ?: "whisper_ggml" }
        AutoCloseable {
            synchronized(activeSessions) { activeSessions.remove(token) }
            runtimeChanges.update { it + 1 }
        }
    }

    suspend fun acquireBenchmark(): AutoCloseable = runtimeMutex.withLock {
        check(!benchmarkOwned && activeRuntimes.isEmpty() && synchronized(activeSessions) { activeSessions.isEmpty() }) {
            "Dictation or another comparison is active. Finish it before comparing models."
        }
        ParakeetEngineManager.forceClose()
        benchmarkOwned = true
        AutoCloseable { benchmarkOwned = false; runtimeChanges.update { it + 1 } }
    }

    private fun modelInUse(model: RecognitionModel): Boolean =
        activeRuntimes.values.any { it == model.id } ||
            synchronized(activeSessions) { activeSessions.values.any { it == model.id } }

    suspend fun activateInstallation(model: RecognitionModel, updateSelection: (RecognitionModelSelection) -> Unit) {
        try {
            check(store.validateStaged(model)) { "Downloaded model failed validation" }
            publishChange()
            while (true) {
                val revision = runtimeChanges.value
                val activated = runtimeMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    if (benchmarkOwned || modelInUse(model)) false else {
                        val wasInstalled = store.installedVersion(model) != null
                        releaseRuntimeArtifacts(model)
                        store.activateStaged(model)
                        if (!wasInstalled) updateSelection(selectionFor(model))
                        true
                    }
                }
                if (activated) break
                runtimeChanges.first { it != revision }
            }
        } catch (failure: Throwable) {
            recordOperationFailure(model, 1L, failure)
            throw failure
        } finally {
            RecognitionCatalogRepository.installedModelsChanged()
            publishChange()
        }
    }

    fun selectionFor(model: RecognitionModel) = model.selection()

    fun select(model: RecognitionModel, updateSelection: (RecognitionModelSelection) -> Unit) {
        check(!benchmarkOwned) { "Model comparison is running" }
        check(isReady(model)) { "${model.displayName} is not installed" }
        updateSelection(selectionFor(model))
        publishChange()
    }

    suspend fun delete(model: RecognitionModel, selectedModelId: String?) {
        check(!isBundled(model)) { "Included models cannot be deleted" }
        try {
            runtimeMutex.withLock {
                check(!benchmarkOwned) { "Model comparison is running" }
                check(!modelInUse(model)) { "Model is in use by dictation" }
                store.delete(model, selectedModelId, ::releaseRuntimeArtifacts)
            }
        } catch (failure: Throwable) {
            recordOperationFailure(model, 2L, failure)
            throw failure
        } finally {
            RecognitionCatalogRepository.installedModelsChanged()
            publishChange()
        }
    }

    fun invalidateInstallation(model: RecognitionModel) {
        try { store.invalidate(model)
        } catch (failure: Throwable) {
            recordOperationFailure(model, 3L, failure)
            throw failure
        } finally { publishChange() }
    }

    private fun recordOperationFailure(model: RecognitionModel, operation: Long, error: Throwable) {
        if (error is CancellationException) return
        runCatching {
            AppDiagnostics.event(
                DiagnosticEvent.MODEL_OPERATION_FAILED, model = model.id,
                metrics = mapOf(DiagnosticMetric.OPERATION to operation),
                error = error, configuration = DiagnosticConfiguration(
                    runtime = model.runtimeId, modelVersion = model.diagnosticVersion))
        }
    }

    private suspend fun releaseRuntimeArtifacts(model: RecognitionModel) {
        ParakeetEngineManager.releaseIfMatching(model.id)
    }

    suspend fun load(
        context: Context,
        selection: RecognitionModelSelection,
        callbacks: RecognitionRuntimeCallbacks
    ): SpeechBackend = acquireRuntime(selection) { readiness ->
        // Null only for Whisper. An installed older version loads with its own manifest.
        val model = if ((selection.modelId ?: selection.runtimeId) == WHISPER_MODEL_ID) null else
            checkNotNull(readiness?.installedModel ?: readiness?.model) { "Selected model is not available" }
        context.updateRecognitionModelSelection(selection)
        if (model?.keepsWarm == true) {
            acquireParakeetRuntime(context, model)
        } else {
            val backend = if (model != null) managedRecognitionBackend(context, model) else WhisperGGMLBackend(
                callbacks.onStatusUpdate,
                callbacks.onPartialDecode,
                callbacks.forceLanguageProvider
            )
            ParakeetEngineManager.releaseIdle()
            backend.loadOrCloseOnFailure { load(context) }
            backend
        }
    }

    internal suspend fun acquireRuntime(
        selection: RecognitionModelSelection,
        preserveInstallation: Boolean = false,
        load: suspend (RecognitionModelReadiness?) -> SpeechBackend
    ): SpeechBackend = runtimeMutex.withLock {
        check(!benchmarkOwned) { "Model comparison is running. Cancel it before dictation." }
        val readiness = readiness(selection)
        val backend = try {
            load(readiness)
        } catch (failure: Exception) {
            if (!preserveInstallation && failure !is CancellationException) {
                // An imported model cannot be downloaded again, so one failed load must not disable it.
                readiness?.installedModel?.takeUnless { it.localImported }?.let(::invalidateInstallation)
            }
            throw failure
        }
        readiness?.model?.id?.let { activeRuntimes[backend] = it }
        backend
    }

    internal suspend fun releaseRuntime(backend: SpeechBackend, close: suspend () -> Unit): Unit = runtimeMutex.withLock {
        try {
            close()
            activeRuntimes.remove(backend)
            Unit
        } finally { runtimeChanges.update { it + 1 } }
    }

    suspend fun release(
        backend: SpeechBackend,
        scope: LifecycleCoroutineScope,
        keepWarm: Boolean = false,
        timeoutMs: Long = 0L
    ) = releaseRuntime(backend) {
        if (!releaseParakeetRuntime(backend, scope, keepWarm, timeoutMs)) backend.close()
    }

    companion object {
        @Volatile private var benchmarkOwned = false
        private val runtimeMutex = Mutex()
        private val activeRuntimes = mutableMapOf<SpeechBackend, String>()
        private val activeSessions = mutableMapOf<Any, String>()
        private val runtimeChanges = MutableStateFlow(0L)
        private val changes = MutableStateFlow(0L)
        val invalidations = changes.asStateFlow()
        fun publishChange() { changes.update { it + 1 } }

        fun create(rootDirectory: File, parakeetBundled: Boolean) = RecognitionModelLifecycle(
            store = RecognitionModelStore(rootDirectory),
            isBundled = { it.isIncludedInApp || (parakeetBundled &&
                it.id == org.futo.voiceinput.parakeet.ParakeetModel.recognitionModel.id) }
        )
    }
}

internal suspend fun SpeechBackend.loadOrCloseOnFailure(
    load: suspend SpeechBackend.() -> Unit
) {
    try {
        load()
    } catch (failure: Throwable) {
        try {
            withContext(NonCancellable) { close() }
        } catch (closeFailure: Throwable) {
            failure.addSuppressed(closeFailure)
        }
        throw failure
    }
}

fun Context.updateRecognitionModelSelection(selection: RecognitionModelSelection) {
    val model = RecognitionCatalogRepository.getInstance(this).resolveSelection(selection)
    runBlocking { dataStore.edit { it.writeModelSelection(selection, model) } }
}
