#include <jni.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <new>
#include <string>
#include <vector>
#include "transcribe.h"

// Errors carry status names only: never put recognized text in an exception.
namespace {
/** Keeps the abort flag alive exactly as long as the session that polls it. */
struct SessionHandle {
    transcribe_session* session = nullptr;
    std::atomic<bool> aborted{false};
    ~SessionHandle() { transcribe_session_free(session); }
};

bool abortRequested(void* handle) {
    return static_cast<SessionHandle*>(handle)->aborted.load(std::memory_order_acquire);
}

void throwNew(JNIEnv* env, const char* type, const char* message) {
    if (env->ExceptionCheck()) return;
    if (jclass exception = env->FindClass(type)) env->ThrowNew(exception, message);
}

void fail(JNIEnv* env, transcribe_status status) {
    if (status == TRANSCRIBE_ERR_ABORTED) {
        // kotlinx.coroutines.CancellationException is only a typealias of this class.
        throwNew(env, "java/util/concurrent/CancellationException", "Transcription cancelled");
    } else {
        throwNew(env, "java/lang/IllegalStateException", transcribe_status_string(status));
    }
}

/** Runs a JNI body without letting a C++ exception cross into the VM. */
template <typename Body>
auto guarded(JNIEnv* env, Body body) -> decltype(body()) {
    try {
        return body();
    } catch (const std::bad_alloc&) {
        throwNew(env, "java/lang/OutOfMemoryError", "Transcription allocation failed");
    } catch (...) {
        throwNew(env, "java/lang/IllegalStateException", "Transcription failed");
    }
    return decltype(body())();
}

/** A borrowed Java string. A null Java string stays a null pointer. */
class JavaString {
public:
    JavaString(JNIEnv* env, jstring source)
        : env(env), source(source), chars(source ? env->GetStringUTFChars(source, nullptr) : nullptr) {}
    ~JavaString() { if (chars) env->ReleaseStringUTFChars(source, chars); }
    JavaString(const JavaString&) = delete;
    JavaString& operator=(const JavaString&) = delete;
    const char* get() const { return chars; }
    /** True when the VM could not supply the characters; an exception is then pending. */
    bool failed() const { return source && !chars; }

private:
    JNIEnv* env;
    jstring source;
    const char* chars;
};

SessionHandle* requireSession(JNIEnv* env, jlong handle) {
    auto* session = reinterpret_cast<SessionHandle*>(handle);
    if (!session) fail(env, TRANSCRIBE_ERR_INVALID_ARG);
    return session;
}

/** Returns false with an exception pending. */
bool copySamples(JNIEnv* env, jfloatArray samples, std::vector<float>& pcm) {
    if (!samples) {
        fail(env, TRANSCRIBE_ERR_INVALID_ARG);
        return false;
    }
    pcm.resize(static_cast<size_t>(env->GetArrayLength(samples)));
    env->GetFloatArrayRegion(samples, 0, static_cast<jsize>(pcm.size()), pcm.data());
    return !env->ExceptionCheck();
}

/** Plain UTF-8, because JNI strings are Modified UTF-8. */
jbyteArray utf8(JNIEnv* env, const char* text, size_t size) {
    const auto length = static_cast<jsize>(size);
    jbyteArray bytes = env->NewByteArray(length);
    if (bytes && length) env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte*>(text));
    return bytes;
}

jbyteArray utf8(JNIEnv* env, const char* text) {
    return utf8(env, text, text ? std::strlen(text) : 0);
}

/** [transcript, detected language]; the language is empty when the model reports none. */
jobjectArray sessionResult(JNIEnv* env, const transcribe_session* session) {
    jclass byteArray = env->FindClass("[B");
    if (!byteArray) return nullptr;
    jobjectArray result = env->NewObjectArray(2, byteArray, nullptr);
    if (!result) return nullptr;
    const char* values[] = {transcribe_full_text(session), transcribe_detected_language(session)};
    for (jsize i = 0; i < 2; ++i) {
        jbyteArray bytes = utf8(env, values[i]);
        if (!bytes) return nullptr;
        env->SetObjectArrayElement(result, i, bytes);
    }
    return result;
}

transcribe_run_params runParams(const char* language) {
    transcribe_run_params run;
    transcribe_run_params_init(&run);
    run.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
    run.language = language;
    return run;
}

std::string quoted(const char* text) {
    std::string json = "\"";
    for (const char* c = text ? text : ""; *c; ++c) {
        if (*c == '"' || *c == '\\') {
            json += '\\';
            json += *c;
        } else if (static_cast<unsigned char>(*c) < 0x20) {
            char escaped[7];
            std::snprintf(escaped, sizeof(escaped), "\\u%04x", static_cast<unsigned>(*c));
            json += escaped;
        } else {
            json += *c;
        }
    }
    return json + '"';
}

/** Every accessor used here accepts a null model, so an unreadable file reports isAsr=false. */
std::string metadataJson(const transcribe_model* model) {
    transcribe_capabilities caps;
    transcribe_capabilities_init(&caps);
    const bool isAsr = (transcribe_model_roles(model) & TRANSCRIBE_ROLE_ASR) != 0 &&
        transcribe_model_get_capabilities(model, &caps) == TRANSCRIBE_OK;
    std::string languages;
    for (int i = 0; caps.languages && i < caps.n_languages; ++i) {
        if (i) languages += ',';
        languages += quoted(caps.languages[i]);
    }
    const auto boolean = [](bool value) { return value ? "true" : "false"; };
    return std::string("{\"isAsr\":") + boolean(isAsr) +
        ",\"arch\":" + quoted(transcribe_model_arch_string(model)) +
        ",\"variant\":" + quoted(transcribe_model_variant_string(model)) +
        ",\"name\":" + quoted(transcribe_model_meta_val_str(model, "general.name")) +
        ",\"license\":" + quoted(transcribe_model_meta_val_str(model, "general.license")) +
        ",\"repoUrl\":" + quoted(transcribe_model_meta_val_str(model, "general.repo_url")) +
        ",\"languages\":[" + languages + "]" +
        ",\"supportsStreaming\":" + boolean(caps.supports_streaming) +
        ",\"supportsLanguageDetect\":" + boolean(caps.supports_language_detect) +
        ",\"maxAudioMs\":" + std::to_string(caps.max_audio_ms) + "}";
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_load(
    JNIEnv* env, jobject, jstring path, jint numThreads) {
    return guarded(env, [&]() -> jlong {
        // Drops library output, which could otherwise carry dictated text to Logcat.
        transcribe_log_set(nullptr, nullptr);
        const JavaString file(env, path);
        if (file.failed()) return 0;
        transcribe_model_load_params model;
        transcribe_model_load_params_init(&model);
        model.backend = TRANSCRIBE_BACKEND_CPU;
        // Mapped weights are reclaimable, so Android's low-memory killer does not charge them.
        model.no_mmap = false;
        transcribe_session_params options;
        transcribe_session_params_init(&options);
        options.n_threads = std::clamp(static_cast<int>(numThreads), 1, 16);
        auto handle = std::make_unique<SessionHandle>();
        const auto status = transcribe_open(file.get(), &model, &options, &handle->session);
        if (status != TRANSCRIBE_OK) {
            fail(env, status);
            return 0;
        }
        // Installed once: the callback must never be swapped during a run.
        transcribe_set_abort_callback(handle->session, abortRequested, handle.get());
        return reinterpret_cast<jlong>(handle.release());
    });
}

/** A null language lets the model choose. */
extern "C" JNIEXPORT jobjectArray JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_transcribe(
    JNIEnv* env, jobject, jlong handle, jfloatArray samples, jstring language) {
    return guarded(env, [&]() -> jobjectArray {
        auto* active = requireSession(env, handle);
        if (!active) return nullptr;
        active->aborted.store(false, std::memory_order_release);
        std::vector<float> pcm;
        if (!copySamples(env, samples, pcm)) return nullptr;
        const JavaString code(env, language);
        if (code.failed()) return nullptr;
        const auto run = runParams(code.get());
        const auto status = transcribe_run(active->session, pcm.data(), static_cast<int>(pcm.size()), &run);
        switch (status) {
            case TRANSCRIBE_OK:
            // Incomplete output still holds the text recognized so far; losing it would be worse.
            case TRANSCRIBE_ERR_OUTPUT_TRUNCATED:
            case TRANSCRIBE_ERR_OUTPUT_REPETITION:
                return sessionResult(env, active->session);
            case TRANSCRIBE_ERR_INPUT_TOO_LONG:
                // Kotlin matches this exact message to split the audio.
                throwNew(env, "java/lang/IllegalArgumentException", "transcribe_input_too_long");
                return nullptr;
            default:
                fail(env, status);
                return nullptr;
        }
    });
}

/** The only call that is safe while another thread uses the same handle. */
extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_cancel(JNIEnv*, jobject, jlong handle) {
    if (auto* active = reinterpret_cast<SessionHandle*>(handle)) {
        active->aborted.store(true, std::memory_order_release);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_streamBegin(
    JNIEnv* env, jobject, jlong handle, jstring language) {
    guarded(env, [&] {
        auto* active = requireSession(env, handle);
        if (!active) return;
        active->aborted.store(false, std::memory_order_release);
        const JavaString code(env, language);
        if (code.failed()) return;
        const auto run = runParams(code.get());
        transcribe_stream_params stream;
        transcribe_stream_params_init(&stream);
        const auto status = transcribe_stream_begin(active->session, &run, &stream);
        if (status != TRANSCRIBE_OK) fail(env, status);
    });
}

/** Returns the whole text of the stream so far, not only what this audio added. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_streamFeed(
    JNIEnv* env, jobject, jlong handle, jfloatArray samples) {
    return guarded(env, [&]() -> jbyteArray {
        auto* active = requireSession(env, handle);
        if (!active) return nullptr;
        std::vector<float> pcm;
        if (!copySamples(env, samples, pcm)) return nullptr;
        auto status = transcribe_stream_feed(active->session, pcm.data(), static_cast<int>(pcm.size()), nullptr);
        transcribe_stream_text text;
        transcribe_stream_text_init(&text);
        if (status == TRANSCRIBE_OK) status = transcribe_stream_get_text(active->session, &text);
        if (status != TRANSCRIBE_OK) {
            fail(env, status);
            return nullptr;
        }
        std::string shown(text.committed_text, text.committed_text_bytes);
        shown.append(text.tentative_text, text.tentative_text_bytes);
        if (shown.empty()) shown.assign(text.full_text, text.full_text_bytes);
        return utf8(env, shown.data(), shown.size());
    });
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_streamFinalize(JNIEnv* env, jobject, jlong handle) {
    return guarded(env, [&]() -> jobjectArray {
        auto* active = requireSession(env, handle);
        if (!active) return nullptr;
        const auto status = transcribe_stream_finalize(active->session, nullptr);
        if (status != TRANSCRIBE_OK) {
            fail(env, status);
            return nullptr;
        }
        return sessionResult(env, active->session);
    });
}

extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_streamReset(JNIEnv*, jobject, jlong handle) {
    if (auto* active = reinterpret_cast<SessionHandle*>(handle)) {
        transcribe_stream_reset(active->session);
        active->aborted.store(false, std::memory_order_release);
    }
}

/** Reads only the file header. A file that is not a supported model reports isAsr=false. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_probeMetadata(JNIEnv* env, jobject, jstring path) {
    return guarded(env, [&]() -> jbyteArray {
        transcribe_log_set(nullptr, nullptr);
        const JavaString file(env, path);
        if (file.failed()) return nullptr;
        transcribe_model_load_params params;
        transcribe_model_load_params_init(&params);
        params.backend = TRANSCRIBE_BACKEND_CPU;
        params.metadata_only = true;
        transcribe_model* loaded = nullptr;
        // A failed load leaves the model null.
        transcribe_model_load_file(file.get(), &params, &loaded);
        const std::unique_ptr<transcribe_model, decltype(&transcribe_model_free)> model(loaded, transcribe_model_free);
        const std::string json = metadataJson(model.get());
        return utf8(env, json.data(), json.size());
    });
}

extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_transcribecpp_TranscribeCppNative_free(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<SessionHandle*>(handle);
}
