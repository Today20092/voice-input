package org.futo.voiceinput.transcribecpp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelCatalog
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val SECOND = 16_000

class TranscribeCppTest {
    private val directory = File("unused")
    private val nano = RecognitionModelCatalog.cohereNano

    private fun configured(chunkSeconds: Int? = null): RecognitionModel = nano.copy(runtimeConfig = buildJsonObject {
        put("modelFile", "custom.gguf")
        put("maxThreads", 1)
        chunkSeconds?.let { put("chunkSeconds", it) }
    })

    @Test fun fasterLibraryNeedsBothCpuFeatures() {
        assertEquals("transcribe_cpp_dotprod",
            transcribeCppLibrary("processor\t: 0\nFeatures\t: fp asimd fphp asimdhp asimddp\n"))
        assertEquals("transcribe_cpp_baseline", transcribeCppLibrary("Features\t: fp asimd asimddp\n"))
        assertEquals("transcribe_cpp_baseline", transcribeCppLibrary(""))
    }

    @Test fun metadataReadsTheNativeJsonAndIgnoresNewFields() {
        val metadata = TranscribeCppMetadata.fromJson(
            """{"isAsr":true,"arch":"whisper","variant":"tiny","name":"Tiny \"test\"","license":"mit","repoUrl":"",""" +
                """"languages":["en","ar"],"supportsStreaming":false,"supportsLanguageDetect":true,"maxAudioMs":30000,"later":1}""")
        assertEquals(TranscribeCppMetadata(true, "whisper", "tiny", "Tiny \"test\"", "mit", "",
            listOf("en", "ar"), false, true, 30_000L), metadata)
    }

    @Test fun modelFileAndThreadLimitComeFromTheConfiguration() = runBlocking {
        val opened = mutableListOf<Pair<File, Int>>()
        val backend = TranscribeCppBackend(configured()) { file, threads ->
            opened += file to threads
            FakeTranscribeCppSession()
        }
        backend.load(directory, "en")
        backend.load(directory, "ar")
        assertEquals(listOf(File(directory, "custom.gguf") to 1), opened)
        assertEquals("ar", backend.detectedLanguage)
        backend.close()
    }

    @Test fun languageIsRequestedOrDetected() = runBlocking {
        suspend fun run(model: RecognitionModel, saved: String, reported: String?): Pair<String?, String?> {
            val session = FakeTranscribeCppSession(onTranscribe = { TranscribeCppResult(" text ", reported) })
            val backend = TranscribeCppBackend(model) { _, _ -> session }
            backend.load(directory, saved)
            assertEquals("text", backend.transcribe(FloatArray(320)))
            backend.close()
            return session.languages.single() to backend.detectedLanguage
        }
        assertEquals(null to null, run(nano, "auto", null))
        assertEquals(null to "fr", run(nano, "auto", "fr"))
        assertEquals("ar" to "ar", run(nano, "ar", null))
        assertEquals("en" to "en", run(nano, "xx", null))
        assertEquals("es" to "es", run(nano.copy(languagePolicy = LanguagePolicy.Fixed("es")), "en", null))
        assertEquals(null to null, run(nano.copy(languagePolicy = LanguagePolicy.AutoOnly(listOf("und"))), "en", null))
    }

    @Test fun audioBelowTheMinimumNeverReachesNativeCode() = runBlocking {
        val session = FakeTranscribeCppSession()
        val backend = TranscribeCppBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        assertEquals("", backend.transcribe(FloatArray(319)))
        assertEquals("", backend.transcribe(FloatArray(0)))
        assertTrue(session.calls.isEmpty())
        backend.transcribe(FloatArray(320) { if (it == 0) Float.NaN else if (it == 1) Float.POSITIVE_INFINITY else 0.5f })
        assertArrayEquals(floatArrayOf(0f, 0f, 0.5f), session.chunks.single().copyOf(3), 0f)
        backend.close()
    }

    @Test fun configuredLimitSplitsAudioWithoutLosingSamples() = runBlocking {
        val session = FakeTranscribeCppSession(onTranscribe = { TranscribeCppResult("${it.size}", null) })
        val backend = TranscribeCppBackend(configured(chunkSeconds = 10)) { _, _ -> session }
        backend.load(directory, "en")
        val samples = FloatArray(25 * SECOND) { it.toFloat() }
        val text = backend.transcribe(samples)
        assertTrue(session.chunks.size >= 3 && session.chunks.all { it.size <= 10 * SECOND })
        assertArrayEquals(samples, session.chunks.reduce { all, next -> all + next }, 0f)
        assertEquals(session.chunks.joinToString(" ") { "${it.size}" }, text)
        backend.close()
    }

    @Test fun refusedLongAudioIsRetriedInChunks() = runBlocking {
        val session = FakeTranscribeCppSession(onTranscribe = {
            require(it.size <= 40 * SECOND) { "transcribe_input_too_long" }
            TranscribeCppResult("part", null)
        })
        val backend = TranscribeCppBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        assertEquals("part part", backend.transcribe(FloatArray(60 * SECOND)))
        assertEquals(60 * SECOND, session.chunks.drop(1).sumOf { it.size })
        backend.close()
    }

    @Test fun otherFailuresAndShortRefusedAudioAreNotRetried() = runBlocking {
        for ((message, seconds) in listOf("other" to 60, "transcribe_input_too_long" to 20)) {
            val session = FakeTranscribeCppSession(onTranscribe = { throw IllegalArgumentException(message) })
            val backend = TranscribeCppBackend(nano) { _, _ -> session }
            backend.load(directory, "en")
            val failure = runCatching { backend.transcribe(FloatArray(seconds * SECOND)) }.exceptionOrNull()
            assertEquals(message, failure?.message)
            assertEquals(1, session.chunks.size)
            backend.close()
        }
    }

    @Test fun cancellationAbortsTheRunningCallAndSkipsAWaitingOne() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        lateinit var session: FakeTranscribeCppSession
        session = FakeTranscribeCppSession(onTranscribe = {
            entered.complete(Unit)
            session.waitForAbort()
        })
        val backend = TranscribeCppBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        val running = launch(Dispatchers.Default) { backend.transcribe(FloatArray(SECOND)) }
        withTimeout(5_000) { entered.await() }
        val waiting = launch(Dispatchers.Default) { backend.transcribe(FloatArray(SECOND)) }
        withTimeout(5_000) {
            waiting.cancelAndJoin()
            running.cancelAndJoin()
        }
        assertEquals(1, session.calls.count { it == "transcribe" })
        backend.close()
        assertNull(session.misuse)
    }

    @Test fun aResultThatArrivesAfterCancellationIsDiscarded() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val session = FakeTranscribeCppSession(onTranscribe = {
            entered.complete(Unit)
            check(release.await(5, TimeUnit.SECONDS))
            TranscribeCppResult("late", null)
        })
        val backend = TranscribeCppBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        val outcome = CompletableDeferred<Result<String>>()
        val job = launch(Dispatchers.Default) {
            outcome.complete(runCatching { backend.transcribe(FloatArray(SECOND)) })
        }
        withTimeout(5_000) { entered.await() }
        job.cancel()
        release.countDown()
        assertTrue(withTimeout(5_000) { outcome.await() }.exceptionOrNull() is CancellationException)
        backend.close()
        assertNull(session.misuse)
    }

    @Test fun closeAbortsTheRunningCallAndFreesOnlyAfterItReturns() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        lateinit var session: FakeTranscribeCppSession
        session = FakeTranscribeCppSession(onTranscribe = {
            entered.complete(Unit)
            session.waitForAbort()
        })
        val backend = TranscribeCppBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        val running = async(Dispatchers.Default) { runCatching { backend.transcribe(FloatArray(SECOND)) } }
        withTimeout(5_000) {
            entered.await()
            backend.close()
            assertTrue(running.await().exceptionOrNull() is CancellationException)
        }
        backend.close()
        assertEquals(listOf("transcribe", "free"), session.calls)
        assertNull(session.misuse)
        assertTrue(runCatching { backend.transcribe(FloatArray(SECOND)) }.exceptionOrNull() is IllegalStateException)
    }

    @Test fun abortsNeverReachAFreedSession() = runBlocking {
        val session = FakeTranscribeCppSession()
        val runner = TranscribeCppRunner(session)
        val aborts = launch(Dispatchers.Default) { repeat(10_000) { runner.cancel() } }
        runner.close()
        aborts.join()
        assertNull(session.misuse)
        assertEquals(listOf("free"), session.calls)
    }

    // Streaming

    @Test fun partialsReplaceEachOtherAndTheFinalTextWins() = runBlocking {
        val texts = ArrayDeque(listOf("hello", "hello", "", "Hello world"))
        val session = FakeTranscribeCppSession(
            onFeed = { texts.removeFirst() }, onFinalize = { TranscribeCppResult(" Hello, world. ", "en") })
        val backend = TranscribeCppStreamingBackend(nano) { _, _ -> session }
        backend.load(directory, "auto")
        val partials = Collections.synchronizedList(mutableListOf<String>())
        backend.startStreaming(partials::add) {}
        backend.acceptAudio(FloatArray(0))
        repeat(4) { backend.acceptAudio(FloatArray(400)) }
        assertEquals("Hello, world.", backend.finishStreaming())
        assertEquals(listOf("hello", "Hello world"), partials)
        assertEquals("en", backend.detectedLanguage)
        assertEquals(listOf("reset", "begin", "feed", "feed", "feed", "feed", "finalize", "reset"), session.calls)
        backend.close()
        assertNull(session.misuse)
    }

    @Test fun streamUsesTheRequestedLanguageAndCanStartAgain() = runBlocking {
        val session = FakeTranscribeCppSession()
        val backend = TranscribeCppStreamingBackend(nano) { _, _ -> session }
        backend.load(directory, "ar")
        repeat(2) { assertEquals("final", backend.transcribe(FloatArray(SECOND))) }
        assertEquals(listOf<String?>("ar", "ar"), session.languages)
        assertEquals("ar", backend.detectedLanguage)
        backend.close()
    }

    @Test fun silentStartOfAStreamIsNotFinalized() = runBlocking {
        val session = FakeTranscribeCppSession()
        val backend = TranscribeCppStreamingBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        assertEquals("", backend.transcribe(FloatArray(0)))
        assertFalse("finalize" in session.calls)
        backend.close()
    }

    @Test fun backlogIsReportedAndHidesOldPartials() = runBlocking {
        val decode = CountDownLatch(1)
        val session = FakeTranscribeCppSession(onFeed = {
            check(decode.await(5, TimeUnit.SECONDS))
            "text"
        })
        val backend = TranscribeCppStreamingBackend(nano, catchingUpSamples = 600) { _, _ -> session }
        backend.load(directory, "en")
        val catchingUp = Collections.synchronizedList(mutableListOf<Boolean>())
        backend.startStreaming({}, catchingUp::add)
        repeat(3) { backend.acceptAudio(FloatArray(400)) }
        assertEquals(listOf(true), catchingUp.toList())
        decode.countDown()
        backend.finishStreaming()
        assertEquals(listOf(true, false), catchingUp.toList())
        backend.close()
    }

    @Test fun failedStreamReportsTheFailureAndIsReset() = runBlocking {
        val failure = IllegalStateException("backend error")
        var fail = true
        val session = FakeTranscribeCppSession(onFeed = { if (fail) throw failure else "ok" })
        val backend = TranscribeCppStreamingBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        backend.startStreaming({})
        backend.acceptAudio(FloatArray(SECOND))
        assertEquals("backend error", runCatching { backend.finishStreaming() }.exceptionOrNull()?.message)
        assertEquals("reset", session.calls.last())
        fail = false
        assertEquals("final", backend.transcribe(FloatArray(SECOND)))
        backend.close()
        assertNull(session.misuse)
    }

    @Test fun closingAStreamAbortsDecodingAndFreesOnce() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        lateinit var session: FakeTranscribeCppSession
        session = FakeTranscribeCppSession(onFeed = {
            entered.complete(Unit)
            session.waitForAbort()
        })
        val backend = TranscribeCppStreamingBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        backend.startStreaming({})
        repeat(3) { backend.acceptAudio(FloatArray(SECOND)) }
        withTimeout(5_000) {
            entered.await()
            backend.close()
        }
        backend.close()
        assertEquals(listOf("reset", "begin", "feed", "reset", "free"), session.calls)
        assertNull(session.misuse)
    }

    @Test fun cancellingTheFinishAbortsDecodingAndResets() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        lateinit var session: FakeTranscribeCppSession
        session = FakeTranscribeCppSession(onFinalize = {
            entered.complete(Unit)
            session.waitForAbort()
        })
        val backend = TranscribeCppStreamingBackend(nano) { _, _ -> session }
        backend.load(directory, "en")
        val finishing = launch(Dispatchers.Default) { backend.transcribe(FloatArray(SECOND)) }
        withTimeout(5_000) {
            entered.await()
            finishing.cancelAndJoin()
        }
        assertEquals("reset", session.calls.last())
        backend.close()
        assertNull(session.misuse)
    }

    @Test fun finiteAudioIsNotCopied() {
        val samples = floatArrayOf(0.1f, -0.2f)
        assertSame(samples, samples.withFiniteSamples())
    }
}
