package org.futo.voiceinput.benchmark

import android.app.Application
import androidx.compose.runtime.Composable

private const val SAID = "Hey Sam, I'm running about fifteen minutes late. Please start without me, and save me a seat near the window. " +
    "If the package arrives while I'm out, leave it inside the front door. I'll send you a message when I'm on my way home."

/** Every step of the comparison with invented results, for the page pictures. */
internal fun comparisonPageExamples(app: Application): Map<String, @Composable () -> Unit> {
    val clip = BenchmarkClip("clip-1", "o", "c1", 24 * 16000, SAID, "r", createdAtMs = 1_798_500_000_000)
    val spoken = BenchmarkClip("clip-2", "o", "c2", 9 * 16000, "", "r", createdAtMs = 1_798_000_000_000)
    val names = BenchmarkModel.all().filter { it.supportsLanguage("en") && it.id != "whistle" }.take(5)
    val heard = listOf(SAID, SAID.replace("inside", "beside"), SAID.replace("Sam", "Pam").replace("a seat", "seat").replace("send you", "spend your"),
        SAID.replace("fifteen", "fifty").replace("late.", "late now.").replace("window", "widow").replace("package", "packages").replace("home", "own"))
    val waits = listOf(1400L, 900, 500, 90)
    fun case(index: Int) = BenchmarkCaseResult(names[index].id, "completed", initializationNs = 800_000_000, sampledPeakPssKb = listOf(930_000L, 320_000, 510_000, 270_000)[index],
        observations = (0..5).map {
            DecodeObservation(clip.id, if (it == 0) "first" else "warm", it, waits[index] * 1_000_000, heard[index], BenchmarkScoring.score(SAID, heard[index]))
        }.toMutableList())
    fun report(status: String, cases: List<BenchmarkCaseResult>) = BenchmarkReport(status = status, clips = listOf(clip),
        selectedModelIds = names.map { it.id }, installedBefore = emptyList(), cases = cases.toMutableList(), createdAtMs = 1_798_500_000_000)
    val finished = report("completed", heard.indices.map(::case) + BenchmarkCaseResult(names[4].id, "skipped", "Download failed or cancelled"))
    val running = report("running", listOf(case(0), case(1), BenchmarkCaseResult(names[2].id)))

    @Composable fun page(change: BenchmarkViewModel.() -> Unit, content: @Composable (BenchmarkViewModel) -> Unit) {
        val model = androidx.compose.runtime.remember { BenchmarkViewModel(app) }
        // After its own start-up, which finds no recordings here.
        if (!model.busy) androidx.compose.runtime.LaunchedEffect(model) { model.change() }
        content(model)
    }
    val used: BenchmarkViewModel.() -> Unit = {
        recordings = listOf(clip, spoken); ticked = setOf(clip.id); saved = listOf(finished)
        installed = names.take(4).map { it.id }.toSet(); selected = installed
    }
    @Composable fun talk(model: BenchmarkViewModel) = TalkStep(model, SAID, {}, {}, {}, {}, {}, {}, {})
    return mapOf(
        "comparison-1-first-time" to { page({}) { talk(it) } },
        "comparison-1-again" to { page(used) { talk(it) } },
        "comparison-1-history" to { HistoryStep(listOf(
            org.futo.voiceinput.history.AudioHistoryStore.Entry("1-a", 1_798_500_000_000, 24 * 16000L, false, SAID),
            org.futo.voiceinput.history.AudioHistoryStore.Entry("2-b", 1_798_400_000_000, 200 * 16000L, false, SAID),
            org.futo.voiceinput.history.AudioHistoryStore.Entry("3-c", 1_798_300_000_000, 5 * 16000L, true)), 8) {} },
        "comparison-2-models" to { page(used) { ModelsStep(it) {} } },
        "comparison-3-running" to { page({ progress = names[2].name }) { ResultsStep(it, running, {}, {}, {}) } },
        "comparison-3-results" to { page(used) { ResultsStep(it, finished, {}, {}, {}) } },
        "comparison-4-mistakes" to { page(used) { ModelResultPage(it, finished, comparisonSummaries(finished, it.models)[2]) {} } }
    )
}
