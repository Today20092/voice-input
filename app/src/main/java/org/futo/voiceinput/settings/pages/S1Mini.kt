package org.futo.voiceinput.settings.pages

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.futo.voiceinput.R
import org.futo.voiceinput.recognition.RecognitionCatalogRepository
import org.futo.voiceinput.s1.S1MiniBenchmark
import org.futo.voiceinput.s1.S1MiniClient
import org.futo.voiceinput.s1.S1MiniDiagnostics
import org.futo.voiceinput.s1.S1MiniModel
import org.futo.voiceinput.s1.S1MiniTranscriptCapture
import org.futo.voiceinput.s1.S1MiniTranscriptCaptureLoadResult
import org.futo.voiceinput.s1.S1MiniTranscriptStageStatus
import org.futo.voiceinput.settings.BodyText
import org.futo.voiceinput.settings.ContentCard
import org.futo.voiceinput.settings.MoreDetails
import org.futo.voiceinput.settings.S1MiniContext
import org.futo.voiceinput.settings.S1MiniRuntime
import org.futo.voiceinput.settings.S1MiniStructure
import org.futo.voiceinput.settings.S1MiniStyling
import org.futo.voiceinput.settings.S1MiniWarmDuration
import org.futo.voiceinput.settings.S1_MINI_CONTEXT
import org.futo.voiceinput.settings.S1_MINI_ENABLED
import org.futo.voiceinput.settings.S1_MINI_FAST_MODE
import org.futo.voiceinput.settings.S1_MINI_RUNTIME
import org.futo.voiceinput.settings.S1_MINI_SKIP_SHORT_TRANSCRIPTS
import org.futo.voiceinput.settings.S1_MINI_STRUCTURE
import org.futo.voiceinput.settings.S1_MINI_STYLING
import org.futo.voiceinput.settings.S1_MINI_TRANSCRIPT_DIAGNOSTICS
import org.futo.voiceinput.settings.S1_MINI_WARM_DURATION
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SecondaryButton
import org.futo.voiceinput.settings.SettingItem
import org.futo.voiceinput.settings.SettingRadio
import org.futo.voiceinput.settings.SettingToggleDataStore
import org.futo.voiceinput.settings.SettingToggleRaw
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.SettingsSeparator
import org.futo.voiceinput.settings.TextAction
import org.futo.voiceinput.settings.Tip
import org.futo.voiceinput.settings.VERBOSE_PROGRESS
import org.futo.voiceinput.settings.toS1MiniContext
import org.futo.voiceinput.settings.toS1MiniStructure
import org.futo.voiceinput.settings.toS1MiniStyling
import org.futo.voiceinput.settings.useDataStore
import org.futo.voiceinput.settings.useModelSelection

@Composable
fun S1MiniOptions(showTitle: Boolean = true) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val enabled = useDataStore(S1_MINI_ENABLED)
    val skipShort = useDataStore(S1_MINI_SKIP_SHORT_TRANSCRIPTS)
    val fastMode = useDataStore(S1_MINI_FAST_MODE)
    // Wait for the saved selection: the options below can start a benchmark.
    val selection = useModelSelection() ?: return
    val selectedModel = RecognitionCatalogRepository.getInstance(context).resolveSelection(selection)
    if (selectedModel?.hasBuiltInCleanup == true) {
        if (showTitle) ScreenTitle("Transcript cleanup")
        Tip("${selectedModel.familyGroup} already adds punctuation, capital letters, and small corrections. S1-mini is skipped for this model.")
        return
    }
    val refresh = remember { mutableStateOf(0) }
    val benchmarking = remember { mutableStateOf(false) }
    refresh.value
    val installed = S1MiniModel.isInstalled(context)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh.value += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(installed) {
        if (installed && S1MiniBenchmark.needsRun(context)) {
            benchmarking.value = true
            S1MiniBenchmark.run(context)
            benchmarking.value = false
        }
    }

    if (showTitle) {
        ScreenTitle("Transcript cleanup")
    }
    val styling = useDataStore(S1_MINI_STYLING).value.toS1MiniStyling()
    val structure = useDataStore(S1_MINI_STRUCTURE).value.toS1MiniStructure()
    val rewriteContext = useDataStore(S1_MINI_CONTEXT).value.toS1MiniContext()
    ContentCard {
        CleanupToggle("AI rewrite", enabled.value) { newValue ->
            if (newValue && !installed) {
                enabled.setValue(false)
                S1MiniModel.startDownload(context, enableAfterDownload = true)
            } else {
                enabled.setValue(newValue)
                if (!newValue) lifecycleOwner.lifecycleScope.launch { S1MiniClient.unload(context) }
            }
        }
        BodyText("Rewrites English transcripts for grammar, tone, and structure. May change your wording.")
        Text("S1-mini by Superwhisper · Experimental", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        BodyText(if (installed) "Model installed and verified" else "484.2 MB model download required")
        if (installed) {
            TextAction("Delete model", danger = true, onClick = {
                lifecycleOwner.lifecycleScope.launch {
                    enabled.setValue(false)
                    S1MiniModel.delete(context)
                    refresh.value += 1
                }
            })
        } else {
            SecondaryButton("Download S1-mini", { S1MiniModel.startDownload(context) }, icon = painterResource(R.drawable.ph_download))
        }
        MoreDetails("What can it rewrite?") {
            BodyText("Runs once after you stop recording. Can rewrite grammar and wording using the preferences below.")
            BodyText("English only. Assumes English when no language is reported; known non-English input is skipped. Works without Basic text cleanup.")
            BodyText("Model: Q4_K_M · v1. Processing stays on your device.")
        }
        BodyText("${styling.label} · ${structure.label} · ${rewriteContext.label}")
        MoreDetails("Rewrite preferences") {
            CleanupToggle("Skip short transcripts", skipShort.value) { skipShort.setValue(it) }
            BodyText("Skips AI rewrite for fewer than 10 words unless they contain a filler, a correction phrase, or a repeated word. May miss other useful edits. Off by default.")
            CleanupToggle("Faster rewrite (experimental)", fastMode.value) {
                fastMode.setValue(it)
                lifecycleOwner.lifecycleScope.launch { S1MiniClient.unload(context) }
            }
            BodyText("Faster on longer dictations. Results can differ slightly and may sometimes change meaning. Works only when S1-mini runs on the CPU, which you can choose in Advanced. Uses about 235 MB more memory while S1-mini stays ready. Off by default.")
            CleanupRadio("Tone", S1MiniStyling.entries.map { it.id to it.label }, S1_MINI_STYLING)
            CleanupRadio("Structure", S1MiniStructure.entries.map { it.id to it.label }, S1_MINI_STRUCTURE)
            CleanupRadio("Context", S1MiniContext.entries.map { it.id to it.label }, S1_MINI_CONTEXT)
        }
        if (benchmarking.value) BodyText("Optimizing S1-mini…")
    }
}

@Composable
fun S1MiniRuntimeOptions() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val installed = S1MiniModel.isInstalled(context)
    val benchmarking = remember { mutableStateOf(false) }
    SettingRadio(
        "Keep S1-mini ready after use",
        S1MiniWarmDuration.entries.map { it.id },
        S1MiniWarmDuration.entries.map { it.label },
        S1_MINI_WARM_DURATION,
        onChanged = { lifecycleOwner.lifecycleScope.launch { S1MiniClient.unload(context) } }
    )
    SettingRadio(
        "Run S1-mini on",
        S1MiniRuntime.entries.map { it.id },
        S1MiniRuntime.entries.map { it.label },
        S1_MINI_RUNTIME,
        onChanged = { lifecycleOwner.lifecycleScope.launch { S1MiniClient.unload(context) } }
    )

    SettingsCard {
        SettingItem(
            title = if (benchmarking.value) "Optimizing S1-mini…" else "Rerun optimization test",
            subtitle = "Validates CPU and OpenCL output, then selects the fastest stable runtime.",
            disabled = !installed || benchmarking.value,
            onClick = {
                lifecycleOwner.lifecycleScope.launch {
                    benchmarking.value = true
                    val result = S1MiniBenchmark.run(context, force = true)
                    benchmarking.value = false
                    Toast.makeText(
                        context,
                        result?.let { "Selected ${it.backend} (${it.threads} threads, ${it.medianMs} ms)" }
                            ?: "No valid benchmark result; export standard diagnostics for details",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        ) { }
    }

}

@Composable
private fun DiagnosticOptions() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val transcriptDiagnostics = useDataStore(S1_MINI_TRANSCRIPT_DIAGNOSTICS)
    val refresh = remember { mutableStateOf(0) }
    val showCaptureConsent = remember { mutableStateOf(false) }
    val showTranscriptExportConfirmation = remember { mutableStateOf(false) }
    val selectedCapture = remember { mutableStateOf<S1MiniTranscriptCapture?>(null) }
    val scope = rememberCoroutineScope()
    val captures = remember { mutableStateOf<S1MiniTranscriptCaptureLoadResult?>(null) }
    val busy = remember { mutableStateOf(false) }
    val error = remember { mutableStateOf<String?>(null) }
    val retry = remember { mutableStateOf<(() -> Unit)?>(null) }

    val loadError = "Unable to load captured transcripts."
    fun perform(message: String = loadError, action: suspend () -> Unit = {}) {
        if (busy.value) return
        busy.value = true
        error.value = null
        retry.value = null
        scope.launch(Dispatchers.Main) {
            var actionCompleted = false
            try {
                action()
                actionCompleted = true
                captures.value = S1MiniDiagnostics.transcriptCaptures(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (actionCompleted) {
                    error.value = loadError
                    retry.value = { perform() }
                } else {
                    error.value = message
                    retry.value = { perform(message, action) }
                }
            } finally {
                busy.value = false
            }
        }
    }
    val transcriptCaptureResult = captures.value
    LaunchedEffect(refresh.value) { perform() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh.value += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsCard { SettingToggleDataStore(stringResource(R.string.verbose_mode), VERBOSE_PROGRESS) }
    SettingsSeparator("S1-mini reports")
    Tip(
        if (transcriptDiagnostics.value) {
            "Transcript capture is ON. Standard exports remain transcript-free; use the separately labeled transcript export only when you intend to share dictated text."
        } else {
            "Standard diagnostics contain performance data only—transcripts, audio, prompts, vocabulary, and identifiers are not included."
        }
    )
    SettingsCard {
        SettingToggleRaw(
            title = "Include transcripts in diagnostics",
            enabled = transcriptDiagnostics.value,
            setValue = { requested ->
                if (requested) showCaptureConsent.value = true
                else transcriptDiagnostics.setValue(false)
            },
            subtitle = "Captures eligible English S1-mini runs until you turn it off. Keeps the latest 10 for up to 7 days."
        )
        if (busy.value || (transcriptCaptureResult == null && error.value == null)) {
            Tip("Loading captured transcripts…")
        }
        error.value?.let { message ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { retry.value?.invoke() }, enabled = !busy.value) { Text("Retry") }
            }
        }
        SettingItem("Copy last report", disabled = busy.value, onClick = {
            perform("Unable to copy the last report.") {
                val copied = S1MiniDiagnostics.copyLatest(context)
                Toast.makeText(context, if (copied) "Report copied" else "No report yet", Toast.LENGTH_SHORT).show()
            }
        }) { }
        BodyText("Use Export bug report above to share standard app and S1-mini diagnostics together.",
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        SettingItem(
            title = "Export diagnostics WITH TRANSCRIPTS",
            subtitle = buildString {
                if (transcriptCaptureResult == null) append("Captured runs have not loaded")
                else append("${transcriptCaptureResult.captures.size} captured run(s)")
                if (transcriptCaptureResult != null && transcriptCaptureResult.unreadableCount > 0) {
                    append(", ${transcriptCaptureResult.unreadableCount} unreadable")
                }
            },
            disabled = busy.value || error.value != null || transcriptCaptureResult?.hasExportableEvidence != true,
            onClick = { showTranscriptExportConfirmation.value = true }
        ) { }
        transcriptCaptureResult?.captures.orEmpty().forEach { capture ->
            SettingItem(
                title = DateFormat.getDateTimeInstance().format(Date(capture.capturedAtEpochMs)),
                subtitle = capture.failureOrBypassReason?.let { "Cleanup failed or bypassed: $it" }
                    ?: "Cleanup completed",
                onClick = { selectedCapture.value = capture }
            ) { }
        }
        if (transcriptCaptureResult?.hasExportableEvidence == true) {
            SettingItem("Clear captured transcripts", disabled = busy.value, onClick = {
                perform("Unable to clear captured transcripts.") {
                    S1MiniDiagnostics.clearTranscriptCaptures(context)
                    selectedCapture.value = null
                    Toast.makeText(context, "Captured transcripts cleared", Toast.LENGTH_SHORT).show()
                }
            }) { }
        }
        SettingItem("Clear S1-mini reports and transcript captures", disabled = busy.value, onClick = {
            perform("Unable to clear S1-mini reports and transcript captures.") {
                S1MiniDiagnostics.clear(context)
                selectedCapture.value = null
                Toast.makeText(context, "Diagnostics cleared", Toast.LENGTH_SHORT).show()
            }
        }) { }
    }

    if (showCaptureConsent.value) {
        AlertDialog(
            onDismissRequest = { showCaptureConsent.value = false },
            title = { Text("Include dictated text?") },
            text = {
                Text(
                    "Future eligible English S1-mini runs may contain passwords, messages, names, or other sensitive information. " +
                        "Text stays in private app storage until it expires or you delete it. Audio, clipboard contents, surrounding app text, and app names are never captured."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    transcriptDiagnostics.setValue(true)
                    showCaptureConsent.value = false
                }) { Text("Enable capture") }
            },
            dismissButton = {
                TextButton(onClick = { showCaptureConsent.value = false }) { Text("Cancel") }
            }
        )
    }

    if (showTranscriptExportConfirmation.value) {
        AlertDialog(
            onDismissRequest = { showTranscriptExportConfirmation.value = false },
            title = { Text("Export dictated text?") },
            text = {
                Text(
                    "This readable ZIP will contain ${transcriptCaptureResult?.captures?.size ?: 0} transcript run(s). " +
                        "Only share it with someone you trust."
                )
            },
            confirmButton = {
                TextButton(enabled = !busy.value, onClick = {
                    showTranscriptExportConfirmation.value = false
                    perform("Unable to export transcript diagnostics.") {
                        if (!S1MiniDiagnostics.shareZip(context, includeTranscripts = true)) {
                            Toast.makeText(context, "No transcript diagnostics to export", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Export WITH TRANSCRIPTS") }
            },
            dismissButton = {
                TextButton(onClick = { showTranscriptExportConfirmation.value = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    selectedCapture.value?.let { capture ->
        AlertDialog(
            onDismissRequest = { selectedCapture.value = null },
            title = { Text("Captured transcript") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TranscriptStage("Raw transcript", capture.raw.status, capture.raw.text)
                    TranscriptStage("Cleaned transcript", capture.cleaned.status, capture.cleaned.text)
                    TranscriptStage("Prepared transcript", capture.prepared.status, capture.prepared.text)
                    TranscriptStage(
                        if (capture.delivery == org.futo.voiceinput.s1.S1MiniTranscriptDelivery.Unknown)
                            "Final text (delivery unverified)" else "Final delivered transcript",
                        capture.finalDelivered.status,
                        capture.finalDelivered.text
                    )
                    Text("Delivery: ${capture.delivery.name}")
                    capture.failureOrBypassReason?.let { Text("Reason: $it") }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy.value, onClick = {
                    perform("Unable to delete the captured transcript.") {
                        S1MiniDiagnostics.deleteTranscriptCapture(context, capture.reportId)
                        selectedCapture.value = null
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { selectedCapture.value = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun TranscriptStage(
    label: String,
    status: S1MiniTranscriptStageStatus,
    text: String?
) {
    val value = when (status) {
        S1MiniTranscriptStageStatus.Produced -> text.orEmpty()
        S1MiniTranscriptStageStatus.NotProduced -> "Not produced"
    }
    Text("$label: $value")
}

@Composable
fun DiagnosticsScreen(navController: NavHostController = rememberNavController()) {
    ScrollableList {
        ScreenTitle(stringResource(R.string.diagnostics), showBack = true, navController = navController)
        AppDiagnosticOptions()
        DiagnosticOptions()
    }
}
