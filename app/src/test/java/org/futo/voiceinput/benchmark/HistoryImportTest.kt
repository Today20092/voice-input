package org.futo.voiceinput.benchmark

import java.io.File
import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.history.AudioHistoryStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryImportTest {
    @get:Rule val temporary = TemporaryFolder()
    private val history by lazy { AudioHistoryStore(temporary.newFolder("history")) }
    private val store by lazy { BenchmarkStore(temporary.newFolder("comparison")) }

    private fun saved(samples: Int = 16000, first: Short = 1, text: String? = null): String {
        val pcm = ShortArray(samples).also { it[0] = first }
        val capture = history.begin().apply { append(pcm, pcm.size); close() }
        text?.let { history.saveTranscript(capture.id, it) }
        return capture.id
    }

    private fun add(vararg ids: String, room: Int = 8) = store.addFromHistory(history, ids.toList(), "en", room)

    @Test fun theCopyLeavesTheOriginalUnchangedAndSurvivesItsDeletion() {
        val id = saved(first = Short.MIN_VALUE, text = " hello there ")
        val pcm = history.readPcm(id)
        val result = add(id)
        assertNull(result.problem)
        val clip = result.added.single()
        assertArrayEquals(pcm, history.readPcm(id))
        assertEquals(" hello there ", history.transcript(id))
        assertEquals("hello there", clip.reference)
        assertTrue(history.delete(id))
        assertEquals(listOf(clip), store.recordings())
        assertEquals(-1f, store.readAudio(BenchmarkStore.RECORDINGS_ID, clip)[0], 0f)
        assertArrayEquals(BenchmarkStore.wav(pcm), store.originalFile(BenchmarkStore.RECORDINGS_ID, clip.id).readBytes())
    }

    @Test fun addingTheSameRecordingAgainKeepsOneCopy() {
        val id = saved()
        assertEquals(add(id).added, add(id).added)
        assertEquals(1, store.recordings().size)
    }

    @Test fun noMoreThanTheRoomLeftAreAdded() {
        val ids = (1..9).map { saved(first = it.toShort()) }.toTypedArray()
        assertEquals(8, add(*ids).added.size)
        assertTrue(add(ids[8], room = 0).added.isEmpty())
        assertEquals(8, store.recordings().size)
    }

    @Test fun threeMinutesIsTheLongestAccepted() {
        val limit = 16000 * BENCHMARK_MAX_SECONDS
        assertEquals(limit - 1, add(saved(limit - 1)).added.single().sampleCount)
        assertEquals(limit, add(saved(limit, first = 2)).added.single().sampleCount)
        val long = add(saved(limit + 1))
        assertTrue(long.added.isEmpty())
        assertEquals("One recording was not added: longer than 3 minutes.", long.problem)
    }

    @Test fun aRecordingInUseIsBlocked() {
        history.begin().use { capture ->
            capture.append(shortArrayOf(1), 1)
            assertEquals("Still being recorded or transcribed", historyBlock(history.entries().single()))
            assertTrue(add(capture.id).added.isEmpty())
        }
        assertNull(historyBlock(history.entries().single()))
    }

    @Test fun aVanishedRecordingIsReportedAndTheOthersAreStillAdded() {
        val gone = saved()
        val kept = saved(first = 2)
        history.delete(gone)
        val result = add(gone, kept)
        assertEquals(1, result.added.size)
        assertEquals("A recording is no longer in Audio history, so it was not added.", result.problem)
    }

    @Test fun aFailedWriteLeavesNoHalfWrittenClip() {
        val id = saved()
        val folder = store.directory(BenchmarkStore.RECORDINGS_ID)
        // The list cannot be replaced, so the failure comes after both audio files are written.
        File(folder, "report.json.tmp").mkdir()
        val result = add(id)
        assertTrue(result.added.isEmpty())
        assertTrue(result.problem!!.startsWith("Could not copy"))
        assertEquals(emptyList<String>(), folder.listFiles()!!.filter { it.isFile }.map { it.name })
    }

    @Test fun thePreFilledWordsAreNotScoredUntilConfirmed() = runBlocking {
        val clip = add(saved(text = "hello")).added.single()
        assertFalse(clip.referenceVerified)
        val result = BenchmarkCaseResult("model")
        BenchmarkRunner(warmRepetitions = 1).runCase(result, listOf(clip),
            { store.readAudio(BenchmarkStore.RECORDINGS_ID, it) }, {
                object : BenchmarkRecognizer {
                    override suspend fun load() {}
                    override suspend fun transcribe(samples: FloatArray) = "hello"
                    override suspend fun close() {}
                }
            }, {})
        assertTrue(result.observations.isNotEmpty() && result.observations.all { it.accuracy.words == null })
    }
}
