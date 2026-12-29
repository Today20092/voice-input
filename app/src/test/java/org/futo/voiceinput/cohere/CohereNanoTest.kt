package org.futo.voiceinput.cohere

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CohereNanoTest {
    @Test fun autoDetectAsksForNoLanguage() {
        assertNull(CohereNanoModel.requestedLanguage("auto"))
        assertEquals("ar", CohereNanoModel.requestedLanguage("ar"))
        assertEquals("en", CohereNanoModel.requestedLanguage("xx"))
    }

    @Test fun fasterLibraryNeedsBothCpuFeatures() {
        assertEquals("cohere_nano_dotprod", cohereNanoLibrary("processor\t: 0\nFeatures\t: fp asimd fphp asimdhp asimddp\n"))
        assertEquals("cohere_nano_baseline", cohereNanoLibrary("Features\t: fp asimd asimddp\n"))
        assertEquals("cohere_nano_baseline", cohereNanoLibrary(""))
    }
}
