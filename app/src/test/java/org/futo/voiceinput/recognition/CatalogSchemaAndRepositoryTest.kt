package org.futo.voiceinput.recognition

import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.futo.voiceinput.asr4all.Asr4allModels
import org.futo.voiceinput.diagnostics.DiagnosticEvent
import org.futo.voiceinput.diagnostics.DiagnosticMetric
import org.futo.voiceinput.diagnostics.DiagnosticStore
import org.futo.voiceinput.harper.HarperEnglishGate
import org.futo.voiceinput.s1.S1MiniEnglishGate
import org.futo.voiceinput.settings.COHERE_LANGUAGE
import org.futo.voiceinput.settings.MOONSHINE_MODEL_VARIANT
import org.futo.voiceinput.settings.SELECTED_MODEL_ID
import org.futo.voiceinput.settings.SPEECH_BACKEND
import org.futo.voiceinput.settings.TINYASR_LANGUAGE
import org.futo.voiceinput.settings.modelLanguage
import org.futo.voiceinput.settings.savedModelSelection
import org.futo.voiceinput.settings.toSpeechBackendType
import org.futo.voiceinput.settings.writeModelLanguage
import org.futo.voiceinput.settings.writeModelSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class CatalogSchemaAndRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()

    private val asset = File("src/main/assets/model-catalog.json")
    private val validator = CatalogValidator()
    private val builtIn = BuiltInRecognitionModels.models
    private val signature = "signed".toByteArray()
    private val server = FakeFetcher()
    private val store by lazy { RecognitionModelStore(temporary.root) }

    // Schema

    @Test fun bundledJsonDescribesExactlyTheModelsDeclaredInKotlin() {
        val catalog = requireNotNull(validator.parse(asset.readText()))
        // The published catalog can move ahead between APK releases.
        val published = requireNotNull(validator.parse(File("../catalog/v1/models.json").readText()))
        assertTrue(published.catalogVersion >= catalog.catalogVersion)
        assertEquals(0, catalog.skippedIncompatibleCount)
        assertEquals(builtIn.map { it.id }, catalog.models.map { it.id })
        builtIn.zip(catalog.models).forEach { (declared, parsed) -> assertEquals(declared, parsed) }
        // Only informative, and the declared sets also list classes that no model has.
        fun List<RecognitionModelCard>.comparable() = map { it.copy(performanceClasses = emptySet()) }
        assertEquals(BuiltInRecognitionModels.cards.filter { it.id != WHISPER_CARD_ID }.comparable(),
            catalog.cards.comparable())
    }

    @Test fun badCatalogsAreRejectedAsAWhole() {
        val good = json(model())
        assertNotNull(validator.parse(catalog(good)))
        assertNull(validator.parse("not json"))
        assertNull(validator.parse("""{"schemaVersion":1,"catalogVersion":1}"""))
        assertNull(validator.parse(catalog(good, schema = 2)))
        assertNull(validator.parse(catalog(good, version = 0)))
        assertNull(validator.parse(catalog(good, version = 4), minimumCatalogVersion = 5))
        assertNotNull(validator.parse(catalog(good, version = 5), minimumCatalogVersion = 5))
    }

    @Test fun badModelsAreLeftOutAndTheOthersStay() {
        val good = json(model("good"))
        val candidate = json(model("bad"))
        fun artifact(vararg changes: Pair<String, JsonElement>) = "artifacts" to JsonArray(listOf(
            JsonObject(candidate.getValue("artifacts").jsonArray.single().jsonObject + changes)))
        val hash = sha("valid")
        val rejected = mapOf(
            "duplicate id" to candidate.with("id" to text("good")),
            "duplicate directory" to candidate.with("directoryName" to text("good")),
            "uppercase id" to candidate.with("id" to text("Bad")),
            "directory traversal" to candidate.with("directoryName" to text("..")),
            "hidden directory" to candidate.with("directoryName" to text(".bad")),
            "app directory" to candidate.with("directoryName" to text("datastore")),
            "file traversal" to candidate.with(artifact("name" to text("../model.gguf"))),
            "file backslash" to candidate.with(artifact("name" to text("a\\model.gguf"))),
            "plain http" to candidate.with(artifact("url" to text("http://huggingface.co/model.gguf"))),
            "other host" to candidate.with(artifact("url" to text("https://example.com/model.gguf"))),
            "lookalike host" to candidate.with(artifact("url" to text("https://huggingface.co.example.com/m"))),
            "user info" to candidate.with(artifact("url" to text("https://huggingface.co@example.com/m"))),
            "uppercase hash" to candidate.with(artifact("sha256" to text(hash.uppercase()))),
            "short hash" to candidate.with(artifact("sha256" to text(hash.dropLast(1)))),
            "empty file" to candidate.with(artifact("sizeBytes" to JsonPrimitive(0))),
            "no files" to candidate.with("artifacts" to JsonArray(emptyList())),
            "archive root alone" to candidate.with("archiveRoot" to text("root")),
            "archive alone" to candidate.with("archive" to candidate.getValue("artifacts").jsonArray.single()),
            "config names no artifact" to candidate.with(
                "runtimeConfig" to buildJsonObject { put("modelFile", "other.gguf") }),
            "unknown policy" to candidate.with("languagePolicy" to buildJsonObject { put("type", "guess") }),
            "whisper" to candidate.with("runtimeId" to text(WHISPER_MODEL_ID)),
            "missing name" to candidate.with("displayName" to null)
        )
        rejected.forEach { (reason, entry) ->
            assertEquals(reason, listOf("good"),
                requireNotNull(validator.parse(catalog(good, entry))).models.map { it.id })
        }
        val tolerated = candidate.with("addedLater" to text("ignored"), "archive" to JsonNull)
        assertEquals(listOf("good", "bad"),
            requireNotNull(validator.parse(catalog(good, tolerated))).models.map { it.id })
    }

    @Test fun modelsThatNeedANewerAppAreCountedButNotOffered() {
        val good = json(model("good"))
        listOf(
            good.with("id" to text("next"), "engine" to text("engine_from_the_future"), "runtimeConfig" to text("?")),
            good.with("id" to text("next"), "minEngineVersion" to text("0.6.1")),
            good.with("id" to text("next"), "requiredCapabilities" to JsonArray(listOf(text("telepathy"))))
        ).forEach { next ->
            val catalog = requireNotNull(validator.parse(catalog(good, next)))
            assertEquals(listOf("good"), catalog.models.map { it.id })
            assertEquals(1, catalog.skippedIncompatibleCount)
            assertEquals(setOf("next"), catalog.skippedModelIds)
        }
        val engines = EngineCapabilityRegistry(mapOf(
            "e" to EngineCapabilityRegistry.Engine("1.10.0", setOf("offline"))))
        assertTrue(engines.supports("e", "1.9.9", setOf("offline")))
        assertTrue(engines.supports("e", "1.10"))
        assertFalse(engines.supports("e", "1.10.1"))
        assertFalse(engines.supports("e", "latest"))
    }

    // Repository

    @Test fun unreadableBundledCatalogFallsBackToTheModelsDeclaredInKotlin() {
        val repository = RecognitionCatalogRepository({ error("missing asset") }, cache(), store)
        assertEquals(builtIn, repository.current.value.models)
        assertEquals(BuiltInRecognitionModels.cards.map { it.id }, repository.current.value.cards.map { it.id })
    }

    @Test fun refreshAddsModelsIsCachedAndCanBeReset() = runBlocking {
        val repository = repository()
        val result = repository.refresh(json(model())) as CatalogRefreshResult.Updated
        assertEquals(1, result.addedCount)
        assertEquals(CatalogSource.REMOTE, repository.current.value.source)
        assertEquals(model(), repository.modelById("new-model"))
        assertEquals(listOf("new-model"),
            repository.current.value.cards.single { it.id == "new-model" }.models.map { it.id })
        assertEquals(WHISPER_CARD_ID, repository.current.value.cards.last().id)

        server.response = CatalogFetchResult.NotModified
        assertTrue(repository.refresh() is CatalogRefreshResult.NotModified)
        repository.refresh(force = true)
        assertEquals(listOf(null, "etag", null), server.etags)

        val restarted = repository()
        assertNull(restarted.modelById("new-model"))
        restarted.ensureOverlayLoaded()
        assertEquals(CatalogSource.CACHED_REMOTE, restarted.current.value.source)
        assertNotNull(restarted.modelById("new-model"))

        restarted.clearRemoteCache()
        assertEquals(CatalogSource.BUNDLED, restarted.current.value.source)
        assertEquals(builtIn, restarted.current.value.models)
        assertTrue(cache().listFiles().orEmpty().isEmpty())
    }

    @Test fun untrustedOrOlderCatalogsNeverReplaceTheCurrentOne() = runBlocking {
        val repository = repository()
        val body = catalog(json(model())).toByteArray()
        suspend fun failure(response: CatalogFetchResult): CatalogRefreshFailureKind {
            server.response = response
            return (repository.refresh() as CatalogRefreshResult.Failed).kind
        }
        fun fetched(body: ByteArray, signature: ByteArray?) =
            CatalogFetchResult.Fetched(FetchedCatalogPayload(body, signature, null))

        assertEquals(CatalogRefreshFailureKind.SIGNATURE, failure(fetched(body, null)))
        assertEquals(CatalogRefreshFailureKind.SIGNATURE, failure(fetched(body, "forged".toByteArray())))
        assertEquals(CatalogRefreshFailureKind.ROLLBACK,
            failure(fetched(catalog(json(model()), version = BUNDLED_VERSION - 1).toByteArray(), signature)))
        assertEquals(CatalogRefreshFailureKind.SCHEMA, failure(fetched("not json".toByteArray(), signature)))
        // An unsupported schema is reported as such, even when the catalog is also older.
        for (version in listOf(BUNDLED_VERSION - 1, BUNDLED_VERSION + 1)) {
            assertEquals(CatalogRefreshFailureKind.SCHEMA,
                failure(fetched(catalog(json(model()), version = version, schema = 2).toByteArray(), signature)))
        }
        assertEquals(CatalogRefreshFailureKind.SIZE_LIMIT,
            failure(fetched(ByteArray(CatalogValidator.MAX_CATALOG_BYTES + 1), signature)))
        assertEquals(CatalogRefreshFailureKind.NETWORK,
            failure(CatalogFetchResult.Failed(CatalogRefreshFailureKind.NETWORK)))
        assertEquals(CatalogSource.BUNDLED, repository.current.value.source)
        assertEquals(builtIn, repository.current.value.models)

        repository.refresh(json(model()))
        File(cache(), "remote-catalog.json").appendText(" ")
        File(cache(), "remote-catalog.json.sig").writeText("forged")
        val restarted = repository().also { it.loadOverlay() }
        assertEquals(CatalogSource.BUNDLED, restarted.current.value.source)
    }

    @Test fun olderSignedCatalogNeverReplacesANewerDownloadedOne() = runBlocking {
        repository().refresh(json(model("newest")), version = BUNDLED_VERSION + 2)
        val restarted = repository()
        for (version in listOf(BUNDLED_VERSION, BUNDLED_VERSION + 1)) {
            assertEquals(CatalogRefreshResult.Failed(CatalogRefreshFailureKind.ROLLBACK),
                restarted.refresh(json(model("stale")), version = version))
            assertEquals(BUNDLED_VERSION + 2, restarted.current.value.catalogVersion)
            assertNotNull(restarted.modelById("newest"))
            assertNull(restarted.modelById("stale"))
        }
        val reread = repository().also { it.loadOverlay() }
        assertEquals(BUNDLED_VERSION + 2, reread.current.value.catalogVersion)
        assertNotNull(reread.modelById("newest"))
    }

    @Test fun includedModelCannotBeChangedOrRemovedByADownloadedCatalog() = runBlocking {
        val repository = repository()
        repository.refresh(json(Asr4allModels.bundled.copy(version = "changed")))
        assertEquals(Asr4allModels.bundled, repository.modelById(BUNDLED_MODEL_ID))
        repository.refresh(json(model()), version = BUNDLED_VERSION + 2)
        assertEquals(Asr4allModels.bundled, repository.modelById(BUNDLED_MODEL_ID))
        assertEquals(listOf(BUNDLED_MODEL_ID, "new-model"), repository.current.value.models.map { it.id })
    }

    @Test fun bundledEntryStaysWhenItsUpdateNeedsANewerApp() = runBlocking {
        val redux = BuiltInRecognitionModels.parakeetRedux
        val repository = repository()
        repository.refresh(json(model()), json(redux.copy(version = "next", minEngineVersion = "99.0.0")))
        assertEquals(redux, repository.modelById(redux.id))
        assertEquals(1, repository.current.value.skippedIncompatibleCount)
    }

    @Test fun installWritesAManifestThatDescribesTheModel() {
        val model = model()
        install(model, "valid")
        val directory = store.modelDirectory(model)
        assertEquals(model, store.readInstalledManifest(directory))
        assertEquals(listOf(model), store.scanInstalledManifests())

        // Models installed by an app version without manifests get one later.
        val manifest = File(directory, RecognitionModelStore.MANIFEST_NAME)
        assertTrue(manifest.delete())
        assertTrue(store.scanInstalledManifests().isEmpty())
        store.writeMissingManifest(model)
        assertEquals(model, store.readInstalledManifest(directory))
        manifest.writeText("broken")
        assertNull(store.readInstalledManifest(directory))
    }

    @Test fun newerCatalogVersionIsAnOptionalUpgradeAndTheInstalledOneKeepsWorking() = runBlocking {
        val old = model()
        val next = model(version = "2", content = "newer")
        val repository = repository()
        repository.refresh(json(old))
        install(old, "valid")
        val result = repository.refresh(json(next), version = BUNDLED_VERSION + 2) as CatalogRefreshResult.Updated
        assertEquals(1, result.updatedCount)

        val offered = requireNotNull(repository.modelById(old.id))
        assertEquals("2", offered.version)
        assertEquals(listOf(old), offered.supportedOlderVersions)
        val lifecycle = RecognitionModelLifecycle(store, repository.current.value.models)
        val readiness = requireNotNull(lifecycle.readiness(offered.selection()))
        assertTrue(readiness.isReady)
        assertEquals(old, readiness.installedModel)
        assertEquals(offered, readiness.optionalUpgrade)
    }

    @Test fun installedModelStaysUsableAndDeletableAfterTheCatalogDropsIt() = runBlocking {
        val retired = model()
        val repository = repository()
        repository.refresh(json(retired))
        install(retired, "valid")
        repository.refresh(json(model("other")), version = BUNDLED_VERSION + 2)

        assertEquals(retired, repository.modelById(retired.id))
        assertEquals(retired, repository.resolveSelection(retired.selection()))
        assertTrue(repository.current.value.cards.any { card -> card.models == listOf(retired) })
        val lifecycle = RecognitionModelLifecycle(store, repository.current.value.models)
        assertTrue(requireNotNull(lifecycle.readiness(retired.selection())).isReady)

        lifecycle.delete(retired, selectedModelId = null)
        repository.loadOverlay()
        assertNull(repository.modelById(retired.id))
    }

    // Saved selection and language

    @Test fun olderSettingsStillChooseTheModelUntilAnIdIsSaved() {
        assertEquals(BUNDLED_MODEL_ID, mutablePreferencesOf().savedModelSelection(builtIn).modelId)
        val preferences = mutablePreferencesOf(
            SPEECH_BACKEND.key to "moonshine", MOONSHINE_MODEL_VARIANT.key to "medium")
        assertEquals("moonshine-medium", preferences.savedModelSelection(builtIn).modelId)
        preferences[SELECTED_MODEL_ID.key] = "whistle"
        assertEquals("whistle", preferences.savedModelSelection(builtIn).modelId)
        preferences[SELECTED_MODEL_ID.key] = "no-longer-known"
        assertEquals("moonshine-medium", preferences.savedModelSelection(builtIn).modelId)
        preferences[SELECTED_MODEL_ID.key] = WHISPER_MODEL_ID
        assertEquals(WHISPER_MODEL_ID, preferences.savedModelSelection(builtIn).runtimeId)
        builtIn.forEach { model ->
            val saved = mutablePreferencesOf().apply { writeModelSelection(model.selection(), model) }
            assertEquals(model.selection(), saved.savedModelSelection(builtIn))
            // An older app version reads only these keys and must find the same model.
            saved.remove(SELECTED_MODEL_ID.key)
            assertEquals(model.id, saved.savedModelSelection(builtIn).modelId)
        }
    }

    @Test fun newCatalogModelsAreSavedByIdWithoutTouchingOlderSettings() {
        val added = model()
        val preferences = mutablePreferencesOf(SPEECH_BACKEND.key to "whistle")
        preferences.writeModelSelection(added.selection(), added)
        assertEquals("new-model", preferences.savedModelSelection(builtIn + added).modelId)
        assertEquals("whistle", preferences[SPEECH_BACKEND.key])
        assertEquals("whistle", preferences.savedModelSelection(builtIn).modelId)
    }

    @Test fun languagesAreKeptPerModelAndMirroredToOlderSettings() {
        val cohere = BuiltInRecognitionModels.cohereTranscribe
        val preferences = mutablePreferencesOf(COHERE_LANGUAGE.key to "ar")
        assertEquals("ar", preferences.modelLanguage(cohere))
        preferences.writeModelLanguage(cohere, "fr")
        assertEquals("fr", preferences.modelLanguage(cohere))
        assertEquals("fr", preferences[COHERE_LANGUAGE.key])
        preferences.writeModelLanguage(cohere, "auto") // Not offered by this model.
        assertEquals("en", preferences.modelLanguage(cohere))

        val german = builtIn.single { it.id == "tinyasr-fr-de" }
        val russian = builtIn.single { it.id == "tinyasr-en-ru-uk" }
        preferences.writeModelLanguage(german, "de")
        preferences.writeModelLanguage(russian, "ru")
        assertEquals("de", preferences.modelLanguage(german))
        assertEquals("ru", preferences[TINYASR_LANGUAGE.key])
        preferences.writeModelSelection(german.selection(), german)
        assertEquals("de", preferences[TINYASR_LANGUAGE.key])
    }

    // Cleanup gates

    @Test fun languagePoliciesGiveEveryBuiltInModelItsFormerCleanupDecision() {
        for (model in builtIn) {
            val policy = model.languagePolicy
            for (selected in policy.selectableCodes().ifEmpty { listOf(policy.defaultLanguage()) }) {
                for (detected in listOf(null, "en", "es")) {
                    // These backends report the language that was chosen for them.
                    val reported = detected ?: when (model.runtimeId) {
                        "cohere", "cohere_nano", "tinyasr" -> selected.takeUnless { it == AUTO_LANGUAGE }
                        "asr4all" -> Asr4allModels.fixedLanguage(model.variantId)
                        else -> null
                    }
                    val backend = model.runtimeId.toSpeechBackendType()
                    val case = "${model.id} selected=$selected detected=$detected"
                    assertEquals(case,
                        S1MiniEnglishGate.isEstablishedEnglish(
                            backend, reported, null, model.variantId.orEmpty(), selected, emptySet()),
                        S1MiniEnglishGate.isEstablishedEnglish(model, detected, null, selected))
                    for (declared in listOf(false, true)) assertEquals("$case declared=$declared",
                        HarperEnglishGate.isEstablishedEnglish(
                            backend, reported, null, model.variantId.orEmpty(), selected, emptySet(), declared),
                        HarperEnglishGate.isEstablishedEnglish(model, detected, null, selected, declared))
                }
            }
        }
        assertEquals(Asr4allModels.models, builtIn.filter { it.hasBuiltInCleanup })
    }

    // Diagnostics

    @Test fun diagnosticsRecordOnlyKnownModelIdsAndCatalogNumbers() = runBlocking {
        val diagnostics = DiagnosticStore(temporary.newFolder(), isKnownModel = { it != "my-private-import" })
        listOf("new-model", "my-private-import", "Private Name", "a/b").forEach {
            diagnostics.record(DiagnosticEvent.MODEL_LOAD_STARTED, model = it)
        }
        assertEquals(listOf("new-model", null, null, null), diagnostics.snapshot().records.map { it.model })

        val repository = repository()
        val updated = repository.refresh(json(model()))
        val snapshot = repository.current.value
        assertEquals(DiagnosticEvent.CATALOG_REFRESH_FINISHED to mapOf(
            DiagnosticMetric.CATALOG_VERSION to snapshot.catalogVersion.toLong(),
            DiagnosticMetric.MODEL_COUNT to 2L,
            DiagnosticMetric.SKIPPED_INCOMPATIBLE_COUNT to 0L,
            DiagnosticMetric.DURATION_MS to 12L), catalogRefreshDiagnostics(updated, snapshot, 12))
        assertEquals(DiagnosticEvent.CATALOG_REFRESH_FAILED to mapOf(
            DiagnosticMetric.FAILURE_KIND to CatalogRefreshFailureKind.SIGNATURE.ordinal.toLong(),
            DiagnosticMetric.DURATION_MS to 12L), catalogRefreshDiagnostics(
            CatalogRefreshResult.Failed(CatalogRefreshFailureKind.SIGNATURE), snapshot, 12))
    }

    // Fixtures

    private class FakeFetcher : CatalogFetcher {
        var response: CatalogFetchResult = CatalogFetchResult.NotModified
        val etags = mutableListOf<String?>()
        override suspend fun fetch(etag: String?): CatalogFetchResult {
            etags += etag
            return response
        }
    }

    private fun cache() = File(temporary.root, "catalog")

    private fun repository() = RecognitionCatalogRepository(
        bundledSource = { asset.readText() }, cacheDirectory = cache(), modelStore = store, fetcher = server,
        verifier = object : CatalogSignatureVerifier {
            override fun verify(body: ByteArray, signature: ByteArray?) =
                signature != null && signature.contentEquals(this@CatalogSchemaAndRepositoryTest.signature)
        })

    private suspend fun RecognitionCatalogRepository.refresh(
        vararg models: JsonObject, version: Int = BUNDLED_VERSION + 1
    ): CatalogRefreshResult {
        server.response = CatalogFetchResult.Fetched(
            FetchedCatalogPayload(catalog(*models, version = version).toByteArray(), signature, "etag"))
        return refresh(force = false)
    }

    private fun install(model: RecognitionModel, content: String) {
        File(store.modelDirectory(model).apply { mkdirs() }, "model.gguf").writeText(content)
        assertTrue(store.completeInstall(model))
    }

    private fun model(id: String = "new-model", version: String = "1", content: String = "valid") = RecognitionModel(
        id = id, version = version, runtimeId = "transcribe_cpp", variantId = null, directoryName = id,
        source = "Test", displayName = "New model", description = "Test model",
        transcription = TranscriptionBehavior.FINAL_ONLY, recognitionLanguages = "English",
        performanceClass = PerformanceClass.LIGHT,
        artifacts = listOf(RecognitionModelArtifact("model.gguf",
            "https://huggingface.co/test/model/resolve/$version/model.gguf", content.length.toLong(), sha(content))),
        minEngineVersion = "0.6.0",
        runtimeConfig = buildJsonObject { put("modelFile", "model.gguf") },
        languagePolicy = LanguagePolicy.Fixed("en"))

    private fun json(model: RecognitionModel): JsonObject =
        catalogJson.encodeToJsonElement(CatalogModelDto.serializer(), model.toDto()).jsonObject

    private fun catalog(vararg models: JsonObject, version: Int = 1, schema: Int = 1): String = buildJsonObject {
        put("schemaVersion", schema)
        put("catalogVersion", version)
        put("models", JsonArray(models.toList()))
    }.toString()

    /** Null removes the field. */
    private fun JsonObject.with(vararg changes: Pair<String, JsonElement?>): JsonObject {
        val fields = toMutableMap()
        changes.forEach { (name, value) -> if (value == null) fields.remove(name) else fields[name] = value }
        return JsonObject(fields)
    }

    private fun text(value: String) = JsonPrimitive(value)

    private fun sha(content: String) = MessageDigest.getInstance("SHA-256").digest(content.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val BUNDLED_VERSION = 2026122901
    }
}
