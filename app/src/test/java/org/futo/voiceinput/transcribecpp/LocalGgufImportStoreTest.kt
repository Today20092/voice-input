package org.futo.voiceinput.transcribecpp

import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.recognition.CatalogValidator
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.TranscriptionBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

class LocalGgufImportStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root
    private var metadata = TranscribeCppMetadata(
        isAsr = true, arch = "whisper", name = "Whisper Tiny", license = "mit",
        repoUrl = "https://huggingface.co/example/tiny", languages = listOf("en", "ar", "en", "Klingon!"),
        supportsLanguageDetect = true, maxAudioMs = 30_000L)
    private val imports by lazy { LocalGgufImportStore(root) { metadata } }

    private suspend fun importModel(name: String = "Tiny.gguf", content: String = "weights"): RecognitionModel =
        (imports.importStream(name) { content.byteInputStream() } as LocalGgufImportResult.Imported).model

    @Test fun importedModelIsInstalledDescribedAndFoundAgain() = runBlocking {
        val model = importModel("C:\\x/../Tiny Model (1).GGUF")
        assertTrue(model.localImported)
        assertEquals("transcribe_cpp", model.engine)
        assertEquals("transcribe_cpp", model.runtimeId)
        assertEquals("local-gguf", model.cardId)
        assertEquals("Whisper Tiny", model.displayName)
        assertEquals("Tiny-Model-1.gguf", model.artifacts.single().name)
        assertEquals("https://local.invalid/Tiny-Model-1.gguf", model.artifacts.single().url)
        assertEquals(7L, model.artifacts.single().sizeBytes)
        assertEquals(model.artifacts.single().sha256.take(12), model.version)
        assertEquals("30", model.runtimeConfig["chunkSeconds"].toString())
        assertEquals(LanguagePolicy.SelectOrAuto(listOf("en", "ar"), "auto"), model.languagePolicy)
        assertEquals(TranscriptionBehavior.FINAL_ONLY, model.transcription)
        assertEquals(model.id, model.directoryName)
        assertTrue(CatalogValidator.ID.matches(model.id))
        assertTrue(CatalogValidator().hasValidRuntimeConfig(model))
        assertTrue(CatalogValidator().isCompatible(model))

        val directory = File(root, model.directoryName)
        assertEquals("weights", File(directory, "Tiny-Model-1.gguf").readText())
        assertEquals(setOf("Tiny-Model-1.gguf", ".model_manifest.json", ".download_complete"),
            directory.list().orEmpty().toSet())
        assertEquals(listOf(model.directoryName), root.list().orEmpty().toList())
        assertEquals(listOf(model), imports.scanInstalled())
        assertEquals(listOf(model), RecognitionModelStore(root).scanInstalledManifests())
    }

    @Test fun namesAreAlwaysSafeAndDifferentFilesStayApart() = runBlocking {
        val first = importModel("نموذج.gguf", "one")
        val second = importModel("نموذج.gguf", "two")
        val long = importModel("A".repeat(300) + ".bin", "three")
        assertNotEquals(first.id, second.id)
        assertEquals("model.gguf", first.artifacts.single().name)
        assertTrue(listOf(first, second, long).all { CatalogValidator.ID.matches(it.id) })
        assertEquals(3, imports.scanInstalled().size)
    }

    @Test fun importingTheSameFileAgainKeepsTheInstalledFile() = runBlocking {
        val model = importModel()
        val file = File(root, "${model.directoryName}/Tiny.gguf")
        assertTrue(file.setLastModified(1_000_000L))
        assertEquals(model, importModel())
        assertEquals(1_000_000L, file.lastModified())

        file.writeText("damaged")
        assertEquals(model, importModel())
        assertEquals("weights", file.readText())
    }

    @Test fun languagesDecideHowOneIsChosen() = runBlocking {
        suspend fun policy(codes: List<String>, detects: Boolean): LanguagePolicy {
            metadata = metadata.copy(languages = codes, supportsLanguageDetect = detects)
            return importModel(content = "$codes$detects").languagePolicy
        }
        assertEquals(LanguagePolicy.Fixed("ar"), policy(listOf("ar"), false))
        assertEquals(LanguagePolicy.SelectRequired(listOf("de", "en"), "en"), policy(listOf("de", "en"), false))
        assertEquals(LanguagePolicy.SelectRequired(listOf("de", "fr"), "de"), policy(listOf("de", "fr"), false))
        assertEquals(LanguagePolicy.AutoOnly(listOf("und")), policy(emptyList(), true))
    }

    @Test fun streamingModelsAreLiveAndMissingDetailsHaveDefaults() = runBlocking {
        metadata = TranscribeCppMetadata(isAsr = true, supportsStreaming = true, repoUrl = "http://example.com")
        val model = importModel("my model.gguf")
        assertEquals(TranscriptionBehavior.LIVE, model.transcription)
        assertEquals("my model", model.displayName)
        assertEquals("See model source", model.licenseAttribution)
        assertNull(model.infoUrl)
        assertNull(model.runtimeConfig["chunkSeconds"])
        assertEquals(listOf(model), imports.scanInstalled())
    }

    @Test fun refusedFilesLeaveNothingBehind() = runBlocking {
        File(root, ".local-gguf-interrupted.import").writeText("old copy")
        metadata = TranscribeCppMetadata(isAsr = false)
        val broken = object : InputStream() { override fun read(): Int = throw IOException("disk full") }
        val results = listOf(
            imports.importStream("notes.gguf") { "text".byteInputStream() },
            imports.importStream("broken.gguf") { broken },
            imports.importStream("missing.gguf") { null },
            LocalGgufImportStore(root) { error("probe failed") }.importStream("a.gguf") { "x".byteInputStream() })
        assertTrue(results.all { it is LocalGgufImportResult.Rejected })
        assertEquals("This file is not a supported ASR GGUF model.", (results[0] as LocalGgufImportResult.Rejected).reason)
        assertTrue(root.list().orEmpty().isEmpty())
        assertTrue(imports.scanInstalled().isEmpty())
    }

    @Test fun onlyImportedModelsCanBeDeletedHere() = runBlocking {
        val model = importModel()
        assertFalse(imports.delete(model.copy(localImported = false)))
        assertFalse(imports.delete(model.copy(directoryName = "whistle")))
        assertEquals(listOf(model), imports.scanInstalled())
        assertTrue(imports.delete(model))
        assertFalse(File(root, model.directoryName).exists())
    }
}
