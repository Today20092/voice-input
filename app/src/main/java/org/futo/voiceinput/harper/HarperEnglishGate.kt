package org.futo.voiceinput.harper

import org.futo.voiceinput.recognition.AUTO_LANGUAGE
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.settings.SpeechBackendType

/** Does not assume English just because an English cleanup feature is enabled. */
object HarperEnglishGate {
    private fun String.isEnglish() = lowercase().replace('_', '-').substringBefore('-') == "en"

    /** For catalog models. [selectedModelLanguage] is the language chosen for [model], if it has a choice. */
    fun isEstablishedEnglish(
        model: RecognitionModel,
        detectedLanguage: String?,
        forcedLanguage: String?,
        selectedModelLanguage: String?,
        explicitlyEnglish: Boolean = false
    ): Boolean {
        if (!detectedLanguage.isNullOrBlank()) return detectedLanguage.isEnglish()
        if (!forcedLanguage.isNullOrBlank() && forcedLanguage != AUTO_LANGUAGE) return forcedLanguage.isEnglish()
        return when (val policy = model.languagePolicy) {
            is LanguagePolicy.Fixed -> policy.code.isEnglish()
            // A model that reports its language is only trusted to be English when it says so.
            is LanguagePolicy.AutoOnly -> !policy.reportsDetectedLanguage && explicitlyEnglish
            is LanguagePolicy.SelectRequired -> selectedModelLanguage?.isEnglish() == true
            is LanguagePolicy.SelectOrAuto ->
                if (selectedModelLanguage.isNullOrBlank() || selectedModelLanguage == AUTO_LANGUAGE) explicitlyEnglish
                else selectedModelLanguage.isEnglish()
        }
    }

    /** For Whisper, which is not in the catalog. */
    fun isEstablishedEnglish(
        backend: SpeechBackendType,
        detectedLanguage: String?,
        forcedLanguage: String?,
        nemotronProfile: String,
        nemotronLanguage: String,
        enabledWhisperLanguages: Set<String>,
        explicitlyEnglish: Boolean = false
    ): Boolean {
        // Known non-English recognition always wins over a user fallback declaration.
        if (!detectedLanguage.isNullOrBlank()) return detectedLanguage.isEnglish()
        if (!forcedLanguage.isNullOrBlank() && forcedLanguage != "auto") return forcedLanguage.isEnglish()
        return when (backend) {
            SpeechBackendType.Moonshine, SpeechBackendType.ParakeetUnified,
            SpeechBackendType.Asr4all, SpeechBackendType.Phonon, SpeechBackendType.Parakeet110m -> true
            SpeechBackendType.Nemotron -> if (nemotronProfile != "multilingual") true
                else if (nemotronLanguage != "auto") nemotronLanguage.isEnglish() else explicitlyEnglish
            SpeechBackendType.WhisperGGML -> if (enabledWhisperLanguages.size == 1)
                enabledWhisperLanguages.single().isEnglish() else explicitlyEnglish
            // Orukeet and Parakeet TDT v3 are multilingual and do not expose detection.
            SpeechBackendType.Orukeet, SpeechBackendType.Parakeet,
            SpeechBackendType.ParakeetRedux -> explicitlyEnglish
            SpeechBackendType.CohereNano -> explicitlyEnglish // Auto-detect does not report a language.
            // These backends supply the selected language.
            SpeechBackendType.Cohere, SpeechBackendType.TinyAsr -> false
            SpeechBackendType.Whistle -> false // English requires a detected language.
        }
    }

    fun containsNonLatinLetters(text: String): Boolean = text.codePoints().anyMatch {
        Character.isLetter(it) && Character.UnicodeScript.of(it) != Character.UnicodeScript.LATIN
    }
}
