#include <jni.h>
#include <cstring>
#include <new>
#include <string>
#include <vector>
#include "tinyasr.h"

namespace {
void fail(JNIEnv* env, const char* message) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}

// Modified UTF-8 would damage some characters, so text crosses JNI as plain UTF-8 bytes.
jbyteArray utf8(JNIEnv* env, const char* text, size_t size) {
    const auto length = static_cast<jsize>(size);
    auto bytes = env->NewByteArray(length);
    if (bytes) env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte*>(text));
    return bytes;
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
        return utf8(env, pieces.data(), pieces.size());
    } catch (const std::bad_alloc&) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "TinyASR audio allocation failed");
        return nullptr;
    }
}

/** A live session. Free it before the models it uses. */
extern "C" JNIEXPORT jlong JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_sessionNew(JNIEnv* env, jobject, jlong handle, jstring language) {
    const char* code = env->GetStringUTFChars(language, nullptr);
    if (!code) return 0;
    char error[256] = "TinyASR could not start";
    // Defaults: the library's own clock and beam. It decodes less often by itself when the phone is slow.
    auto* session = tinyasr_session_new(
        reinterpret_cast<tinyasr_models*>(handle), code, nullptr, 0, 0, error, sizeof error);
    env->ReleaseStringUTFChars(language, code);
    if (!session) fail(env, error);
    return reinterpret_cast<jlong>(session);
}

/** Returns UTF-8 with a JSON array of events. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_sessionPush(
    JNIEnv* env, jobject, jlong session, jfloatArray samples) {
    try {
        std::vector<float> pcm(env->GetArrayLength(samples));
        env->GetFloatArrayRegion(samples, 0, static_cast<jsize>(pcm.size()), pcm.data());
        const char* events = tinyasr_session_push(
            reinterpret_cast<tinyasr_session*>(session), pcm.data(), pcm.size());
        return utf8(env, events, strlen(events));
    } catch (const std::bad_alloc&) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "TinyASR audio allocation failed");
        return nullptr;
    }
}

/** Returns the last events, in the same form as sessionPush. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_sessionFinish(JNIEnv* env, jobject, jlong session) {
    const char* events = tinyasr_session_finish(reinterpret_cast<tinyasr_session*>(session));
    return utf8(env, events, strlen(events));
}

extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_sessionFree(JNIEnv*, jobject, jlong session) {
    tinyasr_session_free(reinterpret_cast<tinyasr_session*>(session));
}

extern "C" JNIEXPORT void JNICALL
Java_org_futo_voiceinput_tinyasr_TinyAsrNative_free(JNIEnv*, jobject, jlong handle) {
    tinyasr_free(reinterpret_cast<tinyasr_models*>(handle));
}
