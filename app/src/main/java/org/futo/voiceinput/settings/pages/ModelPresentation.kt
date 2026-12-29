package org.futo.voiceinput.settings.pages

import org.futo.voiceinput.ModelData
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.ENGLISH_MODELS
import org.futo.voiceinput.MULTILINGUAL_MODELS
import org.futo.voiceinput.recognition.RecognitionModelCard
import org.futo.voiceinput.recognition.RecognitionModelCatalog
import org.futo.voiceinput.recognition.TranscriptionBehavior
import org.futo.voiceinput.recognition.isIncludedInApp
import java.util.Locale

data class ModelPresentation(
    val title: String,
    val summary: String,
    val description: String,
    val fields: List<Pair<String, String>>,
    val informationLinks: List<ModelInformationLink>
) {
    val compactSummary: String get() {
        val values = fields.toMap()
        val size = values.getValue("Download size")
        val download = if (size == "Included in app") size else "$size download"
        return "${values.getValue("Languages")} • $download\n" +
            values.getValue("Status")
    }
    val details: String get() = description + "\n\n" +
        fields.joinToString("\n") { (label, value) -> "$label: $value" }
}

data class ModelInformationLink(val label: String, val url: String)

fun modelFamiliesForDisplay(
    cards: List<RecognitionModelCard> = RecognitionModelCatalog.cards
): Map<String, List<RecognitionModelCard>> = modelCardsForDisplay(cards).groupBy { it.familyGroup }

fun modelCardsForDisplay(
    cards: List<RecognitionModelCard> = RecognitionModelCatalog.cards
): List<RecognitionModelCard> = cards
    .sortedWith(compareBy<RecognitionModelCard> { it.transcription.ordinal }.thenBy { card ->
        if (card.models.isEmpty()) {
            (ENGLISH_MODELS + MULTILINGUAL_MODELS).minOf {
                if (it.ggml.is_builtin_asset) 0L else it.sizeBytes
            }
        } else card.models.minOf { it.transferBytes }
    })
    .map { card ->
        // These profiles share weights; tiny archive-size differences are not useful ordering.
        if (card.id == "nemotron") card
        else card.copy(models = card.models.sortedBy { model -> model.transferBytes })
    }

/** The code of an imported model that does not say which languages it knows. */
internal const val UNKNOWN_LANGUAGE = "und"

/** Every model that recognizes [code], and imported models whose languages are not known. */
fun modelsForLanguage(cards: List<RecognitionModelCard>, code: String): List<RecognitionModel> =
    modelCardsForDisplay(cards).flatMap { it.models }.filter { model ->
        val codes = model.languagePolicy.supportedCodes()
        code in codes || codes.isEmpty() || UNKNOWN_LANGUAGE in codes
    }

/** The name with its family in front, because some names only make sense inside it ("Balanced"). */
val RecognitionModel.fullName: String
    get() = if (displayName.startsWith(familyGroup)) displayName else "$familyGroup • $displayName"

/** The line under a model's name: when text appears, and what it costs in space. */
fun modelFacts(model: RecognitionModel, installed: Boolean): String {
    val timing = if (model.transcription == TranscriptionBehavior.FINAL_ONLY) "Text when you stop" else "Text as you talk"
    val place = when {
        model.isIncludedInApp -> "Included"
        installed -> "On this phone"
        model.localImported -> missingModelStatus(true)
        else -> model.transferBytes.megabytes()
    }
    return "$timing · $place"
}

fun whisperFacts(model: ModelData, languages: String, installed: Boolean): String =
    "$languages · " + if (installed) "On this phone" else model.sizeBytes.megabytes()

private fun modelInformationLinks(model: RecognitionModel): List<ModelInformationLink> {
    val artifactUrl = (model.archive ?: model.artifacts.first()).url
    val packagePage = when {
        artifactUrl.startsWith("https://huggingface.co/") && artifactUrl.contains("/resolve/") ->
            artifactUrl.substringBefore("/resolve/") + "/tree/" +
                artifactUrl.substringAfter("/resolve/").substringBefore('/')
        artifactUrl.startsWith("https://github.com/") && artifactUrl.contains("/releases/download/") ->
            artifactUrl.substringBefore("/releases/download/") + "/releases/tag/" +
                artifactUrl.substringAfter("/releases/download/").substringBefore('/')
        else -> null
    }
    return listOfNotNull(
        model.infoUrl?.let { ModelInformationLink("Model info", it) },
        packagePage?.let { ModelInformationLink("App model package", it) }
    )
}

fun recognitionLanguageGuidance(model: RecognitionModel): String = when (model.languagePolicy) {
    is LanguagePolicy.SelectRequired ->
        "${model.recognitionLanguages}. Choose the language before dictating. " +
            "Automatic language detection is not available, and mixed-language speech may be inaccurate."
    is LanguagePolicy.SelectOrAuto ->
        "${model.recognitionLanguages}. Choose a recognition language or Auto-detect."
    is LanguagePolicy.AutoOnly ->
        "${model.recognitionLanguages}. The model recognizes the spoken language automatically; " +
            "no manual language selector is available."
    is LanguagePolicy.Fixed -> "${model.recognitionLanguages} only. " +
        "Language selection and automatic language detection are not available."
}

fun presentRecognitionModel(
    model: RecognitionModel,
    installed: Boolean,
    selected: Boolean
): ModelPresentation {
    val installedBytes = model.artifacts.sumOf { it.sizeBytes }
    val downloadSize = if (model.isIncludedInApp) "Included in app" else model.transferBytes.megabytes()
    val status = modelStatus(installed, selected, model.localImported)
    return ModelPresentation(
        title = model.displayName,
        summary = "${model.transcription.label} • ${model.recognitionLanguages}\n" +
            "Download $downloadSize • Installed ${installedBytes.megabytes()} • $status",
        description = model.description,
        fields = modelDetailFields(
            model.transcription.label, model.recognitionLanguages,
            downloadSize, installedBytes.megabytes(), status,
            model.performanceClass.label, model.source, model.licenseAttribution,
            model.version, "${model.artifacts.size} model " +
                if (model.artifacts.size == 1) "artifact" else "artifacts",
            recognitionLanguageGuidance(model)
        ) + listOfNotNull(
            model.runtimeSummary?.let { "Runtime" to it },
            ("Streaming profile" to "stream_c16r4, the publisher's default").takeIf { model.engine == "asr4all" },
            ("Text cleanup" to "Built-in punctuation, capitalization, and error correction. S1-mini is skipped.")
                .takeIf { model.hasBuiltInCleanup },
            ("Release status" to "Experimental; Android speed, memory use and accuracy have not been verified")
                .takeIf { model.experimental }
        ),
        informationLinks = modelInformationLinks(model)
    )
}

fun presentWhisperModel(
    model: ModelData,
    languages: String,
    installed: Boolean,
    selected: Boolean
): ModelPresentation {
    val sizeBytes = model.sizeBytes
    return ModelPresentation(
        title = model.name,
        summary = "Final-only transcription • $languages\n" +
            "Download ${if (model.ggml.is_builtin_asset) "Included (${sizeBytes.megabytes()})" else sizeBytes.megabytes()} • " +
            "Installed ${sizeBytes.megabytes()} • ${modelStatus(installed, selected)}",
        description = when (model.ggml.ggml_file) {
            "tiny_en_acft_q8_0.bin" ->
                "Turns English speech into text after you stop recording. The smallest legacy English option " +
                    "is an optional download and needs less memory and processing than the larger English options."
            "base_en_acft_q8_0.bin" ->
                "Turns English speech into text after you stop recording. It is slower and more accurate than " +
                    "English-39, with a larger download and more memory use."
            "small_en_acft_q8_0.bin" ->
                "Turns English speech into text after you stop recording. The largest legacy English option " +
                    "is slow and needs more storage and memory than the smaller English options."
            "tiny_acft_q8_0.bin" ->
                "Turns speech in the supported Whisper languages into text after you stop recording. " +
                    "The smallest legacy multilingual option needs less storage and memory, but is less accurate. " +
                    "Choose recognition languages in Languages settings."
            "base_acft_q8_0.bin" ->
                "Turns speech in the supported Whisper languages into text after you stop recording. " +
                    "The default legacy multilingual option needs more storage and memory than Multilingual-39, " +
                    "and less than Multilingual-244. Choose recognition languages in Languages settings."
            "small_acft_q8_0.bin" ->
                "Turns speech in the supported Whisper languages into text after you stop recording. " +
                    "The largest legacy multilingual option is slow and needs more storage and memory. " +
                    "Choose recognition languages in Languages settings."
            else -> "Turns speech into text after you stop recording. Choose recognition languages in Languages settings."
        },
        fields = modelDetailFields(
            "Final-only transcription", languages,
            if (model.ggml.is_builtin_asset) "Included in app" else sizeBytes.megabytes(),
            sizeBytes.megabytes(), modelStatus(installed, selected), "Not rated",
            "FUTO Voice Input legacy model catalog", "OpenAI Whisper and whisper.cpp (MIT)",
            model.ggml.ggml_file, "1 model artifact • Q8 GGML",
            "Configure recognition languages in Languages settings."
        ),
        informationLinks = listOf(
            ModelInformationLink("Model info", "https://github.com/openai/whisper"),
            ModelInformationLink("FUTO model integration", "https://github.com/futo-org/voice-input")
        )
    )
}

private fun modelDetailFields(
    transcription: String, languages: String, download: String, storage: String,
    status: String, performance: String, source: String, license: String,
    version: String, files: String, languageGuidance: String
): List<Pair<String, String>> = listOf(
    "Transcription" to transcription,
    "Languages" to languages,
    "Language selection" to languageGuidance,
    "Download size" to download,
    "Model size" to storage,
    "Status" to status,
    "Performance class" to performance,
    "Source" to source,
    "License/attribution" to license,
    "Version" to version,
    "Model files" to files
)

fun selectedRecognitionModelSummary(
    runtimeId: String,
    managedModel: RecognitionModel?,
    englishModel: ModelData,
    multilingualModel: ModelData,
    multilingualEnabled: Boolean
): String = if (runtimeId == "whisper_ggml") {
    buildString {
        append("Whisper • ")
        append(englishModel.name)
        if (multilingualEnabled) {
            append(" + ")
            append(multilingualModel.name)
        }
    }
} else {
    managedModel?.fullName ?: runtimeId
}

/** An imported model has no download, so the user must choose its file again. */
internal fun missingModelStatus(localImported: Boolean): String =
    if (localImported) "Import needed" else "Download required"

private fun modelStatus(installed: Boolean, selected: Boolean, localImported: Boolean = false): String = when {
    selected && installed -> "Selected"
    selected -> "Selected • ${missingModelStatus(localImported)}"
    installed -> "Installed"
    else -> missingModelStatus(localImported)
}

private fun Long.megabytes() = String.format(Locale.US, "%.1f MB", this / 1_000_000.0)
