package org.futo.voiceinput.benchmark

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BenchmarkPersistenceTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun inputsResultsAndInterruptedStatusSurviveReopening() {
        val store = BenchmarkStore(temporary.root)
        val report = BenchmarkReport(clips = emptyList(), selectedModelIds = listOf("one", "two"), installedBefore = listOf("one"))
        val samples = floatArrayOf(0.25f, -0.5f)
        val hash = store.saveAudio(report.runId, "clip", samples)
        val clip = BenchmarkClip("clip", "source", hash, samples.size, "hello", "reference")
        val running = report.copy(status = "running", clips = listOf(clip))
        val completed = BenchmarkCaseResult("one", status = "completed", initializationNs = 100)
        completed.observations.add(DecodeObservation("clip", "first", 0, 50, "hello", BenchmarkScoring.score("hello", "hello")))
        running.cases.add(completed)
        running.cases.add(BenchmarkCaseResult("two"))
        store.save(running)
        val reopened = BenchmarkStore(temporary.root)
        val recovered = reopened.recoverInterrupted().single()
        assertEquals("interrupted", recovered.status)
        assertEquals("completed", recovered.cases[0].status)
        assertEquals(completed, recovered.cases[0])
        assertEquals("interrupted", recovered.cases[1].status)
        assertArrayEquals(samples, reopened.readAudio(report.runId, clip), 0f)
        assertTrue(reopened.json(recovered).contains("hello"))
        assertTrue(reopened.markdown(recovered).contains("Contains reference text"))
        reopened.audioFile(report.runId, "clip").writeBytes(ByteArray(8))
        try { reopened.readAudio(report.runId, clip); fail("Changed input accepted") } catch (_: IllegalStateException) { }
    }
    @Test fun invalidRunOrClipCannotEscapePrivateRoot() {
        val store = BenchmarkStore(temporary.root)
        try { store.directory("../outside"); fail("Invalid run accepted") } catch (_: IllegalArgumentException) { }
        val report = BenchmarkReport(clips = emptyList(), selectedModelIds = emptyList(), installedBefore = emptyList())
        try { store.audioFile(report.runId, "../outside"); fail("Invalid clip accepted") } catch (_: IllegalArgumentException) { }
    }

    @Test fun exportedWordsStayLiteralEvenWhenTheyContainMarkdownOrHtml() {
        val words = "```\n<img src=\"https://example.org/pixel\">"
        val clip = BenchmarkClip("clip", "source", "canonical", 16000, words, "reference")
        val report = BenchmarkReport(clips = listOf(clip), selectedModelIds = emptyList(), installedBefore = emptyList())
        assertTrue(BenchmarkStore(temporary.root).markdown(report).contains("````\n$words\n````"))
    }

    private fun BenchmarkStore.runWith(id: String, samples: FloatArray, createdAtMs: Long, cases: MutableList<BenchmarkCaseResult>): BenchmarkReport {
        val run = BenchmarkReport(createdAtMs = createdAtMs, clips = emptyList(), selectedModelIds = listOf("one"), installedBefore = emptyList(), cases = cases)
        originalFile(run.runId, id).writeBytes(byteArrayOf(1, 2, 3))
        return run.copy(clips = listOf(BenchmarkClip(id, "source", saveAudio(run.runId, id, samples), samples.size, "hello $id", "reference")),
            status = if (cases.isEmpty()) "prepared" else "completed").also(::save)
    }

    @Test fun earlierRecordingsMoveToTheKeptOnesAndOutliveTheirResults() {
        val store = BenchmarkStore(temporary.root)
        val samples = floatArrayOf(0.25f, -0.5f)
        val finished = store.runWith("clip-a", samples, 10, mutableListOf(BenchmarkCaseResult("one", status = "completed")))
        val copy = store.runWith("clip-b", samples, 20, mutableListOf(BenchmarkCaseResult("one", status = "completed")))
        val draft = store.runWith("clip-c", floatArrayOf(1f), 30, mutableListOf())
        val usb = store.runWith("01-everyday", floatArrayOf(0.5f), 40, mutableListOf())
        repeat(2) { store.adoptRecordings() }
        assertEquals("the same sound is kept once, newest first", listOf("clip-c", "clip-b"), store.recordings().map { it.id })
        assertEquals(listOf(30L, 20L), store.recordings().map { it.createdAtMs })
        assertEquals(setOf(finished.runId, copy.runId, usb.runId), store.reports().map { it.runId }.toSet())
        assertFalse(store.audioFile(finished.runId, "clip-a").exists())
        assertTrue(store.audioFile(usb.runId, "01-everyday").exists())
        assertArrayEquals(samples, store.inputAudio(finished.runId, finished.clips.single()), 0f)
        assertArrayEquals(floatArrayOf(0.5f), store.inputAudio(usb.runId, usb.clips.single()), 0f)
        store.delete(copy.runId)
        assertArrayEquals(samples, store.inputAudio(finished.runId, finished.clips.single()), 0f)
        assertArrayEquals(byteArrayOf(1, 2, 3), store.originalFile(BenchmarkStore.RECORDINGS_ID, "clip-b").readBytes())
        store.deleteRecording("clip-b")
        assertEquals(listOf("clip-c"), store.recordings().map { it.id })
        assertFalse(store.originalFile(BenchmarkStore.RECORDINGS_ID, "clip-b").exists())
        try { store.inputAudio(finished.runId, finished.clips.single()); fail("Deleted audio accepted") } catch (_: IllegalStateException) { }
    }

    @Test fun damagedAudioAndADamagedListAreNeverOverwritten() {
        val store = BenchmarkStore(temporary.root)
        val run = store.runWith("clip-a", floatArrayOf(0.25f), 10, mutableListOf())
        store.audioFile(run.runId, "clip-a").writeBytes(ByteArray(4))
        store.adoptRecordings()
        assertTrue(store.recordings().isEmpty())
        assertTrue(store.audioFile(run.runId, "clip-a").exists())
        val list = java.io.File(store.directory(BenchmarkStore.RECORDINGS_ID), "report.json").apply { writeText("{") }
        assertTrue(runCatching { store.adoptRecordings() }.isFailure)
        assertEquals("{", list.readText())
    }
}
