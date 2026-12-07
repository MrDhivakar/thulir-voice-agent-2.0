// JNI glue. Strings cross the boundary as UTF-8 byte arrays because JNI's
// "modified UTF-8" corrupts supplementary characters.
#include <jni.h>
#include <android/log.h>
#include <string>
#include "engine.h"

static std::string to_string(JNIEnv *env, jbyteArray a) {
    const jsize n = env->GetArrayLength(a);
    std::string s(n, '\0');
    if (n > 0) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

#define FN(name) Java_online_dhiva404_thulirai_ai_LlamaBridge_##name

extern "C" JNIEXPORT jlong JNICALL FN(create)(JNIEnv *, jobject) {
    return reinterpret_cast<jlong>(new thulir::Engine());
}

extern "C" JNIEXPORT jboolean JNICALL FN(load)(JNIEnv *env, jobject, jlong handle, jbyteArray path,
                                               jint n_ctx, jint threads, jobject listener) {
    auto *engine = reinterpret_cast<thulir::Engine *>(handle);
    jclass cls = env->GetObjectClass(listener);
    jmethodID method = env->GetMethodID(cls, "onProgress", "(F)V");
    if (!method) return JNI_FALSE;
    // Loading runs on the calling thread, so env stays valid inside the callback.
    return engine->load(to_string(env, path), n_ctx, threads, [&](float p) {
        env->CallVoidMethod(listener, method, p);
        return !env->ExceptionCheck();
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL FN(generate)(JNIEnv *env, jobject, jlong handle, jbyteArray prompt,
                                                     jbyteArray grammar, jint max_tokens, jfloat temperature) {
    auto *engine = reinterpret_cast<thulir::Engine *>(handle);
    std::string out;
    if (!engine->generate(to_string(env, prompt), to_string(env, grammar), max_tokens, temperature, out)) {
        __android_log_print(ANDROID_LOG_WARN, "thulir", "generation failed");
        return nullptr;
    }
    jbyteArray result = env->NewByteArray((jsize) out.size());
    if (result) env->SetByteArrayRegion(result, 0, (jsize) out.size(), reinterpret_cast<const jbyte *>(out.data()));
    return result;
}

extern "C" JNIEXPORT void JNICALL FN(cancel)(JNIEnv *, jobject, jlong handle) {
    reinterpret_cast<thulir::Engine *>(handle)->cancel();
}

extern "C" JNIEXPORT void JNICALL FN(unload)(JNIEnv *, jobject, jlong handle) {
    reinterpret_cast<thulir::Engine *>(handle)->unload();
}
