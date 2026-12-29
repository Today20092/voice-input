package org.futo.voiceinput.tinyasr

import org.junit.Assert.assertEquals
import org.junit.Test

class TinyAsrTest {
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
}
