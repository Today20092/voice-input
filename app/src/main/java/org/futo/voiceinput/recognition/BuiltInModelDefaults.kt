package org.futo.voiceinput.recognition

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.futo.voiceinput.cohere.CohereLanguage
import org.futo.voiceinput.nemotron.NEMOTRON_MULTILINGUAL_LANGUAGES

/**
 * Catalog data for the models declared in Kotlin. Those declarations are the fallback when the
 * bundled JSON cannot be read (and in JVM tests), so both must describe the same models.
 */
internal data class BuiltInModelDefaults(
    val engine: String,
    val minEngineVersion: String? = null,
    val cardId: String? = null,
    val familyGroup: String? = null,
    val runtimeConfig: JsonObject = JsonObject(emptyMap()),
    val languagePolicy: LanguagePolicy = LanguagePolicy.AutoOnly(emptyList()),
    val hasBuiltInCleanup: Boolean = false,
    val assumeEnglishForS1WhenUndetected: Boolean = false,
    val infoUrl: String? = null,
    val runtimeSummary: String? = null,
    val experimental: Boolean = false
)

private const val SHERPA_VERSION = "1.13.4"
private val ENGLISH = LanguagePolicy.Fixed("en")
private val EUROPEAN_LANGUAGES = LanguagePolicy.AutoOnly(listOf(
    "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it",
    "lv", "lt", "mt", "pl", "pt", "ro", "ru", "sk", "sl", "es", "sv", "uk"))

private fun transducerConfig(featureDim: Int, keepWarm: Boolean? = null, languageTagRegex: String? = null) =
    buildJsonObject {
        put("encoder", "encoder.int8.onnx")
        put("decoder", "decoder.int8.onnx")
        put("joiner", "joiner.int8.onnx")
        put("tokens", "tokens.txt")
        put("featureDim", featureDim)
        keepWarm?.let {
            put("modelType", "nemo_transducer")
            put("keepWarm", it)
        }
        languageTagRegex?.let { put("languageTagRegex", it) }
    }

internal fun builtInModelDefaults(runtimeId: String, variantId: String?): BuiltInModelDefaults = when (runtimeId) {
    "parakeet" -> BuiltInModelDefaults(
        engine = "sherpa_offline_transducer", minEngineVersion = SHERPA_VERSION,
        cardId = "parakeet", familyGroup = "Parakeet",
        runtimeConfig = transducerConfig(80, keepWarm = true), languagePolicy = EUROPEAN_LANGUAGES,
        assumeEnglishForS1WhenUndetected = true,
        infoUrl = "https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3")
    "parakeet_110m" -> BuiltInModelDefaults(
        engine = "sherpa_offline_transducer", minEngineVersion = SHERPA_VERSION,
        cardId = "parakeet-tdt-110m", familyGroup = "Parakeet",
        runtimeConfig = transducerConfig(80, keepWarm = false), languagePolicy = ENGLISH,
        infoUrl = "https://huggingface.co/nvidia/parakeet-tdt_ctc-110m")
    "orukeet" -> BuiltInModelDefaults(
        engine = "sherpa_offline_transducer", minEngineVersion = SHERPA_VERSION,
        cardId = "orukeet", familyGroup = "Orukeet",
        runtimeConfig = transducerConfig(128, keepWarm = false), languagePolicy = EUROPEAN_LANGUAGES,
        assumeEnglishForS1WhenUndetected = true,
        infoUrl = "https://huggingface.co/oruk/orukeet")
    "parakeet_unified" -> BuiltInModelDefaults(
        engine = "sherpa_online_transducer", minEngineVersion = SHERPA_VERSION,
        cardId = "parakeet-unified", familyGroup = "Parakeet",
        runtimeConfig = transducerConfig(128), languagePolicy = ENGLISH,
        infoUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-streaming-560ms")
    "nemotron" -> if (variantId == "multilingual") BuiltInModelDefaults(
        engine = "sherpa_online_transducer", minEngineVersion = SHERPA_VERSION,
        cardId = "nemotron-multilingual", familyGroup = "Nemotron",
        runtimeConfig = transducerConfig(80,
            languageTagRegex = "\\s*<([A-Za-z]{2,3}(?:-[A-Za-z]{2,4})?)>\\s*$"),
        languagePolicy = LanguagePolicy.SelectOrAuto(
            NEMOTRON_MULTILINGUAL_LANGUAGES.map { it.id } - AUTO_LANGUAGE, "en", reportsDetectedLanguage = true),
        assumeEnglishForS1WhenUndetected = true,
        infoUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11")
    else BuiltInModelDefaults(
        engine = "sherpa_online_transducer", minEngineVersion = SHERPA_VERSION,
        cardId = "nemotron", familyGroup = "Nemotron",
        runtimeConfig = transducerConfig(80), languagePolicy = ENGLISH,
        infoUrl = "https://huggingface.co/nvidia/nemotron-speech-streaming-en-0.6b")
    "cohere" -> BuiltInModelDefaults(
        engine = "sherpa_offline_cohere", minEngineVersion = SHERPA_VERSION,
        cardId = "cohere", familyGroup = "Cohere Transcribe",
        runtimeConfig = buildJsonObject {
            put("encoder", "encoder.int8.onnx")
            put("decoder", "decoder.int8.onnx")
            put("tokens", "tokens.txt")
            put("chunkSeconds", 35)
            put("usePunct", true)
            put("useItn", true)
        },
        languagePolicy = LanguagePolicy.SelectRequired(CohereLanguage.entries.map { it.id }, "en"),
        infoUrl = "https://huggingface.co/CohereLabs/cohere-transcribe-03-2026", experimental = true)
    "cohere_nano" -> BuiltInModelDefaults(
        engine = "transcribe_cpp", minEngineVersion = "0.6.0",
        cardId = "cohere-nano", familyGroup = "Cohere Transcribe 2.0 Nano",
        runtimeConfig = buildJsonObject {
            put("modelFile", "cohere-transcribe-2.0-nano-Q4_K_M.gguf")
            put("minSamples", 320)
            put("maxThreads", 4)
        },
        languagePolicy = LanguagePolicy.SelectOrAuto(CohereLanguage.entries.map { it.id }, "en"),
        infoUrl = "https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano",
        runtimeSummary = "transcribe.cpp 0.6.0, 4-bit GGUF, ARM64 CPU, four threads", experimental = true)
    "tinyasr" -> BuiltInModelDefaults(
        engine = "tinyasr", minEngineVersion = "0.1.0", cardId = "tinyasr", familyGroup = "TinyASR",
        runtimeConfig = buildJsonObject {
            put("modelFile", "$variantId.tzf.gz")
            put("vadFile", "silero_vad.onnx.gz")
        },
        languagePolicy = variantId.orEmpty().split('-').let {
            if (it.size == 1) LanguagePolicy.Fixed(it.first()) else LanguagePolicy.SelectRequired(it, it.first())
        },
        infoUrl = "https://github.com/dkaraush/tinyasr",
        runtimeSummary = "TinyASR 0.1.0, ARM64 CPU, two threads", experimental = true)
    "asr4all" -> BuiltInModelDefaults(
        engine = "asr4all", minEngineVersion = "1.2.0", cardId = "asr4all", familyGroup = "ASR4ALL",
        runtimeConfig = buildJsonObject {
            put("pteFile", "asr_encoder.pte")
            put("metadataFile", "metadata.json")
        },
        languagePolicy = if (variantId == "m-es") LanguagePolicy.Fixed("es") else ENGLISH,
        hasBuiltInCleanup = true,
        infoUrl = "https://huggingface.co/futo-org/asr4all-$variantId",
        runtimeSummary = "ExecuTorch 1.2.0, XNNPACK INT8, one CPU thread")
    "moonshine" -> BuiltInModelDefaults(
        engine = "moonshine", minEngineVersion = "0.0.68", cardId = "moonshine", familyGroup = "Moonshine",
        runtimeConfig = buildJsonObject { put("arch", "${variantId}_streaming") }, languagePolicy = ENGLISH,
        infoUrl = "https://github.com/moonshine-ai/moonshine")
    "parakeet_redux" -> BuiltInModelDefaults(
        engine = "parakeet_redux", minEngineVersion = "1.0.0", cardId = "parakeet-redux", familyGroup = "Parakeet",
        runtimeConfig = buildJsonObject { put("modelFile", "redux-packed.gguf") },
        languagePolicy = EUROPEAN_LANGUAGES,
        infoUrl = "https://huggingface.co/moondream/parakeet-redux")
    "phonon" -> BuiltInModelDefaults(
        engine = "phonon", minEngineVersion = "1.0.0", cardId = "phonon-2", familyGroup = "Phonon 2",
        runtimeConfig = buildJsonObject { put("modelFile", "weights.bin") }, languagePolicy = ENGLISH,
        infoUrl = "https://www.fermionresearch.com/models/phonon-2/",
        runtimeSummary = "phonon-2-c, ARM64 CPU, four threads; dot-product acceleration when supported",
        experimental = true)
    "whistle" -> BuiltInModelDefaults(
        engine = "whistle", minEngineVersion = "1.0.0", cardId = "whistle", familyGroup = "Whistle",
        runtimeConfig = buildJsonObject { put("modelFile", "whistle.cact") },
        languagePolicy = LanguagePolicy.AutoOnly(
            listOf("en", "de", "fr", "es", "it", "nl", "pl"), reportsDetectedLanguage = true),
        infoUrl = "https://huggingface.co/Cactus-Compute/whistle",
        runtimeSummary = "Cactus Needle, ARM64 CPU, two threads; model memory released after each recording",
        experimental = true)
    else -> BuiltInModelDefaults(engine = runtimeId)
}
