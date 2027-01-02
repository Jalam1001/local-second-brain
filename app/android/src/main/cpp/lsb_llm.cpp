// JNI bridge between the app and llama.cpp (see lsb_core.h). Only bytes cross the
// JNI boundary: text as UTF-8, pictures as RGB rows; Kotlin decodes the reply.
#include <jni.h>
#include <android/log.h>
#include <string>
#include "lsb_core.h"

#define TAG "LSB-LLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

std::string jstr(JNIEnv *env, jbyteArray a) {
    jsize n = env->GetArrayLength(a);
    std::string s(static_cast<size_t>(n), '\0');
    env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(s.data()));
    return s;
}

jbyteArray jbytes(JNIEnv *env, const std::string &s) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
    env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

std::string path(JNIEnv *env, jstring p) {
    const char *c = env->GetStringUTFChars(p, nullptr);
    std::string s(c);
    env->ReleaseStringUTFChars(p, c);
    return s;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeLoad(JNIEnv *env, jclass, jstring jpath, jint n_ctx, jint n_threads) {
    lsb::init_backend([](const char *t) { __android_log_print(ANDROID_LOG_WARN, TAG, "%s", t); });
    lsb::Session *s = lsb::load(path(env, jpath), n_ctx, n_threads);
    if (!s) { LOGE("could not load model"); return 0; }
    LOGI("model loaded, n_ctx=%d threads=%d", n_ctx, n_threads);
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT jboolean JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeLoadVision(JNIEnv *env, jclass, jlong h, jstring jmmproj, jint max_image_tokens) {
    auto *s = reinterpret_cast<lsb::Session *>(h);
    bool ok = lsb::load_vision(s, path(env, jmmproj), max_image_tokens);
    if (!ok) LOGE("could not load the image part");
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeFree(JNIEnv *, jclass, jlong h) {
    lsb::free_session(reinterpret_cast<lsb::Session *>(h));
}

JNIEXPORT jint JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeCountTokens(JNIEnv *env, jclass, jlong h, jbyteArray text) {
    return static_cast<jint>(lsb::count_tokens(reinterpret_cast<lsb::Session *>(h), jstr(env, text)));
}

// prompt tokens, output tokens, prefill us, generation us, stopped by limit, image tokens, image us
JNIEXPORT jlongArray JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeLastStats(JNIEnv *env, jclass, jlong h) {
    const lsb::Stats &st = reinterpret_cast<lsb::Session *>(h)->stats;
    jlong v[7] = {st.prompt_tokens, st.output_tokens, st.prefill_us, st.generate_us, st.stopped_by_limit, st.image_tokens, st.image_us};
    jlongArray a = env->NewLongArray(7);
    env->SetLongArrayRegion(a, 0, 7, v);
    return a;
}

// Writes a reply. rgb may be null; otherwise it holds width*height*3 bytes of the picture.
// callback.onBytes(byte[] allBytesSoFar) is called after each token and may return false to stop.
JNIEXPORT jbyteArray JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeGenerate(JNIEnv *env, jclass, jlong h, jbyteArray jsystem, jbyteArray juser,
                                                          jbyteArray jrgb, jint width, jint height, jboolean no_think,
                                                          jint max_tokens, jobject callback) {
    auto *s = reinterpret_cast<lsb::Session *>(h);
    jmethodID on_bytes = callback ? env->GetMethodID(env->GetObjectClass(callback), "onBytes", "([B)Z") : nullptr;
    lsb::Rgb img;
    if (jrgb) {
        img.width = static_cast<uint32_t>(width); img.height = static_cast<uint32_t>(height);
        img.data.resize(static_cast<size_t>(env->GetArrayLength(jrgb)));
        env->GetByteArrayRegion(jrgb, 0, static_cast<jsize>(img.data.size()), reinterpret_cast<jbyte *>(img.data.data()));
    }
    lsb::Sink sink = [&](const std::string &so_far) {
        if (!on_bytes) return true;
        jbyteArray b = jbytes(env, so_far);
        jboolean go_on = env->CallBooleanMethod(callback, on_bytes, b);
        env->DeleteLocalRef(b);
        if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
        return go_on == JNI_TRUE;
    };
    std::string out;
    bool ok = lsb::generate(s, jstr(env, jsystem), jstr(env, juser), jrgb ? &img : nullptr, no_think == JNI_TRUE, max_tokens, sink, out);
    if (!ok) { LOGE("generation failed"); return nullptr; }
    return jbytes(env, out);
}

// Reads a page with DT-OCR-1.0 (v0.5.1): its prompt before the picture, no system turn, thinking off, greedy with no
// repetition penalty, as DT-OCR's own pipeline asks for it. callback as for nativeGenerate.
JNIEXPORT jbyteArray JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeReadPage(JNIEnv *env, jclass, jlong h, jbyteArray juser,
                                                          jbyteArray jrgb, jint width, jint height, jint max_tokens, jobject callback) {
    auto *s = reinterpret_cast<lsb::Session *>(h);
    jmethodID on_bytes = callback ? env->GetMethodID(env->GetObjectClass(callback), "onBytes", "([B)Z") : nullptr;
    lsb::Rgb img;
    img.width = static_cast<uint32_t>(width); img.height = static_cast<uint32_t>(height);
    img.data.resize(static_cast<size_t>(env->GetArrayLength(jrgb)));
    env->GetByteArrayRegion(jrgb, 0, static_cast<jsize>(img.data.size()), reinterpret_cast<jbyte *>(img.data.data()));
    lsb::Sink sink = [&](const std::string &so_far) {
        if (!on_bytes) return true;
        jbyteArray b = jbytes(env, so_far);
        jboolean go_on = env->CallBooleanMethod(callback, on_bytes, b);
        env->DeleteLocalRef(b);
        if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
        return go_on == JNI_TRUE;
    };
    std::string out;
    lsb::GenOptions opt; opt.text_first = true; opt.repeat_penalty = 1.0f;
    bool ok = lsb::generate(s, "", jstr(env, juser), &img, true, max_tokens, sink, out, opt);
    if (!ok) { LOGE("page reading failed"); return nullptr; }
    return jbytes(env, out);
}

// Stops a generation that is reading its prompt or picture (the next computation step ends it); generate() returns false.
JNIEXPORT void JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeAbort(JNIEnv *, jclass, jlong h) {
    if (h) reinterpret_cast<lsb::Session *>(h)->abort = true;
}

// ---- Embeddings (v0.4.0, WeMM picture search) ----

JNIEXPORT jlong JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeLoadEmbed(JNIEnv *env, jclass, jstring jpath, jstring jmmproj, jint n_ctx, jint n_threads,
                                                            jint min_image_tokens, jint max_image_tokens) {
    lsb::init_backend([](const char *t) { __android_log_print(ANDROID_LOG_WARN, TAG, "%s", t); });
    lsb::Session *s = lsb::load_embed(path(env, jpath), n_ctx, n_threads);
    if (!s) { LOGE("could not load the embedding model"); return 0; }
    if (!lsb::load_vision_embed(s, path(env, jmmproj), min_image_tokens, max_image_tokens)) {
        LOGE("could not load the embedding model's image part"); lsb::free_session(s); return 0;
    }
    LOGI("embedding model loaded, n_ctx=%d threads=%d", n_ctx, n_threads);
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT void JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeFree(JNIEnv *, jclass, jlong h) {
    lsb::free_session(reinterpret_cast<lsb::Session *>(h));
}

JNIEXPORT jstring JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeMarker(JNIEnv *env, jclass) { return env->NewStringUTF(lsb::media_marker()); }

// rgb may be null (a text prompt); otherwise width*height*3 bytes of the picture, whose place the prompt marks.
JNIEXPORT jfloatArray JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeEmbed(JNIEnv *env, jclass, jlong h, jbyteArray jprompt, jbyteArray jrgb, jint width, jint height) {
    auto *s = reinterpret_cast<lsb::Session *>(h);
    lsb::Rgb img;
    if (jrgb) {
        img.width = static_cast<uint32_t>(width); img.height = static_cast<uint32_t>(height);
        img.data.resize(static_cast<size_t>(env->GetArrayLength(jrgb)));
        env->GetByteArrayRegion(jrgb, 0, static_cast<jsize>(img.data.size()), reinterpret_cast<jbyte *>(img.data.data()));
    }
    std::vector<float> out;
    if (!lsb::embed(s, jstr(env, jprompt), jrgb ? &img : nullptr, out)) { LOGE("embedding failed"); return nullptr; }
    jfloatArray a = env->NewFloatArray(static_cast<jsize>(out.size()));
    env->SetFloatArrayRegion(a, 0, static_cast<jsize>(out.size()), out.data());
    return a;
}

// ---- Audio and video (v0.4.0, inside WeMM) ----

JNIEXPORT jlong JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeLoadAudio(JNIEnv *env, jclass, jstring jpath, jint n_threads) {
    lsb::AudioEncoder *a = lsb::load_audio_encoder(path(env, jpath), n_threads);
    if (!a) LOGE("could not load WeMM's sound part");
    return reinterpret_cast<jlong>(a);
}

JNIEXPORT void JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeFreeAudio(JNIEnv *, jclass, jlong a) {
    lsb::free_audio_encoder(reinterpret_cast<lsb::AudioEncoder *>(a));
}

// pcm: mono float samples at rate. Returns the vector (not normalized), or null.
JNIEXPORT jfloatArray JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeEmbedAudio(JNIEnv *env, jclass, jlong h, jlong a, jfloatArray jpcm, jint rate, jdouble max_seconds) {
    std::vector<float> pcm(static_cast<size_t>(env->GetArrayLength(jpcm)));
    env->GetFloatArrayRegion(jpcm, 0, static_cast<jsize>(pcm.size()), pcm.data());
    std::vector<float> out;
    double used = 0;
    if (!lsb::embed_audio(reinterpret_cast<lsb::Session *>(h), reinterpret_cast<lsb::AudioEncoder *>(a), pcm.data(), pcm.size(), rate, max_seconds, out, used)) {
        LOGE("sound embedding failed"); return nullptr;
    }
    jfloatArray r = env->NewFloatArray(static_cast<jsize>(out.size()));
    env->SetFloatArrayRegion(r, 0, static_cast<jsize>(out.size()), out.data());
    return r;
}

JNIEXPORT jlongArray JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeFrameIndices(JNIEnv *env, jclass, jlong total, jdouble fps, jint max_frames) {
    std::vector<int64_t> v = lsb::video_frame_indices(total, fps, max_frames);
    jlongArray r = env->NewLongArray(static_cast<jsize>(v.size()));
    std::vector<jlong> j(v.begin(), v.end());
    env->SetLongArrayRegion(r, 0, static_cast<jsize>(j.size()), j.data());
    return r;
}

// frames: RGB rows of width x height each, in the order of indices.
JNIEXPORT jfloatArray JNICALL
Java_io_github_jalam1001_lsb_app_EmbedModel_nativeEmbedFrames(JNIEnv *env, jclass, jlong h, jobjectArray jframes, jint width, jint height,
                                                             jlongArray jindices, jdouble fps) {
    const jsize n = env->GetArrayLength(jframes);
    std::vector<lsb::Rgb> frames(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        auto b = static_cast<jbyteArray>(env->GetObjectArrayElement(jframes, i));
        frames[i].width = static_cast<uint32_t>(width); frames[i].height = static_cast<uint32_t>(height);
        frames[i].data.resize(static_cast<size_t>(env->GetArrayLength(b)));
        env->GetByteArrayRegion(b, 0, static_cast<jsize>(frames[i].data.size()), reinterpret_cast<jbyte *>(frames[i].data.data()));
        env->DeleteLocalRef(b);
    }
    std::vector<jlong> ji(static_cast<size_t>(env->GetArrayLength(jindices)));
    env->GetLongArrayRegion(jindices, 0, static_cast<jsize>(ji.size()), ji.data());
    std::vector<int64_t> idx(ji.begin(), ji.end());
    std::vector<float> out;
    if (!lsb::embed_frames(reinterpret_cast<lsb::Session *>(h), frames, idx, fps, out)) { LOGE("video embedding failed"); return nullptr; }
    jfloatArray r = env->NewFloatArray(static_cast<jsize>(out.size()));
    env->SetFloatArrayRegion(r, 0, static_cast<jsize>(out.size()), out.data());
    return r;
}

}  // extern "C"
