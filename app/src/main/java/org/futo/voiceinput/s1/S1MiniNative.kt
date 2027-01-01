package org.futo.voiceinput.s1

internal object S1MiniNative {
    init {
        System.loadLibrary("s1mini")
    }

    /** Returns [cleanedText, nativeMetricsJson]. */
    external fun normalize(
        nativeLibraryDir: String,
        modelPath: String,
        prompt: String,
        contextSize: Int,
        maxNewTokens: Int,
        threads: Int,
        runtime: String,
        fastMode: Boolean
    ): Array<String>

    external fun cancel()
    external fun unload()
    /** includeGpu opens the phone's GPU driver. */
    external fun availableBackends(nativeLibraryDir: String, includeGpu: Boolean): Array<String>
}
