package org.futo.voiceinput.cohere

import org.futo.voiceinput.recognition.PerformanceClass
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelArtifact
import org.futo.voiceinput.recognition.TranscriptionBehavior

object CohereNanoModel {
    const val FILE_NAME = "cohere-transcribe-2.0-nano-Q4_K_M.gguf"
    const val AUTO_LANGUAGE = "auto"
    private const val REVISION = "e964315c3683c5c767418452ccce0819f455ac11"

    val model = RecognitionModel(
        id = "cohere-transcribe-2.0-nano-q4",
        version = REVISION,
        runtimeId = "cohere_nano",
        variantId = null,
        directoryName = "cohere-transcribe-2.0-nano-q4",
        source = "Cohere Labs, converted to GGUF by handy-computer",
        licenseAttribution = "Apache 2.0; transcribe.cpp runtime MIT",
        displayName = "Cohere Transcribe 2.0 Nano",
        description = "Turns speech in 14 languages, including Arabic and English, into text after you stop recording. " +
            "Choose a language or let the model detect it. It needs about one ninth of the storage of the first " +
            "Cohere Transcribe. This experimental model has not been tested on a phone.",
        transcription = TranscriptionBehavior.FINAL_ONLY,
        recognitionLanguages = "14 languages, including Arabic and English",
        performanceClass = PerformanceClass.UNMEASURED,
        artifacts = listOf(RecognitionModelArtifact(
            name = FILE_NAME,
            url = "https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf/resolve/$REVISION/$FILE_NAME?download=true",
            sizeBytes = 334_728_224L,
            sha256 = "96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81"
        ))
    )

    /** The language to ask the model for, or null to let it choose. */
    fun requestedLanguage(setting: String): String? =
        if (setting == AUTO_LANGUAGE) null else setting.toCohereLanguage().id
}
