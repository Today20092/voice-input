package org.futo.voiceinput.tinyasr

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
