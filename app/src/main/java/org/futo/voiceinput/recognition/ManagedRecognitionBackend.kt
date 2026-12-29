package org.futo.voiceinput.recognition

import android.content.Context
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.futo.voiceinput.asr4all.asr4allBackend
import org.futo.voiceinput.backend.SpeechBackend
import org.futo.voiceinput.cohere.CohereBackend
import org.futo.voiceinput.moonshine.MoonshineBackend
import org.futo.voiceinput.nemotron.SherpaStreamingBackend
import org.futo.voiceinput.parakeet.ParakeetBackend
import org.futo.voiceinput.phonon.PhononBackend
import org.futo.voiceinput.redux.ReduxBackend
import org.futo.voiceinput.tinyasr.TinyAsrBackend
import org.futo.voiceinput.transcribecpp.TranscribeCppBackend
import org.futo.voiceinput.transcribecpp.TranscribeCppStreamingBackend
import org.futo.voiceinput.whistle.WhistleBackend

internal fun RecognitionModel.selection() = RecognitionModelSelection(
    runtimeId = runtimeId,
    moonshineVariantId = variantId.takeIf { runtimeId == "moonshine" },
    nemotronVariantId = variantId.takeIf { runtimeId == "nemotron" },
    asr4allVariantId = variantId.takeIf { runtimeId == "asr4all" },
    tinyasrVariantId = variantId.takeIf { runtimeId == "tinyasr" },
    modelId = id
)

// What the engine adapters read from runtimeConfig. CatalogValidator checks the same keys and types.
internal fun RecognitionModel.configString(key: String): String? =
    (runtimeConfig[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun RecognitionModel.configInt(key: String): Int? =
    (runtimeConfig[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

internal fun RecognitionModel.configFlag(key: String): Boolean? =
    (runtimeConfig[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

/** The name of a required model file. */
internal fun RecognitionModel.configFile(key: String): String =
    checkNotNull(configString(key)) { "The model does not name its $key file" }

/** This model may stay loaded between recordings, in ParakeetEngineManager. */
internal val RecognitionModel.keepsWarm: Boolean
    get() = engine == "sherpa_offline_transducer" && configFlag("keepWarm") == true

/** Constructs independent managed runtimes; warm leasing and selection changes belong to callers. */
internal fun managedRecognitionBackend(
    context: Context,
    model: RecognitionModel,
    languageOverride: String? = null
): SpeechBackend = when (model.engine) {
    "transcribe_cpp" -> if (model.transcription == TranscriptionBehavior.FINAL_ONLY)
        TranscribeCppBackend(model, languageOverride) else TranscribeCppStreamingBackend(model, languageOverride)
    "tinyasr" -> TinyAsrBackend(model, languageOverride)
    "sherpa_offline_transducer" -> ParakeetBackend(model)
    "sherpa_online_transducer" -> SherpaStreamingBackend(model, languageOverride = languageOverride)
    "sherpa_offline_cohere" -> CohereBackend(model, languageOverride)
    "asr4all" -> asr4allBackend(context, model)
    "moonshine" -> MoonshineBackend(model)
    "parakeet_redux" -> ReduxBackend(model)
    "phonon" -> PhononBackend(model)
    "whistle" -> WhistleBackend(model)
    else -> error("Unsupported recognition runtime")
}

internal fun managedRecognitionBackend(
    context: Context,
    selection: RecognitionModelSelection,
    languageOverride: String? = null
): SpeechBackend = managedRecognitionBackend(
    context,
    checkNotNull(RecognitionCatalogRepository.getInstance(context).resolveSelection(selection)) {
        "Selected model is not available"
    },
    languageOverride
)
