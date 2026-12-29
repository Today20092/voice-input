package org.futo.voiceinput.benchmark

import org.junit.Assert.*
import org.junit.Test

class ComparisonResultsTest {
    private val clips = listOf(
        BenchmarkClip("a", "o", "c", 16000, "ten words", "r"),
        BenchmarkClip("b", "o", "c", 16000, "one word", "r")
    )
    private fun observation(id: String, phase: String, ms: Long, words: EditScore) =
        DecodeObservation(id, phase, 1, ms * 1_000_000, "text", Accuracy(words = words))
    private fun result(id: String = "orukeet") = BenchmarkCaseResult(id, status = "completed", initializationNs = 100_000_000,
        sampledPeakPssKb = 204800, observations = mutableListOf(
            observation("a", "first", 20, EditScore(1, 0, 0, 10)),
            observation("a", "warm", 2, EditScore(0, 0, 0, 10)),
            observation("a", "warm", 4, EditScore(0, 0, 0, 10)),
            observation("b", "warm", 6, EditScore(1, 0, 0, 1)),
            observation("b", "warm", 8, EditScore(1, 0, 0, 1))))
    private fun report(result: BenchmarkCaseResult) = BenchmarkReport(clips = clips, selectedModelIds = listOf(result.modelId),
        installedBefore = emptyList(), cases = mutableListOf(result), warmRepetitions = 2)

    @Test fun timingSeparatesLoadedSuiteFromLoadAndFirstRecordingAndWeightsWordErrors() {
        val summary = comparisonSummaries(report(result()), emptyList()).single()
        assertEquals(10.0, summary.readyMs!!, 0.0001)
        assertEquals(120.0, summary.startupMs!!, 0.0001)
        assertEquals(200.0 / 11, summary.wordErrorPercent!!, 0.0001)
        assertEquals(200.0, summary.ramMiB!!, 0.0001)
        assertEquals(2, summary.wrongWords); assertEquals(11, summary.spokenWords)
        assertEquals("average of the two recordings", 5.0, summary.waitMs!!, 0.0001)
    }

    @Test fun workerMetricsAreNotRankedAsLoadedOrAsCompleteProcessMemory() {
        val summary = comparisonSummaries(report(result("whistle")), emptyList()).single()
        assertNull(summary.readyMs)
        assertNull(summary.ramMiB)
        assertEquals("its real wait includes loading", 5.0, summary.waitMs!!, 0.0001)
        assertEquals(120.0, summary.startupMs!!, 0.0001)
        assertNotNull(summary.wordErrorPercent)
    }

    @Test fun incompleteAndUnscoredInputsNeverBecomeZeroOrComparableMeasurements() {
        val partial = result().apply { observations.removeLast() }
        assertNull(comparisonSummaries(report(partial), emptyList()).single().readyMs)
        partial.status = "failed"
        val failed = comparisonSummaries(report(partial), emptyList()).single()
        assertNull(failed.startupMs); assertNull(failed.wordErrorPercent); assertNull(failed.ramMiB)
        val unverified = report(result()).copy(clips = clips.map { it.copy(referenceVerified = false) })
        assertNull(comparisonSummaries(unverified, emptyList()).single().wordErrorPercent)
    }

    @Test fun zeroErrorsAndErrorsOverOneHundredPercentArePreserved() {
        val zero = result().apply { observations.replaceAll { it.copy(accuracy = Accuracy(words = EditScore(0, 0, 0, 1))) } }
        assertEquals(0.0, comparisonSummaries(report(zero), emptyList()).single().wordErrorPercent!!, 0.0)
        val high = result().apply { observations.replaceAll { it.copy(accuracy = Accuracy(words = EditScore(0, 0, 3, 1))) } }
        assertEquals(300.0, comparisonSummaries(report(high), emptyList()).single().wordErrorPercent!!, 0.0)
    }

    private fun row(name: String, wrong: Int?, wait: Double?) = ComparisonResultSummary(
        BenchmarkCaseResult(name, status = "completed"), name, null, null, null, null, null, wait, wrong, 100)

    @Test fun bestHasFewestMistakesAmongModelsThatAnswerWithinASecond() {
        val rows = listOf(row("slow", 0, 1500.0), row("good", 2, 900.0), row("quick", 5, 200.0), row("unknown", null, 100.0))
        assertEquals("good", bestPick(rows)!!.best.name)
        assertTrue(bestPick(rows)!!.quick)
        assertTrue(bestPick(rows)!!.close.isEmpty())
        assertEquals("slow", bestPick(rows)!!.slower?.name)
        assertEquals(listOf("slow", "good", "quick", "unknown"), rows.shuffled().bestFirst().map { it.name })
    }

    @Test fun oneWordApartIsTooCloseToCallAndEqualMistakesPreferTheShorterWait() {
        val pick = bestPick(listOf(row("a", 3, 800.0), row("b", 3, 300.0), row("c", 4, 100.0), row("d", 5, 50.0)))!!
        assertEquals("b", pick.best.name)
        assertEquals(listOf("a", "c"), pick.close.map { it.name })
    }

    @Test fun noQuickModelFallsBackAndOneModelIsNoChoice() {
        val pick = bestPick(listOf(row("a", 1, 3000.0), row("b", 4, 1200.0)))!!
        assertEquals("a", pick.best.name)
        assertFalse(pick.quick)
        assertNull(pick.slower)
        assertNull(bestPick(listOf(row("a", 1, 300.0), row("b", null, 200.0))))
    }
}
