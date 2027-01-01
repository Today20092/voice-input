package org.futo.voiceinput.tinyasr

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream

class TinyAsrTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun wordsAreJoinedAcrossPiecesUnlessTheRuntimeSaysNotTo() {
        assertEquals("", tinyAsrText(""))
        assertEquals("", tinyAsrText("[]\n"))
        assertEquals("Hello, \"world\" again.", tinyAsrText(
            """[{"text":"Hello,","start":0.52,"end":0.9},{"text":"\"wor","start":1.00,"end":1.20},{"text":"ld\"","start":1.20,"end":1.30,"join":true}]""" +
                "\n" + """[{"text":"again.","start":2.00,"end":2.40}]""" + "\n"))
        assertEquals("مرحبا بك", tinyAsrText("""[{"text":"مرحبا","start":0.00,"end":0.50},{"text":"بك","start":0.50,"end":0.90}]"""))
    }

    @Test fun liveTextReplacesPartialsAndTheFinalTextKeepsOnlyCommittedWords() = runBlocking {
        val engine = FakeEngine()
        val backend = TinyAsrBackend(TinyAsrModels.selected("en-es-it-pt").model)
        backend.load("es") { engine }
        val partials = mutableListOf<String>()
        backend.startStreaming(partials::add)
        engine.events.forEach { _ -> backend.acceptAudio(floatArrayOf(0f)) }

        assertEquals("Hello there. Bye.", backend.finishStreaming())
        assertEquals(listOf("Hel", "Hello the", "Hello there. By"), partials)
        assertEquals(listOf("start es", "push", "push", "push", "push", "finish", "end"), engine.calls)
        assertEquals("es", backend.detectedLanguage)

        // The next recording starts empty.
        backend.startStreaming({})
        assertEquals("Bye.", backend.finishStreaming())
        backend.close()
        assertEquals("close", engine.calls.last())
    }

    @Test fun aFailedOrCancelledSessionIsEndedAndCannotHang() = runBlocking {
        val engine = FakeEngine(failure = "decoder failed")
        val backend = TinyAsrBackend(TinyAsrModels.selected("ar").model)
        backend.load("ar") { engine }
        backend.startStreaming({})
        backend.acceptAudio(floatArrayOf(0f))
        assertEquals("decoder failed", runCatching { backend.finishStreaming() }.exceptionOrNull()?.message)
        assertEquals("end", engine.calls.last())

        backend.startStreaming({})
        backend.close()
        assertEquals(listOf("end", "close"), engine.calls.takeLast(2))
    }

    private class FakeEngine(private val failure: String? = null) : TinyAsrEngine {
        val calls = mutableListOf<String>()
        val events = listOf(
            """[{"type":"partial","open":[],"tail":[{"text":"Hel","start":0.10,"end":0.20}]}]""",
            """[{"type":"partial","open":[{"text":"Hello","start":0.10,"end":0.40}],"tail":[{"text":"the","start":0.50,"end":0.60}]}]""",
            """[]""",
            """[{"type":"eou","at":1.10,"p":0.930},{"type":"commit","words":[{"text":"Hello","start":0.10,"end":0.40},{"text":"there.","start":0.50,"end":0.90}]},""" +
                """{"type":"partial","open":[],"tail":[{"text":"By","start":1.20,"end":1.30}]}]"""
        )
        private val remaining = events.toMutableList()

        override fun transcribe(samples: FloatArray, language: String) = "[]"
        override fun startSession(language: String) { calls += "start $language" }
        override fun push(samples: FloatArray): String {
            calls += "push"
            failure?.let { error(it) }
            return remaining.removeAt(0)
        }
        override fun finishSession(): String {
            calls += "finish"
            return """[{"type":"commit","words":[{"text":"Bye.","start":1.20,"end":1.50}]},{"type":"partial","open":[],"tail":[]}]"""
        }
        override fun endSession() { calls += "end" }
        override fun close() { calls += "close" }
    }

    @Test fun savedLanguageFallsBackToOneThePackHas() {
        assertEquals("es", TinyAsrModels.selected("en-es-it-pt").language("es"))
        assertEquals("fr", TinyAsrModels.selected("fr-de").language("es"))
        assertEquals("ar", TinyAsrModels.selected("ar").language("en"))
        assertEquals("en-es-it-pt", TinyAsrModels.selected("removed").model.variantId)
        assertEquals("English, Spanish, Italian and Portuguese",
            TinyAsrModels.selected(null).model.recognitionLanguages)
    }

    @Test fun filesComeFromTheConfigurationAndAreUnpackedOnlyWhileLoading() {
        val pack = temporary.newFolder("pack")
        val cache = temporary.newFolder("cache")
        for (name in listOf("speech.gz", "voice.gz")) {
            GZIPOutputStream(File(pack, name).outputStream()).use { it.write(name.toByteArray()) }
        }
        // The configuration names the files, whatever order the artifacts have.
        val model = TinyAsrModels.selected("ar").model.copy(runtimeConfig = buildJsonObject {
            put("modelFile", "voice.gz")
            put("vadFile", "speech.gz")
        })
        assertEquals("voice.gz speech.gz",
            model.withUnpackedTinyAsr(pack, cache) { weights, vad -> "${weights.readText()} ${vad.readText()}" })
        assertTrue(cache.list().orEmpty().isEmpty())
        runCatching { model.withUnpackedTinyAsr(pack, cache) { _, _ -> error("load failed") } }
        assertTrue(cache.list().orEmpty().isEmpty())
    }
}
