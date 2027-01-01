package org.futo.voiceinput.benchmark

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.voiceinput.recognition.isIncludedInApp
import org.futo.voiceinput.settings.AppPage
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.TextAction
import org.futo.voiceinput.settings.Tip
import org.json.JSONArray

class ModelComparisonActivity : ComponentActivity() {
    private val model: BenchmarkViewModel by viewModels()
    private var player: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ComparisonPage() }
    }

    @Composable
    internal fun ComparisonPage() {
        AppPage { Comparison() }
    }

    override fun onStop() {
        stopListening()
        if (model.recording) model.stopRecording()
        super.onStop()
    }
    override fun onResume() { super.onResume(); model.refreshReports() }

    override fun onDestroy() {
        stopListening()
        if (isFinishing) model.cancel()
        super.onDestroy()
    }

    private fun listen(clip: BenchmarkClip) {
        stopListening()
        try {
            player = MediaPlayer().apply {
                setDataSource(model.benchmark.store.originalFile(BenchmarkStore.RECORDINGS_ID, clip.id).absolutePath)
                setOnCompletionListener { stopListening() }
                prepare(); start()
            }
        } catch (_: Exception) { stopListening(); model.error = "Cannot play this recording." }
    }

    private fun stopListening() { player?.release(); player = null }

    private fun back() = when {
        model.opened != null -> model.opened = null
        model.busy -> model.cancel()
        model.history != null -> model.history = null
        model.report != null -> model.compareAgain(sameRecordings = false)
        model.pickingModels -> model.pickingModels = false
        else -> finish()
    }

    @Composable
    private fun Comparison() {
        val scope = rememberCoroutineScope()
        val prompts = remember {
            val list = JSONArray(assets.open("benchmark-prompts.json").bufferedReader().use { it.readText() })
            List(list.length()) { list.getJSONObject(it).getString("title") to list.getJSONObject(it).getString("text") }
        }
        // Long enough to tell models apart, short enough to read in half a minute. Empty means speaking freely.
        var passage by rememberSaveable { mutableStateOf(prompts[1].second) }
        var showPrompts by remember { mutableStateOf(false) }
        var showLanguages by remember { mutableStateOf(false) }
        var confirmRun by remember { mutableStateOf(false) }
        var confirmDelete by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf<BenchmarkClip?>(null) }
        var showCleanup by remember { mutableStateOf(false) }
        var cleanupIds by remember { mutableStateOf(setOf<String>()) }
        var exportRunId by rememberSaveable { mutableStateOf<String?>(null) }
        var exportMarkdown by rememberSaveable { mutableStateOf(false) }
        val downloader = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            model.completeDownload(it.resultCode == RESULT_OK)
        }
        DisposableEffect(downloader) {
            model.download = { selected ->
                model.awaitDownload(selected) { downloader.launch(it.downloadIntent(this@ModelComparisonActivity)) }
            }
            onDispose { model.download = null }
        }
        DisposableEffect(model.busy) {
            if (model.busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) model.record(passage) else model.error = "The app needs the microphone to record. You can use an audio file instead."
        }
        val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let { uri -> model.import(uri, "") }
        }
        val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) scope.launch {
                try { withContext(Dispatchers.IO) {
                    val report = model.benchmark.store.load(requireNotNull(exportRunId))
                    val text = if (exportMarkdown) model.benchmark.store.markdown(report) else model.benchmark.store.json(report)
                    contentResolver.openOutputStream(uri).use { output -> requireNotNull(output).write(text.toByteArray()) }
                } } catch (_: Exception) { model.error = "Cannot save report. Choose another location." }
            }
        }
        val report = model.report
        val opened = report?.let { comparisonSummaries(it, model.models) }?.firstOrNull { it.result.modelId == model.opened }
        BackHandler(model.busy || report != null || model.pickingModels || model.history != null) { back() }
        val pages = rememberSaveableStateHolder()
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(opened?.name ?: if (model.history != null) "Add from Audio history" else "Model comparison", showBack = true, onBack = ::back)
            model.error?.let { Tip(it, error = true) }
            // Each page keeps its own scroll position, so coming back from a model lands on the same row.
            pages.SaveableStateProvider(opened?.result?.modelId ?: report?.runId ?: if (model.history != null) "history" else model.pickingModels) {
                when {
                    report != null && opened != null -> ModelResultPage(model, report, opened, ::listen)
                    report != null -> ResultsStep(model, report,
                        onExport = { markdown ->
                            exportRunId = report.runId; exportMarkdown = markdown
                            exporter.launch("benchmark-${report.runId}-WITH-TRANSCRIPTS.${if (markdown) "md" else "json"}")
                        },
                        onRemoveModels = {
                            cleanupIds = report.selectedModelIds.filter { it !in report.installedBefore && it in model.installed }.toSet()
                            showCleanup = true
                        },
                        onDelete = { confirmDelete = true })
                    model.pickingModels -> ModelsStep(model) {
                        stopListening()
                        if (model.missing.isEmpty()) model.run() else confirmRun = true
                    }
                    model.history != null -> HistoryStep(model.history.orEmpty(), MAX_CLIPS - model.clips.size, model::addFromHistory)
                    else -> TalkStep(model, passage, onPassage = { showPrompts = true }, onLanguage = { showLanguages = true },
                        onRecord = {
                            stopListening()
                            if (ContextCompat.checkSelfPermission(this@ModelComparisonActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) model.record(passage)
                            else permission.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onImport = { importer.launch(arrayOf("audio/*")) },
                        onHistory = { stopListening(); model.openHistory() }, onListen = ::listen, onEdit = { editing = it })
                }
            }
        }
        if (showPrompts) ChoiceDialog("Choose a passage", prompts.map { (title, text) -> "$title · ${text.split(' ').size} words" } + "Speak freely",
            { showPrompts = false }) { passage = prompts.getOrNull(it)?.second.orEmpty() }
        if (showLanguages) ChoiceDialog("Language you speak", org.futo.voiceinput.LANGUAGE_LIST.map { it.name }, { showLanguages = false }) {
            model.language = org.futo.voiceinput.LANGUAGE_LIST[it].id
            // The passages are English.
            if (model.language != "en" && prompts.any { prompt -> prompt.second == passage }) passage = ""
        }
        editing?.let { clip ->
            var sure by remember(clip.id) { mutableStateOf(false) }
            var words by rememberSaveable(clip.id) { mutableStateOf(clip.reference.orEmpty()) }
            AlertDialog(onDismissRequest = { editing = null }, title = { Text("What did you say?") },
                text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Mistakes are counted against these words. Type them exactly as spoken.")
                    if (!clip.referenceVerified) Text("The app wrote these words. Correct them, then tap Confirm.")
                    OutlinedTextField(words, { if (it.length <= 6000) words = it }, Modifier.fillMaxWidth(), label = { Text("Words spoken") })
                    if (!sure) TextAction("Delete recording", { sure = true }, danger = true)
                    else TextAction("Delete it for good", { editing = null; stopListening(); model.deleteRecording(clip.id) }, danger = true)
                } },
                confirmButton = { TextButton(onClick = { editing = null; model.reference(clip.id, words) }) { Text(if (clip.referenceVerified) "Save" else "Confirm") } },
                dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
        }
        if (confirmRun) AlertDialog(onDismissRequest = { confirmRun = false }, title = { Text("Download ${megabytes(model.downloadBytes)}?") },
            text = { Text("${count(model.missing.size, "model")} will be downloaded and use ${megabytes(model.storageBytes)} on this phone. The model you use now stays the same.") },
            confirmButton = { TextButton(onClick = { confirmRun = false; model.run() }) { Text("Download and compare") } },
            dismissButton = { TextButton(onClick = { confirmRun = false }) { Text("Cancel") } })
        if (confirmDelete && report != null) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete these results?") },
            text = { Text("Your recordings and models stay. You can delete recordings in step 1.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; model.deleteReport(report) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
        if (showCleanup) AlertDialog(onDismissRequest = { showCleanup = false }, title = { Text("Remove selected model downloads") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("New downloads are checked by default. Your daily model and bundled assets are protected.")
                model.models.filter { it.id in model.report!!.selectedModelIds && it.id in model.installed && it.whisper?.ggml?.is_builtin_asset != true && !(BuildConfigBundled(it)) }.forEach { candidate ->
                    Row { Checkbox(candidate.id in cleanupIds, { checked -> cleanupIds = if (checked) cleanupIds + candidate.id else cleanupIds - candidate.id }); Text(candidate.name) }
                }
                Text("Up to ${mib(model.models.filter { it.id in cleanupIds }.distinctBy { it.managed?.directoryName ?: it.id }.sumOf { it.storageBytes })} MiB recoverable. Protected files are retained.")
            }
        }, confirmButton = { TextButton(onClick = { showCleanup = false; model.cleanup(cleanupIds) }) { Text("Remove checked models") } },
            dismissButton = { TextButton(onClick = { showCleanup = false }) { Text("Keep models") } })
    }

    @Composable
    private fun ChoiceDialog(title: String, choices: List<String>, onClose: () -> Unit, onChoose: (Int) -> Unit) =
        AlertDialog(onDismissRequest = onClose, title = { Text(title) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                choices.forEachIndexed { index, choice -> TextButton(onClick = { onChoose(index); onClose() }) { Text(choice) } }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("Close") } })

    private fun BuildConfigBundled(model: BenchmarkModel) = model.managed?.isIncludedInApp == true ||
        (org.futo.voiceinput.BuildConfig.BUNDLE_PARAKEET_MODEL && model.managed?.runtimeId == "parakeet")
    private fun mib(bytes: Long) = "%.1f".format(bytes / 1048576.0)
}
