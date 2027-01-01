# Model catalog release verification

Run the automated packaging check before collecting physical-device results:

```powershell
.\gradlew.bat :app:verifyDevDebugApk
```

It builds the dev debug APK, requires arm64-only native packaging, requires one ONNX Runtime and one Sherpa-ONNX JNI library, and reports the APK size and complete native-library list.

Compare it with a pre-Sherpa APK when that baseline is available:

```powershell
.\gradlew.bat :app:verifyDevDebugApk -PbaselineApk=C:\path\to\baseline.apk
```

The comparison reports the byte-size delta and added or removed native libraries. No pre-Sherpa baseline is stored in this repository, so that release result remains pending until one is supplied.

Last local dev-debug check (2026-07-21): 143,696,058 bytes; arm64-v8a; seven native libraries (`libandroidx.graphics.path.so`, `libmoonshine-jni.so`, `libmoonshine.so`, `libonnxruntime.so`, `libsherpa-onnx-jni.so`, `libvad_jni.so`, and `libvoiceinput.so`). Unit tests, APK verification, and lint passed. Re-run for the signed release candidate rather than treating this development build as final evidence.

## Physical-device results

Do not replace measurements with emulator results. Test a recent S24/S25-class phone and one meaningfully slower arm64 phone with the same release candidate and utterance set.

| Device / build | Profile | First useful partial (ms) | Final after stop (ms) | Real-time factor | Peak memory (MB) | Sustained thermals | Maximum backlog (ms) | Audio preserved / caught up |
| --- | --- | ---: | ---: | ---: | ---: | --- | ---: | --- |
| Recent S24/S25-class phone — pending | Low latency (80 ms) | | | | | | | |
| Recent S24/S25-class phone — pending | Balanced (160 ms) | | | | | | | |
| Recent S24/S25-class phone — pending | Accuracy (560 ms) | | | | | | | |
| Slower arm64 phone — pending | Low latency (80 ms) | | | | | | | |
| Slower arm64 phone — pending | Balanced (160 ms) | | | | | | | |
| Slower arm64 phone — pending | Accuracy (560 ms) | | | | | | | |

Balanced acceptance on the recent phone is a useful partial within one second, throughput at least as fast as incoming audio, and a caught-up final within one second after stopping. On the slower phone, record every failure mode and confirm audio is preserved until the recognizer catches up or offers a safe installed-model switch.

## Manual regression checklist

- Download confirmation, cellular warning, insufficient space, corruption, retention, inactive deletion, and manual update.
- Moonshine, Whisper, IME, recognition activity, VAD, cancellation, personal vocabulary, and error handling.
- Model-card wording matches observed behavior: live versus final-only, buffered versus cache-aware, English versus multilingual.
- Source and license notices are present for every downloadable model.
- ASR4ALL Medium Spanish: download, select, dictate in the keyboard and popup, retranscribe from history, delete after selecting another model. Confirm S1-mini and Basic text cleanup are skipped and the APK contains no Spanish model files.
- Cohere Transcribe 2.0 Nano: download, select, dictate in English, Arabic and Auto-detect, in the keyboard and popup; record for over 35 seconds; check memory and that the right CPU library loads on a phone without dot-product support.
- TinyASR: download two packs, switch between them, change the language, dictate while watching the live text, cancel once mid-sentence, record for over two minutes, retranscribe from history, delete. Confirm no `tinyasr*.tmp` file stays in the cache.
- Review Light, Balanced, and Demanding only after both devices have measured memory and real-time-factor results; the labels remain advisory and never gate installation.

## Source and license notices

- ASR4ALL: [FUTO model weights license](https://huggingface.co/futo-org/asr4all-m-es/resolve/0290ab55b803e8a37423a775888da10045ce933e/LICENSE), plus runtime notices in `app/src/main/assets/ASR4ALL-NOTICES.txt`. Medium Spanish also carries the "Developed using Basis Conversations 1500" attribution from its [model card](https://huggingface.co/futo-org/asr4all-m-es/blob/0290ab55b803e8a37423a775888da10045ce933e/README.md).
- Moonshine English models: [Moonshine AI source and MIT license](https://github.com/moonshine-ai/moonshine/blob/main/LICENSE).
- Nemotron English: [NVIDIA model source](https://huggingface.co/nvidia/nemotron-speech-streaming-en-0.6b) and [NVIDIA Open Model License](https://www.nvidia.com/en-us/agreements/enterprise-software/nvidia-open-model-license/).
- Nemotron 3.5 multilingual: [NVIDIA model source](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b) and [OpenMDW 1.1](https://www.nvidia.com/en-us/agreements/enterprise-software/open-model-data-weight-license/).
- Parakeet TDT: [NVIDIA model source](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- Parakeet TDT 110M: [NVIDIA and Suno model](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), converted to ONNX and quantized to INT8 by [Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models). The app uses the TDT decoder.
- Parakeet Unified: [NVIDIA model source](https://huggingface.co/nvidia/parakeet-unified-en-0.6b) under the [NVIDIA Open Model License](https://www.nvidia.com/en-us/agreements/enterprise-software/nvidia-open-model-license/).
- Cohere Transcribe 2.0 Nano: [Cohere Labs model](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) under Apache 2.0, converted to 4-bit GGUF by [handy-computer](https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf). The [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) runtime is MIT. Texts are in `app/src/main/assets/COHERE-NANO-NOTICES.txt`.
- TinyASR: [library](https://github.com/dkaraush/tinyasr) and [models](https://huggingface.co/TelegramMessenger/TinyASR) under Apache 2.0, trained mainly on YODAS (CC BY 3.0), with the MIT Silero VAD. Texts are in `app/src/main/assets/TINYASR-NOTICES.txt`.
- Sherpa-ONNX runtime and model exports: [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) under [Apache 2.0](https://github.com/k2-fsa/sherpa-onnx/blob/master/LICENSE).
