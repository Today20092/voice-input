# Refreshable JSON model catalog

Status: Proposed design (design-only; no Kotlin/C++ implementation started).
Base branch: `codex/cohere-nano-tinyasr` (`1533a8e`, PR #60, v1.4.11-beta.5).
Working branch: `codex/refreshable-model-catalog`.

Uses terminology from [CONTEXT.md](../../CONTEXT.md) (*recognition model*, *installed model*, *model artifact*, *live / buffered live / final-only transcription*, *performance class*, *transcript cleanup*, *standard diagnostics*) and design terms from codebase design (*module*, *interface*, *implementation*, *seam*, *adapter*, *depth*, *locality*). Preserves [ADR 0001](../adr/0001-use-sherpa-onnx-for-nvidia-streaming.md) through [ADR 0004](../adr/0004-keep-external-keyboard-integration.md).

---

## 1. Context and problem statement

Adding Cohere Transcribe 2.0 Nano and four TinyASR packs in `1533a8e` required coordinated edits across 15 Kotlin source files:

- `app/src/main/java/org/futo/voiceinput/settings/Settings.kt` (`SpeechBackendType`, variant/language `SettingsKey` entries)
- `app/src/main/java/org/futo/voiceinput/recognition/RecognitionModelCatalog.kt` (`cards`, `models`, singletons)
- `app/src/main/java/org/futo/voiceinput/recognition/RecognitionModelLifecycle.kt` (`RecognitionModelSelection` fields, `readiness`, `updateRecognitionModelSelection`)
- `app/src/main/java/org/futo/voiceinput/recognition/ManagedRecognitionBackend.kt` (`selection()`, `managedRecognitionBackend`)
- `app/src/main/java/org/futo/voiceinput/settings/pages/ModelPresentation.kt` (links, language guidance, runtime summaries)
- `app/src/main/java/org/futo/voiceinput/settings/pages/Models.kt` (passing every variant field into `RecognitionModelSelection`)
- `app/src/main/java/org/futo/voiceinput/settings/pages/Languages.kt` (per-runtime `when` / `if` branches)
- `app/src/main/java/org/futo/voiceinput/settings/pages/Harper.kt` (`forcedLanguage` `when (backend)` branch)
- `app/src/main/java/org/futo/voiceinput/s1/S1MiniEnglishGate.kt` (hardcoded `when (backend)` English assumptions)
- `app/src/main/java/org/futo/voiceinput/harper/HarperEnglishGate.kt` (hardcoded `when (backend)` English assumptions)
- `app/src/main/java/org/futo/voiceinput/benchmark/BenchmarkModels.kt` (`defaultLanguage`, `supportsLanguage`, `identity`)
- `app/src/main/java/org/futo/voiceinput/AudioRecognizer.kt` (`RecognitionModelSelection` construction and hardcoded streaming `backendType` list at lines 661–666)
- `app/src/main/java/org/futo/voiceinput/history/AudioHistory.kt` (`RecognitionModelSelection` construction)
- `app/src/main/java/org/futo/voiceinput/diagnostics/AppDiagnostics.kt` (variant lookup in `settings()`)
- `app/src/main/java/org/futo/voiceinput/diagnostics/DiagnosticConfiguration.kt` (closed `runtimes` allowlist)

That fan-out exists because **model identity**, **engine adapters**, **language/cleanup capabilities**, and **catalog metadata** are all coupled to `SpeechBackendType` and Kotlin singletons.

Meanwhile, `codex/cohere-nano-tinyasr` (`1533a8e`) already ships every major runtime engine:

- `transcribe.cpp` v0.6.0 (isolated `baseline` and `dotprod` ARM64 builds)
- `TinyASR` 0.1.0 (dependency-free Rust C API)
- `Sherpa-ONNX` 1.13.4 (offline transducer, online streaming transducer, offline Cohere)
- `ExecuTorch` 1.2.0 (`ASR4ALL` including `m-es`)
- `Moonshine` 0.0.68 (ORT 1.23.0, KleidiAI disabled)
- `Whistle` (Cactus Needle), `Phonon 2` (`phonon-2-c`), `Parakeet Redux` (`parakeet.cpp`), and legacy `Whisper GGML`

Notably, `app/src/main/cpp/cohere_nano_jni.cpp` already links all of `transcribe.cpp` v0.6.0 and calls only generic APIs (`transcribe_log_set`, `transcribe_open`, `transcribe_run`, `transcribe_full_text`, `transcribe_session_free`). Generalizing the catalog and existing runtime adapters therefore unlocks dozens of additional recognition models across `transcribe.cpp`, `TinyASR`, `Sherpa-ONNX`, `ASR4ALL`, and `Moonshine` **with zero APK rebuilds**.

---

## 2. Goals and non-goals

### Goals

- **Zero-code model additions and version bumps** for already-shipped runtime engines: publish a signed JSON catalog and users see new downloadable recognition models and optional updates without installing a new APK.
- **Offline-first operation**: ship `app/src/main/assets/model-catalog.json` inside the APK; remote refresh is explicit and user-triggered; dictation and IME startup never block on the network or remote cache reads.
- **Cryptographic integrity and safety**: verify catalog signature (ECDSA P-256) before caching, enforce strict URL/path/schema validation, and keep existing per-artifact size and lowercase SHA-256 verification before activating any model artifact.
- **Full backward compatibility**: preserve the bundled `ASR4ALL Medium` default, existing saved selections and language choices, already-installed models, optional versioned upgrades (retaining working files until replacement validates), and content-free standard diagnostics per [ADR 0003](../adr/0003-local-content-free-app-diagnostics.md).
- **Single source of truth (locality)**: eliminate hardcoded `SpeechBackendType` fan-out across UI, cleanup gates, diagnostics, audio history, and comparison screens.

### Non-goals (v1)

- Replacing Sherpa-ONNX or consolidating runtimes (retains [ADR 0001](../adr/0001-use-sherpa-onnx-for-nvidia-streaming.md); any runtime replacement requires separate phone benchmarks and a new ADR).
- Migrating legacy `whisper_ggml` models out of `ENGLISH_MODELS` / `MULTILINGUAL_MODELS` (retains existing Whisper fallback path).
- Automatic background catalog polling or silent model downloads (preserves explicit user control over transfers).
- Supporting brand-new neural architectures without an app update (a new architecture still needs native runtime support and a bumped engine version).
- `transcribe.cpp` streaming JNI (`transcribe_stream_*`) — deferred to Phase 4.
- Direct runtime consumption of desktop `handy-computer/models` `catalog.json` (its schema targets desktop GGUF quants and GPU rigs; we import curated entries at publish time instead).
- Arbitrary unverified user-supplied local `.gguf` import — deferred to Phase 4.

---

## 3. Shipped engine coverage matrix

Each compiled runtime exposes a stable `engine` identifier and `engineVersion`. A remote catalog entry declares its target `engine`, optional `minEngineVersion`, optional `requiredCapabilities`, and typed `runtimeConfig`.

| `engine` | Shipped runtime | `runtimeConfig` fields | Zero-code models unlocked |
| --- | --- | --- | --- |
| `transcribe_cpp` | `transcribe.cpp` v0.6.0 (generalized from `cohere_nano`) | `modelFile`, `minSamples` (default `320`), `chunkSeconds` (optional), `maxThreads` (default `4`) | Offline GGUFs across all 16+ supported families on `huggingface.co/handy-computer`: Cohere 2.0 Nano Q4/Q8, Cohere Arabic, Parakeet Ultra / Primeline / TDT, Qwen3-ASR 0.6B, Granite 5.0 TurboCTC, Canary, SenseVoice, GigaAM, etc. |
| `tinyasr` | `TinyASR` 0.1.0 | `modelFile`, `vadFile` | Any remaining `.tzf.gz` language packs from `TelegramMessenger/TinyASR` (plus revision updates) |
| `sherpa_offline_transducer` | `Sherpa-ONNX` 1.13.4 | `encoder`, `decoder`, `joiner`, `tokens`, `featureDim` (`80` or `128`), `modelType` (`"nemo_transducer"`), `keepWarm` (boolean) | Parakeet TDT / 110M, Orukeet, and new NeMo TDT/RNNT INT8 exports |
| `sherpa_online_transducer` | `Sherpa-ONNX` 1.13.4 | `encoder`, `decoder`, `joiner`, `tokens`, `featureDim`, `languageTagRegex` (optional) | Nemotron EN profiles (80/160/560 ms), Nemotron 3.5 Multilingual, Parakeet Unified, and future streaming transducer exports |
| `sherpa_offline_cohere` | `Sherpa-ONNX` 1.13.4 | `encoder`, `decoder`, `tokens`, `chunkSeconds` (`35`), `usePunct`, `useItn` | Cohere ONNX INT8 exports |
| `asr4all` | `ExecuTorch` 1.2.0 | `pteFile`, `metadataFile`, inline `geometry` object (verified against `.pte` SHA-256; falls back to `assets/asr4all-geometry.json`) | New language/size ASR4ALL `.pte` releases (e.g., future `s-es`, `l-es`, other languages) |
| `moonshine` | `Moonshine` 0.0.68 | `arch` (`"tiny_streaming"`, `"small_streaming"`, `"medium_streaming"`) | Moonshine Tiny/Small/Medium streaming model updates (quantized `.ort` assets) |
| `parakeet_redux` | `parakeet.cpp` (pinned) | `modelFile` | Revision updates and compatible packed ternary GGUF checkpoints |
| `phonon` | `phonon-2-c` (pinned) | `modelFile` (or archive artifacts matching `PhononModel`) | Revision updates in the pinned 5-value format |
| `whistle` | Cactus Needle (pinned) | `modelFile` | Revision updates in the pinned Needle format |
| `whisper_ggml` | Legacy `whisper.cpp` | *(unchanged legacy path)* | Not moved into JSON catalog in v1; stays on `ENGLISH_MODELS` / `MULTILINGUAL_MODELS` |

---

## 4. Module architecture and seams

### 4.1 Deep module: `RecognitionCatalogRepository`

Place a single deep module at the catalog seam in `app/src/main/java/org/futo/voiceinput/recognition/`. Callers see a small interface while parsing, signature checking, compatibility filtering, overlay merging, and installed-manifest recovery stay encapsulated inside the implementation.

```kotlin
data class CatalogSnapshot(
    val source: CatalogSource,              // BUNDLED | CACHED_REMOTE | REMOTE
    val catalogVersion: Int,
    val publishedAt: String?,
    val cards: List<RecognitionModelCard>,
    val models: List<RecognitionModel>,
    val skippedIncompatibleCount: Int,
    val lastCheckedEpochMs: Long?
)

sealed interface CatalogRefreshResult {
    data class Updated(val snapshot: CatalogSnapshot, val addedCount: Int, val updatedCount: Int) : CatalogRefreshResult
    data class NotModified(val checkedEpochMs: Long) : CatalogRefreshResult
    data class Failed(val kind: CatalogRefreshFailureKind) : CatalogRefreshResult // NETWORK | HTTP | SIZE_LIMIT | SIGNATURE | SCHEMA | IO | UNAVAILABLE | ROLLBACK
}

class RecognitionCatalogRepository(
    private val bundledSource: () -> String,
    private val cacheDirectory: File,
    private val modelStore: RecognitionModelStore,
    private val engineRegistry: EngineCapabilityRegistry,
    private val fetcher: CatalogFetcher,
    private val verifier: CatalogSignatureVerifier,
    private val allowUnsignedOverride: Boolean = false
) {
    val current: StateFlow<CatalogSnapshot>
    fun modelById(id: String): RecognitionModel?
    fun resolveSelection(selection: RecognitionModelSelection): RecognitionModel?
    suspend fun refresh(force: Boolean = false): CatalogRefreshResult
    suspend fun clearRemoteCache()
}
```

Key invariants:

- **Synchronous startup**: `current` initializes immediately from bundled `assets/model-catalog.json` (small, in-APK, zero network).
- **Off-main-thread overlay load**: reading `filesDir/catalog/remote-catalog.json`, verifying its signature, and scanning installed `.model_manifest.json` files run on `Dispatchers.IO` so IME launch and settings startup never block the UI thread (matching architecture improvement #36).
- **Bundled default protection**: remote overlays cannot hide, replace the runtime of, or downgrade the bundled default (`asr4all-m`).
- **Two real adapters at the fetcher/verifier seams**: production HTTP + Android ECDSA P-256 verifier, and deterministic in-memory fakes for JVM tests.
- **`RecognitionModelCatalog` becomes a thin compatibility façade** delegating to the repository while call sites migrate in Phase 1.

### 4.2 Declarative `RecognitionModel` capabilities

Move scattered `when (backend)` rules into `RecognitionModel` data so adding a model in JSON configures UI, language controls, cleanup gates, streaming capture, benchmarks, and diagnostics automatically.

```kotlin
sealed interface LanguagePolicy {
    data class Fixed(val code: String) : LanguagePolicy
    data class AutoOnly(
        val codes: List<String>,
        val reportsDetectedLanguage: Boolean
    ) : LanguagePolicy
    data class SelectRequired(
        val codes: List<String>,
        val defaultCode: String
    ) : LanguagePolicy
    data class SelectOrAuto(
        val codes: List<String>,
        val defaultCode: String,
        val reportsDetectedLanguage: Boolean
    ) : LanguagePolicy
}
```

New fields on `RecognitionModel`:

- `cardId: String` and `familyGroup: String` (replaces hardcoded `when (card.runtimeId)` grouping in `ModelPresentation.kt`)
- `engine: String` (from Section 3; existing `runtimeId` stays for compatibility with diagnostics/legacy settings)
- `minEngineVersion: String?`
- `requiredCapabilities: Set<String>` (empty by default; validated against `EngineCapabilityRegistry`)
- `runtimeConfig: JsonObject` (engine-specific config validated by that engine's adapter before activation)
- `languagePolicy: LanguagePolicy`
- `hasBuiltInCleanup: Boolean` (replaces `backend == SpeechBackendType.Asr4all` bypass in `S1MiniTranscriptCleaner.kt`)
- `assumeEnglishForS1WhenUndetected: Boolean = false` (set `true` only on legacy `parakeet`, `orukeet`, and `nemotron` multilingual auto entries so `S1MiniEnglishGateTest` and `HarperEnglishGateTest` preserve 100% existing behavior; new JSON models default safely to `false`)
- `infoUrl: String?` (replaces hardcoded `when (model.runtimeId)` publisher URL map in `ModelPresentation.kt`)
- `runtimeSummary: String?` (replaces hardcoded runtime description strings in `ModelPresentation.kt`)
- `experimental: Boolean = false`

Call-site simplifications:

- `AudioRecognizer.kt:661-666`: replace the hardcoded streaming `backendType` list with `model.transcription != TranscriptionBehavior.FINAL_ONLY`.
- `Languages.kt`: render `SettingRadio` directly from `model.languagePolicy` (`Fixed` / `AutoOnly` show guidance only; `SelectRequired` renders `codes`; `SelectOrAuto` prepends `"auto"` / `"Auto-detect"`).
- `Harper.kt`: derive `confirmedEnglish` / `canDeclareEnglish` from `HarperEnglishGate` using the resolved `RecognitionModel` and selected language.
- `S1MiniEnglishGate.kt` / `HarperEnglishGate.kt`: keep legacy overloads for Whisper and tests, add `RecognitionModel`-based evaluation driven by `languagePolicy` and `assumeEnglishForS1WhenUndetected`.
- `BenchmarkModels.kt`: derive `defaultLanguage`, `supportsLanguage(language)`, and `identity` from `model.languagePolicy`, `model.engine`, and `model.runtimeConfig`.

### 4.3 Backwards-compatible selection and language persistence

Add two keys to `Settings.kt` without removing existing keys:

- `SELECTED_MODEL_ID`: `stringPreferencesKey("selected_recognition_model_id")` (empty string = unset; `"whisper_ggml"` = sentinel for legacy Whisper selection)
- `MODEL_LANGUAGES`: `stringPreferencesKey("recognition_model_languages")` (JSON-encoded `Map<String, String>` keyed by `model.id`)

Resolution rules:

1. **Selection read**: if `SELECTED_MODEL_ID` is non-empty, return `"whisper_ggml"` sentinel or `catalog.modelById(id)`. Otherwise fall back to the legacy tuple `(SPEECH_BACKEND, ASR4ALL_VARIANT, MOONSHINE_MODEL_VARIANT, NEMOTRON_PROFILE, TINYASR_VARIANT)`.
2. **Language read**: look up `MODEL_LANGUAGES[model.id]`; if absent, fall back to the matching legacy key (`COHERE_LANGUAGE`, `COHERE_NANO_LANGUAGE`, `TINYASR_LANGUAGE`, `NEMOTRON_MULTILINGUAL_LANGUAGE`); validate against `model.languagePolicy`, falling back to `defaultCode` / `"auto"` / `codes.first()`.
3. **Selection and language write**: always update `SELECTED_MODEL_ID` and `MODEL_LANGUAGES`. When the selected model matches a legacy built-in runtime/variant, also mirror the legacy DataStore keys so downgrading or reading older settings remains consistent.

`RecognitionModelSelection` simplifies to carry `modelId: String?` while preserving legacy fields for fallback resolution and existing tests.

### 4.4 Installed-model preservation (`.model_manifest.json`)

Write `.model_manifest.json` (serialized `RecognitionModel` JSON) alongside `.download_complete` inside the model directory during `RecognitionModelStore.activateStaged()` and `completeInstall()`.

Merge rules on catalog load:

1. **Version bump for an installed model**: if the active catalog has a newer `version` for an installed `model.id` (same `directoryName` and artifact names), attach the installed manifest into `supportedOlderVersions`. Existing `RecognitionModelLifecycle` logic then automatically shows **"Optional update"** / **"Update"** while keeping the working installed version active until the replacement validates.
2. **Removed from catalog**: if an installed `.model_manifest.json` exists on disk whose `id` is absent from both bundled and remote catalogs (and whose `engine` is still supported), keep it in the snapshot marked as a local/retired installed model so dictation keeps working and explicit deletion stays available.
3. **Existing pre-manifest installs**: for models installed before `.model_manifest.json` existed, the bundled catalog supplies the matching manifest on first read and opportunistically leaves dictation unbroken (no re-download required).

### 4.5 Backend generalization and warm-cache keying

Change the backend construction seam in `ManagedRecognitionBackend.kt` from:

```kotlin
internal fun managedRecognitionBackend(
    context: Context,
    selection: RecognitionModelSelection,
    languageOverride: String? = null
): SpeechBackend
```

to accept the resolved `RecognitionModel` directly (with a thin overload if legacy callers still pass `RecognitionModelSelection`):

```kotlin
internal fun managedRecognitionBackend(
    context: Context,
    model: RecognitionModel,
    languageOverride: String? = null
): SpeechBackend
```

Each adapter reads filenames, dimensions, and limits from `model.runtimeConfig` and its directory from `RecognitionModelStore(context.filesDir).modelDirectory(model)` instead of reaching back into global singletons like `RecognitionModelCatalog.cohereTranscribe` or `CohereNanoModel.model`.

Key changes per backend:

- **`TranscribeCppBackend`** (generalized from `cohere_nano_jni.cpp` / `CohereNanoBackend`):
  - Keep `transcribe_log_set(nullptr, nullptr)` so no dictated text can ever reach Logcat.
  - Add `transcribe_set_abort_callback` wired to coroutine cancellation (`std::atomic<bool>` flipped on cancellation; never swap callback mid-run per `transcribe.h` threading contract).
  - Return `transcribe_detected_language(session)` alongside UTF-8 text bytes so models that report detected language integrate cleanly with `S1MiniEnglishGate` and `HarperEnglishGate`.
  - Pass `numThreads = availableProcessors().coerceIn(1, runtimeConfig.maxThreads)` from Kotlin instead of hardcoding `4`.
  - Handle `TRANSCRIBE_ERR_INPUT_TOO_LONG` and `TRANSCRIBE_ERR_OUTPUT_REPETITION` honestly: optional Kotlin quiet-window chunking via `runtimeConfig.chunkSeconds` for hard-context-cap models, and clear non-success error reporting instead of silently truncating.
  - Preserve `baseline` vs `dotprod` runtime CPU dispatch (`asimddp` + `asimdhp` in `/proc/cpuinfo`, no `i8mm` so ggml keeps tinyBLAS).
- **`ParakeetEngineManager`**:
  - Key the warm cached backend by `(model.id, model.version)` instead of storing a single unkeyed `ParakeetBackend?`. Switching to another Sherpa model or activating a version update closes and replaces the warm instance rather than reusing stale weights.
  - Generalize `releaseParakeetArtifacts` to take `model: RecognitionModel` (matching `engine == "sherpa_offline_transducer"` and `runtimeConfig.keepWarm`).
- **`Asr4allBackend`**:
  - Verify `geometry` SHA-256 against `model.artifacts.first().sha256` before constructing `Asr4allDecoder`. Read inline `geometry` from `runtimeConfig` when present; fall back to `assets/asr4all-geometry.json` for built-in variants.
- **`DownloadActivity.refreshRecognitionModel()`**:
  - Resolve `EXTRA_MODEL_ID` via `RecognitionCatalogRepository.modelById(id)` instead of `RecognitionModelCatalog.models`. If a remote catalog was reset while the download activity is recreating, fall back to the verified manifest extras already on the `Intent` rather than crashing or losing progress.

### 4.6 Diagnostics compliance (ADR 0003)

- Update `DiagnosticStore` constructor to accept `isKnownModel: (String) -> Boolean` (instead of a frozen `knownModels: Set<String>` snapshot taken at process launch). Accept IDs present in `RecognitionCatalogRepository`, legacy Whisper IDs, `"s1_mini"`, or matching the strict slug regex `^[a-z0-9][a-z0-9._-]{0,63}$` so remotely added models remain diagnosable without allowing arbitrary strings or transcript leakage.
- Keep `DiagnosticConfiguration.runtimes` as a closed compile-time allowlist of shipped engine/runtime IDs (never populated from untrusted JSON).
- Add three content-free events to `DiagnosticEvent` and supporting metrics to `DiagnosticMetric`:
  - `CATALOG_REFRESH_STARTED`
  - `CATALOG_REFRESH_FINISHED` (`catalogVersion`, model count, skipped incompatible count, duration ms)
  - `CATALOG_REFRESH_FAILED` (failure kind enum only — never URLs, HTTP bodies, error messages, or model descriptions)
- Never log catalog descriptions, URLs, or model titles in standard diagnostics.

---

## 5. JSON schema (`schemaVersion: 1`) and validation rules

Parse with `kotlinx.serialization.json.Json { ignoreUnknownKeys = true }` (already bundled in `app/build.gradle`; zero new dependencies).

### 5.1 Example payload

```json
{
  "schemaVersion": 1,
  "catalogVersion": 2026122901,
  "publishedAt": "2026-12-29T16:30:00Z",
  "cards": [
    {
      "id": "cohere-nano",
      "familyGroup": "Cohere",
      "displayName": "Cohere Transcribe 2.0 Nano",
      "description": "Compact multilingual transcription in 14 languages, including Arabic and English.",
      "transcription": "final_only",
      "recognitionLanguages": "14 languages, including Arabic and English"
    },
    {
      "id": "tinyasr",
      "familyGroup": "TinyASR",
      "displayName": "TinyASR",
      "description": "Small downloads for groups of languages. Returns text after recording stops.",
      "transcription": "final_only",
      "recognitionLanguages": "9+ languages in separate packs"
    }
  ],
  "models": [
    {
      "id": "cohere-transcribe-2.0-nano-q4",
      "cardId": "cohere-nano",
      "familyGroup": "Cohere",
      "engine": "transcribe_cpp",
      "minEngineVersion": "0.6.0",
      "runtimeId": "cohere_nano",
      "variantId": "q4",
      "version": "e964315c3683c5c767418452ccce0819f455ac11",
      "directoryName": "cohere-transcribe-2.0-nano-q4",
      "displayName": "Cohere Transcribe 2.0 Nano (Q4)",
      "description": "Turns speech in 14 languages, including Arabic and English, into text after you stop recording. Choose a language or let the model detect it.",
      "source": "Cohere Labs, converted to GGUF by handy-computer",
      "licenseAttribution": "Apache 2.0; transcribe.cpp runtime MIT",
      "infoUrl": "https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano",
      "runtimeSummary": "transcribe.cpp 0.6.0, 4-bit GGUF, ARM64 CPU",
      "experimental": true,
      "transcription": "final_only",
      "recognitionLanguages": "14 languages, including Arabic and English",
      "performanceClass": "unmeasured",
      "languagePolicy": {
        "type": "select_or_auto",
        "codes": ["en", "fr", "de", "it", "es", "pt", "el", "nl", "pl", "zh", "ja", "ko", "vi", "ar"],
        "defaultCode": "auto",
        "reportsDetectedLanguage": false
      },
      "hasBuiltInCleanup": false,
      "assumeEnglishForS1WhenUndetected": false,
      "runtimeConfig": {
        "modelFile": "cohere-transcribe-2.0-nano-Q4_K_M.gguf",
        "minSamples": 320,
        "maxThreads": 4
      },
      "artifacts": [
        {
          "name": "cohere-transcribe-2.0-nano-Q4_K_M.gguf",
          "url": "https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf/resolve/e964315c3683c5c767418452ccce0819f455ac11/cohere-transcribe-2.0-nano-Q4_K_M.gguf?download=true",
          "sizeBytes": 334728224,
          "sha256": "96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81"
        }
      ],
      "archive": null,
      "archiveRoot": null
    }
  ]
}
```

### 5.2 Validation rules

**Catalog-level (reject the entire catalog on failure; retain prior valid cache or bundled catalog):**

- `schemaVersion == 1` (reject any other value cleanly).
- `catalogVersion > 0`.
- Valid UTF-8 JSON within the response size cap (512 KB).
- Valid ECDSA P-256 signature over the exact raw response bytes (release builds always enforce; `dev` flavor allows an explicit opt-in unsigned local override).
- Reject downgrade if a remote `catalogVersion` is lower than the bundled `catalogVersion`.

**Model-level (skip invalid or incompatible models gracefully rather than failing the whole catalog):**

- Unique `id` matching `^[a-z0-9][a-z0-9._-]{0,63}$`.
- Unique `directoryName` (non-blank, not `.` or `..`, no `/` or `\`).
- `artifacts` non-empty, unique flat filenames (no `/`, `\`, `.`, `..`).
- Every artifact and optional `archive`: `sizeBytes > 0`, `sha256` matches lowercase `^[0-9a-f]{64}$`, URL starts with `https://` and host is in the allowlist:
  - `huggingface.co`
  - `github.com`
  - `objects.githubusercontent.com`
  - `release-assets.githubusercontent.com`
  - `download.moonshine.ai`
- `(archive == null) == (archiveRoot == null)`.
- `engine` must be registered in `EngineCapabilityRegistry`, installed engine version must satisfy `minEngineVersion` (semver comparison), and all `requiredCapabilities` must be present.
- `runtimeConfig` must pass the target engine's schema check (e.g., referenced `modelFile` / `encoder` / `pteFile` exists in `artifacts`, inline `asr4all` geometry SHA-256 matches the `.pte` artifact).
- `languagePolicy` codes must be non-empty valid ISO/BCP-47 tags; `defaultCode` must be in `codes` (or `"auto"` for `select_or_auto`).
- Every skipped model caused by newer `engine` / `minEngineVersion` / `requiredCapabilities` increments `skippedIncompatibleCount`, surfaced as a non-blocking banner in Model Options (*"N newer models require an app update"*).

---

## 6. Trust, refresh UX, and maintainer publishing pipeline

### 6.1 User experience in Model Options

- Explicit **"Check for new models"** action at the top or bottom of Model Options (works identically across `standalone`, `dev`, `fDroid`, and `playStore` flavors).
- Shows compact status metadata: catalog source (`Built-in` or `Updated`), catalog version, and last-checked timestamp.
- Shows a non-blocking notice when `skippedIncompatibleCount > 0` (*"N newer models require an app update"*).
- Provides **"Reset to built-in catalog"** to clear `filesDir/catalog/remote-catalog.json` while keeping all already-installed models intact (via `.model_manifest.json`).
- Zero background polling and zero automatic model downloads.

### 6.2 Transport and signature verification

- **Pinned endpoint**: dedicated GitHub Release tag under `Today20092/voice-input` (for example `model-catalog-v1`) hosting two assets:
  - `models.json`
  - `models.json.sig` (detached raw ASN.1/DER ECDSA P-256 signature over `models.json` bytes)
- **HTTP hygiene**: OkHttp with 15 s call timeout, `If-None-Match` using the saved `ETag`, `304 Not Modified` handling, and a hard **512 KB** streaming byte cap on `models.json` (and 4 KB cap on `models.json.sig`).
- **Verification**: Android platform `java.security.Signature.getInstance("SHA256withECDSA")` (API 26+; zero extra dependencies). The X.509 SPKI public key is compiled into `BuildConfig.MODEL_CATALOG_PUBLIC_KEY`.
  - Release builds (`standalone`, `playStore`, `fDroid`) require a valid signature with no override.
  - `dev` / `devSameId` flavors may support an explicit unsigned local file or test URL override for development.
- **Atomic cache replacement**: write verified `models.json`, `models.json.sig`, and metadata (`etag`, `lastCheckedEpochMs`) to temp files, fsync, and rename into `filesDir/catalog/`. Any failure leaves the previous valid remote cache (or bundled catalog) untouched.

### 6.3 Maintainer and agent publishing workflow

- **Source of truth in Git**: `catalog/v1/models.json` (copied over `app/src/main/assets/model-catalog.json` before an app release). Between releases it can move ahead of the bundled asset, but its `catalogVersion` must never be lower.
- **Validator script**: `tools/validate_model_catalog.py` (Python standard library, mirroring the Kotlin rules: schema, unique IDs/paths, SHA-256 format, HTTPS host allowlist, optional `--check-urls` HEAD check verifying HTTP 200 and `Content-Length`).
- **CI publisher workflow**: `.github/workflows/publish-model-catalog.yml` triggered on pushes touching `catalog/v1/models.json` (or manual dispatch). It runs `validate_model_catalog.py`, signs `models.json` with a GitHub Actions secret (`MODEL_CATALOG_SIGNING_KEY_PEM`), and updates the `model-catalog-v1` release assets **without running an Android/Gradle build** — making catalog updates fast and cheap even under the low-memory workflow.
- **Optional import helper**: `tools/import_catalog_model.py` reads `handy-computer/models` `catalog.json` or `TelegramMessenger/TinyASR` model listings, extracts pinned Hugging Face commit revisions, exact file sizes, and SHA-256 hashes, and drafts a `catalog/v1/models.json` entry with Android-appropriate quants (e.g., Q4_K_M / Q8_0) and human-readable descriptions. An agent or maintainer reviews the diff and pushes; CI validates, signs, and publishes.

---

## 7. Phased delivery and verification plan

| Phase | Scope | Key deliverable |
| --- | --- | --- |
| **Phase 1: Bundled JSON catalog & seams** | Create `assets/model-catalog.json` mirroring every current managed model (incl. Cohere Nano 2 & 4 TinyASR packs); implement `RecognitionCatalogRepository`; add `SELECTED_MODEL_ID` / `MODEL_LANGUAGES` with legacy fallback; write `.model_manifest.json` on install; drive `ModelPresentation`, `Languages`, `Harper`, `S1MiniEnglishGate`, `HarperEnglishGate`, `AudioRecognizer`, `BenchmarkModels`, and `DiagnosticStore` from `RecognitionModel` fields. | Zero behavior regression; adding a model for an existing engine becomes a JSON-only change. |
| **Phase 2: Backend generalization & cache keying** | Replace singleton lookups in all adapters with `model` + `model.runtimeConfig`; generalize `cohere_nano_jni.cpp` / `CohereNanoBackend` to `TranscribeCppBackend` (abort callback, `transcribe_detected_language`, thread count from config, `INPUT_TOO_LONG` / `OUTPUT_REPETITION` handling, optional chunking); key `ParakeetEngineManager` by `(model.id, model.version)`; support inline `asr4all` geometry; update `DownloadActivity.refreshRecognitionModel()`. | Unlocks all `transcribe.cpp` v0.6.0 offline GGUFs, remaining TinyASR packs, and new Sherpa/ASR4ALL/Moonshine packages from JSON alone. |
| **Phase 3: Remote refresh, signing & CI publisher** | Add OkHttp `ETag` fetcher with 512 KB cap, ECDSA P-256 verifier, atomic cache store, content-free refresh diagnostics, Model Options **"Check for new models"** / **"Reset to built-in catalog"** UI, `catalog/v1/models.json`, `tools/validate_model_catalog.py`, `.github/workflows/publish-model-catalog.yml`, and optional `tools/import_catalog_model.py`. | End-to-end zero-code model publishing without rebuilding APKs. |
| **Phase 4: Follow-up (separate decision)** | `transcribe.cpp` streaming JNI (`transcribe_stream_*`), plus optional power-user local `.gguf` import using `transcribe_model_load_file(..., metadata_only = true)`. | Live streaming GGUFs and drop-in local files after phone benchmarks validate performance. |

### Testing matrix

- **JVM unit tests**:
  - Schema parsing, unknown-field tolerance, duplicate `id`/`directoryName` rejection, path-traversal filename rejection, URL host allowlist, lowercase SHA-256 format, `catalogVersion` downgrade protection.
  - ECDSA P-256 verifier: accept valid signature, reject tampered byte, reject wrong key, reject missing signature in release mode, honor explicit override only in `dev`.
  - Compatibility gating: unknown `engine`, higher `minEngineVersion`, missing `requiredCapabilities` skip cleanly and increment `skippedIncompatibleCount` without hiding valid models.
  - Legacy persistence: upgrading users with only legacy `SPEECH_BACKEND` / variant / language keys resolve identically; writes mirror legacy keys for built-in models.
  - Installed-model preservation: version bump populates `supportedOlderVersions` and `optionalUpgrade`; model removed from catalog stays usable and deletable via `.model_manifest.json`; bundled `asr4all-m` cannot be hidden or downgraded.
  - Cleanup gate parity: `S1MiniEnglishGate` and `HarperEnglishGate` produce identical results to current `SpeechBackendType` behavior for every built-in model, including `assumeEnglishForS1WhenUndetected` edge cases.
  - `DiagnosticStore`: accepts dynamically added catalog IDs and valid slugs; rejects malformed strings; refresh events carry zero URLs/descriptions/transcripts.
  - Fake-HTTP refresh: `200` updated, `304 Not Modified`, `404`/`500`, timeout, oversized body (> 512 KB), corrupt JSON leaving prior cache intact.
- **Android UI / integration tests**:
  - `DownloadActivity` recreation with a remote-only model resolves through `RecognitionCatalogRepository` (and falls back cleanly to Intent extras if cache was reset).
  - Model Options shows refresh status, incompatible-model banner, and reset button that preserves installed models.
  - Bundled `asr4all-m` remains non-deletable and selectable regardless of remote catalog state.
- **CI and packaging checks**:
  - `tools/validate_model_catalog.py` passes in CI for `catalog/v1/models.json` and `app/src/main/assets/model-catalog.json` separately. The files do not have to be identical: the release workflow and a JVM unit test only require the published `catalogVersion` to be equal to or higher than the bundled one, so models can be published between APK releases.
  - `tools/verify_native_packaging.py` stays synchronized with any native library rename (Section 8).
  - Follow the [low-memory workflow](../development.md#low-memory-workflow) if host RAM is constrained: run Gradle/lint/assembly/packaging verification in GitHub CI, and list physical-device checks (refresh over mobile network, downloading and running a newly published `transcribe.cpp` or `TinyASR` model, cancellation mid-decode, cold/warm timings) as pending until run on hardware.

---

## 8. Pitfalls and dependencies

1. **Stacked on PR #60 (`codex/cohere-nano-tinyasr`)**: wait for PR #60 CI to pass and merge (or rebase `codex/refreshable-model-catalog` onto updated `development`) before starting Kotlin/C++ implementation.
2. **Native library naming sync**: `cohere_nano_baseline` / `cohere_nano_dotprod` appear in `app/src/main/cpp/CMakeLists.txt`, `CohereNanoBackend.kt`, and `tools/verify_native_packaging.py` (`REQUIRED` and `PROJECT_SYMBOLS`). If Phase 2 renames them to `transcribe_cpp_baseline` / `transcribe_cpp_dotprod`, update all three together (or keep the `.so` names temporarily to minimize native packaging churn).
3. **`S1MiniEnglishGate` vs `HarperEnglishGate` divergence**: today `S1MiniEnglishGate` assumes English for undetected `Parakeet`, `Orukeet`, and `Nemotron` multilingual auto, while `HarperEnglishGate` requires explicit English confirmation (`HARPER_EXPLICIT_ENGLISH`). Keep `assumeEnglishForS1WhenUndetected` distinct from `languagePolicy` so Phase 1 does not silently change cleanup behavior.
4. **`DownloadActivity.refreshRecognitionModel()`**: currently looks up `RecognitionModelCatalog.models`; leaving it hardcoded will break activity recreation for any remotely added model.
5. **`Asr4allBackend` geometry verification**: inline JSON geometry in `runtimeConfig` must be checked against the pinned `asr_encoder.pte` SHA-256 before passing tensor shapes to ExecuTorch.
6. **`transcribe.cpp` offline audio limits and repetition**: hard-context-cap families return `TRANSCRIBE_ERR_INPUT_TOO_LONG` (and greedy decoders can return `TRANSCRIBE_ERR_OUTPUT_REPETITION`). Model entries for capped families should declare `chunkSeconds` so Kotlin splits long dictations at quiet windows, mirroring `CohereBackend`.
7. **Signing key rotation**: plan a fallback public key slot (e.g., list of trusted SPKI keys in `BuildConfig`) or ship a key rotation via a normal app update before expiring the signing key. Never commit the private signing key to Git.
8. **License attribution and notices**: remotely added models still must populate `source`, `licenseAttribution`, and `infoUrl` so Model Details shows accurate provenance. Adding a model that requires bundling a new license text for a new native runtime still requires an app update.
