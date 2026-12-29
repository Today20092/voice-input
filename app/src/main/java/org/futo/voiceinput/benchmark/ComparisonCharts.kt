package org.futo.voiceinput.benchmark

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.futo.voiceinput.settings.BodyText
import org.futo.voiceinput.settings.CardHeading
import org.futo.voiceinput.settings.ContentCard
import org.futo.voiceinput.settings.cardColor
import kotlin.math.abs

private class ModelLine(val label: String, val value: (ComparisonResultSummary) -> Double?, val text: (ComparisonResultSummary) -> String)

private val modelLines = listOf(
    ModelLine("Mistakes", { it.wrongWords?.toDouble() }, { "${it.wrongWords} of ${it.spokenWords} words" }),
    ModelLine("Wait", { it.waitMs }, { waitText(it.waitMs!!) }),
    ModelLine("Memory while running", { it.ramMiB }, { megabytes((it.ramMiB!! * MIB).toLong()) }),
    ModelLine("Space on phone", { it.modelBytes?.toDouble() }, { megabytes(it.modelBytes!!) }))

/** Where [value] sits between the worst (0) and the best (1) of [all]. Lower values are better. */
internal fun linePosition(value: Double, all: List<Double>): Float {
    val best = all.min(); val worst = all.max()
    return if (best == worst) 1f else ((worst - value) / (worst - best)).toFloat()
}

/** One line for each measurement with a dot for each model. The big dot is [shown]; tapping a dot or a name shows that model. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelLines(rows: List<ComparisonResultSummary>, shown: ComparisonResultSummary, onShow: (ComparisonResultSummary) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val card = cardColor()
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        modelLines.forEach { line ->
            val values = rows.mapNotNull(line.value)
            val dots = rows.mapNotNull { row -> line.value(row)?.let { row to linePosition(it, values) } }
            val own = line.value(shown)
            val place by animateFloatAsState(own?.let { linePosition(it, values) } ?: 0f, label = line.label)
            // The dots stay clear of both ends by the radius of the big one.
            fun DrawScope.x(part: Float): Float = (12.dp.toPx() + part * (size.width - 24.dp.toPx())).let { if (mirrored) size.width - it else it }
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                if (own != null) stateDescription = "Number ${values.count { it < own } + 1} of ${values.size}"
            }.pointerInput(dots, mirrored) {
                detectTapGestures { tap ->
                    val inset = 12.dp.toPx()
                    val part = ((if (mirrored) size.width - tap.x else tap.x) - inset) / (size.width - 2 * inset)
                    dots.minByOrNull { abs(it.second - part) }?.let { onShow(it.first) }
                }
            }) {
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    BodyText(line.label)
                    Text(if (own == null) "Not measured" else line.text(shown), style = MaterialTheme.typography.titleSmall)
                }
                Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                    val middle = size.height / 2
                    drawLine(colors.outlineVariant, Offset(x(0f), middle), Offset(x(1f), middle), 3.dp.toPx(), StrokeCap.Round)
                    dots.filter { it.first !== shown }.forEach { (_, part) ->
                        drawCircle(card, 7.5.dp.toPx(), Offset(x(part), middle))
                        drawCircle(colors.onSurfaceVariant, 5.5.dp.toPx(), Offset(x(part), middle))
                    }
                    if (own != null) {
                        drawCircle(card, 12.dp.toPx(), Offset(x(place), middle))
                        drawCircle(colors.primary, 10.dp.toPx(), Offset(x(place), middle))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.SpaceBetween) { BodyText("Worse"); BodyText("Better") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.bestFirst().forEach { row -> FilterChip(row === shown, { onShow(row) }, label = { Text(row.name) }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ComparisonOverview(rows: List<ComparisonResultSummary>, clipCount: Int, startup: Boolean, onStartup: (Boolean) -> Unit) {
    var metric by rememberSaveable { mutableStateOf(ResultMetric.SPEED) }
    ContentCard {
        CardHeading("All measurements")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ResultMetric.entries.forEach { choice ->
                FilterChip(metric == choice, { metric = choice }, label = { Text(choice.label) })
            }
        }
        if (metric == ResultMetric.SPEED) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!startup, { onStartup(false) }, label = { Text("Already loaded") })
            FilterChip(startup, { onStartup(true) }, label = { Text("Load + first run") })
        }
        val title = when (metric) {
            ResultMetric.SPEED -> if (startup) "Load + first recording" else "Transcription time"
            ResultMetric.ACCURACY -> "Word error rate"
            ResultMetric.MEMORY -> "Sampled peak app RAM"
            ResultMetric.SIZE -> "Model files on this phone"
        }
        CardHeading(title)
        BodyText(when (metric) {
            ResultMetric.SPEED -> if (startup) "Loading and first decode of recording 1. Lower is faster."
                else "Sum of each recording's already-loaded median across $clipCount ${if (clipCount == 1) "recording" else "recordings"}. Lower is faster."
            ResultMetric.ACCURACY -> "Word errors across all recordings, weighted by reference word count. Lower is better; 0% means no word errors."
            ResultMetric.MEMORY -> "Sampled peak app-process PSS, including app overhead. Lower is less RAM; this is not model allocation size."
            ResultMetric.SIZE -> "Storage each model takes."
        })
        val sorted = rows.sortedWith(compareBy<ComparisonResultSummary> { it.value(metric, startup) == null }.thenBy { it.value(metric, startup) })
        val maximum = sorted.mapNotNull { it.value(metric, startup) }.maxOrNull() ?: 0.0
        val suffix = if (metric == ResultMetric.ACCURACY) "%" else " ${metric.unit}"
        if (sorted.none { it.value(metric, startup) != null }) BodyText("No comparable measurements available.")
        sorted.forEach { row ->
            val value = row.value(metric, startup)
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(row.name, Modifier.weight(0.64f), style = MaterialTheme.typography.bodyMedium)
                    Text(if (value == null) "—" else "${resultNumber(value)}$suffix",
                        Modifier.weight(0.36f), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.End)
                }
                if (value != null) Box(Modifier.fillMaxWidth().height(10.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth(if (maximum > 0) (value / maximum).toFloat().coerceIn(0f, 1f) else 0f)
                        .fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                } else Text(when {
                    row.result.status != "completed" -> "${row.result.status.replaceFirstChar { it.uppercase() }} · excluded from ranking"
                    row.result.loadsEveryPass && metric != ResultMetric.ACCURACY -> if (metric == ResultMetric.MEMORY) "Worker RAM is not measured" else "Reloads each pass; use Load + first run"
                    metric == ResultMetric.ACCURACY -> "Verified references and scores needed for every recording"
                    else -> "Measurement unavailable or incomplete"
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (sorted.any { it.value(metric, startup) != null }) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0$suffix", style = MaterialTheme.typography.labelSmall)
            Text("${resultNumber(maximum)}$suffix", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun ComparisonMetricTable(rows: List<Pair<String, String>>, tag: String) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.fillMaxWidth().testTag(tag)) {
        rows.forEach { (label, value) ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, Modifier.weight(if (largeText) 0.56f else 0.64f), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, Modifier.weight(if (largeText) 0.44f else 0.36f), style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace, textAlign = TextAlign.End)
            }
        }
    }
}
