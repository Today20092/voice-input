package org.futo.voiceinput.settings.pages

import android.content.ContextWrapper
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.ENGLISH_MODELS
import org.futo.voiceinput.MULTILINGUAL_MODELS
import org.futo.voiceinput.settings.*
import org.futo.voiceinput.theme.UixThemeAuto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

class ManagedRecognitionModelCatalogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var saved: Preferences
    private lateinit var appContext: Context
    private lateinit var modelFiles: File
    private val launches = mutableListOf<Intent>()

    @Before
    fun saveSettings() = runBlocking {
        appContext = compose.activity.applicationContext
        modelFiles = File(appContext.cacheDir, "catalog-models-${System.nanoTime()}")
        check(modelFiles.mkdirs())
        saved = appContext.dataStore.data.first()
        appContext.dataStore.edit {
            it.remove(SELECTED_MODEL_ID.key)
            it[SPEECH_BACKEND.key] = "orukeet"
            it[ENGLISH_MODEL_INDEX.key] = 0
            it[MULTILINGUAL_MODEL_INDEX.key] = 1
            it[ENABLE_MULTILINGUAL.key] = false
        }
        Unit
    }

    @After
    fun restoreSettings() = runBlocking {
        appContext.dataStore.updateData { saved }
        modelFiles.deleteRecursively()
        Unit
    }

    private fun showCatalog(fontScale: Float = 1f) {
        val context = object : ContextWrapper(compose.activity) {
            override fun startActivity(intent: Intent) { launches.add(intent) }
            override fun getFilesDir(): File = modelFiles
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides context,
                LocalDensity provides Density(LocalDensity.current.density, fontScale)
            ) {
                UixThemeAuto { ScrollableList { ManagedRecognitionModelCatalog() } }
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("I speak").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openDetails(title: String) {
        compose.onNodeWithContentDescription("Details about $title").performScrollTo().performClick()
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun savedBackend() = runBlocking { appContext.dataStore.data.first()[SPEECH_BACKEND.key] }

    @Test
    fun englishModelsAreListedWithoutChangingSelection() {
        showCatalog()
        org.futo.voiceinput.asr4all.Asr4allModels.models.filterNot { it.displayName.endsWith("Spanish") }.forEach {
            compose.onNodeWithText(it.displayName).assertExists()
        }
        openDetails("ASR4ALL Medium")
        compose.onNodeWithText("Shows English text as you speak. Adds punctuation, capital letters, and small corrections.",
            substring = true)
            .assertIsDisplayed()
        assertEquals("orukeet", savedBackend())
        android.os.SystemClock.sleep(500) // Let the platform dialog animation finish before capture.
        File(appContext.filesDir, "asr4all-details.png").outputStream().use {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun selectedModelStaysInTheShortListAndTheRestIsOneTapAway() {
        showCatalog()
        compose.onNodeWithText("Orukeet").assertIsSelected()
        compose.onNodeWithText("Nemotron • Accuracy").assertDoesNotExist()
        tap("Show all English models")
        compose.onNodeWithText("Nemotron • Accuracy").assertExists()
        compose.onNodeWithText("Show all English models").assertDoesNotExist()
        assertEquals("orukeet", savedBackend())
        assertEquals(emptyList<Intent>(), launches)
    }

    @Test
    fun choosingALanguageListsOnlyModelsThatKnowIt() {
        showCatalog()
        tap("Arabic")
        compose.onNodeWithText("Arabic models").assertExists()
        compose.onNodeWithText("TinyASR Arabic").assertExists()
        compose.onNodeWithText("ASR4ALL Medium").assertDoesNotExist()
        assertEquals("orukeet", savedBackend())
    }

    @Test
    fun savedVariantIsSelected() {
        runBlocking {
            compose.activity.dataStore.edit {
                it[SPEECH_BACKEND.key] = "moonshine"
                it[MOONSHINE_MODEL_VARIANT.key] = "medium"
            }
        }
        showCatalog()
        compose.onNodeWithText("Moonshine Medium").assertIsSelected()
        compose.onNodeWithText("Moonshine Small").assertIsNotSelected()
    }

    @Test
    fun tappingAModelThatIsNotInstalledStartsItsDownload() {
        showCatalog()
        tap("Moonshine Small")
        assertEquals(1, launches.size)
        assertEquals("orukeet", savedBackend())
    }

    @Test
    fun reduxShowsFinalOnlyBehaviorAndAttribution() {
        showCatalog()
        tap("Show all English models")
        compose.onNode(hasText("Parakeet Redux") and hasText("Text when you stop · 213.3 MB"))
            .performScrollTo().assertIsDisplayed()
        openDetails("Parakeet Redux")
        compose.onNodeWithText("CC BY 4.0", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        assertEquals(emptyList<Intent>(), launches)
    }

    @Test
    fun nemotronProfilesKeepTechnicalInformationBehindDetails() {
        showCatalog()
        tap("Show all English models")
        listOf("Low latency" to "80 ms", "Balanced" to "160 ms", "Accuracy" to "560 ms")
            .forEach { (title, latency) ->
                compose.onNodeWithText("Nemotron • $title").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("NVIDIA Open Model License").assertDoesNotExist()
                openDetails("Nemotron • $title")
                compose.onNodeWithText(latency, substring = true).assertIsDisplayed()
                compose.onNodeWithText("NVIDIA Open Model License")
                    .performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("2026-04-25").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Done").performClick()
            }
        assertEquals(emptyList<Intent>(), launches)
        assertEquals("orukeet", savedBackend())
    }

    @Test
    fun parakeetUnifiedIsADistinctBufferedModel() {
        showCatalog()
        tap("Show all English models")
        compose.onNode(hasText("Parakeet Unified EN 0.6B") and hasText("Text as you talk · 663.0 MB"))
            .performScrollTo().assertIsDisplayed()
        openDetails("Parakeet Unified EN 0.6B")
        compose.onNodeWithText("Buffered live transcription").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
    }

    @Test
    fun whisperVariantsAppearAfterExpandingWithoutSelectingWhisper() {
        showCatalog()
        compose.onNodeWithText(ENGLISH_MODELS.first().name).assertDoesNotExist()
        tap("Whisper (legacy)")
        listOf(ENGLISH_MODELS to "English", MULTILINGUAL_MODELS to "Multilingual").forEach { (models, language) ->
            models.forEach { model ->
                compose.onNode(hasText(model.name) and hasText("$language ·", substring = true))
                    .performScrollTo().assertIsDisplayed()
            }
        }
        compose.onNodeWithText("S1-mini", substring = true).assertDoesNotExist()
        assertEquals(emptyList<Intent>(), launches)
    }

    @Test
    fun managedAndWhisperDetailsCanScrollAtLargeFontSizes() {
        showCatalog(fontScale = 2f)
        tap("Show all English models")
        tap("Whisper (legacy)")
        listOf("Cohere Transcribe", "English-39 (smallest)").forEach { title ->
            openDetails(title)
            val details = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("Source")))
            val range = details.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            details.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
            compose.waitForIdle()
            assertEquals(range.maxValue(), range.value(), 0.5f)
            compose.onNodeWithText("Done").assertIsDisplayed().performClick()
        }
        assertEquals(emptyList<Intent>(), launches)
    }
}
