package org.futo.voiceinput.settings.pages

import android.text.format.DateUtils
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.voiceinput.R
import org.futo.voiceinput.history.AudioHistoryStore
import org.futo.voiceinput.history.audioHistory
import org.futo.voiceinput.history.retranscribeAudio
import org.futo.voiceinput.settings.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RetentionChoices(hours: Int, enabled: Boolean, onSelect: (Int) -> Unit, onOther: () -> Unit) {
    val presets = listOf(24 to R.string.audio_history_1_day, 72 to R.string.audio_history_3_days,
        168 to R.string.audio_history_1_week)
    val custom = presets.none { it.first == hours }
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { (value, label) ->
            FilterChip(selected = hours == value, enabled = enabled, shape = CircleShape,
                onClick = { if (hours != value) onSelect(value) }, label = { Text(stringResource(label)) })
        }
        FilterChip(selected = custom, enabled = enabled, shape = CircleShape, onClick = onOther, label = {
            Text(if (custom) stringResource(R.string.audio_history_other_hours, hours)
                else stringResource(R.string.audio_history_other))
        })
    }
}

@Composable
private fun HistoryButton(
    @StringRes label: Int, @DrawableRes icon: Int, primary: Boolean, enabled: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    if (primary) PrimaryButton(stringResource(label), onClick, modifier, enabled, painterResource(icon))
    else SecondaryButton(stringResource(label), onClick, modifier, enabled, painterResource(icon))
}

@Composable
private fun HistoryActions(
    copyEnabled: Boolean, onCopy: () -> Unit, retranscribeEnabled: Boolean, onRetranscribe: () -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HistoryButton(R.string.audio_history_copy, R.drawable.ph_copy, primary = true, enabled = copyEnabled,
            modifier = Modifier.fillMaxWidth(), onClick = onCopy)
        HistoryButton(R.string.audio_history_retranscribe, R.drawable.ph_retry, primary = false,
            enabled = retranscribeEnabled, modifier = Modifier.fillMaxWidth(), onClick = onRetranscribe)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioHistoryScreen(navController: NavHostController) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val store = remember(context) { context.audioHistory() }
    val scope = rememberCoroutineScope()
    val lifecycleScope = LocalLifecycleOwner.current.lifecycleScope
    val clipboard = LocalClipboardManager.current
    val retention = useDataStore(AUDIO_HISTORY_RETENTION_HOURS)
    // The text in the "Other" dialog, or null while it is closed.
    var customHours by remember { mutableStateOf<String?>(null) }
    // A shorter time that would delete saved recordings, waiting for the user's answer.
    var confirmHours by remember { mutableStateOf<Int?>(null) }
    var entries by remember { mutableStateOf<List<AudioHistoryStore.Entry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var transcript by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<String?>(null) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var clearResult by remember { mutableStateOf<AudioHistoryStore.ClearResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }

    fun saveRetention(hours: Int) {
        scope.launch {
            try {
                context.setSetting(AUDIO_HISTORY_RETENTION_HOURS, hours)
                revision++
            } catch (failure: CancellationException) { throw failure
            } catch (failure: Exception) { error = resources.getString(R.string.audio_history_save_failed) }
        }
    }

    fun requestRetention(hours: Int) {
        val cutoff = System.currentTimeMillis() - hours * 3_600_000L
        if (entries.any { it.createdAt < cutoff }) confirmHours = hours else saveRetention(hours)
    }

    LaunchedEffect(retention.value, revision, selected) {
        transcript = null
        reading = true
        while (true) {
            try {
                val (updatedEntries, updatedTranscript) = withContext(Dispatchers.IO) {
                    store.purge(context.getSetting(AUDIO_HISTORY_RETENTION_HOURS))
                    store.entries() to selected?.let(store::transcript)
                }
                withContext(Dispatchers.Main.immediate) {
                    entries = updatedEntries
                    transcript = updatedTranscript
                    if (entries.none { it.id == selected }) selected = null
                }
            } catch (failure: CancellationException) { throw failure
            } catch (failure: Exception) { error = resources.getString(R.string.audio_history_read_failed) }
            loaded = true
            reading = false
            delay(15_000)
        }
    }

    SettingListLazy {
        item {
            ScreenTitle(stringResource(R.string.audio_history), true, navController)
            SettingsCard {
                SettingToggleDataStore(stringResource(R.string.audio_history_save), AUDIO_HISTORY_ENABLED,
                    subtitle = stringResource(R.string.audio_history_private),
                    icon = { RowIcon(painterResource(R.drawable.ph_history)) })
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.audio_history_keep), style = MaterialTheme.typography.titleSmall)
                    RetentionChoices(retention.value, enabled = running == null,
                        onSelect = ::requestRetention, onOther = { customHours = retention.value.toString() })
                }
            }
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!loaded || clearing) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (loaded && entries.isEmpty()) Text(stringResource(R.string.audio_history_empty),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                clearResult?.let { result ->
                    Text(stringResource(R.string.audio_history_clear_result,
                        result.deleted, result.inUse, result.failed),
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (selected == null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (entries.isNotEmpty()) Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.audio_history_recordings), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() })
                TextAction(stringResource(R.string.audio_history_clear), { confirmClear = true }, enabled = !clearing, danger = true)
            }
        }
        items(entries, key = { it.id }) { entry ->
            var previewOverflows by remember(entry.preview) { mutableStateOf(false) }
            val actionsEnabled = !entry.busy && running == null && !clearing
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.audio_history_when,
                            // "Today" and "Yesterday" for recent days, otherwise the date.
                            DateUtils.getRelativeTimeSpanString(entry.createdAt, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS),
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(entry.createdAt)),
                            String.format(locale, "%.0f", entry.durationSeconds)),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(enabled = actionsEnabled, onClick = { deleteId = entry.id }) {
                            Icon(painterResource(R.drawable.ph_trash),
                                contentDescription = stringResource(R.string.audio_history_delete))
                        }
                    }
                    if (entry.busy || running == entry.id) Text(stringResource(
                        if (running == entry.id) R.string.audio_history_transcribing else R.string.audio_history_recording))
                    if (selected != entry.id) {
                        Text(entry.preview ?: stringResource(R.string.audio_history_no_text),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (entry.preview == null) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { previewOverflows = it.hasVisualOverflow })
                    }
                    if (selected == entry.id) {
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (reading || running == entry.id) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (!reading) SelectionContainer {
                            Text(transcript?.takeIf { it.isNotBlank() } ?: stringResource(R.string.audio_history_no_text),
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    // The store caps previews at 240 characters and appends an ellipsis.
                    if (selected == entry.id || (entry.preview != null &&
                        (previewOverflows || entry.preview.length > 240))) {
                        TextButton(enabled = running == null && !clearing, onClick = {
                            selected = if (selected == entry.id) null else entry.id
                            error = null
                        }) { Text(stringResource(if (selected == entry.id) R.string.audio_history_hide else R.string.audio_history_open)) }
                    }
                    HistoryActions(
                        copyEnabled = !entry.preview.isNullOrEmpty() && running == null && !clearing,
                        onCopy = {
                            scope.launch(Dispatchers.Main) {
                                try {
                                    val text = withContext(Dispatchers.IO) { store.transcript(entry.id) }
                                    if (!text.isNullOrEmpty()) {
                                        clipboard.setText(AnnotatedString(text))
                                        Toast.makeText(context, R.string.audio_history_copied, Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, R.string.audio_history_no_text, Toast.LENGTH_SHORT).show()
                                    }
                                } catch (failure: CancellationException) { throw failure
                                } catch (failure: Exception) {
                                    Toast.makeText(context, R.string.audio_history_read_failed, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        retranscribeEnabled = actionsEnabled && !reading,
                        onRetranscribe = {
                            selected = entry.id
                            running = entry.id
                            error = null
                            scope.launch {
                                try { transcript = context.retranscribeAudio(entry.id, lifecycleScope)
                                } catch (failure: CancellationException) { throw failure
                                } catch (failure: OutOfMemoryError) { error = resources.getString(R.string.audio_history_memory_failed)
                                } catch (failure: Exception) { error = resources.getString(R.string.audio_history_transcribe_failed)
                                } finally { running = null; revision++ }
                            }
                        }
                    )
                }
            }
        }
    }
    customHours?.let { text ->
        val requested = text.toIntOrNull()?.takeIf { it in 1..720 }
        AlertDialog(onDismissRequest = { customHours = null },
            title = { Text(stringResource(R.string.audio_history_keep)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(value = text, onValueChange = { customHours = it },
                        label = { Text(stringResource(R.string.audio_history_keep_hours)) },
                        supportingText = { Text(stringResource(R.string.audio_history_hours_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, isError = requested == null, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.audio_history_retention_info), style = MaterialTheme.typography.bodySmall)
                }
            },
            dismissButton = { TextButton(onClick = { customHours = null }) { Text(stringResource(android.R.string.cancel)) } },
            confirmButton = {
                TextButton(enabled = requested != null, onClick = {
                    customHours = null
                    requested?.let(::requestRetention)
                }) { Text(stringResource(R.string.audio_history_apply)) }
            })
    }
    confirmHours?.let { hours ->
        AlertDialog(onDismissRequest = { confirmHours = null },
            title = { Text(stringResource(R.string.audio_history_shorten_question)) },
            text = { Text(stringResource(R.string.audio_history_shorten_info)) },
            dismissButton = { TextButton(onClick = { confirmHours = null }) { Text(stringResource(android.R.string.cancel)) } },
            confirmButton = {
                TextAction(stringResource(R.string.audio_history_delete), danger = true, onClick = {
                    confirmHours = null
                    saveRetention(hours)
                })
            })
    }
    if (confirmClear) {
        AlertDialog(onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.audio_history_clear_question)) },
            text = { Text(stringResource(R.string.audio_history_clear_info)) },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(android.R.string.cancel)) }
            },
            confirmButton = {
                TextAction(stringResource(R.string.audio_history_clear), danger = true, onClick = {
                    confirmClear = false
                    clearing = true
                    clearResult = null
                    error = null
                    scope.launch {
                        try {
                            clearResult = withContext(Dispatchers.IO) { store.clear() }
                            // A running retranscription is protected and keeps its detail view.
                            if (running == null) selected = null
                        } catch (failure: CancellationException) { throw failure
                        } catch (failure: Exception) { error = resources.getString(R.string.audio_history_clear_failed)
                        } finally { clearing = false; revision++ }
                    }
                })
            })
    }
    deleteId?.let { id ->
        AlertDialog(onDismissRequest = { deleteId = null },
            title = { Text(stringResource(R.string.audio_history_delete_question)) },
            text = { Text(stringResource(R.string.audio_history_delete_info)) },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(android.R.string.cancel)) } },
            confirmButton = {
                TextAction(stringResource(R.string.audio_history_delete), danger = true, onClick = {
                    deleteId = null
                    scope.launch {
                        try {
                            check(withContext(Dispatchers.IO) { store.delete(id) })
                            selected = null
                            revision++
                        } catch (failure: CancellationException) { throw failure
                        } catch (failure: Exception) { error = resources.getString(R.string.audio_history_delete_failed) }
                    }
                })
            })
    }
}
