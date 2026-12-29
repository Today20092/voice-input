package org.futo.voiceinput.transcribecpp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.futo.voiceinput.recognition.AUTO_LANGUAGE
import org.futo.voiceinput.recognition.LanguagePolicy
import org.futo.voiceinput.recognition.PerformanceClass
import org.futo.voiceinput.recognition.RecognitionCatalogRepository
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelArtifact
import org.futo.voiceinput.recognition.RecognitionModelStore
import org.futo.voiceinput.recognition.TranscriptionBehavior
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

sealed interface LocalGgufImportResult {
    data class Imported(val model: RecognitionModel) : LocalGgufImportResult
    data class Rejected(val reason: String) : LocalGgufImportResult
}

/** GGUF speech models that the user copied into the app. They are stored like downloaded models. */
class LocalGgufImportStore(
    private val filesDir: File,
    private val probe: (File) -> TranscribeCppMetadata = {
        TranscribeCppMetadata.fromJson(TranscribeCppNative.probeMetadata(it.absolutePath).decodeToString())
    }
) {
    private val store = RecognitionModelStore(filesDir)

    suspend fun importFromUri(context: Context, uri: Uri, displayFileName: String? = null): LocalGgufImportResult =
        importStream(displayFileName ?: withContext(Dispatchers.IO) { fileName(context, uri) }) {
            context.contentResolver.openInputStream(uri)
        }

    internal suspend fun importStream(displayFileName: String, open: () -> InputStream?): LocalGgufImportResult =
        withContext(Dispatchers.IO) {
            importMutex.withLock {
                removeInterruptedImports()
                val temporary = File.createTempFile(TEMPORARY_PREFIX, ".import", filesDir)
                try {
                    val sha256 = open()?.use { copy(it, temporary) }
                        ?: return@withLock LocalGgufImportResult.Rejected(UNREADABLE)
                    val metadata = try { probe(temporary) } catch (_: Exception) { null }
                    if (temporary.length() == 0L || metadata?.isAsr != true) {
                        return@withLock LocalGgufImportResult.Rejected("This file is not a supported ASR GGUF model.")
                    }
                    val model = describe(displayFileName, metadata, temporary.length(), sha256)
                    // The same file again: never replace weights that a running model may have mapped.
                    if (!store.isInstalled(model, verifyHashes = true)) install(model, temporary)
                    RecognitionCatalogRepository.installedModelsChanged()
                    LocalGgufImportResult.Imported(model)
                } catch (_: IOException) {
                    LocalGgufImportResult.Rejected(UNREADABLE)
                } catch (_: SecurityException) {
                    LocalGgufImportResult.Rejected("The app has no access to this file. Choose it again.")
                } finally {
                    temporary.delete()
                }
            }
        }

    fun scanInstalled(): List<RecognitionModel> = filesDir.listFiles().orEmpty()
        .filter { it.isDirectory && it.name.startsWith(DIRECTORY_PREFIX) }
        .sortedBy { it.name }
        .mapNotNull(store::readInstalledManifest)
        .filter { it.localImported && store.isInstalled(it) }

    /**
     * Returns false when [model] is not an imported model or could not be deleted. This cannot tell
     * whether the model is selected or in use; `RecognitionModelLifecycle.delete` refuses both.
     */
    suspend fun delete(model: RecognitionModel): Boolean = withContext(Dispatchers.IO) {
        if (!model.localImported || !model.directoryName.startsWith(DIRECTORY_PREFIX)) return@withContext false
        val deleted = runCatching { store.delete(model, selectedModelId = null) {} }.isSuccess
        RecognitionCatalogRepository.installedModelsChanged()
        deleted
    }

    /** Returns the lowercase SHA-256 of the copied bytes. */
    private suspend fun copy(input: InputStream, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        target.outputStream().use { output ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(model: RecognitionModel, temporary: File) {
        val staged = store.stagingDirectory(model)
        try {
            staged.deleteRecursively()
            if (!staged.mkdirs() || !temporary.renameTo(File(staged, model.artifacts.single().name)) ||
                !store.validateStaged(model)) throw IOException("Cannot store the imported model")
            try {
                store.activateStaged(model)
            } catch (failure: IllegalStateException) {
                throw IOException("Cannot activate the imported model", failure)
            }
        } finally {
            staged.deleteRecursively()
        }
    }

    /** Android can stop the app during a copy, which leaves files of several gigabytes behind. */
    private fun removeInterruptedImports() {
        filesDir.listFiles().orEmpty()
            .filter { it.name.startsWith(TEMPORARY_PREFIX) && (it.name.endsWith(".import") || it.name.endsWith(".staging")) }
            .forEach { it.deleteRecursively() }
    }

    private fun describe(
        displayFileName: String, metadata: TranscribeCppMetadata, sizeBytes: Long, sha256: String
    ): RecognitionModel {
        val originalName = displayFileName.substringAfterLast('/').substringAfterLast('\\')
            .let { if (it.endsWith(".gguf", ignoreCase = true)) it.dropLast(".gguf".length) else it }
        val safeName = originalName.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.', '_')
        val fileName = "${safeName.take(80).ifEmpty { "model" }}.gguf"
        // The hash keeps different files with the same name apart.
        val id = DIRECTORY_PREFIX + safeName.lowercase().take(40).ifEmpty { "model" } + "-" + sha256.take(8)
        val languages = metadata.languages.filter(LANGUAGE_CODE::matches).distinct()
        return RecognitionModel(
            id = id,
            version = sha256.take(12),
            runtimeId = ENGINE,
            variantId = null,
            directoryName = id,
            source = "Local GGUF import",
            licenseAttribution = metadata.license.trim().take(200).ifBlank { "See model source" },
            displayName = metadata.name.ifBlank { originalName }.filterNot { it.isISOControl() }.trim().take(80)
                .ifBlank { "Imported model" },
            description = "You imported this model from a file. Its speed and accuracy on this phone are not known.",
            transcription = if (metadata.supportsStreaming) TranscriptionBehavior.LIVE else TranscriptionBehavior.FINAL_ONLY,
            recognitionLanguages = when (languages.size) {
                0 -> "Languages not listed by the model"
                in 1..3 -> languages.joinToString(", ") { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
                else -> "${languages.size} languages"
            },
            performanceClass = PerformanceClass.UNMEASURED,
            artifacts = listOf(RecognitionModelArtifact(
                fileName, "https://local.invalid/$fileName", sizeBytes, sha256)),
            cardId = "local-gguf",
            familyGroup = "Imported models",
            engine = ENGINE,
            runtimeConfig = buildJsonObject {
                put("modelFile", fileName)
                put("maxThreads", 4)
                if (metadata.maxAudioMs > 0L) {
                    put("chunkSeconds", (metadata.maxAudioMs / 1000L).coerceIn(10L, 300L).toInt())
                }
            },
            languagePolicy = languagePolicy(languages, metadata.supportsLanguageDetect),
            infoUrl = metadata.repoUrl.takeIf { it.startsWith("https://") && it.length <= 500 },
            localImported = true
        )
    }

    private fun languagePolicy(codes: List<String>, detects: Boolean): LanguagePolicy = when {
        // "und" is the standard code for an unknown language. The catalog rules refuse "auto" and an empty list.
        codes.isEmpty() -> LanguagePolicy.AutoOnly(listOf("und"))
        detects -> LanguagePolicy.SelectOrAuto(codes, AUTO_LANGUAGE)
        codes.size == 1 -> LanguagePolicy.Fixed(codes.single())
        else -> LanguagePolicy.SelectRequired(codes, if ("en" in codes) "en" else codes.first())
    }

    private fun fileName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private companion object {
        const val ENGINE = "transcribe_cpp"
        const val DIRECTORY_PREFIX = "local-gguf-"
        const val TEMPORARY_PREFIX = ".$DIRECTORY_PREFIX"
        const val UNREADABLE = "The file could not be read or copied. Check the free storage and try again."
        // The same form that the catalog requires.
        val LANGUAGE_CODE = Regex("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*")
        val importMutex = Mutex()
    }
}
