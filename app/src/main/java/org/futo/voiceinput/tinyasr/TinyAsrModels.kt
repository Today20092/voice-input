package org.futo.voiceinput.tinyasr

import org.futo.voiceinput.recognition.PerformanceClass
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelArtifact
import org.futo.voiceinput.recognition.TranscriptionBehavior
import java.util.Locale

/** One TinyASR download. It holds several languages, and each recording uses exactly one of them. */
class TinyAsrPack internal constructor(val languages: List<String>, val model: RecognitionModel) {
    /** The saved language when this pack has it, else the pack's first language. */
    fun language(saved: String): String = saved.takeIf { it in languages } ?: languages.first()
}

fun tinyAsrLanguageName(code: String): String = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)

object TinyAsrModels {
    const val DEFAULT_VARIANT = "en-es-it-pt"
    const val VAD_FILE = "silero_vad.onnx.gz"
    private const val REVISION = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"

    val packs = listOf(
        pack(DEFAULT_VARIANT, listOf("en", "es", "it", "pt"), 32_201_841,
            "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"),
        pack("ar", listOf("ar"), 31_288_180,
            "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3"),
        pack("fr-de", listOf("fr", "de"), 32_274_593,
            "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226"),
        pack("en-ru-uk", listOf("en", "ru", "uk"), 33_400_935,
            "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53")
    )

    fun selected(variant: String?) = packs.firstOrNull { it.model.variantId == variant } ?: packs.first()

    private fun pack(variant: String, languages: List<String>, sizeBytes: Long, sha256: String): TinyAsrPack {
        fun artifact(name: String, size: Long, hash: String) = RecognitionModelArtifact(
            name, "https://huggingface.co/TelegramMessenger/TinyASR/resolve/$REVISION/models/$name?download=true", size, hash)
        val names = languages.map(::tinyAsrLanguageName)
        val list = if (names.size < 3) names.joinToString(" and ")
            else names.dropLast(1).joinToString(", ") + " and " + names.last()
        return TinyAsrPack(languages, RecognitionModel(
            id = "tinyasr-$variant", version = REVISION, runtimeId = "tinyasr", variantId = variant,
            directoryName = "tinyasr-$variant", source = "TinyASR by Telegram Messenger",
            licenseAttribution = "Apache 2.0, trained mainly on YODAS (CC BY 3.0); Silero VAD MIT",
            displayName = "TinyASR $list",
            description = "Shows $list text as you speak. " +
                (if (languages.size > 1) "Choose one of these languages before recording. "
                    else "Other languages are in separate TinyASR downloads. ") +
                "Among the smallest models here, it needs little storage. " +
                "This experimental model has not been tested on a phone.",
            transcription = TranscriptionBehavior.LIVE,
            requiredCapabilities = setOf("streaming"),
            recognitionLanguages = list,
            performanceClass = PerformanceClass.UNMEASURED,
            artifacts = listOf(
                artifact("$variant.tzf.gz", sizeBytes, sha256),
                artifact(VAD_FILE, 1_936_861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13")
            )
        ))
    }
}
