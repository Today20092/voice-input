package org.futo.voiceinput.recognition

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.futo.voiceinput.BuildConfig
import org.futo.voiceinput.diagnostics.AppDiagnostics
import org.futo.voiceinput.diagnostics.DiagnosticEvent
import org.futo.voiceinput.diagnostics.DiagnosticMetric
import org.futo.voiceinput.transcribecpp.LocalGgufImportStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class FetchedCatalogPayload(val body: ByteArray, val signature: ByteArray?, val etag: String?)

sealed interface CatalogFetchResult {
    data class Fetched(val payload: FetchedCatalogPayload) : CatalogFetchResult
    data object NotModified : CatalogFetchResult
    data class Failed(val kind: CatalogRefreshFailureKind) : CatalogFetchResult
}

interface CatalogFetcher {
    suspend fun fetch(etag: String?): CatalogFetchResult
}

interface CatalogSignatureVerifier {
    /** [body] is the exact downloaded bytes. A missing [signature] must return false. */
    fun verify(body: ByteArray, signature: ByteArray?): Boolean
}

enum class CatalogSource { BUNDLED, CACHED_REMOTE, REMOTE }

// Diagnostics store the ordinal: add new kinds at the end.
enum class CatalogRefreshFailureKind { NETWORK, HTTP, SIZE_LIMIT, SIGNATURE, SCHEMA, IO, UNAVAILABLE, ROLLBACK }

data class CatalogSnapshot(
    val source: CatalogSource,
    val catalogVersion: Int,
    val publishedAt: String?,
    val cards: List<RecognitionModelCard>,
    val models: List<RecognitionModel>,
    val skippedIncompatibleCount: Int,
    val lastCheckedEpochMs: Long?
)

sealed interface CatalogRefreshResult {
    data class Updated(val snapshot: CatalogSnapshot, val addedCount: Int, val updatedCount: Int) : CatalogRefreshResult
    data class NotModified(val checkedEpochMs: Long) : CatalogRefreshResult
    data class Failed(val kind: CatalogRefreshFailureKind) : CatalogRefreshResult
}

private object UnavailableCatalogFetcher : CatalogFetcher {
    override suspend fun fetch(etag: String?) = CatalogFetchResult.Failed(CatalogRefreshFailureKind.UNAVAILABLE)
}

private object RejectingCatalogVerifier : CatalogSignatureVerifier {
    override fun verify(body: ByteArray, signature: ByteArray?) = false
}

/**
 * The recognition models this app can offer: the bundled catalog, a downloaded catalog over it, and
 * whatever is installed. [current] is usable at once; disk reads happen later on [Dispatchers.IO].
 */
class RecognitionCatalogRepository(
    bundledSource: () -> String,
    private val cacheDirectory: File,
    private val modelStore: RecognitionModelStore,
    engineRegistry: EngineCapabilityRegistry = EngineCapabilityRegistry.shipped,
    private val fetcher: CatalogFetcher = UnavailableCatalogFetcher,
    private val verifier: CatalogSignatureVerifier = RejectingCatalogVerifier,
    private val localModelsProvider: () -> List<RecognitionModel> = { emptyList() },
    private val allowUnsignedOverride: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis
) {
    @Serializable
    private data class RemoteMeta(val etag: String? = null, val lastCheckedEpochMs: Long? = null)

    private class Remote(val catalog: ValidatedCatalog, val source: CatalogSource, val meta: RemoteMeta)

    private val validator = CatalogValidator(engineRegistry)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val stateMutex = Mutex()
    private var remote: Remote? = null
    @Volatile private var overlayLoaded = false

    private val bundled: ValidatedCatalog = runCatching { bundledSource() }.getOrNull()
        ?.let { validator.parse(it) }
        ?.takeIf { catalog -> catalog.models.any { it.id == BUNDLED_MODEL_ID } }
        ?: ValidatedCatalog(1, null, BuiltInRecognitionModels.cards.filter { it.id != WHISPER_CARD_ID },
            BuiltInRecognitionModels.models, 0, emptySet())

    private val state = MutableStateFlow(merge(null, emptyList(), emptySet(), emptyList()))
    val current: StateFlow<CatalogSnapshot> = state.asStateFlow()

    fun modelById(id: String): RecognitionModel? = current.value.models.firstOrNull { it.id == id }

    fun resolveSelection(selection: RecognitionModelSelection): RecognitionModel? =
        current.value.models.resolve(selection)

    /** Reads the cached catalog on first use, then looks at the installed and local models again. */
    suspend fun loadOverlay(): Unit = withContext(Dispatchers.IO) {
        stateMutex.withLock {
            if (!overlayLoaded) remote = runCatching { readCachedRemote() }.getOrNull()
            rebuild()
            overlayLoaded = true
        }
    }

    suspend fun ensureOverlayLoaded() {
        if (!overlayLoaded) loadOverlay()
    }

    /** Call after installing, deleting or importing a model. */
    fun reloadInstalledModels() {
        scope.launch { loadOverlay() }
    }

    suspend fun refresh(force: Boolean = false): CatalogRefreshResult = refreshMutex.withLock {
        ensureOverlayLoaded()
        val started = now()
        AppDiagnostics.event(DiagnosticEvent.CATALOG_REFRESH_STARTED)
        val result = try {
            withContext(Dispatchers.IO) { fetchAndApply(force) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CatalogRefreshResult.Failed(CatalogRefreshFailureKind.IO)
        }
        val (event, metrics) = catalogRefreshDiagnostics(result, current.value, now() - started)
        AppDiagnostics.event(event, metrics = metrics)
        result
    }

    /** Returns to the bundled catalog. Installed models stay available through their manifests. */
    suspend fun clearRemoteCache(): Unit = refreshMutex.withLock {
        withContext(Dispatchers.IO) {
            stateMutex.withLock {
                listOf(META_FILE, SIGNATURE_FILE, BODY_FILE).forEach {
                    Files.deleteIfExists(File(cacheDirectory, it).toPath())
                }
                remote = null
                overlayLoaded = true
                rebuild()
            }
        }
    }

    private suspend fun fetchAndApply(force: Boolean): CatalogRefreshResult {
        val cached = stateMutex.withLock { remote }
        val response = try {
            fetcher.fetch(cached?.meta?.etag.takeUnless { force })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return CatalogRefreshResult.Failed(CatalogRefreshFailureKind.NETWORK)
        }
        return when (response) {
            is CatalogFetchResult.Failed -> CatalogRefreshResult.Failed(response.kind)
            is CatalogFetchResult.Fetched -> accept(response.payload,
                minimumVersion = maxOf(bundled.catalogVersion, cached?.catalog?.catalogVersion ?: 0))
            // Without a cached catalog no ETag was sent, so the server had nothing to compare.
            CatalogFetchResult.NotModified -> if (cached == null) {
                CatalogRefreshResult.Failed(CatalogRefreshFailureKind.HTTP)
            } else {
                val meta = cached.meta.copy(lastCheckedEpochMs = now())
                writeMeta(meta)
                stateMutex.withLock {
                    remote = Remote(cached.catalog, cached.source, meta)
                    rebuild()
                }
                CatalogRefreshResult.NotModified(requireNotNull(meta.lastCheckedEpochMs))
            }
        }
    }

    /** An older catalog can still have a valid signature, so [minimumVersion] stops a rollback. */
    private suspend fun accept(payload: FetchedCatalogPayload, minimumVersion: Int): CatalogRefreshResult {
        if (payload.body.size > CatalogValidator.MAX_CATALOG_BYTES) {
            return CatalogRefreshResult.Failed(CatalogRefreshFailureKind.SIZE_LIMIT)
        }
        if (!isTrusted(payload.body, payload.signature)) {
            return CatalogRefreshResult.Failed(CatalogRefreshFailureKind.SIGNATURE)
        }
        val catalog = parseRemote(payload.body)
            ?: return CatalogRefreshResult.Failed(CatalogRefreshFailureKind.SCHEMA)
        if (catalog.catalogVersion < minimumVersion) {
            return CatalogRefreshResult.Failed(CatalogRefreshFailureKind.ROLLBACK)
        }
        val meta = RemoteMeta(payload.etag, now())
        return stateMutex.withLock {
            try {
                // The ETag goes last: an interrupted write must not make an old body look current.
                writeAtomically(BODY_FILE, payload.body)
                payload.signature?.let { writeAtomically(SIGNATURE_FILE, it) }
                    ?: Files.deleteIfExists(File(cacheDirectory, SIGNATURE_FILE).toPath())
                writeMeta(meta)
            } catch (_: IOException) {
                return@withLock CatalogRefreshResult.Failed(CatalogRefreshFailureKind.IO)
            }
            val previous = state.value.models.associateBy { it.id }
            remote = Remote(catalog, CatalogSource.REMOTE, meta)
            rebuild()
            val snapshot = state.value
            CatalogRefreshResult.Updated(
                snapshot,
                addedCount = snapshot.models.count { it.id !in previous },
                updatedCount = snapshot.models.count { model ->
                    previous[model.id]?.let { it.version != model.version } == true
                }
            )
        }
    }

    private fun isTrusted(body: ByteArray, signature: ByteArray?): Boolean =
        if (signature == null) allowUnsignedOverride
        else runCatching { verifier.verify(body, signature) }.getOrDefault(false)

    private fun parseRemote(body: ByteArray, minimumVersion: Int = 1): ValidatedCatalog? {
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        return validator.parse(text, minimumCatalogVersion = minimumVersion)
    }

    private fun readCachedRemote(): Remote? {
        val bodyFile = File(cacheDirectory, BODY_FILE)
        if (!bodyFile.isFile || bodyFile.length() > CatalogValidator.MAX_CATALOG_BYTES) return null
        val body = bodyFile.readBytes()
        val signature = File(cacheDirectory, SIGNATURE_FILE).takeIf { it.isFile }?.readBytes()
        if (!isTrusted(body, signature)) return null
        val catalog = parseRemote(body, bundled.catalogVersion) ?: return null
        val meta = runCatching {
            catalogJson.decodeFromString(RemoteMeta.serializer(), File(cacheDirectory, META_FILE).readText())
        }.getOrDefault(RemoteMeta())
        return Remote(catalog, CatalogSource.CACHED_REMOTE, meta)
    }

    private fun writeMeta(meta: RemoteMeta) =
        writeAtomically(META_FILE, catalogJson.encodeToString(RemoteMeta.serializer(), meta).toByteArray())

    private fun writeAtomically(name: String, bytes: ByteArray) {
        if (!cacheDirectory.isDirectory && !cacheDirectory.mkdirs()) throw IOException("Cannot create catalog cache")
        val temporary = File(cacheDirectory, "$name.tmp")
        FileOutputStream(temporary).use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(temporary.toPath(), File(cacheDirectory, name).toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Callers hold [stateMutex]. */
    private fun rebuild() {
        bundled.models.forEach { model -> runCatching { modelStore.writeMissingManifest(model) } }
        val manifests = runCatching { modelStore.scanInstalledManifests() }.getOrDefault(emptyList())
        state.value = merge(
            remote,
            manifests,
            manifests.filter { runCatching { modelStore.isInstalled(it) }.getOrDefault(false) }.map { it.id }.toSet(),
            runCatching { localModelsProvider() }.getOrDefault(emptyList()).map { it.copy(localImported = true) }
        )
    }

    private fun merge(
        remote: Remote?,
        manifests: List<RecognitionModel>,
        completeIds: Set<String>,
        localModels: List<RecognitionModel>
    ): CatalogSnapshot {
        val catalog = remote?.catalog ?: bundled
        val installed = manifests.filter {
            it.id != BUNDLED_MODEL_ID && validator.isCompatible(it) && validator.hasValidRuntimeConfig(it)
        }.associateBy { it.id }
        val offered = offeredModels(remote?.catalog, installed.keys)
        val offeredIds = offered.map { it.id }.toSet()
        val bundledDirectory = bundled.models.first { it.id == BUNDLED_MODEL_ID }.directoryName
        val unlisted = (localModels.filter(validator::hasValidRuntimeConfig) + installed.values)
            .filter { it.id !in offeredIds && it.directoryName != bundledDirectory }
            .distinctBy { it.id }.distinctBy { it.directoryName }
        // Two entries must not share a directory: installing one would overwrite the other.
        val unlistedDirectories = unlisted.map { it.directoryName }.toSet()
        val models = offered.filter { it.directoryName !in unlistedDirectories }
            .map { model ->
                installed[model.id]?.takeIf { it.id in completeIds }?.let { withInstalled(model, it) } ?: model
            } + unlisted

        return CatalogSnapshot(
            source = remote?.source ?: CatalogSource.BUNDLED,
            catalogVersion = catalog.catalogVersion,
            publishedAt = catalog.publishedAt,
            cards = cards(remote?.catalog, models),
            models = models,
            skippedIncompatibleCount = catalog.skippedIncompatibleCount,
            lastCheckedEpochMs = remote?.meta?.lastCheckedEpochMs
        )
    }

    /** Bundled models come first, so an added model can never take over a legacy runtime lookup. */
    private fun offeredModels(remote: ValidatedCatalog?, installedIds: Set<String>): List<RecognitionModel> {
        if (remote == null) return bundled.models
        val updates = remote.models.associateBy { it.id }
        val kept = bundled.models.mapNotNull { model ->
            val update = updates[model.id]
            when {
                model.id == BUNDLED_MODEL_ID -> model
                update != null -> if (sameSlot(model, update)) update else model
                // Its newest entry needs a newer app, or the user has it: keep the version this app knows.
                model.id in remote.skippedModelIds || model.id in installedIds -> model
                else -> null
            }
        }
        val bundledIds = bundled.models.map { it.id }.toSet()
        val bundledDirectories = bundled.models.map { it.directoryName }.toSet()
        return kept + remote.models.filter { it.id !in bundledIds && it.directoryName !in bundledDirectories }
    }

    private fun sameSlot(first: RecognitionModel, second: RecognitionModel) =
        first.runtimeId == second.runtimeId && first.variantId == second.variantId &&
            first.engine == second.engine && first.directoryName == second.directoryName

    private fun withInstalled(model: RecognitionModel, installed: RecognitionModel): RecognitionModel {
        fun RecognitionModel.files() = artifacts.map { Triple(it.name, it.sizeBytes, it.sha256) }
        return when {
            installed.version == model.version && installed.files() == model.files() -> model
            installed.version != model.version && sameSlot(model, installed) &&
                installed.artifacts.map { it.name } == model.artifacts.map { it.name } ->
                model.copy(supportedOlderVersions = listOf(installed))
            // The new entry cannot replace these files in place, so keep what works until it is deleted.
            else -> installed
        }
    }

    private fun cards(remote: ValidatedCatalog?, models: List<RecognitionModel>): List<RecognitionModelCard> {
        val members = models.groupBy { it.cardId }
        val updates = remote?.cards.orEmpty().associateBy { it.id }
        val described = bundled.cards.map { updates[it.id] ?: it } +
            updates.values.filter { card -> bundled.cards.none { it.id == card.id } }
        val listed = described.mapNotNull { card ->
            members[card.id]?.let { group ->
                card.copy(runtimeId = group.first().runtimeId, models = group,
                    performanceClasses = group.map { it.performanceClass }.toSet())
            }
        }
        val describedIds = described.map { it.id }.toSet()
        val undescribed = members.filterKeys { it !in describedIds }.map { (id, group) ->
            val first = group.first()
            RecognitionModelCard(id, first.runtimeId, first.displayName, first.description, first.transcription,
                first.recognitionLanguages, group.map { it.performanceClass }.toSet(), group, first.familyGroup)
        }
        return listed + undescribed + BuiltInRecognitionModels.cards.filter { it.id == WHISPER_CARD_ID }
    }

    companion object {
        private const val BODY_FILE = "remote-catalog.json"
        private const val SIGNATURE_FILE = "remote-catalog.json.sig"
        private const val META_FILE = "remote-meta.json"

        @Volatile private var instance: RecognitionCatalogRepository? = null

        /** Null in JVM tests and before the first [getInstance] call. */
        internal fun activeSnapshot(): CatalogSnapshot? = instance?.current?.value

        internal fun installedModelsChanged() {
            instance?.reloadInstalledModels()
        }

        fun getInstance(context: Context): RecognitionCatalogRepository = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also {
                instance = it
                it.reloadInstalledModels()
            }
        }

        private fun create(context: Context) = RecognitionCatalogRepository(
            bundledSource = { context.assets.open("model-catalog.json").bufferedReader().use { it.readText() } },
            cacheDirectory = File(context.filesDir, "catalog"),
            modelStore = RecognitionModelStore(context.filesDir),
            fetcher = HttpCatalogFetcher(BuildConfig.MODEL_CATALOG_URL),
            verifier = EcdsaCatalogVerifier(BuildConfig.MODEL_CATALOG_PUBLIC_KEY),
            localModelsProvider = { LocalGgufImportStore(context.filesDir).scanInstalled() },
            allowUnsignedOverride = false
        )
    }
}

/** Numbers only: a report must never carry catalog text, URLs or error messages (ADR 0003). */
internal fun catalogRefreshDiagnostics(
    result: CatalogRefreshResult,
    snapshot: CatalogSnapshot,
    durationMs: Long
): Pair<DiagnosticEvent, Map<DiagnosticMetric, Long>> = if (result is CatalogRefreshResult.Failed) {
    DiagnosticEvent.CATALOG_REFRESH_FAILED to mapOf(
        DiagnosticMetric.FAILURE_KIND to result.kind.ordinal.toLong(),
        DiagnosticMetric.DURATION_MS to durationMs)
} else {
    DiagnosticEvent.CATALOG_REFRESH_FINISHED to mapOf(
        DiagnosticMetric.CATALOG_VERSION to snapshot.catalogVersion.toLong(),
        DiagnosticMetric.MODEL_COUNT to snapshot.models.size.toLong(),
        DiagnosticMetric.SKIPPED_INCOMPATIBLE_COUNT to snapshot.skippedIncompatibleCount.toLong(),
        DiagnosticMetric.DURATION_MS to durationMs)
}
