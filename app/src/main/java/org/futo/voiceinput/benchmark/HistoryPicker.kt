package org.futo.voiceinput.benchmark

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import org.futo.voiceinput.history.AudioHistoryStore
import org.futo.voiceinput.settings.*

/** Why a recording cannot be added, or null when it can. */
internal fun historyBlock(entry: AudioHistoryStore.Entry): String? = when {
    entry.busy -> "Still being recorded or transcribed"
    entry.samples > 16000L * BENCHMARK_MAX_SECONDS -> "Longer than 3 minutes"
    else -> null
}

internal class HistoryAdd(val added: List<BenchmarkClip>, val problem: String?)

/**
 * Copies recordings from Audio history into the kept recordings, at most [room] of them. History is only read.
 * Its saved text was written by a model, so it stays unverified until the person confirms it.
 */
internal fun BenchmarkStore.addFromHistory(history: AudioHistoryStore, ids: List<String>, language: String, room: Int): HistoryAdd {
    val added = mutableListOf<BenchmarkClip>()
    var problem: String? = null
    for (id in ids.take(room.coerceAtLeast(0))) {
        try {
            val entry = history.entries().firstOrNull { it.id == id }
            if (entry == null) { problem = GONE; continue }
            val blocked = historyBlock(entry)
            if (blocked != null) { problem = "One recording was not added: ${blocked.lowercase()}."; continue }
            val pcm = history.readPcm(id).let { it.copyOf(it.size - it.size % 2) }
            val words = history.transcript(id)?.trim().orEmpty()
            // The same sound added again is the recording already here, with any words the person corrected.
            val hash = BenchmarkStore.hash(BenchmarkStore.wav(pcm))
            added += recordings().firstOrNull { it.originalSha256 == hash && it.language == language }
                ?: keepPcm(pcm, words, language, "Audio history 16 kHz mono PCM16; divide by 32768 to float32 LE",
                    createdAtMs = entry.createdAt, verified = words.isEmpty())
        } catch (_: IOException) {
            // The next copy would fail the same way.
            problem = "Could not copy from Audio history. Free some space on this phone and try again."
            break
        } catch (_: IllegalStateException) {
            // Deleted or taken into use after the checks above.
            problem = if (history.entries().none { it.id == id }) GONE else "One recording was not added. Try it again."
        }
    }
    return HistoryAdd(added, problem)
}

private const val GONE = "A recording is no longer in Audio history, so it was not added."

@Composable
internal fun HistoryStep(entries: List<AudioHistoryStore.Entry>, room: Int, onAdd: (List<String>) -> Unit) {
    var picked by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val chosen = picked.filter { id -> entries.any { it.id == id && historyBlock(it) == null } }
    StepPage(if (entries.isEmpty()) null else { {
        PrimaryButton(if (chosen.isEmpty()) "Tick a recording" else "Add ${count(chosen.size, "recording")}", { onAdd(chosen) },
            enabled = chosen.isNotEmpty() && chosen.size <= room)
    } }) {
        if (entries.isEmpty()) PageText("Audio history is empty. Turn on Save my recordings in History, then dictate something.")
        else {
            PageText(if (room <= 0) "You already ticked $MAX_CLIPS recordings. Untick one first."
                else "You can add up to ${count(room, "recording")}. They are copied, so History stays as it is.")
            ContentCard {
                entries.forEach { entry ->
                    val blocked = historyBlock(entry)
                    val ticked = entry.id in chosen
                    TickRow(ticked, blocked == null && (ticked || chosen.size < room),
                        { on -> picked = ArrayList(if (on) chosen + entry.id else chosen - entry.id) }, Modifier.fillMaxWidth()) {
                        Text(entry.preview ?: "No text was saved", style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        BodyText("${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.createdAt))} · " +
                            "${entry.durationSeconds.roundToInt()} s")
                        if (blocked != null) BodyText(blocked)
                    }
                }
            }
        }
    }
}
