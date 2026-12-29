package org.futo.voiceinput.recognition

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.futo.voiceinput.s1.S1MiniModel

const val AUTO_LANGUAGE = "auto"

/** Which languages a model recognizes, and how one is chosen for a recording. */
sealed interface LanguagePolicy {
    data class Fixed(val code: String) : LanguagePolicy
    data class AutoOnly(
        val codes: List<String>,
        val reportsDetectedLanguage: Boolean = false
    ) : LanguagePolicy
    data class SelectRequired(val codes: List<String>, val defaultCode: String) : LanguagePolicy
    data class SelectOrAuto(
        val codes: List<String>,
        val defaultCode: String,
        val reportsDetectedLanguage: Boolean = false
    ) : LanguagePolicy

    /** Every language the model recognizes, without [AUTO_LANGUAGE]. */
    fun supportedCodes(): List<String> = when (this) {
        is Fixed -> listOf(code)
        is AutoOnly -> codes
        is SelectRequired -> codes
        is SelectOrAuto -> codes
    }

    /** The choices to offer the user, in order. Empty when there is nothing to choose. */
    fun selectableCodes(): List<String> = when (this) {
        is Fixed, is AutoOnly -> emptyList()
        is SelectRequired -> codes
        is SelectOrAuto -> listOf(AUTO_LANGUAGE) + codes
    }

    fun allowsAutoDetect(): Boolean = this is AutoOnly || this is SelectOrAuto

    fun defaultLanguage(): String = when (this) {
        is Fixed -> code
        is AutoOnly -> AUTO_LANGUAGE
        is SelectRequired -> defaultCode
        is SelectOrAuto -> defaultCode
    }

    /** [saved] when this model still offers it, else the default. */
    fun normalizeLanguage(saved: String?): String =
        saved?.takeIf { it in selectableCodes() } ?: defaultLanguage()
}

@Serializable
internal data class CatalogDocument(
    val schemaVersion: Int,
    val catalogVersion: Int,
    val publishedAt: String? = null,
    // Entries stay raw here so that one bad entry cannot reject the whole catalog.
    val cards: List<JsonElement> = emptyList(),
    val models: List<JsonElement>
)

@Serializable
internal data class CatalogCardDto(
    val id: String,
    val familyGroup: String,
    val displayName: String,
    val description: String,
    val transcription: String,
    val recognitionLanguages: String
)

@Serializable
internal data class CatalogArtifactDto(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String
)

@Serializable
internal data class CatalogLanguagePolicyDto(
    val type: String,
    val code: String? = null,
    val codes: List<String>? = null,
    val defaultCode: String? = null,
    val reportsDetectedLanguage: Boolean = false
)

/** One catalog entry. The same shape is stored next to an installed model as its manifest. */
@Serializable
internal data class CatalogModelDto(
    val id: String,
    val cardId: String,
    val familyGroup: String,
    val engine: String,
    val minEngineVersion: String? = null,
    val requiredCapabilities: List<String> = emptyList(),
    val runtimeId: String,
    val variantId: String? = null,
    val version: String,
    val directoryName: String,
    val displayName: String,
    val description: String,
    val source: String,
    val licenseAttribution: String,
    val infoUrl: String? = null,
    val runtimeSummary: String? = null,
    val experimental: Boolean = false,
    val transcription: String,
    val recognitionLanguages: String,
    val performanceClass: String,
    val languagePolicy: CatalogLanguagePolicyDto,
    val hasBuiltInCleanup: Boolean = false,
    val assumeEnglishForS1WhenUndetected: Boolean = false,
    val runtimeConfig: JsonObject,
    val artifacts: List<CatalogArtifactDto>,
    val archive: CatalogArtifactDto? = null,
    val archiveRoot: String? = null,
    val completionMarker: String = ".download_complete",
    val localImported: Boolean = false
)

internal val catalogJson = Json { ignoreUnknownKeys = true }

private fun String.toTranscription(): TranscriptionBehavior =
    TranscriptionBehavior.entries.first { it.name.lowercase() == this }

private fun String.toPerformanceClass(): PerformanceClass =
    PerformanceClass.entries.first { it.name.lowercase() == this }

private fun CatalogLanguagePolicyDto.toPolicy(): LanguagePolicy {
    val languages = codes.orEmpty()
    return when (type) {
        "fixed" -> LanguagePolicy.Fixed(requireNotNull(code))
        "auto_only" -> LanguagePolicy.AutoOnly(languages, reportsDetectedLanguage)
        "select_required" -> LanguagePolicy.SelectRequired(languages, defaultCode ?: languages.first())
        "select_or_auto" -> LanguagePolicy.SelectOrAuto(
            languages, defaultCode ?: AUTO_LANGUAGE, reportsDetectedLanguage)
        else -> throw IllegalArgumentException("Unknown language policy")
    }
}

private fun LanguagePolicy.toDto() = when (this) {
    is LanguagePolicy.Fixed -> CatalogLanguagePolicyDto("fixed", code = code)
    is LanguagePolicy.AutoOnly -> CatalogLanguagePolicyDto(
        "auto_only", codes = codes, reportsDetectedLanguage = reportsDetectedLanguage)
    is LanguagePolicy.SelectRequired -> CatalogLanguagePolicyDto(
        "select_required", codes = codes, defaultCode = defaultCode)
    is LanguagePolicy.SelectOrAuto -> CatalogLanguagePolicyDto(
        "select_or_auto", codes = codes, defaultCode = defaultCode,
        reportsDetectedLanguage = reportsDetectedLanguage)
}

private fun CatalogArtifactDto.toArtifact() = RecognitionModelArtifact(name, url, sizeBytes, sha256)

private fun RecognitionModelArtifact.toDto() = CatalogArtifactDto(name, url, sizeBytes, sha256)

/** Throws when a value is unknown or breaks a [RecognitionModel] invariant. */
internal fun CatalogModelDto.toModel(): RecognitionModel = RecognitionModel(
    id = id,
    version = version,
    runtimeId = runtimeId,
    variantId = variantId,
    directoryName = directoryName,
    source = source,
    licenseAttribution = licenseAttribution,
    displayName = displayName,
    description = description,
    transcription = transcription.toTranscription(),
    recognitionLanguages = recognitionLanguages,
    performanceClass = performanceClass.toPerformanceClass(),
    artifacts = artifacts.map { it.toArtifact() },
    archive = archive?.toArtifact(),
    archiveRoot = archiveRoot,
    completionMarker = completionMarker,
    cardId = cardId,
    familyGroup = familyGroup,
    engine = engine,
    minEngineVersion = minEngineVersion,
    requiredCapabilities = requiredCapabilities.toSet(),
    runtimeConfig = runtimeConfig,
    languagePolicy = languagePolicy.toPolicy(),
    hasBuiltInCleanup = hasBuiltInCleanup,
    assumeEnglishForS1WhenUndetected = assumeEnglishForS1WhenUndetected,
    infoUrl = infoUrl,
    runtimeSummary = runtimeSummary,
    experimental = experimental,
    localImported = localImported
)

internal fun RecognitionModel.toDto() = CatalogModelDto(
    id = id,
    cardId = cardId,
    familyGroup = familyGroup,
    engine = engine,
    minEngineVersion = minEngineVersion,
    requiredCapabilities = requiredCapabilities.toList(),
    runtimeId = runtimeId,
    variantId = variantId,
    version = version,
    directoryName = directoryName,
    displayName = displayName,
    description = description,
    source = source,
    licenseAttribution = licenseAttribution,
    infoUrl = infoUrl,
    runtimeSummary = runtimeSummary,
    experimental = experimental,
    transcription = transcription.name.lowercase(),
    recognitionLanguages = recognitionLanguages,
    performanceClass = performanceClass.name.lowercase(),
    languagePolicy = languagePolicy.toDto(),
    hasBuiltInCleanup = hasBuiltInCleanup,
    assumeEnglishForS1WhenUndetected = assumeEnglishForS1WhenUndetected,
    runtimeConfig = runtimeConfig,
    artifacts = artifacts.map { it.toDto() },
    archive = archive?.toDto(),
    archiveRoot = archiveRoot,
    completionMarker = completionMarker,
    localImported = localImported
)

/** The usable part of a catalog. [skippedModelIds] lists entries that need a newer app. */
internal data class ValidatedCatalog(
    val catalogVersion: Int,
    val publishedAt: String?,
    val cards: List<RecognitionModelCard>,
    val models: List<RecognitionModel>,
    val skippedIncompatibleCount: Int,
    val skippedModelIds: Set<String>
)

internal class CatalogValidator(
    private val engineRegistry: EngineCapabilityRegistry = EngineCapabilityRegistry.shipped
) {
    /** Null rejects the whole catalog. Bad or incompatible models are left out of the result. */
    fun parse(text: String, minimumCatalogVersion: Int = 1): ValidatedCatalog? {
        val document = runCatching {
            catalogJson.decodeFromString(CatalogDocument.serializer(), text)
        }.getOrNull() ?: return null
        if (document.schemaVersion != 1 || document.catalogVersion <= 0 ||
            document.catalogVersion < minimumCatalogVersion) return null

        val skipped = mutableSetOf<String>()
        var skippedCount = 0
        val models = mutableListOf<RecognitionModel>()
        val ids = mutableSetOf<String>()
        val directories = mutableSetOf<String>()
        for (entry in document.models) {
            val raw = entry as? JsonObject ?: continue
            // Checked before decoding, because a newer engine may also use fields this app cannot read.
            if (!isCompatible(raw)) {
                skippedCount++
                raw.string("id")?.let(skipped::add)
                continue
            }
            val model = runCatching {
                catalogJson.decodeFromJsonElement(CatalogModelDto.serializer(), raw)
                    .copy(localImported = false).toModel()
            }.getOrNull()?.takeIf(::isValidModel) ?: continue

            if (model.id in ids || model.directoryName in directories) continue
            ids += model.id
            directories += model.directoryName
            models += model
        }
        return ValidatedCatalog(document.catalogVersion, document.publishedAt,
            catalogCards(document.cards.mapNotNull(::decodeCard).distinctBy { it.id }, models),
            models, skippedCount, skipped)
    }

    fun isCompatible(model: RecognitionModel): Boolean =
        engineRegistry.supports(model.engine, model.minEngineVersion, model.requiredCapabilities)

    private fun isCompatible(raw: JsonObject): Boolean {
        val engine = raw.string("engine") ?: return true // Malformed, not newer; decoding rejects it.
        val capabilities = (raw["requiredCapabilities"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
        return engineRegistry.supports(engine, raw.string("minEngineVersion"), capabilities)
    }

    private fun isValidModel(model: RecognitionModel): Boolean =
        ID.matches(model.id) && ID.matches(model.cardId) && model.cardId != WHISPER_CARD_ID &&
            model.runtimeId != WHISPER_MODEL_ID && model.id != WHISPER_MODEL_ID &&
            listOf(model.runtimeId, model.familyGroup, model.displayName, model.description,
                model.source, model.licenseAttribution, model.recognitionLanguages).all { it.isNotBlank() } &&
            isSafeName(model.directoryName) && model.directoryName !in RESERVED_DIRECTORIES &&
            model.artifacts.all(::isValidArtifact) &&
            model.archive?.let(::isValidArtifact) != false &&
            model.archiveRoot?.let { isSafeName(it) } != false &&
            isValidMarker(model) &&
            model.infoUrl?.startsWith("https://") != false &&
            isValidLanguagePolicy(model.languagePolicy) &&
            hasValidRuntimeConfig(model)

    private fun isValidArtifact(artifact: RecognitionModelArtifact): Boolean =
        isSafeName(artifact.name) &&
            artifact.url.removePrefix("https://").substringBefore('/') in ARTIFACT_HOSTS &&
            artifact.url.none { it.isWhitespace() || it == '\\' }

    private fun isValidMarker(model: RecognitionModel): Boolean =
        SAFE_MARKER.matches(model.completionMarker) &&
            model.completionMarker != RecognitionModelStore.MANIFEST_NAME &&
            model.artifacts.none { it.name == model.completionMarker }

    private fun isValidLanguagePolicy(policy: LanguagePolicy): Boolean {
        val codes = policy.supportedCodes()
        if (codes.isEmpty() || codes.distinct().size != codes.size || !codes.all(LANGUAGE::matches)) return false
        return policy !is LanguagePolicy.SelectRequired && policy !is LanguagePolicy.SelectOrAuto ||
            policy.defaultLanguage() in policy.selectableCodes()
    }

    /** Checks what the engine's adapter reads from the config before anything is downloaded or loaded. */
    fun hasValidRuntimeConfig(model: RecognitionModel): Boolean {
        val config = model.runtimeConfig
        val files = model.artifacts.map { it.name }.toSet()
        fun file(key: String) = config.string(key) in files
        fun optionalFile(key: String) = config[key].isAbsent() || file(key)
        fun optionalInt(key: String, range: IntRange) =
            config[key].isAbsent() || config.int(key)?.let { it in range } == true
        fun optionalFlag(key: String) =
            config[key].isAbsent() || (config[key] as? JsonPrimitive)?.booleanOrNull != null
        fun transducer() = listOf("encoder", "decoder", "joiner", "tokens").all(::file) &&
            config.int("featureDim").let { it == 80 || it == 128 }

        return when (model.engine) {
            "transcribe_cpp" -> file("modelFile") && optionalInt("minSamples", 0..Int.MAX_VALUE) &&
                optionalInt("chunkSeconds", 1..86_400) && optionalInt("maxThreads", 1..16)
            "tinyasr" -> file("modelFile") && file("vadFile")
            "sherpa_offline_transducer" -> transducer() && optionalFlag("keepWarm") &&
                (config["modelType"].isAbsent() || config.string("modelType") == "nemo_transducer")
            "sherpa_online_transducer" -> transducer() &&
                (config["languageTagRegex"].isAbsent() || config.string("languageTagRegex")?.let { pattern ->
                    pattern.length <= 200 && runCatching { Regex(pattern) }.isSuccess
                } == true)
            "sherpa_offline_cohere" -> listOf("encoder", "decoder", "tokens").all(::file) &&
                config.int("chunkSeconds")?.let { it in 1..86_400 } == true &&
                optionalFlag("usePunct") && optionalFlag("useItn")
            "asr4all" -> file("pteFile") && file("metadataFile") && hasValidGeometry(model)
            "moonshine" -> config.string("arch") in MOONSHINE_ARCHITECTURES
            "parakeet_redux", "phonon", "whistle" -> optionalFile("modelFile")
            else -> false
        }
    }

    private fun hasValidGeometry(model: RecognitionModel): Boolean {
        val value = model.runtimeConfig["geometry"]
        if (value.isAbsent()) return true
        val geometry = value as? JsonObject ?: return false
        val pte = model.artifacts.firstOrNull { it.name == model.runtimeConfig.string("pteFile") }
        return geometry["methods"] is JsonObject && geometry.string("sha256") == pte?.sha256
    }

    private fun decodeCard(entry: JsonElement): CatalogCardDto? = runCatching {
        catalogJson.decodeFromJsonElement(CatalogCardDto.serializer(), entry).also { it.transcription.toTranscription() }
    }.getOrNull()?.takeIf { card ->
        ID.matches(card.id) && card.id != WHISPER_CARD_ID &&
            listOf(card.familyGroup, card.displayName, card.description, card.recognitionLanguages)
                .all { it.isNotBlank() }
    }

    private fun catalogCards(cards: List<CatalogCardDto>, models: List<RecognitionModel>): List<RecognitionModelCard> {
        val byCard = models.groupBy { it.cardId }
        return cards.mapNotNull { card ->
            byCard[card.id]?.let { members ->
                RecognitionModelCard(
                    id = card.id,
                    runtimeId = members.first().runtimeId,
                    displayName = card.displayName,
                    description = card.description,
                    transcription = card.transcription.toTranscription(),
                    recognitionLanguages = card.recognitionLanguages,
                    performanceClasses = members.map { it.performanceClass }.toSet(),
                    models = members,
                    familyGroup = card.familyGroup
                )
            }
        }
    }

    companion object {
        const val MAX_CATALOG_BYTES = 512 * 1024
        val ID = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
        val ARTIFACT_HOSTS = setOf(
            "huggingface.co",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "download.moonshine.ai"
        )
        private val LANGUAGE = Regex("^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$")
        private val SAFE_MARKER = Regex("^\\.?[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
        private val MOONSHINE_ARCHITECTURES = setOf("tiny_streaming", "small_streaming", "medium_streaming")

        // Everything else this app keeps in filesDir. Installing or deleting a model must never touch these.
        private val RESERVED_DIRECTORIES = setOf(
            "app-diagnostics", "catalog", "datastore", "model-benchmarks", S1MiniModel.DIRECTORY,
            "s1-diagnostics", "s1-transcript-captures")

        // A leading dot is refused because staging, backup, marker and manifest names use it.
        private fun isSafeName(name: String): Boolean =
            name.isNotBlank() && name.length <= 128 && !name.startsWith(".") &&
                name.none { it == '/' || it == '\\' || it.isISOControl() }
    }
}

private fun JsonElement?.isAbsent(): Boolean = this == null || this is kotlinx.serialization.json.JsonNull

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
