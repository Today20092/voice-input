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

    private fun row(name: String, wrong: Int?, wait: Double?, ram: Double? = null, bytes: Long? = null) = ComparisonResultSummary(
        BenchmarkCaseResult(name, status = "completed"), name, bytes, null, null, null, ram, wait, wrong, 100)

    @Test fun eachPrioritySuggestsItsOwnModel() {
        val rows = listOf(row("slow", 0, 4500.0, 900.0, 600), row("good", 2, 900.0, 300.0, 70), row("quick", 5, 200.0, 500.0, 200),
            row("light", 10, 400.0, 200.0, 90), row("unmeasured", 9, 500.0, null, 10), row("bad", 11, 50.0, 100.0, 5))
        val pick = bestPick(rows)!!
        assertEquals(listOf("good", "slow", "quick", "light"), Priority.entries.map { pick.suggest(it, rows).name })
        assertEquals("bad is faster, but got more than 1 word in 10 wrong.", leftOut(Priority.FAST, rows))
        assertEquals("bad is lighter, but got more than 1 word in 10 wrong.", leftOut(Priority.LIGHT, rows))
        assertNull(leftOut(Priority.BALANCED, rows)); assertNull(leftOut(Priority.FAST, rows - rows.last()))
        val unmeasured = listOf(row("big", 0, 100.0, null, 90), row("small", 0, 200.0, null, 10))
        assertEquals("file size decides without memory", "small", bestPick(unmeasured)!!.suggest(Priority.LIGHT, unmeasured).name)
        val poor = listOf(row("a", 30, 900.0), row("b", 60, 100.0))
        assertEquals("fast nonsense is no suggestion", "a", bestPick(poor)!!.suggest(Priority.FAST, poor).name)
    }

    @Test fun theTradeOffNamesOnlyWhatChanges() {
        val base = row("Base", 2, 900.0, 300.0)
        assertEquals("Compared with Base: 1 more mistake, 0.5 s less waiting, 210 MB more memory.", tradeOff(row("a", 3, 400.0, 500.0), base).replace("0,5", "0.5"))
        assertEquals("Compared with Base: 2 fewer mistakes.", tradeOff(row("b", 0, 920.0), base))
        assertEquals("Compared with Base: the same number of mistakes.", tradeOff(row("c", 2, 900.0, 301.0), base))
    }

    @Test fun lowestIsBestOnEveryLineAndEqualModelsAreAllBest() {
        assertEquals(listOf(1f, 0.5f, 0f), listOf(1.0, 2.0, 3.0).map { linePosition(it, listOf(1.0, 2.0, 3.0)) })
        assertEquals(1f, linePosition(4.0, listOf(4.0, 4.0)), 0f)
    }

    @Test fun balancedWeighsMistakesAgainstTheWait() {
        val rows = listOf(row("slow", 0, 4500.0), row("good", 2, 900.0), row("quick", 5, 200.0), row("unknown", null, 100.0))
        assertEquals("good", bestPick(rows)!!.best.name)
        // Measured on a phone: 0.6 s less waiting is not worth 6 more mistakes.
        assertEquals("medium", bestPick(listOf(row("small", 12, 600.0), row("medium", 2, 1200.0)))!!.best.name)
        assertTrue(bestPick(rows)!!.close.isEmpty())
        assertEquals(listOf("slow", "good", "quick", "unknown"), rows.shuffled().bestFirst().map { it.name })
    }

    @Test fun oneWordApartIsTooCloseToCallAndEqualMistakesPreferTheShorterWait() {
        val pick = bestPick(listOf(row("a", 3, 700.0), row("b", 3, 300.0), row("c", 4, 100.0), row("d", 5, 50.0)))!!
        assertEquals("b", pick.best.name)
        assertEquals(listOf("c", "a"), pick.close.map { it.name })
    }

    @Test fun oneModelIsNoChoice() {
        assertNull(bestPick(listOf(row("a", 1, 300.0), row("b", null, 200.0))))
    }
}
