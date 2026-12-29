package org.futo.voiceinput.benchmark

import java.util.Locale
import kotlin.math.abs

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

internal val ComparisonResultSummary.measured: Boolean get() = wrongWords != null && waitMs != null

/**
 * Mistakes and wait as one number, lower is better: one second of waiting counts as much as 2 wrong words in 100.
 * A fixed limit on the wait would pick a model with many mistakes over a good one that is a moment slower.
 */
private val ComparisonResultSummary.cost: Double get() = 100.0 * wrongWords!! / spokenWords!! + 2 * waitMs!! / 1000

/** The balanced model. [close] holds the models at most one wrong word behind it, too few to tell them apart. */
internal data class BestPick(val best: ComparisonResultSummary, val close: List<ComparisonResultSummary>)

/** Null when there is nothing to choose between: fewer than two models with a score and a time. */
internal fun bestPick(rows: List<ComparisonResultSummary>): BestPick? {
    val ranked = rows.filter { it.measured }.sortedBy { it.cost }
    if (ranked.size < 2) return null
    val best = ranked.first()
    return BestPick(best, ranked.drop(1).filter { it.cost - best.cost <= 100.0 / best.spokenWords!! })
}

/** What the person cares about most. Each one leads to a suggested model. */
internal enum class Priority(val label: String) {
    BALANCED("Balanced"), ACCURATE("Fewest mistakes"), FAST("Fastest"), LIGHT("Light on phone")
}

/** Up to one wrong word in ten. A model above that is never suggested only because it is fast or light. */
internal val ComparisonResultSummary.fewMistakes: Boolean get() = wrongWords!! * 10 <= spokenWords!!

// Memory that is not measured is not a small number, so those models come after the measured ones.
private val fastest = compareBy<ComparisonResultSummary>({ it.waitMs }, { it.wrongWords })
private val lightest = compareBy<ComparisonResultSummary, Double?>(nullsLast()) { it.ramMiB }.thenBy(nullsLast()) { it.modelBytes }

/** The model to suggest for [priority], from rows that hold at least a score and a time. */
internal fun BestPick.suggest(priority: Priority, rows: List<ComparisonResultSummary>): ComparisonResultSummary {
    val usable = rows.filter { it.fewMistakes }
    return when (priority) {
        Priority.BALANCED -> best
        Priority.ACCURATE -> rows.bestFirst().first()
        Priority.FAST -> usable.minWithOrNull(fastest)
        Priority.LIGHT -> usable.minWithOrNull(lightest)
    } ?: best
}

/** Why a model that is faster or lighter than the suggested one was left out, or null. */
internal fun leftOut(priority: Priority?, rows: List<ComparisonResultSummary>): String? {
    val (first, what) = when (priority) {
        Priority.FAST -> rows.minWith(fastest) to "faster"
        Priority.LIGHT -> rows.minWith(lightest) to "lighter"
        else -> return null
    }
    return if (first.fewMistakes || rows.none { it.fewMistakes }) null else "${first.name} is $what, but got more than 1 word in 10 wrong."
}

/** What changes when [row] is used instead of [other], for example "2 more mistakes, 0.5 s less waiting." */
internal fun tradeOff(row: ComparisonResultSummary, other: ComparisonResultSummary): String {
    val wrong = row.wrongWords!! - other.wrongWords!!
    val wait = Math.round((row.waitMs!! - other.waitMs!!) / 100)
    val memory = if (row.ramMiB != null && other.ramMiB != null) ((row.ramMiB - other.ramMiB) * MIB).toLong() else 0L
    fun word(more: Boolean) = if (more) "more" else "less"
    val parts = listOfNotNull(
        if (wrong == 0) "the same number of mistakes" else "${abs(wrong)} ${if (wrong > 0) "more" else "fewer"} ${if (abs(wrong) == 1) "mistake" else "mistakes"}",
        if (wait == 0L) null else String.format(Locale.getDefault(), "%.1f s %s waiting", abs(wait) / 10.0, word(wait > 0)),
        if (abs(memory) < 10_000_000) null else "${megabytes(abs(memory))} ${word(memory > 0)} memory")
    return "Compared with ${other.name}: ${parts.joinToString()}."
}

internal const val MIB = 1048576.0

/** Fewest wrong words first, then the shorter wait. Models without a result go last. */
internal fun List<ComparisonResultSummary>.bestFirst(): List<ComparisonResultSummary> = sortedWith(
    compareBy<ComparisonResultSummary> { it.result.status != "completed" }.thenBy(nullsLast()) { it.wrongWords }.thenBy(nullsLast()) { it.waitMs })

internal fun waitText(ms: Double): String = if (ms < 95) "<0.1 s" else String.format(Locale.getDefault(), "%.1f s", ms / 1000)

internal fun resultNumber(value: Double?): String = value?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "—"
