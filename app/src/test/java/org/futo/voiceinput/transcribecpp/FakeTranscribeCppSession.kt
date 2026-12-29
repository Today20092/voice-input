package org.futo.voiceinput.transcribecpp

import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Records calls, and fails when the session is used in a way that would crash native code. */
internal class FakeTranscribeCppSession(
    private val onTranscribe: (FloatArray) -> TranscribeCppResult = { TranscribeCppResult("text", null) },
    private val onFeed: (FloatArray) -> String = { "" },
    private val onFinalize: () -> TranscribeCppResult = { TranscribeCppResult("final", null) }
) : TranscribeCppSession {
    val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val chunks: MutableList<FloatArray> = Collections.synchronizedList(mutableListOf())
    val languages: MutableList<String?> = Collections.synchronizedList(mutableListOf())
    @Volatile var misuse: String? = null
    private val aborted = CountDownLatch(1)
    @Volatile private var running = false
    @Volatile private var freed = false

    /** Blocks like a long native run, until cancel() is called. */
    fun waitForAbort(): Nothing {
        check(aborted.await(5, TimeUnit.SECONDS)) { "The native call was never aborted" }
        throw CancellationException("aborted")
    }

    override fun transcribe(samples: FloatArray, language: String?) = native("transcribe") {
        chunks += samples
        languages += language
        onTranscribe(samples)
    }

    override fun cancel() {
        if (freed) misuse = "cancel after free"
        aborted.countDown()
    }

    override fun streamBegin(language: String?): Unit = native("begin") { languages += language }

    override fun streamFeed(samples: FloatArray) = native("feed") {
        chunks += samples
        onFeed(samples)
    }

    override fun streamFinalize() = native("finalize") { onFinalize() }
    override fun streamReset(): Unit = native("reset") { }

    override fun free() {
        if (running) misuse = "free during a call"
        if (freed) misuse = "free twice"
        freed = true
        calls += "free"
    }

    private fun <T> native(name: String, body: () -> T): T {
        if (freed) misuse = "$name after free"
        if (running) misuse = "$name during another call"
        calls += name
        running = true
        try { return body() } finally { running = false }
    }
}
