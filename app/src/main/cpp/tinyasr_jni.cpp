#include <jni.h>
#include <new>
#include <string>
#include <vector>
#include "tinyasr.h"

namespace {
void fail(JNIEnv* env, const char* message) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_load(JNIEnv* env, jobject, jstring model, jstring vad) {
    const char* modelPath = env->GetStringUTFChars(model, nullptr);
    if (!modelPath) return 0;
    const char* vadPath = env->GetStringUTFChars(vad, nullptr);
    if (!vadPath) {
        env->ReleaseStringUTFChars(model, modelPath);
        return 0;
    }
    char error[256] = "Could not load TinyASR";
    auto* models = tinyasr_load_file(modelPath, vadPath, error, sizeof error);
    env->ReleaseStringUTFChars(model, modelPath);
    env->ReleaseStringUTFChars(vad, vadPath);
    if (!models) {
        fail(env, error);
        return 0;
    }
    // Upstream's phone measurements gain nothing from more than two threads.
    tinyasr_set_threads(models, 2);
    return reinterpret_cast<jlong>(models);
}

/** Returns UTF-8 with one JSON array of pieces per line. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_transcribe(
    JNIEnv* env, jobject, jlong handle, jfloatArray samples, jstring language) {
    try {
        std::vector<float> pcm(env->GetArrayLength(samples));
        env->GetFloatArrayRegion(samples, 0, static_cast<jsize>(pcm.size()), pcm.data());
        const char* code = env->GetStringUTFChars(language, nullptr);
        if (!code) return nullptr;
        char error[256] = "TinyASR could not start";
        auto* file = tinyasr_file_new(reinterpret_cast<tinyasr_models*>(handle), code, 0, error, sizeof error);
        env->ReleaseStringUTFChars(language, code);
        if (!file) {
            fail(env, error);
            return nullptr;
        }
        std::string pieces;
        try {
            tinyasr_file_push(file, pcm.data(), pcm.size());
            tinyasr_file_finish(file);
            while (const char* next = tinyasr_file_next(file)) pieces.append(next).push_back('\n');
        } catch (...) {
            tinyasr_file_free(file);
            throw;
        }
        tinyasr_file_free(file);
        const auto length = static_cast<jsize>(pieces.size());
        auto bytes = env->NewByteArray(length);
        if (bytes) env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte*>(pieces.data()));
        return bytes;
    } catch (const std::bad_alloc&) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "TinyASR audio allocation failed");
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_free(JNIEnv*, jobject, jlong handle) {
    tinyasr_free(reinterpret_cast<tinyasr_models*>(handle));
}
