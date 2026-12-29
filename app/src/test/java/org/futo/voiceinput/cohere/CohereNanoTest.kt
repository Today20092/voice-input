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
}
