package org.futo.voiceinput.benchmark

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.history.AudioHistoryStore
import org.futo.voiceinput.settings.THEME_KEY
import org.futo.voiceinput.settings.getSetting
import org.futo.voiceinput.settings.setSetting
import org.futo.voiceinput.theme.ThemeOption
import org.futo.voiceinput.theme.ThemeOptions
import org.futo.voiceinput.theme.presets.ClassicMaterialLight
import org.futo.voiceinput.theme.presets.DevThemeYellow
import org.futo.voiceinput.theme.presets.VoiceInputTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ModelComparisonUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var layoutLabel: String? = null

    private fun withComparison(theme: ThemeOption, width: Int? = null, fontScale: Float = 1f,
        block: (ModelComparisonActivity, BenchmarkViewModel) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previous = runBlocking { context.getSetting(THEME_KEY) }
        try {
            runBlocking { context.setSetting(THEME_KEY, theme.key) }
            ActivityScenario.launch<ModelComparisonActivity>(Intent(context, ModelComparisonActivity::class.java)).use { scenario ->
                lateinit var activity: ModelComparisonActivity
                lateinit var model: BenchmarkViewModel
                scenario.onActivity {
                    activity = it; model = ViewModelProvider(it)[BenchmarkViewModel::class.java]
                    if (width != null) {
                        layoutLabel = "${width}dp-${fontScale}x"
                        it.setContent {
                            val density = minOf(LocalDensity.current.density, it.resources.displayMetrics.widthPixels.toFloat() / width)
                            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                                Box(Modifier.width(width.dp).testTag("comparison-layout")) { it.ComparisonPage() }
                            }
                        }
                    }
                }
                compose.waitUntil(30000) { !model.busy }
                block(activity, model)
            }
        } finally { runBlocking { context.setSetting(THEME_KEY, previous) } }
    }

    private fun capture(activity: ModelComparisonActivity, name: String) {
        compose.waitForIdle()
        val config = activity.resources.configuration
        val label = layoutLabel ?: "${config.screenWidthDp}dp-${config.fontScale}"
        val root = if (layoutLabel == null) compose.onRoot() else compose.onNodeWithTag("comparison-layout")
        File(activity.filesDir, "comparison-$name-$label.png").outputStream().use {
            check(root.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun assertSingleLineLabel(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals("Button label must not split: $text", 1, layouts.single().lineCount)
    }

    private val clip = BenchmarkClip("clip-ui", "original", "canonical", 16000 * 12, "leave it inside the front door", "reference", createdAtMs = 1L)

    private fun useRecording(model: BenchmarkViewModel) = compose.runOnIdle {
        model.recordings = listOf(clip); model.ticked = setOf(clip.id); model.language = "en"; model.saved = emptyList()
    }

    @Test fun firstVisitOnlyAsksForARecording() = withComparison(DevThemeYellow) { activity, model ->
        compose.runOnIdle { model.recordings = emptyList(); model.saved = emptyList() }
        compose.onNodeWithText("Read this out loud").assertIsDisplayed()
        compose.onNodeWithText("Record").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Next: pick models").assertDoesNotExist()
        compose.onNodeWithText("Your recordings").assertDoesNotExist()
        capture(activity, "talk-first")
        compose.onNodeWithText("Other ways to record").performScrollTo().performClick()
        compose.onNodeWithText("Use an audio file").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Choose another passage").performScrollTo().performClick()
        compose.onNodeWithText("Speak freely").performScrollTo().performClick()
        compose.onNodeWithText("Say anything", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun aSavedRecordingLeadsStraightToTheModels() = withComparison(DevThemeYellow) { activity, model ->
        useRecording(model)
        compose.onNode(hasText(clip.reference!!) and isToggleable()).assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("Next: pick models").assertDoesNotExist()
        compose.onNode(hasText(clip.reference!!) and isToggleable()).performClick()
        capture(activity, "talk-again")
        compose.onNodeWithText("Next: pick models").assertIsDisplayed().performClick()
        compose.onNodeWithText("Pick models").assertIsDisplayed()
        compose.runOnIdle { model.selected = emptySet() }
        compose.onNodeWithText("Tick a model").assertIsNotEnabled()
        compose.onNodeWithText("Download more").performScrollTo().performClick()
        val offered = model.models.first { it.id !in model.installed && it.supportsLanguage("en") }
        compose.onNode(hasText(offered.name) and isToggleable()).performScrollTo().assertIsOff().performClick().assertIsOn()
        capture(activity, "models")
        compose.onNodeWithText("Compare 1 model").assertIsEnabled().performClick()
        compose.onNodeWithText("Download and compare").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Model comparison").performClick()
        compose.onNodeWithText("Talk").assertIsDisplayed()
    }

    @Test fun historyRecordingsCanBeTickedUnlessBlocked() = withComparison(DevThemeYellow) { activity, model ->
        compose.runOnIdle {
            model.history = listOf(AudioHistoryStore.Entry("1-a", 1L, 16000L, false, "add the milk"),
                AudioHistoryStore.Entry("2-b", 1L, 16000L * 181, false, "much too long"))
        }
        compose.onNodeWithText("Tick a recording").assertIsNotEnabled()
        compose.onNode(hasText("Longer than 3 minutes") and isToggleable()).assertIsNotEnabled()
        compose.onNode(hasText("add the milk") and isToggleable()).performClick().assertIsOn()
        compose.onNodeWithText("Add 1 recording").assertIsEnabled()
        capture(activity, "history")
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithText("Talk").assertIsDisplayed()
    }

    @Test fun wordsCanBeCorrectedAndDeletingARecordingAsksTwice() = withComparison(DevThemeYellow) { _, model ->
        useRecording(model)
        compose.onNodeWithContentDescription("Edit or delete recording").performClick()
        compose.onNodeWithText("Words spoken").assertIsDisplayed()
        compose.onNodeWithText("Delete recording").performClick()
        compose.onNodeWithText("Delete it for good").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(listOf(clip), model.recordings) }
    }

    @Test fun modelsThatDoNotKnowTheLanguageCannotBeTicked() = withComparison(DevThemeYellow) { _, model ->
        val whistle = model.models.single { it.id == "whistle" }
        compose.runOnIdle {
            model.recordings = listOf(clip.copy(language = "ar")); model.ticked = setOf(clip.id); model.language = "ar"
            model.installed = setOf(whistle.id); model.selected = setOf(whistle.id); model.pickingModels = true
        }
        compose.onNode(hasText(whistle.name) and isToggleable()).performScrollTo().assertIsNotEnabled().assertIsOff()
        compose.onNodeWithText("Tick a model").assertIsNotEnabled()
    }

    @Test fun recordingKeepsThePassageInPlace() = checkRecordingPassagePosition()

    @Test fun recordingKeepsLargeTextPassageInPlace() = checkRecordingPassagePosition(320, 2f)

    private fun checkRecordingPassagePosition(width: Int? = null, fontScale: Float = 1f) =
        withComparison(DevThemeYellow, width, fontScale) { activity, model ->
            compose.runOnIdle { model.recordings = emptyList(); model.saved = emptyList() }
            val passage = compose.onNodeWithText("Hey Sam", substring = true)
            val before = passage.fetchSemanticsNode().boundsInRoot
            compose.runOnIdle { model.busy = true; model.recording = true; model.progress = "Recording." }
            assertEquals(before, passage.fetchSemanticsNode().boundsInRoot)
            capture(activity, "recording")
            compose.onNodeWithText("Stop").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle { assertFalse(model.recording); model.busy = false }
        }

    /** Phonon hears one word wrong, the rest are right. */
    private fun report(status: String = "completed", done: Int = 3): BenchmarkReport {
        val catalog = BenchmarkModel.all()
        val ids = listOf(catalog.first { it.managed?.runtimeId == "orukeet" }.id, catalog.first { it.managed?.runtimeId == "phonon" }.id, "whistle")
        return BenchmarkReport(status = status, clips = listOf(clip), selectedModelIds = ids, installedBefore = emptyList(),
            warmRepetitions = 2, cases = ids.take(done).mapIndexed { index, id ->
                val transcript = if (index == 1) "leave it beside the front door" else clip.reference!!
                BenchmarkCaseResult(id, status = "completed", initializationNs = 1000000L, sampledPeakPssKb = 204800L + index * 102400,
                    observations = (0..2).map { pass ->
                        DecodeObservation(clip.id, if (pass == 0) "first" else "warm", pass, (index + 1) * 200000000L, transcript,
                            BenchmarkScoring.score(clip.reference, transcript))
                    }.toMutableList())
            }.toMutableList())
    }

    @Test fun resultsArriveWhileTheOtherModelsWait() = withComparison(DevThemeYellow) { activity, model ->
        val running = report("running", 1)
        compose.runOnIdle { model.busy = true; model.progress = "Phonon"; model.show(running) }
        compose.onNodeWithText("Model 2 of 3").assertIsDisplayed()
        compose.onNodeWithText("Orukeet").performScrollTo().assertHasClickAction()
        compose.onNode(hasText("Whistle") and hasText("Waiting")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Best for your voice").assertDoesNotExist()
        compose.onNodeWithText("Stop").performScrollTo().assertIsEnabled()
        capture(activity, "running")
        compose.runOnIdle { model.busy = false }
    }

    @Test fun theBestModelComesFirstAndOpensItsMistakes() = withComparison(ClassicMaterialLight) { activity, model ->
        compose.runOnIdle { model.daily = null; model.show(report()) }
        compose.onNodeWithText("Best for your voice").assertIsDisplayed()
        compose.onNode(hasText("Balanced") and isSelectable()).assertIsSelected()
        val mistakes = compose.onNode(hasText("Mistakes") and hasStateDescription("Number 1 of 3"))
        mistakes.assert(hasText("0 of 6 words")).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Too close to call", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Use this model").performScrollTo().assertIsEnabled()
        capture(activity, "results")
        // Whistle's memory is not measured, so the smallest measured one is the light choice.
        compose.onNodeWithText("Light on phone").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Best for your voice").assertExists()
        // The dot furthest to the left has the most mistakes.
        compose.onNodeWithText("Mistakes").performScrollTo().performTouchInput { click(centerLeft + androidx.compose.ui.geometry.Offset(12f, 0f)) }
        compose.onNodeWithText("You picked").assertExists()
        compose.onNodeWithText("Balanced").assertIsNotSelected()
        compose.onNodeWithText("1 of 6 words").assertExists()
        compose.onNode(hasText("Whistle") and isSelectable()).performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Not measured").assertExists()
        val phonon = model.models.first { it.managed?.runtimeId == "phonon" }.name
        compose.onNode(hasText(phonon) and isSelectable()).performScrollTo().performClick()
        compose.onNodeWithText("Read its mistakes").performScrollTo().performClick()
        compose.onNodeWithContentDescription("leave it (heard beside, you said inside) the front door").assertIsDisplayed()
        capture(activity, "mistakes")
        compose.onNodeWithText("More details").performScrollTo().performClick()
        compose.onNode(hasText("Load the model") and hasText("1.0 ms")).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("Try 2") and hasText("400.0 ms")).performScrollTo().assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithText("Results").assertExists()
        // Back returns to the model that was open.
        compose.onNode(hasText(phonon) and isSelectable()).assertIsSelected()
        compose.runOnIdle { assertFalse(activity.isFinishing); model.daily = model.report!!.selectedModelIds[1] }
        compose.onNodeWithText("You use this model now").performScrollTo().assertIsDisplayed()
    }

    @Test fun everyMeasurementAndExportStaysUnderMoreDetails() = withComparison(ClassicMaterialLight) { activity, model ->
        compose.runOnIdle { model.show(report()) }
        compose.onNodeWithText("Export JSON").assertDoesNotExist()
        compose.onNodeWithText("More details").performScrollTo().performClick()
        compose.onNode(hasText("Orukeet") and hasText("200.0 ms")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("RAM", substring = false).performScrollTo().performClick()
        compose.onNodeWithText("Worker RAM is not measured").performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("Orukeet") and hasText("200.0 MiB")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("File size", substring = false).performScrollTo().performClick()
        compose.onNodeWithText("Model files on this phone").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Export JSON").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Export Markdown").performScrollTo().assertIsEnabled()
        capture(activity, "details")
        compose.onNodeWithText("Delete these results").performScrollTo().performClick()
        compose.onNodeWithText("Your recordings and models stay.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
    }

    @Test fun aRecordingWithoutWordsSaysWhyNothingIsCounted() = withComparison(DevThemeYellow) { _, model ->
        compose.runOnIdle {
            val silent = report()
            model.show(silent.copy(clips = listOf(clip.copy(reference = "")), cases = silent.cases.map { result ->
                result.copy(observations = result.observations.map { it.copy(accuracy = BenchmarkScoring.score("", it.transcript)) }.toMutableList())
            }.toMutableList()))
        }
        compose.onNodeWithText("Mistakes are not counted", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Best for your voice").assertDoesNotExist()
        compose.onNodeWithText("Wrong").assertDoesNotExist()
    }

    @Test fun narrowLargeTextStaysReadable() = withComparison(DevThemeYellow, 320, 2f) { activity, model ->
        useRecording(model)
        compose.onNode(hasText(clip.reference!!) and isToggleable()).assertIsDisplayed()
        assertSingleLineLabel("Record")
        capture(activity, "narrow-talk")
        compose.runOnIdle { model.show(report()) }
        for (label in listOf("Fewest mistakes", "Light on phone", "Use this model", "Read its mistakes", "New comparison")) { compose.onNodeWithText(label).performScrollTo(); assertSingleLineLabel(label) }
        for (label in listOf("Mistakes", "Wait")) assertSingleLineLabel(label)
        capture(activity, "narrow-results")
    }

    @Test fun textMeetsContrastInEveryTheme() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (theme in ThemeOptions.values.filterNot { it.dynamic }) {
            val colors = theme.obtainColors(context)
            for ((foreground, background) in listOf(colors.onSurface to colors.surfaceContainer,
                colors.onSurfaceVariant to colors.surfaceContainer, colors.onSurfaceVariant to colors.background,
                colors.onSecondaryContainer to colors.secondaryContainer, colors.onErrorContainer to colors.errorContainer,
                colors.onSecondary to colors.secondary, colors.onPrimary to colors.primary,
                colors.primary to colors.background, colors.primary to colors.surface)) {
                val a = foreground.luminance(); val b = background.luminance()
                assertTrue("Insufficient text contrast in ${theme.key}",
                    (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 4.5f)
            }
        }
    }
}
