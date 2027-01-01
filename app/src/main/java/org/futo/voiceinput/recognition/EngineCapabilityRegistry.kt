package org.futo.voiceinput.recognition

import org.futo.voiceinput.BuildConfig

/** The native runtimes compiled into this app, and what each one can run. */
class EngineCapabilityRegistry(private val engines: Map<String, Engine>) {
    data class Engine(val version: String, val capabilities: Set<String>)

    /** A malformed [minEngineVersion] counts as newer than anything shipped. */
    fun supports(
        engine: String,
        minEngineVersion: String? = null,
        requiredCapabilities: Set<String> = emptySet()
    ): Boolean {
        val shipped = engines[engine] ?: return false
        if (!shipped.capabilities.containsAll(requiredCapabilities)) return false
        if (minEngineVersion == null) return true
        val required = versionParts(minEngineVersion) ?: return false
        val installed = versionParts(shipped.version) ?: return false
        for (index in 0 until maxOf(required.size, installed.size)) {
            val difference = installed.getOrElse(index) { 0 }.compareTo(required.getOrElse(index) { 0 })
            if (difference != 0) return difference > 0
        }
        return true
    }

    companion object {
        val shipped = EngineCapabilityRegistry(mapOf(
            "transcribe_cpp" to Engine("0.6.0", setOf("offline", "streaming")),
            "tinyasr" to Engine("0.1.0", setOf("offline", "streaming")),
            "sherpa_offline_transducer" to Engine(BuildConfig.SHERPA_ONNX_VERSION, setOf("offline")),
            "sherpa_online_transducer" to Engine(BuildConfig.SHERPA_ONNX_VERSION, setOf("streaming")),
            "sherpa_offline_cohere" to Engine(BuildConfig.SHERPA_ONNX_VERSION, setOf("offline")),
            "asr4all" to Engine("1.2.0", setOf("streaming")),
            "moonshine" to Engine("0.0.68", setOf("streaming")),
            "parakeet_redux" to Engine("1.0.0", setOf("offline")),
            "phonon" to Engine("1.0.0", setOf("offline")),
            "whistle" to Engine("1.0.0", setOf("offline"))
        ))

        private fun versionParts(version: String): List<Int>? =
            version.takeIf { it.matches(Regex("[0-9]{1,9}(\\.[0-9]{1,9}){0,3}")) }
                ?.split('.')?.map { it.toInt() }
    }
}
