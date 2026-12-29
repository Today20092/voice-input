package org.futo.voiceinput.benchmark

import java.util.Locale

internal enum class ResultMetric(val label: String, val unit: String) {
    SPEED("Speed", "ms"), ACCURACY("Accuracy", "%"), MEMORY("RAM", "MiB"), SIZE("File size", "MB")
}

internal data class ComparisonResultSummary(
    val result: BenchmarkCaseResult, val name: String, val modelBytes: Long?,
    val readyMs: Double?, val startupMs: Double?, val wordErrorPercent: Double?, val ramMiB: Double?,
    /** Usual wait between the end of one recording and its text. Includes loading for a model that reloads every time. */
    val waitMs: Double? = null, val wrongWords: Int? = null, val spokenWords: Int? = null
) {
    fun value(metric: ResultMetric, startup: Boolean): Double? = when (metric) {
        ResultMetric.SPEED -> if (startup) startupMs else readyMs
        ResultMetric.ACCURACY -> wordErrorPercent
        ResultMetric.MEMORY -> ramMiB
        ResultMetric.SIZE -> modelBytes?.div(1e6)
    }
}

internal val BenchmarkCaseResult.loadsEveryPass: Boolean
    get() = modelId == "whistle" || identity["runtime"] == "whistle"

internal fun comparisonSummaries(report: BenchmarkReport, models: List<BenchmarkModel>): List<ComparisonResultSummary> =
    report.cases.map { result ->
        val model = models.firstOrNull { it.id == result.modelId }
        val complete = result.status == "completed" && report.clips.isNotEmpty()
        val repeated = report.clips.map { clip ->
            result.observations.filter { it.clipId == clip.id && it.phase == "warm" && it.elapsedNs >= 0 }.map { it.elapsedNs }
        }
        val total = if (complete && repeated.all { it.size == report.warmRepetitions && it.isNotEmpty() })
            repeated.sumOf { it.medianNs().toDouble() / 1e6 } else null
        val ready = total.takeUnless { result.loadsEveryPass }
        val first = result.observations.firstOrNull { it.clipId == report.clips.firstOrNull()?.id && it.phase == "first" && it.elapsedNs >= 0 }
        val startup = if (complete && first != null) result.initializationNs?.takeIf { it >= 0 }?.let { it / 1e6 + first.elapsedNs / 1e6 } else null
        val scores = report.clips.map { clip ->
            result.observations.firstOrNull { it.clipId == clip.id }?.accuracy?.words?.takeIf { clip.referenceVerified && it.denominator > 0 }
        }
        val measured = scores.filterNotNull().takeIf { complete && it.size == scores.size }
        val wrong = measured?.sumOf { it.substitutions + it.deletions + it.insertions }
        val spoken = measured?.sumOf { it.denominator }
        ComparisonResultSummary(result, model?.name ?: result.identity["name"] ?: result.modelId, model?.storageBytes,
            ready, startup, if (wrong != null && spoken != null) 100.0 * wrong / spoken else null,
            if (complete && !result.loadsEveryPass) result.sampledPeakPssKb?.takeIf { it >= 0 }?.div(1024.0) else null,
            total?.div(report.clips.size), wrong, spoken)
    }

internal const val QUICK_MS = 1000.0

/**
 * The model to suggest: fewest wrong words among those that answer within a second, then the shorter wait. [close] holds
 * models at most one word behind it, too few to tell them apart. [slower] made fewer mistakes but took longer than that.
 * [quick] is false when no model was that fast.
 */
internal data class BestPick(
    val best: ComparisonResultSummary, val close: List<ComparisonResultSummary>, val slower: ComparisonResultSummary?, val quick: Boolean
)

/** Null when there is nothing to choose between: fewer than two models with a score and a time. */
internal fun bestPick(rows: List<ComparisonResultSummary>): BestPick? {
    val measured = rows.filter { it.wrongWords != null && it.waitMs != null }
    if (measured.size < 2) return null
    val quick = measured.filter { it.waitMs!! <= QUICK_MS }
    val ranked = quick.ifEmpty { measured }.sortedWith(compareBy({ it.wrongWords }, { it.waitMs }))
    val best = ranked.first()
    return BestPick(best, ranked.drop(1).filter { it.wrongWords!! - best.wrongWords!! <= 1 },
        measured.bestFirst().first().takeIf { it.wrongWords!! < best.wrongWords!! }, quick.isNotEmpty())
}

/** Fewest wrong words first, then the shorter wait. Models without a result go last. */
internal fun List<ComparisonResultSummary>.bestFirst(): List<ComparisonResultSummary> = sortedWith(
    compareBy<ComparisonResultSummary> { it.result.status != "completed" }.thenBy(nullsLast()) { it.wrongWords }.thenBy(nullsLast()) { it.waitMs })

internal fun waitText(ms: Double): String = if (ms < 95) "<0.1 s" else String.format(Locale.getDefault(), "%.1f s", ms / 1000)

internal fun resultNumber(value: Double?): String = value?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "—"
