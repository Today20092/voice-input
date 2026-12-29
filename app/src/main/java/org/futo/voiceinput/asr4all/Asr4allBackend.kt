package org.futo.voiceinput.asr4all

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.futo.voiceinput.nemotron.SherpaStreamingBackend
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.configFile
import org.json.JSONObject

fun asr4allBackend(context: Context, variant: String): SherpaStreamingBackend =
    asr4allBackend(context, Asr4allModels.selected(variant))

fun asr4allBackend(context: Context, model: RecognitionModel): SherpaStreamingBackend {
    // Asr4allDecoder opens these two names.
    check(model.configFile("pteFile") == "asr_encoder.pte" && model.configFile("metadataFile") == "metadata.json") {
        "Unsupported ASR4ALL package"
    }
    val geometry = JSONObject(asr4allGeometry(model) {
        context.assets.open("asr4all-geometry.json").bufferedReader().use { it.readText() }
    }.toString())
    val store = RecognitionModelStore(context.filesDir)
    return SherpaStreamingBackend(
        model = model,
        modelDirectory = {
            if (model.id == Asr4allModels.bundled.id) BundledAsr4all.directory(it) else {
                check(store.isInstalled(model, verifyHashes = true)) { "ASR4ALL model is missing or invalid" }
                store.modelDirectory(model)
            }
        },
        decoderFactory = { Asr4allDecoder(it, geometry) }
    )
}

/**
 * The tensor shapes for this exact program, from the model itself or else from the file in the app.
 * ExecuTorch must never get shapes that belong to other weights.
 */
internal fun asr4allGeometry(model: RecognitionModel, includedGeometry: () -> String): JsonObject {
    val geometry = checkNotNull(model.runtimeConfig["geometry"] as? JsonObject
        ?: Json.parseToJsonElement(includedGeometry()).jsonObject[model.variantId.orEmpty()] as? JsonObject) {
        "ASR4ALL geometry is missing"
    }
    val program = model.artifacts.first { it.name == model.configFile("pteFile") }
    check((geometry["sha256"] as? JsonPrimitive)?.content == program.sha256) { "ASR4ALL geometry revision mismatch" }
    return geometry
}
