package org.futo.voiceinput.settings.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.futo.voiceinput.harper.HarperEnglishGate
import org.futo.voiceinput.recognition.RecognitionCatalogRepository
import org.futo.voiceinput.settings.BodyText
import org.futo.voiceinput.settings.CardHeading
import org.futo.voiceinput.settings.ContentCard
import org.futo.voiceinput.settings.HARPER_ENABLED
import org.futo.voiceinput.settings.HARPER_EXPLICIT_ENGLISH
import org.futo.voiceinput.settings.InnerBox
import org.futo.voiceinput.settings.LANGUAGE_TOGGLES
import org.futo.voiceinput.settings.MoreDetails
import org.futo.voiceinput.settings.SpeechBackendType
import org.futo.voiceinput.settings.useDataStore
import org.futo.voiceinput.settings.useModelLanguage
import org.futo.voiceinput.settings.useModelSelection

@Composable
fun HarperOptions() {
    val enabled = useDataStore(HARPER_ENABLED)
    val explicitEnglish = useDataStore(HARPER_EXPLICIT_ENGLISH)
    val whisperLanguages = useDataStore(LANGUAGE_TOGGLES).value
    // The language section depends on the saved model, so do not show one for a temporary default.
    val selection = useModelSelection() ?: return
    val model = RecognitionCatalogRepository.getInstance(LocalContext.current).resolveSelection(selection)
    val modelLanguage = model?.let { useModelLanguage(it) }
    fun establishesEnglish(declared: Boolean) = if (model != null) HarperEnglishGate.isEstablishedEnglish(
        model, detectedLanguage = null, forcedLanguage = null,
        selectedModelLanguage = modelLanguage, explicitlyEnglish = declared
    ) else HarperEnglishGate.isEstablishedEnglish(
        SpeechBackendType.WhisperGGML, detectedLanguage = null, forcedLanguage = null,
        nemotronProfile = "", nemotronLanguage = "",
        enabledWhisperLanguages = whisperLanguages, explicitlyEnglish = declared
    )
    val confirmedEnglish = establishesEnglish(false)
    val canDeclareEnglish = establishesEnglish(true)

    ContentCard {
        CleanupToggle("Basic text cleanup", enabled.value) { enabled.setValue(it) }
        BodyText("Tidies spacing, capitalization and small slips like 'a'/'an' while keeping your words.")
        Text("Harper · English only · No download", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        InnerBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Before", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("i  am here .", style = MaterialTheme.typography.bodyMedium)
                Text("After", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("I am here.", style = MaterialTheme.typography.bodyMedium)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        CardHeading("Language")
        when {
            confirmedEnglish -> BodyText("Your selected model is set to English. Cleanup can run without extra confirmation.")
            !canDeclareEnglish -> BodyText("Your selected language is not English. Basic text cleanup will be skipped.")
            else -> {
                CleanupToggle("I dictate in English", explicitEnglish.value) { explicitEnglish.setValue(it) }
                BodyText(if (explicitEnglish.value) {
                    "Cleanup can run when no language is reported. Known non-English results are still skipped."
                } else {
                    "Confirm only if you dictate in English. Without confirmation, results with no reported language are skipped."
                })
            }
        }
        MoreDetails("What changes?") {
            BodyText("Fixes extra spaces, spacing around punctuation, lowercase 'i', sentence capitalization, 'a'/'an' article choice, and runs of two or more dots.")
            BodyText("Keeps spelling, word choice, and repeated words. It does not rewrite sentences or add every missing comma.")
            BodyText("Known non-English results and mixed text containing non-Latin letters are skipped, even with English confirmation. Personal vocabulary corrections are applied last.")
        }
    }
}
