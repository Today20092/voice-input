package org.futo.voiceinput.s1

import org.futo.voiceinput.recognition.AUTO_LANGUAGE
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.settings.SpeechBackendType

object S1MiniEnglishGate {
    /** For catalog models. [selectedModelLanguage] is the language chosen for [model], if it has a choice. */
    fun isEstablishedEnglish(
        model: RecognitionModel,
        detectedLanguage: String?,
        forcedLanguage: String?,
        selectedModelLanguage: String?
    ): Boolean {
        if (!detectedLanguage.isNullOrBlank()) return detectedLanguage.equals("en", ignoreCase = true)
        if (!forcedLanguage.isNullOrBlank()) return forcedLanguage.equals("en", ignoreCase = true)
        return when (val policy = model.languagePolicy) {
            is LanguagePolicy.Fixed -> policy.code.equals("en", ignoreCase = true)
            is LanguagePolicy.AutoOnly -> model.assumeEnglishForS1WhenUndetected
            is LanguagePolicy.SelectRequired -> selectedModelLanguage.equals("en", ignoreCase = true)
            is LanguagePolicy.SelectOrAuto ->
                if (selectedModelLanguage.isNullOrBlank() || selectedModelLanguage == AUTO_LANGUAGE)
                    model.assumeEnglishForS1WhenUndetected
                else selectedModelLanguage.equals("en", ignoreCase = true)
        }
    }

    /** For Whisper, which is not in the catalog. */
    fun isEstablishedEnglish(
        backend: SpeechBackendType,
        detectedLanguage: String?,
        forcedLanguage: String?,
        nemotronProfile: String,
        nemotronLanguage: String,
        enabledWhisperLanguages: Set<String>
    ): Boolean {
        if (!detectedLanguage.isNullOrBlank()) return detectedLanguage.equals("en", ignoreCase = true)
        if (!forcedLanguage.isNullOrBlank()) return forcedLanguage.equals("en", ignoreCase = true)

        // Enabling English cleanup also covers recognizers that cannot report a language.
        return when (backend) {
            SpeechBackendType.Moonshine,
            SpeechBackendType.Phonon,
            SpeechBackendType.Parakeet110m,
            SpeechBackendType.Asr4all,
            SpeechBackendType.Orukeet,
            SpeechBackendType.Parakeet,
            SpeechBackendType.ParakeetUnified -> true

            SpeechBackendType.Nemotron -> nemotronProfile != "multilingual" ||
                nemotronLanguage == "auto" || nemotronLanguage.equals("en", ignoreCase = true)

            // These supply their selected language. Do not assume English if absent.
            SpeechBackendType.Cohere, SpeechBackendType.CohereNano, SpeechBackendType.TinyAsr -> false
            SpeechBackendType.Whistle -> false
            SpeechBackendType.ParakeetRedux -> false

            SpeechBackendType.WhisperGGML ->
                enabledWhisperLanguages.isEmpty() || "en" in enabledWhisperLanguages
        }
    }
}
