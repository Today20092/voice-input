package org.futo.voiceinput.benchmark

import android.annotation.SuppressLint
import android.app.Application
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.coroutines.*
import org.futo.voiceinput.BuildConfig
import org.futo.voiceinput.recognition.RecognitionModelLifecycle
import org.futo.voiceinput.recognition.WHISPER_MODEL_ID
import org.futo.voiceinput.settings.*

private const val MAX_CLIPS = 8

class BenchmarkViewModel(application: Application) : AndroidViewModel(application) {
    val benchmark = DeviceBenchmark(application)
    val models = BenchmarkModel.all()
    var selected by mutableStateOf(setOf<String>())
    var installed by mutableStateOf(setOf<String>())
    /** Everything ever recorded here, newest first. [ticked] ones go into the next comparison. */
    var recordings by mutableStateOf(listOf<BenchmarkClip>())
    var ticked by mutableStateOf(setOf<String>())
    val clips get() = recordings.filter { it.id in ticked && it.language == language }
    var language by mutableStateOf("en")
    var daily by mutableStateOf<String?>(null)
    /** The page: talk, pick models, or [report] and in it the model [opened]. */
    var pickingModels by mutableStateOf(false)
    var opened by mutableStateOf<String?>(null)
    var report by mutableStateOf<BenchmarkReport?>(null)
    var saved by mutableStateOf(listOf<BenchmarkReport>())
    var busy by mutableStateOf(false)
    var recording by mutableStateOf(false)
    var progress by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    private var downloadResult: CompletableDeferred<Boolean>? = null
    private var job: Job? = null
    var download: (suspend (BenchmarkModel) -> Boolean)? = null

    suspend fun awaitDownload(model: BenchmarkModel, launch: (BenchmarkModel) -> Unit): Boolean {
        val result = CompletableDeferred<Boolean>()
        downloadResult = result
        return try { launch(model); result.await() } finally { downloadResult = null }
    }

    fun completeDownload(completed: Boolean) { downloadResult?.complete(completed) }

    init {
        work {
            withContext(Dispatchers.IO) { refreshInstalled() }
            selected = installed
            saved = withContext(Dispatchers.IO) { benchmark.recoverOnce(); benchmark.store.adoptRecordings(); finishedReports() }
            recordings = withContext(Dispatchers.IO) { benchmark.store.recordings() }
            // Start with the recordings used last, so another model needs no new recording.
            saved.firstOrNull()?.let { tickRecordingsOf(it) }
            if (clips.isEmpty()) recordings.firstOrNull()?.let { language = it.language; ticked = setOf(it.id) }
            daily = withContext(Dispatchers.IO) { dailyModel() }
        }
    }

    fun refreshInstalled() { installed = models.filter { it.installed(getApplication()) }.map { it.id }.toSet() }
    val missing get() = models.filter { it.id in selected && it.id !in installed && it.supportsLanguage(language) }
    val downloadBytes get() = missing.distinctBy { it.managed?.directoryName ?: it.id }.sumOf { it.transferBytes }
    val storageBytes get() = missing.distinctBy { it.managed?.directoryName ?: it.id }.sumOf { it.storageBytes }

    private fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        job = viewModelScope.launch {
            try { action() } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: OutOfMemoryError) { error = "Not enough memory. Try a shorter recording or a smaller model."
            } catch (failure: Exception) { error = when (failure) {
                is IllegalArgumentException, is IllegalStateException -> failure.message?.takeIf { it.length < 200 } ?: "Cannot complete comparison"
                else -> "Cannot complete comparison (${failure.javaClass.simpleName}). Try again."
            } } finally {
                try { saved = withContext(Dispatchers.IO + NonCancellable) { finishedReports() } }
                finally { busy = false; recording = false; progress = "" }
            }
        }
    }

    private fun finishedReports() = benchmark.store.reports().filter { it.cases.isNotEmpty() }

    private suspend fun dailyModel(): String? {
        val app = getApplication<Application>()
        return RecognitionModelLifecycle.create(app.filesDir, BuildConfig.BUNDLE_PARAKEET_MODEL)
            .readiness(resolveSavedModelSelection(app))?.model?.id
    }

    /** The kept recordings a comparison used. Matched by sound, since results keep no audio of their own. */
    fun recordingOf(clip: BenchmarkClip) = recordings.firstOrNull { it.canonicalSha256 == clip.canonicalSha256 }

    private fun tickRecordingsOf(report: BenchmarkReport) {
        val used = report.clips.mapNotNull(::recordingOf).ifEmpty { return }
        language = used.first().language
        ticked = used.map { it.id }.toSet()
    }

    fun tick(id: String, on: Boolean) {
        error = null
        if (!on) ticked = ticked - id
        else if (clips.size < MAX_CLIPS) ticked = ticked + id
        else error = "A comparison uses at most $MAX_CLIPS recordings. Untick one first."
    }

    fun import(uri: Uri, reference: String) = work {
        progress = "Reading the audio file"
        val id = "clip-${UUID.randomUUID()}"
        withContext(Dispatchers.IO) {
            val original = benchmark.store.originalFile(BenchmarkStore.RECORDINGS_ID, id)
            try {
                var conversion = ""
                val samples = BenchmarkAudio.import(getApplication(), uri, original) { conversion = it }
                keep(id, samples, original, reference, conversion)
            } catch (failure: Throwable) { original.delete(); throw failure }
        }
    }

    private fun keep(id: String, samples: FloatArray, original: File, reference: String, conversion: String) {
        val store = benchmark.store
        val canonicalHash = store.saveAudio(BenchmarkStore.RECORDINGS_ID, id, samples)
        val clip = BenchmarkClip(id, BenchmarkStore.hashFile(original), canonicalHash, samples.size,
            reference, BenchmarkStore.hash(reference.toByteArray()), language = language, conversion = conversion,
            createdAtMs = System.currentTimeMillis())
        try { store.saveRecordings(listOf(clip) + store.recordings()) } catch (failure: Throwable) {
            store.audioFile(BenchmarkStore.RECORDINGS_ID, id).delete()
            throw failure
        }
        if (clips.size < MAX_CLIPS) ticked = ticked + id
        recordings = listOf(clip) + recordings
    }

    fun reference(id: String, text: String) = work {
        val changed = recordings.map { if (it.id == id) it.copy(reference = text, referenceSha256 = BenchmarkStore.hash(text.toByteArray())) else it }
        withContext(Dispatchers.IO) { benchmark.store.saveRecordings(changed) }
        recordings = changed
    }

    fun deleteRecording(id: String) = work {
        try { withContext(Dispatchers.IO) { benchmark.store.deleteRecording(id) } }
        finally { recordings = withContext(Dispatchers.IO + NonCancellable) { benchmark.store.recordings() } }
    }

    @SuppressLint("MissingPermission")
    fun record(reference: String) = work {
        val ownership = RecognitionModelLifecycle.create(getApplication<Application>().filesDir, BuildConfig.BUNDLE_PARAKEET_MODEL).acquireBenchmark()
        try {
            recording = true; progress = "Recording. It stops by itself after 3 minutes."
            withContext(Dispatchers.IO) {
                val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                require(minimum > 0) { "Microphone cannot record 16 kHz audio" }
                val capture = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 8192))
                try {
                    check(capture.state == AudioRecord.STATE_INITIALIZED) { "Microphone could not start" }
                    capture.startRecording()
                    check(capture.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone could not start" }
                    val pcm = ByteArrayOutputStream()
                    val shorts = ShortArray(2048)
                    var total = 0
                    while (recording && total < 16000 * BENCHMARK_MAX_SECONDS) {
                        currentCoroutineContext().ensureActive()
                        val read = capture.read(shorts, 0, minOf(shorts.size, 16000 * BENCHMARK_MAX_SECONDS - total))
                        check(read > 0) { "Microphone stopped. Re-record the passage." }
                        val bytes = ByteBuffer.allocate(read * 2).order(ByteOrder.LITTLE_ENDIAN)
                        repeat(read) { bytes.putShort(shorts[it]) }
                        pcm.write(bytes.array()); total += read
                    }
                    require(total > 0) { "Recording is empty" }
                    val data = pcm.toByteArray()
                    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                    header.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
                        .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
                        .put("data".toByteArray()).putInt(data.size)
                    val id = "clip-${UUID.randomUUID()}"
                    val original = benchmark.store.originalFile(BenchmarkStore.RECORDINGS_ID, id)
                    try {
                        original.outputStream().use { it.write(header.array()); it.write(data) }
                        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                        keep(id, FloatArray(total) { buffer.short / 32768f }, original, reference,
                            "Microphone 16 kHz mono PCM16; divide by 32768 to float32 LE")
                    } catch (failure: Throwable) { original.delete(); throw failure }
                } finally {
                    try { if (capture.recordingState == AudioRecord.RECORDSTATE_RECORDING) capture.stop() }
                    finally { capture.release() }
                }
            }
        } finally { ownership.close() }
    }

    fun stopRecording() { recording = false }
    fun cancel() { recording = false; job?.cancel() }

    fun run() = work {
        check(clips.isNotEmpty() && selected.isNotEmpty()) { "Pick a recording and at least one model" }
        val snapshot = selected.toList()
        val newReport = BenchmarkReport(status = "downloading", device = benchmark.device(), clips = clips,
            selectedModelIds = snapshot, installedBefore = installed.toList())
        opened = null
        show(newReport)
        try {
            withContext(Dispatchers.IO) { benchmark.store.save(newReport) }
            for (model in models.filter { it.id in snapshot && it.id !in installed }) {
                currentCoroutineContext().ensureActive()
                if (!model.supportsLanguage(language)) continue
                if (model.id in installed) continue
                progress = "Downloading ${model.name}"
                val completed = try { download?.invoke(model) == true } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { false }
                withContext(Dispatchers.IO) { refreshInstalled() }
                if (!completed && model.id !in installed) {
                    newReport.cases.add(BenchmarkCaseResult(model.id, status = "skipped", reason = "Download failed or cancelled"))
                    withContext(Dispatchers.IO) { benchmark.store.save(newReport) }
                }
            }
            benchmark.run(newReport) { name -> progress = name; publish(newReport) }
        } catch (cancelled: CancellationException) {
            newReport.status = "cancelled"
            throw cancelled
        } catch (failure: Exception) {
            newReport.status = "interrupted"
            throw failure
        } catch (failure: OutOfMemoryError) {
            newReport.status = "interrupted"
            throw failure
        } finally {
            publish(newReport)
            withContext(Dispatchers.IO + NonCancellable) { refreshInstalled(); benchmark.store.save(newReport) }
        }
    }

    /** Shows results so far. The run keeps changing its own lists, so the page gets a copy. */
    private fun publish(running: BenchmarkReport) {
        report = running.copy(cases = running.cases.map { it.copy(observations = it.observations.toMutableList()) }.toMutableList())
    }

    fun show(shown: BenchmarkReport) { publish(shown); opened = null }

    /** Leaves the results for the first step, or for the models with the same recordings. */
    fun compareAgain(sameRecordings: Boolean) {
        if (busy) return
        if (sameRecordings) report?.let(::tickRecordingsOf)
        report = null; opened = null
        pickingModels = sameRecordings
    }

    fun refreshReports() {
        if (busy) return
        viewModelScope.launch {
            saved = withContext(Dispatchers.IO) { finishedReports() }
        }
    }
    fun deleteReport(target: BenchmarkReport) = work {
        withContext(Dispatchers.IO) { benchmark.store.delete(target.runId) }
        if (report?.runId == target.runId) { report = null; opened = null; pickingModels = false }
    }

    fun select(model: BenchmarkModel) = work { withContext(Dispatchers.IO) { model.select(getApplication()) }; daily = model.id }

    fun cleanup(ids: Set<String>) = work {
        val app = getApplication<Application>()
        val lifecycle = RecognitionModelLifecycle.create(app.filesDir, BuildConfig.BUNDLE_PARAKEET_MODEL)
        for (model in models.filter { it.id in ids }) {
            withContext(Dispatchers.IO) {
                if (model.managed != null) {
                    val selection = resolveSavedModelSelection(app)
                    lifecycle.delete(model.managed, lifecycle.readiness(selection)?.model?.id)
                } else {
                    require(resolveSavedModelSelection(app).runtimeId != WHISPER_MODEL_ID) { "Switch away from Whisper before removing its files" }
                    lifecycle.acquireBenchmark().use {
                        val file = File(app.filesDir, requireNotNull(model.whisper).ggml.ggml_file)
                        require(!model.whisper.ggml.is_builtin_asset) { "Bundled models cannot be removed" }
                        check(!file.exists() || file.delete()) { "Cannot remove model" }
                    }
                }
            }
        }
        withContext(Dispatchers.IO) { refreshInstalled() }
    }
}
