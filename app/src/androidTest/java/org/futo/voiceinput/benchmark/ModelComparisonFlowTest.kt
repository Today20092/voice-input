package org.futo.voiceinput.benchmark

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import org.futo.voiceinput.phonon.PhononBackend
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference

class ModelComparisonFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun everyCatalogEntryHasABenchmarkBackendIncludingPhonon() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val models = BenchmarkModel.all()
        models.forEach { assertNotNull("Missing backend for ${it.id}",
            it.backend(context, listOf("en", "es", "ar", "fr").first(it::supportsLanguage))) }
        assertTrue(models.first { it.managed?.runtimeId == "phonon" }.backend(context) is PhononBackend)
        val whistle = models.single { it.id == "whistle" }
        assertTrue(whistle.backend(context) is org.futo.voiceinput.whistle.WhistleBackend)
        val identity = whistle.identity(context, "fr")
        assertEquals("auto (recording language fr)", identity["language"])
        assertTrue(identity.getValue("timingNotice").contains("worker startup"))
        assertTrue(identity.getValue("memoryNotice").contains("excludes the Whistle worker"))
    }

    @Test fun recordingsAndDownloadHandoffSurviveRecreation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File.createTempFile("comparison-flow", ".wav", context.cacheDir)
        val bytes = ByteBuffer.allocate(44 + 3200).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36 + 3200).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(3200)
        source.writeBytes(bytes.array())
        var model: BenchmarkViewModel? = null
        val added = mutableListOf<String>()
        val own = { requireNotNull(model).recordings.filter { it.id in added } }
        try {
            ActivityScenario.launch<ModelComparisonActivity>(Intent(context, ModelComparisonActivity::class.java)).use { scenario ->
                scenario.onActivity { model = ViewModelProvider(it)[BenchmarkViewModel::class.java] }
                val state = requireNotNull(model)
                compose.waitUntil(10000) { !state.busy }
                repeat(2) {
                    val before = state.recordings.map { it.id }
                    scenario.onActivity { state.import(Uri.fromFile(source), "actual spoken words") }
                    compose.waitUntil(10000) { !state.busy }
                    assertNull(state.error)
                    added += state.recordings.map { it.id } - before.toSet()
                }
                val (newest, oldest) = own()
                assertTrue("New recordings are ticked", state.ticked.containsAll(added))
                scenario.onActivity { state.deleteRecording(newest.id) }
                compose.waitUntil(10000) { !state.busy }
                assertEquals(listOf(oldest), own())
                val store = state.benchmark.store
                assertFalse(store.audioFile(BenchmarkStore.RECORDINGS_ID, newest.id).exists())
                scenario.onActivity { state.reference(oldest.id, "corrected words") }
                compose.waitUntil(10000) { !state.busy }
                assertEquals("corrected words", store.recordings().first { it.id == oldest.id }.reference)
                assertArrayEquals(FloatArray(1600), store.readAudio(BenchmarkStore.RECORDINGS_ID, oldest), 0f)

                val completed = AtomicReference<Boolean?>(null)
                scenario.onActivity {
                    state.viewModelScope.launch { completed.set(state.awaitDownload(state.models.first()) {}) }
                }
                scenario.recreate()
                scenario.onActivity {
                    val recreated = ViewModelProvider(it)[BenchmarkViewModel::class.java]
                    assertSame(state, recreated)
                    recreated.completeDownload(true)
                }
                compose.waitUntil(5000) { completed.get() != null }
                assertEquals(true, completed.get())
                assertEquals(1, own().size)
                compose.onNodeWithText("Model comparison").assertIsDisplayed()
            }
        } finally {
            model?.benchmark?.store?.let { store -> added.filter { id -> store.recordings().any { it.id == id } }.forEach(store::deleteRecording) }
            source.delete()
        }
    }

    @Test fun savedComparisonShowsEachModelsMistakes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val models = BenchmarkModel.all().take(2)
        val clip = BenchmarkClip("test", "original", "canonical", 16000, "hello world", "reference")
        val report = BenchmarkReport(status = "completed", clips = listOf(clip),
            selectedModelIds = models.map { it.id }, installedBefore = emptyList())
        models.forEachIndexed { index, model ->
            val transcript = if (index == 0) "hello world" else "hello word"
            report.cases.add(BenchmarkCaseResult(model.id, status = "completed", initializationNs = 1000000L,
                observations = mutableListOf(DecodeObservation("test", "first", 0, 2000000L,
                    transcript, BenchmarkScoring.score(clip.reference, transcript)))))
        }
        val store = BenchmarkStore(File(context.filesDir, "model-benchmarks"))
        store.save(report)
        try {
            ActivityScenario.launch<ModelComparisonActivity>(Intent(context, ModelComparisonActivity::class.java)).use { scenario ->
                lateinit var model: BenchmarkViewModel
                scenario.onActivity { model = ViewModelProvider(it)[BenchmarkViewModel::class.java] }
                compose.waitUntil(10000) { !model.busy }
                scenario.onActivity { model.show(report) }
                compose.onNodeWithText(models[0].name).performScrollTo().performClick()
                compose.onNodeWithText("Every word is right.").assertIsDisplayed()
                compose.onNodeWithText(models[0].name).performClick()
                compose.onNodeWithText(models[1].name).performScrollTo().performClick()
                compose.onNodeWithText("hello world word").performScrollTo().assertIsDisplayed()
                compose.onNodeWithContentDescription("hello (heard word, you said world)").assertExists()
                assertTrue(store.markdown(store.load(report.runId)).contains("hello word"))
            }
        } finally { store.delete(report.runId) }
    }

    @Test fun oneRecordingIsReusedForAnotherComparisonAndOutlivesTheResults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = BenchmarkStore(File(context.filesDir, "model-benchmarks"))
        val samples = floatArrayOf(-0.5f, 0f, 0.5f)
        // As an older version stored it: inside the comparison.
        val source = BenchmarkReport(clips = emptyList(), selectedModelIds = listOf("whistle"), installedBefore = emptyList())
        val clip = BenchmarkClip("clip-reuse-test", "source", store.saveAudio(source.runId, "clip-reuse-test", samples),
            samples.size, "Saved spoken words", "reference", language = "fr")
        store.originalFile(source.runId, clip.id).writeBytes(byteArrayOf(1, 2, 3))
        store.save(source.copy(status = "completed", clips = listOf(clip), cases = mutableListOf(BenchmarkCaseResult("whistle", status = "completed"))))
        try {
            ActivityScenario.launch<ModelComparisonActivity>(Intent(context, ModelComparisonActivity::class.java)).use { scenario ->
                lateinit var model: BenchmarkViewModel
                scenario.onActivity { model = ViewModelProvider(it)[BenchmarkViewModel::class.java] }
                compose.waitUntil(30000) { !model.busy }
                assertTrue(model.recordings.any { it.id == clip.id })
                scenario.onActivity { model.show(store.load(source.runId)) }
                compose.onNodeWithText("Try other models, same recording").performScrollTo().performClick()
                compose.onNodeWithText("Pick models").assertIsDisplayed()
                assertNull(model.report)
                assertEquals("fr", model.language)
                assertEquals(listOf(clip.id), model.clips.map { it.id })
                scenario.onActivity { model.deleteReport(store.load(source.runId)) }
                compose.waitUntil(10000) { !model.busy }
                assertFalse(File(store.root, source.runId).exists())
                assertArrayEquals(samples, store.readAudio(BenchmarkStore.RECORDINGS_ID, model.clips.single()), 0f)
                assertArrayEquals(byteArrayOf(1, 2, 3), store.originalFile(BenchmarkStore.RECORDINGS_ID, clip.id).readBytes())
            }
        } finally {
            if (File(store.root, source.runId).exists()) store.delete(source.runId)
            if (store.recordings().any { it.id == clip.id }) store.deleteRecording(clip.id)
        }
    }
}
