package org.futo.voiceinput.nemotron

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.futo.voiceinput.backend.StreamingSpeechBackend
import org.futo.voiceinput.recognition.AUTO_LANGUAGE
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelCatalog
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.configFile
import org.futo.voiceinput.recognition.configInt
import org.futo.voiceinput.recognition.configString
import org.futo.voiceinput.settings.getModelLanguage
import java.io.File
import java.util.concurrent.atomic.AtomicLong

private const val SAMPLE_RATE = 16_000

internal interface SherpaStreamingDecoder {
    fun reset() {}
    fun setLanguage(language: String) {}
    fun acceptAudio(samples: FloatArray): String
    fun finish(): String
    fun close()
}

class SherpaStreamingBackend internal constructor(
    private val model: RecognitionModel = RecognitionModelCatalog.nemotronMultilingual,
    private val modelDirectory: (Context) -> File = { RecognitionModelStore(it.filesDir).modelDirectory(model) },
    private val decoderFactory: (File) -> SherpaStreamingDecoder = { SherpaOnlineDecoder(it, model) },
    private val catchingUpSamples: Int = SAMPLE_RATE,
    private var decoder: SherpaStreamingDecoder? = null,
    private val languageOverride: String? = null,
    // Single-language models never detect a language. English ones report nothing, as they always have.
    private val fixedLanguage: String? =
        (model.languagePolicy as? LanguagePolicy.Fixed)?.code?.takeIf { it != "en" }
) : StreamingSpeechBackend {
    private val backendName = model.displayName
    // Some models end the text with a tag for the language they detected.
    private val languageTag = model.configString("languageTagRegex")?.let { Regex(it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queuedSamples = AtomicLong()
    private var audio: Channel<FloatArray>? = null
    private var worker: Deferred<Unit>? = null
    private var onPartial: (String) -> Unit = {}
    private var onCatchingUp: (Boolean) -> Unit = {}
    private var catchingUp = false
    private var lastText = ""
    private var autoDetectLanguage = false
    override var detectedLanguage: String? = null
        private set

    override suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        val policy = model.languagePolicy
        val language = policy.normalizeLanguage(languageOverride ?: context.getModelLanguage(model))
        // Only models that offer a choice accept the runtime's language option.
        load(modelDirectory(context), language.takeIf { it in policy.selectableCodes() })
    }

    internal fun load(modelDirectory: File, languageCode: String?) {
        autoDetectLanguage = languageCode == AUTO_LANGUAGE || model.languagePolicy is LanguagePolicy.AutoOnly
        detectedLanguage = fixedLanguage
        if (decoder == null) {
            decoder = decoderFactory(modelDirectory).also { decoder ->
                languageCode?.let(decoder::setLanguage)
            }
        }
    }

    override fun startStreaming(
        onPartial: (String) -> Unit,
        onCatchingUp: (Boolean) -> Unit
    ) {
        check(worker == null) { "$backendName streaming has already started" }
        val decoder = decoderOrThrow()
        decoder.reset()
        this.onPartial = onPartial
        this.onCatchingUp = onCatchingUp
        queuedSamples.set(0)
        catchingUp = false
        lastText = ""
        // ponytail: preserve all audio in memory; add disk spooling if sustained backlog becomes a real limit.
        audio = Channel(Channel.UNLIMITED)
        worker = scope.async {
            for (chunk in requireNotNull(audio)) {
                currentCoroutineContext().ensureActive()
                val text = decoder.acceptAudio(chunk).trim()
                queuedSamples.addAndGet(-chunk.size.toLong())
                updateCatchingUp(queuedSamples.get() > catchingUpSamples)
                if (!catchingUp && text.isNotBlank() && text != lastText) {
                    lastText = text
                    this@SherpaStreamingBackend.onPartial(text)
                }
            }
        }
    }

    override fun acceptAudio(samples: FloatArray) {
        queuedSamples.addAndGet(samples.size.toLong())
        updateCatchingUp(queuedSamples.get() > catchingUpSamples)
        requireNotNull(audio) { "$backendName streaming has not started" }
            .trySend(samples)
            .getOrThrow()
    }

    override suspend fun finishStreaming(): String {
        audio?.close()
        worker?.await()
        audio = null
        worker = null
        updateCatchingUp(false)
        val result = decoderOrThrow().finish().trim()
        if (!autoDetectLanguage) return result
        val tag = languageTag?.find(result) ?: return result
        detectedLanguage = tag.groupValues.getOrNull(1)?.ifBlank { null }
        return result.removeRange(tag.range).trim()
    }

    override suspend fun transcribe(samples: FloatArray): String {
        startStreaming({}, {})
        acceptAudio(samples)
        return finishStreaming()
    }

    override suspend fun close() {
        audio?.close()
        worker?.cancelAndJoin()
        worker = null
        audio = null
        decoder?.close()
        decoder = null
        scope.cancel()
    }

    private fun updateCatchingUp(value: Boolean) {
        val changed = synchronized(this) {
            if (catchingUp == value) false else {
                catchingUp = value
                true
            }
        }
        if (changed) onCatchingUp(value)
    }

    private fun decoderOrThrow() =
        decoder ?: throw IllegalStateException("$backendName backend is not loaded")
}

internal class SherpaOnlineDecoder(modelDirectory: File, model: RecognitionModel) : SherpaStreamingDecoder {
    private val recognizer: OnlineRecognizer
    private var stream: OnlineStream
    private var language: String? = null

    init {
        fun file(key: String) = File(modelDirectory, model.configFile(key)).absolutePath
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = model.configInt("featureDim") ?: 80, dither = 0.0f),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = file("encoder"),
                    decoder = file("decoder"),
                    joiner = file("joiner")
                ),
                tokens = file("tokens"),
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
                provider = "cpu"
            ),
            enableEndpoint = false,
            decodingMethod = "greedy_search",
            maxActivePaths = 4
        )
        recognizer = OnlineRecognizer(assetManager = null, config = config)
        stream = recognizer.createStream()
    }

    override fun setLanguage(language: String) {
        this.language = language
        stream.setOption("language", language)
    }

    override fun reset() {
        stream.release()
        stream = recognizer.createStream()
        language?.let { stream.setOption("language", it) }
    }

    override fun acceptAudio(samples: FloatArray): String {
        stream.acceptWaveform(samples, SAMPLE_RATE)
        decodeReady()
        return recognizer.getResult(stream).text
    }

    override fun finish(): String {
        stream.inputFinished()
        decodeReady()
        return recognizer.getResult(stream).text
    }

    override fun close() {
        stream.release()
        recognizer.release()
    }

    private fun decodeReady() {
        while (recognizer.isReady(stream)) recognizer.decode(stream)
    }
}
