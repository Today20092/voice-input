package org.futo.voiceinput.parakeet

import org.futo.voiceinput.backend.StreamingSpeechBackend
import org.futo.voiceinput.nemotron.SherpaOnlineDecoder
import org.futo.voiceinput.nemotron.SherpaStreamingBackend
import org.futo.voiceinput.nemotron.SherpaStreamingDecoder
import org.futo.voiceinput.recognition.RecognitionModel
import java.io.File

internal fun parakeetUnifiedBackend(
    model: RecognitionModel = parakeetUnifiedRecognitionModel(),
    decoderFactory: (File) -> SherpaStreamingDecoder = { SherpaOnlineDecoder(it, model) },
    catchingUpSamples: Int = 16_000,
    decoder: SherpaStreamingDecoder? = null
): StreamingSpeechBackend = SherpaStreamingBackend(
    model = model,
    decoderFactory = decoderFactory,
    catchingUpSamples = catchingUpSamples,
    decoder = decoder
)
