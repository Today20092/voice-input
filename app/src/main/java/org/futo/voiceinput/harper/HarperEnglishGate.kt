package org.futo.voiceinput.harper

import org.futo.voiceinput.settings.SpeechBackendType

/** Does not assume English just because an English cleanup feature is enabled. */
object HarperEnglishGate {
    fun isEstablishedEnglish(
        backend: SpeechBackendType,
        detectedLanguage: String?,
        forcedLanguage: String?,
        nemotronProfile: String,
        nemotronLanguage: String,
        enabledWhisperLanguages: Set<String>,
        explicitlyEnglish: Boolean = false
    ): Boolean {
        fun String.isEnglish() = lowercase().replace('_', '-').substringBefore('-') == "en"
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
