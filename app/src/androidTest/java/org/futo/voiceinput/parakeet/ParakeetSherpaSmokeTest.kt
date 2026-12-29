package org.futo.voiceinput.parakeet

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.backend.SpeechBackend
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.managedRecognitionBackend
import org.futo.voiceinput.recognition.selection
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val JFK_WAV_DATA_OFFSET = 78

@RunWith(AndroidJUnit4::class)
class ParakeetSherpaSmokeTest {
    @Test
    fun downloadedModelTranscribesKnownAudioSample() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assumeTrue(context.isParakeetModelDownloaded(verifyHashes = true))
        transcribeKnownAudio(context, ParakeetBackend())
    }

    @Test
    fun downloadedOrukeetTranscribesKnownAudioSample() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assumeTrue(RecognitionModelStore(context.filesDir).isInstalled(
            OrukeetModel.recognitionModel, verifyHashes = true
        ))
        transcribeKnownAudio(context, ParakeetBackend(OrukeetModel.recognitionModel))
    }

    @Test
    fun downloadedParakeet110mTranscribesKnownAudioSample() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val model = Parakeet110mModel.recognitionModel
        assumeTrue(RecognitionModelStore(context.filesDir).isInstalled(model, verifyHashes = true))
        transcribeKnownAudio(context, managedRecognitionBackend(context, model.selection()))
    }

    private suspend fun transcribeKnownAudio(context: android.content.Context, backend: SpeechBackend) {
        val bytes = context.assets.open("jfk.wav").use { it.readBytes() }
        val pcm = ByteBuffer.wrap(bytes, JFK_WAV_DATA_OFFSET, bytes.size - JFK_WAV_DATA_OFFSET)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
        val samples = FloatArray(pcm.remaining()) { pcm.get() / 32768.0f }

        try {
            backend.load(context)
            val result = backend.transcribe(samples).lowercase()
            assertTrue(result.contains("ask not what your country can do for you"))
            assertTrue(result.contains("what you can do for your country"))
        } finally {
            backend.close()
        }
    }
}
