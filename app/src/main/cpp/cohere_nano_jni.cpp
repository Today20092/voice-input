#include <jni.h>
#include <cstring>
#include <new>
#include <string>
#include <vector>
#include "transcribe.h"

namespace {
void fail(JNIEnv* env, const char* action, transcribe_status status) {
    // Status names only: never put recognized text in an error.
    const std::string message = std::string(action) + ": " + transcribe_status_string(status);
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message.c_str());
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_futo_voiceinput_cohere_CohereNanoNative_load(JNIEnv* env, jobject, jstring path) {
    const char* file = env->GetStringUTFChars(path, nullptr);
    if (!file) return 0;
    // Drops library output, which could otherwise carry dictated text to Logcat.
    transcribe_log_set(nullptr, nullptr);
    transcribe_model_load_params model;
    transcribe_model_load_params_init(&model);
    model.backend = TRANSCRIBE_BACKEND_CPU;
    transcribe_session_params options;
    transcribe_session_params_init(&options);
    options.n_threads = 4;
    transcribe_session* session = nullptr;
    const auto status = transcribe_open(file, &model, &options, &session);
    env->ReleaseStringUTFChars(path, file);
    if (status != TRANSCRIBE_OK) {
        fail(env, "Could not load Cohere Transcribe 2.0 Nano", status);
        return 0;
    }
    return reinterpret_cast<jlong>(session);
}

/** A null language lets the model choose. The result is UTF-8, because JNI strings are not. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_futo_voiceinput_cohere_CohereNanoNative_transcribe(
    JNIEnv* env, jobject, jlong handle, jfloatArray samples, jstring language) {
    auto* session = reinterpret_cast<transcribe_session*>(handle);
    std::vector<float> pcm;
    try {
        pcm.resize(env->GetArrayLength(samples));
    } catch (const std::bad_alloc&) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Cohere Nano audio allocation failed");
        return nullptr;
    }
    env->GetFloatArrayRegion(samples, 0, static_cast<jsize>(pcm.size()), pcm.data());
    const char* code = language ? env->GetStringUTFChars(language, nullptr) : nullptr;
    if (language && !code) return nullptr;
    transcribe_run_params run;
    transcribe_run_params_init(&run);
    run.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
    run.language = code;
    const auto status = transcribe_run(session, pcm.data(), static_cast<int>(pcm.size()), &run);
    if (code) env->ReleaseStringUTFChars(language, code);
    // Truncated output still holds the text recognized so far; losing it would be worse.
    if (status != TRANSCRIBE_OK && status != TRANSCRIBE_ERR_OUTPUT_TRUNCATED) {
        fail(env, "Cohere Nano transcription failed", status);
        return nullptr;
    }
    const char* text = transcribe_full_text(session);
    const auto length = static_cast<jsize>(text ? std::strlen(text) : 0);
    auto bytes = env->NewByteArray(length);
    if (bytes && length) env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte*>(text));
    return bytes;
}

extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_cohere_CohereNanoNative_free(JNIEnv*, jobject, jlong handle) {
    transcribe_session_free(reinterpret_cast<transcribe_session*>(handle));
}
