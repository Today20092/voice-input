package org.futo.voiceinput.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class EndOfSpeechProfileTest {
    @Test
    fun profilesProvideDistinctSilenceThresholds() {
        assertEquals(33, EndOfSpeechProfile.Fast.silenceFrames)
        assertEquals(66, EndOfSpeechProfile.Balanced.silenceFrames)
        assertEquals(100, EndOfSpeechProfile.Patient.silenceFrames)
    }

    @Test
    fun autoStopNeedsBothSwitchesOnlyForParakeet() {
        assertEquals(EndOfSpeechProfile.Fast, autoStop(true, parakeetSelected = false, parakeetVad = false, "fast"))
        assertEquals(null, autoStop(true, parakeetSelected = true, parakeetVad = false, "fast"))
        assertEquals(EndOfSpeechProfile.Fast, autoStop(true, parakeetSelected = true, parakeetVad = true, "fast"))
        assertEquals(null, autoStop(false, parakeetSelected = false, parakeetVad = true, "fast"))
    }

    @Test
    fun unknownStoredProfileFallsBackToBalanced() {
        assertEquals(EndOfSpeechProfile.Balanced, "unknown".toEndOfSpeechProfile())
    }
}
