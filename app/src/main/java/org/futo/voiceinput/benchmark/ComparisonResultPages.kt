package org.futo.voiceinput.benchmark

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.*

@Composable
internal fun ResultsStep(
    model: BenchmarkViewModel, report: BenchmarkReport,
    onExport: (markdown: Boolean) -> Unit, onRemoveModels: () -> Unit, onDelete: () -> Unit
) {
    val running = report.status == "downloading" || report.status == "running"
    val rows = comparisonSummaries(report, model.models)
    // A finished run starts at the top again, where the best model appears.
    key(running) { StepPage(null) {
        val total = report.selectedModelIds.size
        val done = report.cases.count { it.status != "running" }
        ComparisonStep(3, if (running) "Model ${minOf(done + 1, total)} of $total" else "Results")
        val pick = if (running) null else bestPick(rows)
        when {
            running -> ContentCard {
                LinearProgressIndicator({ done.toFloat() / total }, Modifier.fillMaxWidth())
                BodyText(if (report.status == "running") "${model.progress} is listening to you." else model.progress,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                BodyText("Keep this screen open. Big models take a few minutes.")
                SecondaryButton("Stop", model::cancel)
            }
            pick != null -> BestModel(model, report.runId, pick, rows.filter { it.measured })
            report.status == "cancelled" || report.status == "interrupted" -> Tip("Stopped before every model was done.")
            report.clips.any { it.reference.isNullOrBlank() || !it.referenceVerified } ->
                Tip("Mistakes are not counted, because a recording has no checked words. Type or confirm them in step 1, then compare again.")
        }
        // The lines above already show every model they can.
        val listed = if (pick == null) rows else rows.filterNot { it.measured }
        if (running || listed.isNotEmpty()) ContentCard {
            CardHeading(if (pick == null) "All models" else "No full result")
            if (listed.any { it.result.status == "completed" }) BodyText("Tap a model to read its mistakes.")
            ResultBars(if (running) rows else listed.bestFirst()) { model.opened = it }
            if (running) report.selectedModelIds.filter { id -> report.cases.none { it.modelId == id } }.forEach { id ->
                HorizontalDivider()
                WaitingRow(model.models.firstOrNull { it.id == id }?.name ?: id, "Waiting")
            }
        }
        if (!running) {
            PageActions {
                if (report.clips.any { model.recordingOf(it) != null })
                    SecondaryButton("Try other models, same recording", { model.compareAgain(sameRecordings = true) }, enabled = !model.busy)
                SecondaryButton("New comparison", { model.compareAgain(sameRecordings = false) }, enabled = !model.busy)
            }
            var details by rememberSaveable(report.runId) { mutableStateOf(false) }
            var startup by rememberSaveable(report.runId) { mutableStateOf(false) }
            SettingsCard {
                SettingItem("More details", "Memory, loading, file size and export", { details = !details }) {
                    Icon(if (details) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, if (details) "Expanded" else "Collapsed")
                }
            }
            if (details) {
                ComparisonOverview(rows, report.clips.size, startup) { startup = it }
                ContentCard {
                    CardHeading("How it is measured")
                    BodyText("Wrong counts words that were changed, left out or added. Capitals and punctuation do not count. Numbers must be written the way you typed them.")
                    BodyText("Wait is the usual time from the end of a recording to its text, with the model already loaded. Each model repeats every recording ${report.warmRepetitions} times and the middle time counts.")
                    BodyText("Balanced weighs both: one second of waiting counts as much as 2 wrong words in 100. Fastest and Light on phone leave out models with more than 1 wrong word in 10. It is about your voice on this phone, not about models in general.")
                    BodyText(report.cacheNotice)
                }
                ContentCard {
                    CardHeading("Save or clean up")
                    BodyText("Saved files hold your words, but no audio.")
                    SecondaryButton("Export JSON", { onExport(false) })
                    SecondaryButton("Export Markdown", { onExport(true) })
                    SecondaryButton("Remove downloaded models", onRemoveModels, enabled = !model.busy)
                    SecondaryButton("Delete these results", onDelete, enabled = !model.busy, danger = true)
                }
            }
        }
    } }
}

/** Asks what matters, then shows the model that fits and where it stands among the others. */
@Composable
private fun BestModel(model: BenchmarkViewModel, runId: String, pick: BestPick, rows: List<ComparisonResultSummary>) {
    // Null once a model is picked by hand.
    var priority by rememberSaveable(runId) { mutableStateOf<Priority?>(Priority.BALANCED) }
    var picked by rememberSaveable(runId) { mutableStateOf("") }
    val shown = priority?.let { pick.suggest(it, rows) } ?: rows.first { it.result.modelId == picked }
    ContentCard {
        CardHeading("What matters most?")
        TwoColumns(Priority.entries) { choice ->
            ChoiceBox(priority == choice, { priority = choice }, Modifier.weight(1f)) {
                Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 12.dp), Alignment.Center) {
                    Text(choice.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                }
            }
        }
    }
    ContentCard {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
            BodyText(if (priority == null) "You picked" else "Best for your voice")
            Text(shown.name, style = MaterialTheme.typography.headlineSmall)
            BodyText(if (shown === pick.best) "The best mix of few mistakes and a short wait." else tradeOff(shown, pick.best))
            leftOut(priority, rows)?.let { BodyText(it) }
        }
        if (!shown.fewMistakes) BodyText(
            if (rows.none { it.fewMistakes }) "Every model got more than 1 word in 10 wrong. Check the words you typed, or record again in a quiet place."
            else "It got more than 1 word in 10 wrong.")
        else if (priority == Priority.BALANCED && pick.close.isNotEmpty()) BodyText(
            "Too close to call: ${if (pick.close.size < 3) pick.close.joinToString(" and ") { it.name } else "${pick.close.size} other models"} " +
                "did almost as well. Record another passage to be sure.")
        ModelLines(rows, shown) { priority = null; picked = it.result.modelId }
        UseModel(model, shown.result.modelId)
        SecondaryButton("Read its mistakes", { model.opened = shown.result.modelId })
    }
}

@Composable
private fun UseModel(model: BenchmarkViewModel, id: String) {
    val candidate = model.models.firstOrNull { it.id == id } ?: return
    if (model.daily == id) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ph_check), null, tint = MaterialTheme.colorScheme.primary)
        Text("You use this model now", style = MaterialTheme.typography.labelLarge)
    } else PrimaryButton("Use this model", { model.select(candidate) }, enabled = !model.busy)
}

/** Items next to each other in pairs, or under each other with large text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> TwoColumns(items: List<T>, content: @Composable RowScope.(T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.3f) 1 else 2) {
    items.forEach { content(it) }
}

@Composable
private fun TwoNumbers(row: ComparisonResultSummary) = TwoColumns(listOfNotNull(
    row.wrongWords?.let { "$it" to "wrong of ${row.spokenWords} words" },
    row.waitMs?.let { waitText(it) to "wait for text" }
)) { (number, label) ->
    InnerBox(Modifier.weight(1f)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}) {
            Text(number, style = MaterialTheme.typography.headlineSmall)
            BodyText(label)
        }
    }
}

@Composable
private fun WaitingRow(name: String, state: String) =
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        BodyText(state)
    }

@Composable
private fun ResultBars(rows: List<ComparisonResultSummary>, onOpen: (String) -> Unit) {
    val mostWrong = rows.maxOfOrNull { it.wrongWords ?: 0 } ?: 0
    val longest = rows.maxOfOrNull { it.waitMs ?: 0.0 } ?: 0.0
    rows.forEachIndexed { index, row ->
        if (index > 0) HorizontalDivider()
        when (row.result.status) {
            "completed" -> Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Read its mistakes") { onOpen(row.result.modelId) }
                .padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                row.wrongWords?.let { Bar("Wrong", if (mostWrong == 0) 0f else it.toFloat() / mostWrong, "$it", MaterialTheme.colorScheme.error) }
                row.waitMs?.let { Bar("Wait", if (longest == 0.0) 0f else (it / longest).toFloat(), waitText(it), MaterialTheme.colorScheme.primary) }
            }
            "running" -> WaitingRow(row.name, "Listening…")
            else -> Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge)
                BodyText(row.result.reason ?: "Not finished")
            }
        }
    }
}

@Composable
private fun Bar(label: String, part: Float, value: String, color: Color) {
    // Follows the text size, which Android scales less for large sizes.
    val column = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.fontSize.toDp() } * 3.8f
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BodyText(label, Modifier.width(column))
        Box(Modifier.weight(1f).height(10.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(color))
        }
        Text(value, Modifier.widthIn(min = column), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
}

/** What one model wrote, with its mistakes marked. */
@Composable
internal fun ModelResultPage(model: BenchmarkViewModel, report: BenchmarkReport, row: ComparisonResultSummary, onListen: (BenchmarkClip) -> Unit) {
    val result = row.result
    StepPage({ UseModel(model, result.modelId) }) {
        ContentCard { TwoNumbers(row) }
        report.clips.forEachIndexed { index, clip ->
            val heard = result.observations.firstOrNull { it.clipId == clip.id }?.transcript ?: return@forEachIndexed
            ContentCard {
                CardHeading(if (report.clips.size == 1) "What it wrote" else "What it wrote, recording ${index + 1}")
                val scored = clip.referenceVerified && !clip.reference.isNullOrBlank()
                val pairs = if (scored) remember(clip, heard) { BenchmarkScoring.compareWords(clip.reference.orEmpty(), heard) } else emptyList()
                val wrong = pairs.count { !it.same }
                if (scored) BodyText(if (wrong == 0) "Every word is right." else "Crossed out is what you said. Bold is what it heard.")
                SelectionContainer {
                    if (wrong > 0) Text(markMistakes(pairs, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer),
                        Modifier.semantics { contentDescription = spokenMistakes(pairs) }, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 28.sp))
                    else Text(heard.ifBlank { "Nothing" }, style = MaterialTheme.typography.bodyLarge)
                }
                model.recordingOf(clip)?.let { kept ->
                    SecondaryButton("Listen to your recording", { onListen(kept) }, enabled = !model.busy, icon = painterResource(R.drawable.ph_speaker))
                }
            }
        }
        ContentCard { MoreDetails("More details") { Measurements(report, row) } }
    }
}

internal fun markMistakes(pairs: List<WordPair>, background: Color, text: Color): AnnotatedString = buildAnnotatedString {
    pairs.forEachIndexed { index, pair ->
        if (index > 0) append(' ')
        if (pair.same) append(pair.heard) else withStyle(SpanStyle(text, background = background)) {
            pair.said?.let { withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(it) } }
            if (pair.said != null && pair.heard != null) append(' ')
            pair.heard?.let { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(it) } }
        }
    }
}

/** The same text for a screen reader, which does not read crossed out or bold. */
internal fun spokenMistakes(pairs: List<WordPair>): String = pairs.joinToString(" ") { (said, heard, same) ->
    when {
        same -> heard.orEmpty()
        heard == null -> "(missing: $said)"
        said == null -> "(added: $heard)"
        else -> "(heard $heard, you said $said)"
    }
}

@Composable
private fun Measurements(report: BenchmarkReport, row: ComparisonResultSummary) {
    val result = row.result
    ComparisonMetricTable(listOf(
        (if (result.loadsEveryPass) "Get ready" else "Load the model") to milliseconds(result.initializationNs),
        "Load and first text" to (row.startupMs?.let { "${resultNumber(it)} ms" } ?: "—"),
        "Wrong words" to (row.wordErrorPercent?.let { "${resultNumber(it)}%" } ?: "—"),
        "Size on the phone" to (row.modelBytes?.let { "${resultNumber(it / 1e6)} MB" } ?: "—"),
        "Most memory used" to (row.ramMiB?.let { "${resultNumber(it)} MiB" } ?: "—")
    ), "model-metrics-${result.modelId}")
    if (result.loadsEveryPass) BodyText("This model loads again for every recording, so its wait includes that. Its memory is not measured.")
    report.clips.forEachIndexed { index, clip ->
        val observations = result.observations.filter { it.clipId == clip.id }
        CardHeading("Every try, recording ${index + 1} (%.1f s)".format(clip.durationSeconds))
        ComparisonMetricTable(observations.map {
            (if (it.phase == "first") "First" else "Try ${it.repetition}") to milliseconds(it.elapsedNs)
        }, "passes-${result.modelId}-${clip.id}")
        val shown = observations.firstOrNull()?.transcript
        observations.filter { it.transcript != shown }.forEach { BodyText("Try ${it.repetition} wrote: ${it.transcript}") }
    }
}

private fun milliseconds(ns: Long?) = ns?.let { "${resultNumber(it / 1e6)} ms" } ?: "—"
