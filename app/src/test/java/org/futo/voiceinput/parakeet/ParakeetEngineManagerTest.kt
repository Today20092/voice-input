package org.futo.voiceinput.parakeet

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.recognition.RecognitionModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParakeetEngineManagerTest {
    private val model = ParakeetModel.recognitionModel
    private val events = mutableListOf<String>()
    private val scope = CoroutineScope(Dispatchers.Default)

    private suspend fun acquire(model: RecognitionModel, name: String) = ParakeetEngineManager.acquire(model) {
        events += "load $name"
        ParakeetBackend(model, decoder = object : ParakeetDecoder {
            override fun transcribe(samples: FloatArray) = name
            override fun close() { events += "close $name" }
        })
    }

    private suspend fun keepWarm(lease: ParakeetEngineLease) =
        ParakeetEngineManager.release(lease, scope, keepWarm = true, timeoutMs = 60_000L)

    private fun managed(test: suspend () -> Unit) = runBlocking {
        ParakeetEngineManager.forceClose()
        try { test() } finally {
            ParakeetEngineManager.forceClose()
            scope.cancel()
        }
    }

    @Test fun warmModelIsReusedOnlyForTheSameIdAndVersion() = managed {
        keepWarm(acquire(model, "v1"))
        val again = acquire(model, "unused")
        assertEquals("v1", again.transcribe(floatArrayOf(1f)))
        keepWarm(again)
        keepWarm(acquire(model.copy(version = "2"), "v2"))
        keepWarm(acquire(model.copy(id = "other", version = "2"), "other"))
        assertEquals(listOf("load v1", "close v1", "load v2", "close v2", "load other"), events)
        assertTrue(ParakeetEngineManager.isWarm())
    }

    @Test fun recordingKeepsItsModelWhileAnotherOneLoads() = managed {
        val recording = acquire(model, "v1")
        val next = acquire(model.copy(version = "2"), "v2")
        assertEquals("v1", recording.transcribe(floatArrayOf(1f)))
        keepWarm(recording)
        assertEquals(listOf("load v1", "load v2", "close v1"), events)
        assertEquals("v2", next.transcribe(floatArrayOf(1f)))
        ParakeetEngineManager.releaseIdle()
        assertTrue(ParakeetEngineManager.isWarm())
        ParakeetEngineManager.release(next, scope, keepWarm = false)
        assertFalse(ParakeetEngineManager.isWarm())
        assertEquals("close v2", events.last())
    }

    @Test fun replacingFilesReleasesOnlyTheMatchingModel() = managed {
        keepWarm(acquire(model, "v1"))
        ParakeetEngineManager.releaseIfMatching("other")
        assertTrue(ParakeetEngineManager.isWarm())
        ParakeetEngineManager.releaseIfMatching(model.id)
        assertFalse(ParakeetEngineManager.isWarm())
        keepWarm(acquire(model, "again"))
        ParakeetEngineManager.releaseIdle()
        assertEquals(listOf("load v1", "close v1", "load again", "close again"), events)
    }
}
