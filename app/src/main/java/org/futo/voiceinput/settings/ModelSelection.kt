package org.futo.voiceinput.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.futo.voiceinput.moonshine.toMoonshineModelVariant
import org.futo.voiceinput.nemotron.toNemotronProfile
import org.futo.voiceinput.recognition.BuiltInRecognitionModels
import org.futo.voiceinput.recognition.RecognitionCatalogRepository
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelSelection
import org.futo.voiceinput.recognition.WHISPER_MODEL_ID
import org.futo.voiceinput.recognition.catalogJson
import org.futo.voiceinput.recognition.isIncludedInApp
import org.futo.voiceinput.recognition.resolve
import org.futo.voiceinput.recognition.selection

/**
 * Which model is chosen, and its language. SELECTED_MODEL_ID and MODEL_LANGUAGES decide; the older
 * per-runtime keys are read when those are empty and kept in step for the models that have one.
 */
suspend fun resolveSavedModelSelection(context: Context): RecognitionModelSelection {
    val repository = RecognitionCatalogRepository.getInstance(context)
    val preferences = context.dataStore.data.first()
    val id = preferences[SELECTED_MODEL_ID.key].orEmpty()
    // Models from a downloaded catalog, and removed ones, are only known after the disk read.
    if (id.isNotEmpty() && id != WHISPER_MODEL_ID && repository.modelById(id) == null) {
        repository.ensureOverlayLoaded()
    }
    return preferences.savedModelSelection(repository.current.value.models)
}

/** The language to use with [model]: a code it supports, or "auto". */
suspend fun Context.getModelLanguage(model: RecognitionModel): String =
    dataStore.data.first().modelLanguage(model)

suspend fun Context.setModelLanguage(model: RecognitionModel, code: String) {
    dataStore.edit { it.writeModelLanguage(model, code) }
}

/** The saved selection, or null until settings are read. It follows catalog changes. */
@Composable
fun useModelSelection(): RecognitionModelSelection? {
    val context = LocalContext.current
    val catalog by remember { RecognitionCatalogRepository.getInstance(context).current }.collectAsState()
    val preferences by remember { context.dataStore.data }.collectAsState(initial = null)
    return preferences?.savedModelSelection(catalog.models)
}

/**
 * The catalog model for the saved selection. Null for Whisper, and until settings are read. To tell
 * those apart, use [useModelSelection] and resolve its result: a second call here starts at null again.
 */
@Composable
fun useSelectedModel(): RecognitionModel? {
    val context = LocalContext.current
    return useModelSelection()?.let { RecognitionCatalogRepository.getInstance(context).resolveSelection(it) }
}

@Composable
fun useModelLanguage(model: RecognitionModel): String {
    val context = LocalContext.current
    val preferences by remember { context.dataStore.data }.collectAsState(initial = null)
    return preferences?.modelLanguage(model) ?: model.languagePolicy.defaultLanguage()
}

private fun <T> Preferences.value(setting: SettingsKey<T>): T = this[setting.key] ?: setting.default

internal fun Preferences.savedModelSelection(models: List<RecognitionModel>): RecognitionModelSelection {
    val id = value(SELECTED_MODEL_ID)
    models.firstOrNull { it.id == id }?.let { return it.selection() }
    val runtimeId = if (id == WHISPER_MODEL_ID) id else value(SPEECH_BACKEND).toSpeechBackendType().id
    if (runtimeId == WHISPER_MODEL_ID) return RecognitionModelSelection(runtimeId, modelId = runtimeId)
    val legacy = RecognitionModelSelection(
        runtimeId = runtimeId,
        moonshineVariantId = value(MOONSHINE_MODEL_VARIANT).toMoonshineModelVariant().id,
        nemotronVariantId = value(NEMOTRON_PROFILE).toNemotronProfile().id,
        asr4allVariantId = value(ASR4ALL_VARIANT),
        tinyasrVariantId = value(TINYASR_VARIANT)
    )
    // A catalog can drop a model that is not installed. The included model always works.
    val model = models.resolve(legacy) ?: models.firstOrNull { it.isIncludedInApp }
    return model?.selection() ?: legacy
}

internal fun MutablePreferences.writeModelSelection(selection: RecognitionModelSelection, model: RecognitionModel?) {
    this[SELECTED_MODEL_ID.key] = model?.id ?: WHISPER_MODEL_ID.takeIf { it == selection.runtimeId }.orEmpty()
    // Older app versions do not know other models, so their keys keep the last choice they understand.
    if (model != null && !model.isBuiltIn) return
    this[SPEECH_BACKEND.key] = selection.runtimeId
    selection.asr4allVariantId?.let { this[ASR4ALL_VARIANT.key] = it }
    selection.tinyasrVariantId?.let { this[TINYASR_VARIANT.key] = it }
    selection.moonshineVariantId?.let { this[MOONSHINE_MODEL_VARIANT.key] = it }
    selection.nemotronVariantId?.let { this[NEMOTRON_PROFILE.key] = it }
    // The TinyASR packs share one older key, so put back this pack's own choice.
    model?.let { chosen ->
        modelLanguages()[chosen.id]?.let { language ->
            chosen.legacyLanguageKey()?.let { this[it.key] = chosen.languagePolicy.normalizeLanguage(language) }
        }
    }
}

internal fun Preferences.modelLanguage(model: RecognitionModel): String = model.languagePolicy.normalizeLanguage(
    modelLanguages()[model.id] ?: model.legacyLanguageKey()?.let { value(it) })

internal fun MutablePreferences.writeModelLanguage(model: RecognitionModel, code: String) {
    if (model.languagePolicy.selectableCodes().isEmpty()) return
    val language = model.languagePolicy.normalizeLanguage(code)
    this[MODEL_LANGUAGES.key] =
        catalogJson.encodeToString(languageMap, modelLanguages() + (model.id to language))
    model.legacyLanguageKey()?.let { this[it.key] = language }
}

private val languageMap = MapSerializer(String.serializer(), String.serializer())

private fun Preferences.modelLanguages(): Map<String, String> = runCatching {
    catalogJson.decodeFromString(languageMap, value(MODEL_LANGUAGES))
}.getOrDefault(emptyMap())

private val RecognitionModel.isBuiltIn: Boolean get() = BuiltInRecognitionModels.models.any {
    it.id == id && it.runtimeId == runtimeId && it.variantId == variantId
}

private fun RecognitionModel.legacyLanguageKey(): SettingsKey<String>? = when {
    !isBuiltIn || languagePolicy.selectableCodes().isEmpty() -> null
    runtimeId == "cohere" -> COHERE_LANGUAGE
    runtimeId == "cohere_nano" -> COHERE_NANO_LANGUAGE
    runtimeId == "tinyasr" -> TINYASR_LANGUAGE
    runtimeId == "nemotron" -> NEMOTRON_MULTILINGUAL_LANGUAGE
    else -> null
}
