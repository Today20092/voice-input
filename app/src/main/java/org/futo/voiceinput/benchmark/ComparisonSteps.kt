package org.futo.voiceinput.benchmark

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.futo.voiceinput.LANGUAGE_LIST
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.*
import org.futo.voiceinput.settings.pages.modelFamiliesForDisplay
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
internal fun ComparisonStep(step: Int, title: String) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StepBar(step, 3)
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
}

/** Scrolling content with the next step always in reach below it. */
@Composable
internal fun StepPage(actions: (@Composable ColumnScope.() -> Unit)?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { ScrollableList(content) }
        if (actions != null) Box(Modifier.padding(top = 8.dp)) { PageActions(actions) }
    }
}

internal val BenchmarkClip.title: String get() = reference?.trim()?.ifEmpty { null } ?: "No words typed in yet"
internal fun languageName(id: String): String = LANGUAGE_LIST.firstOrNull { it.id == id }?.name ?: id
private fun day(ms: Long) = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

@Composable
internal fun TalkStep(
    model: BenchmarkViewModel, passage: String, onPassage: () -> Unit, onLanguage: () -> Unit, onRecord: () -> Unit,
    onImport: () -> Unit, onHistory: () -> Unit, onListen: (BenchmarkClip) -> Unit, onEdit: (BenchmarkClip) -> Unit
) {
    val clips = model.clips
    StepPage(if (clips.isEmpty() || model.busy) null else { {
        PrimaryButton(if (clips.size == 1) "Next: pick models" else "Next: pick models for ${clips.size} recordings", { model.pickingModels = true })
    } }) {
        ComparisonStep(1, "Talk")
        val recordings = model.recordings.filter { it.language == model.language }
        if (recordings.isNotEmpty()) ContentCard {
            CardHeading("Your recordings")
            BodyText("Tick the ones to use. They stay here for next time.")
            recordings.forEach { clip ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TickRow(clip.id in model.ticked, !model.busy, { model.tick(clip.id, it) }, Modifier.weight(1f)) {
                        Text(clip.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (!clip.referenceVerified && !clip.reference.isNullOrBlank()) BodyText("Check these words with the pencil")
                        BodyText(listOfNotNull("${clip.durationSeconds.roundToInt()} s", clip.createdAtMs?.let(::day)).joinToString(" · "))
                    }
                    IconButton({ onListen(clip) }, enabled = !model.busy) { Icon(painterResource(R.drawable.ph_speaker), "Listen") }
                    IconButton({ onEdit(clip) }, enabled = !model.busy) { Icon(Icons.Outlined.Edit, "Edit or delete recording") }
                }
            }
        }
        ContentCard {
            CardHeading(if (recordings.isEmpty()) "Read this out loud" else "Record something new")
            InnerBox(Modifier.fillMaxWidth()) {
                Text(passage.ifEmpty { "Say anything, the way you normally dictate. Afterwards, type what you said to count mistakes." },
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            }
            if (model.recording) PrimaryButton("Stop", model::stopRecording, icon = painterResource(R.drawable.ph_check))
            else if (clips.isEmpty()) PrimaryButton("Record", onRecord, enabled = !model.busy, icon = painterResource(R.drawable.ph_microphone))
            else SecondaryButton("Record", onRecord, enabled = !model.busy, icon = painterResource(R.drawable.ph_microphone))
            if (model.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                BodyText(model.progress, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (model.recording) TextAction("Throw away", model::cancel, danger = true)
            }
            MoreDetails("Other ways to record") {
                SecondaryButton("Choose another passage", onPassage, enabled = !model.busy)
                SecondaryButton("Language: ${languageName(model.language)}", onLanguage, enabled = !model.busy)
                SecondaryButton("Use an audio file", onImport, enabled = !model.busy, icon = painterResource(R.drawable.ph_import))
                SecondaryButton("Add from Audio history", onHistory, enabled = !model.busy, icon = painterResource(R.drawable.ph_history))
                BodyText("Files: M4A or WAV, up to 3 minutes and 64 MB. Recordings stay on this phone.")
            }
        }
        if (model.saved.isNotEmpty()) {
            SettingsSeparator("Past results")
            SettingsCard {
                model.saved.forEach { report ->
                    val best = bestPick(comparisonSummaries(report, model.models))?.best?.name
                    NavigationItem(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(report.createdAtMs)),
                        { if (!model.busy) model.show(report) },
                        subtitle = listOfNotNull(count(report.cases.size, "model"), best?.let { "best: $it" }).joinToString(" · "))
                }
            }
        }
    }
}

internal fun count(number: Int, thing: String) = "$number $thing${if (number == 1) "" else "s"}"

@Composable
internal fun ModelsStep(model: BenchmarkViewModel, onCompare: () -> Unit) {
    val usable = model.models.filter { it.supportsLanguage(model.language) }
    val chosen = usable.count { it.id in model.selected }
    fun toggle(id: String, on: Boolean) { model.selected = if (on) model.selected + id else model.selected - id }
    StepPage({
        if (model.missing.isNotEmpty()) BodyText("Downloads ${megabytes(model.downloadBytes)} first.")
        PrimaryButton(if (chosen == 0) "Tick a model" else "Compare ${count(chosen, "model")}", onCompare,
            enabled = !model.busy && chosen > 0 && model.clips.isNotEmpty())
    }) {
        ComparisonStep(2, "Pick models")
        PageText("Every model hears the same ${if (model.clips.size == 1) "recording" else "${model.clips.size} recordings"}.")
        val installed = model.models.filter { it.id in model.installed }
        ContentCard {
            CardHeading("On this phone")
            installed.forEach { ComparisonModelRow(it, it.id in model.selected, true, model.language, !model.busy) { on -> toggle(it.id, on) } }
            if (installed.isEmpty()) BodyText("No model is installed yet. Download one below.")
            if (installed.size > 2) {
                val ids = installed.map { it.id }.toSet()
                if (ids.any { it in model.selected }) TextAction("Untick all", { model.selected -= ids }, enabled = !model.busy)
                else TextAction("Tick all", { model.selected += ids }, enabled = !model.busy)
            }
        }
        ContentCard {
            MoreDetails("Download more") {
                modelFamiliesForDisplay().forEach { (family, cards) ->
                    val ids = cards.flatMap { it.models }.map { it.id }.toSet()
                    val offered = model.models.filter { it.id !in model.installed &&
                        (it.managed?.id in ids || it.whisper != null && cards.any { card -> card.id == "whisper" }) }
                    if (offered.isNotEmpty()) {
                        HorizontalDivider()
                        CardHeading(family)
                        offered.forEach { ComparisonModelRow(it, it.id in model.selected, false, model.language, !model.busy) { on -> toggle(it.id, on) } }
                    }
                }
            }
        }
    }
}

internal fun megabytes(bytes: Long) = "%.0f MB".format(bytes / 1e6)

/** A checkbox row. The whole row is the touch target. */
@Composable
internal fun TickRow(checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Column(Modifier.weight(1f), content = content)
    }
}

@Composable
private fun ComparisonModelRow(
    candidate: BenchmarkModel, checked: Boolean, installed: Boolean, language: String, enabled: Boolean, onToggle: (Boolean) -> Unit
) {
    val supported = candidate.supportsLanguage(language)
    TickRow(checked && supported, enabled && supported, onToggle) {
        Text(candidate.name, style = MaterialTheme.typography.bodyLarge)
        if (!supported) BodyText("Does not know ${languageName(language)}")
        else if (!installed) BodyText(megabytes(candidate.transferBytes))
    }
}
