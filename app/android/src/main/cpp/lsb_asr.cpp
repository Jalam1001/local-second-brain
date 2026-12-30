// TinyASR for Local Second Brain (v0.5.0): the JNI side of TinyAsrNative.kt. It loads the English model, Silero VAD and
// the language check (tinylid) once, writes down 16 kHz mono sound piece by piece (tinyasr_file_*: bounded memory for
// recordings of any length), and tells which language is spoken. Every call that does work runs on the caller's
// thread, pinned to the phone's big cores for the call (the library's own advice in tinyasr.h) and set back after.
#include <jni.h>
#include <android/log.h>
#include <sched.h>
#include <unistd.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>
#include "tinyasr.h"
#include "tinylid.h"

#define TAG "lsb-asr"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct Asr {
    tinyasr_models *models = nullptr;
    TinylidModel *lid = nullptr;
    cpu_set_t big{};
    int bigCount = 0;
};

struct Pinned {
    cpu_set_t before{};
    bool saved = false;
    explicit Pinned(const Asr *a) {
        if (a == nullptr || a->bigCount <= 0) return;
        if (sched_getaffinity(0, sizeof before, &before) == 0) {
            saved = true;
            sched_setaffinity(0, sizeof a->big, &a->big);
        }
    }
    ~Pinned() { if (saved) sched_setaffinity(0, sizeof before, &before); }
};

// The cores of the fastest cluster (cpu_capacity within 10% of the largest), as tinyasr.h shows.
int bigCores(cpu_set_t *set) {
    int cap[CPU_SETSIZE] = {0}, n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[96];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == nullptr) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    CPU_ZERO(set);
    for (int i = 0; i < n; i++) if (max > 0 && cap[i] * 10 >= max * 9) { CPU_SET(i, set); big++; }
    return big;
}

std::string str(JNIEnv *env, jstring s) {
    if (s == nullptr) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out(c);
    env->ReleaseStringUTFChars(s, c);
    return out;
}

bool readFile(const std::string &path, std::vector<uint8_t> &out) {
    FILE *f = fopen(path.c_str(), "rb");
    if (f == nullptr) return false;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    out.resize(n > 0 ? (size_t) n : 0);
    bool ok = n > 0 && fread(out.data(), 1, out.size(), f) == out.size();
    fclose(f);
    return ok;
}

jstring utf(JNIEnv *env, const char *s) {
    // JSON from the library is UTF-8; NewStringUTF wants modified UTF-8, so go through a byte array.
    if (s == nullptr) return nullptr;
    size_t n = strlen(s);
    jbyteArray b = env->NewByteArray((jsize) n);
    env->SetByteArrayRegion(b, 0, (jsize) n, reinterpret_cast<const jbyte *>(s));
    jclass cls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
    jstring cs = env->NewStringUTF("UTF-8");
    auto out = (jstring) env->NewObject(cls, ctor, b, cs);
    env->DeleteLocalRef(b);
    env->DeleteLocalRef(cs);
    env->DeleteLocalRef(cls);
    return out;
}

}  // namespace

extern "C" {

// Loads the model (.tzf, unpacked), Silero VAD and tinylid. Returns 0 with the reason logged and in err[0].
JNIEXPORT jlong JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeLoad(JNIEnv *env, jclass, jstring jtzf, jstring jvad, jstring jlid, jobjectArray err) {
    auto *a = new Asr();
    a->bigCount = bigCores(&a->big);
    char e[512] = {0};
    std::string tzf = str(env, jtzf), vad = str(env, jvad), lid = str(env, jlid);
    a->models = tinyasr_load_file(tzf.c_str(), vad.c_str(), e, sizeof e);
    if (a->models == nullptr) {
        LOGE("tinyasr_load_file: %s", e);
        if (err != nullptr && env->GetArrayLength(err) > 0) env->SetObjectArrayElement(err, 0, env->NewStringUTF(e));
        delete a;
        return 0;
    }
    // Threads: the big cores; where the phone does not say which they are (the emulator), two.
    tinyasr_set_threads(a->models, (uint32_t) (a->bigCount > 0 ? a->bigCount : 2));
    std::vector<uint8_t> lidBytes, vadBytes;
    if (!lid.empty() && readFile(lid, lidBytes)) {
        a->lid = tinylid_load(lidBytes.data(), lidBytes.size());
        if (a->lid != nullptr && readFile(vad, vadBytes)) tinylid_set_vad(a->lid, vadBytes.data(), vadBytes.size());
        if (a->lid != nullptr) tinylid_set_threads(a->lid, (uint32_t) (a->bigCount > 0 ? a->bigCount : 2));
    }
    LOGI("tinyasr %u loaded: %u languages, big cores %d, language check %s", tinyasr_version(), tinyasr_lang_count(a->models),
         a->bigCount, a->lid ? "ready" : "missing");
    return reinterpret_cast<jlong>(a);
}

JNIEXPORT void JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeFree(JNIEnv *, jclass, jlong h) {
    auto *a = reinterpret_cast<Asr *>(h);
    if (a == nullptr) return;
    tinyasr_free(a->models);
    if (a->lid) tinylid_free(a->lid);
    delete a;
}

// A recording to write down in [lang] (one code, "en"). Returns 0 with the reason in err[0].
JNIEXPORT jlong JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeFileNew(JNIEnv *env, jclass, jlong h, jstring jlang, jobjectArray err) {
    auto *a = reinterpret_cast<Asr *>(h);
    if (a == nullptr) return 0;
    char e[512] = {0};
    std::string lang = str(env, jlang);
    tinyasr_file *f = tinyasr_file_new(a->models, lang.c_str(), 0, e, sizeof e);
    if (f == nullptr && err != nullptr && env->GetArrayLength(err) > 0) env->SetObjectArrayElement(err, 0, env->NewStringUTF(e));
    return reinterpret_cast<jlong>(f);
}

// Pushes [n] samples (16 kHz mono float) and returns the pieces now ready, as one JSON array per ready step joined by
// newlines, or null when none is ready.
JNIEXPORT jstring JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeFilePush(JNIEnv *env, jclass, jlong h, jlong fh, jfloatArray pcm, jint n) {
    auto *a = reinterpret_cast<Asr *>(h);
    auto *f = reinterpret_cast<tinyasr_file *>(fh);
    if (f == nullptr) return nullptr;
    Pinned pin(a);
    jfloat *p = env->GetFloatArrayElements(pcm, nullptr);
    tinyasr_file_push(f, p, (size_t) n);
    env->ReleaseFloatArrayElements(pcm, p, JNI_ABORT);
    std::string out;
    const char *next;
    while ((next = tinyasr_file_next(f)) != nullptr) { if (!out.empty()) out += '\n'; out += next; }
    return out.empty() ? nullptr : utf(env, out.c_str());
}

// Ends the recording and returns the last pieces (as nativeFilePush), then frees it.
JNIEXPORT jstring JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeFileFinish(JNIEnv *env, jclass, jlong h, jlong fh) {
    auto *a = reinterpret_cast<Asr *>(h);
    auto *f = reinterpret_cast<tinyasr_file *>(fh);
    if (f == nullptr) return nullptr;
    std::string out;
    {
        Pinned pin(a);
        tinyasr_file_finish(f);
        const char *next;
        while ((next = tinyasr_file_next(f)) != nullptr) { if (!out.empty()) out += '\n'; out += next; }
    }
    tinyasr_file_free(f);
    return out.empty() ? nullptr : utf(env, out.c_str());
}

JNIEXPORT void JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeFileFree(JNIEnv *, jclass, jlong fh) {
    tinyasr_file_free(reinterpret_cast<tinyasr_file *>(fh));
}

// The spoken language of 16 kHz mono sound (its first 30 s of speech), among all the languages tinylid knows:
// "code probability", "" when there is no speech, or null without the language check.
JNIEXPORT jstring JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeDetect(JNIEnv *env, jclass, jlong h, jfloatArray pcm, jint n) {
    auto *a = reinterpret_cast<Asr *>(h);
    if (a == nullptr || a->lid == nullptr) return nullptr;
    Pinned pin(a);
    jfloat *p = env->GetFloatArrayElements(pcm, nullptr);
    char lang[32] = {0};
    float prob = 0;
    int32_t r = tinylid_detect(a->lid, p, (size_t) n, nullptr, lang, sizeof lang, &prob);
    env->ReleaseFloatArrayElements(pcm, p, JNI_ABORT);
    if (r != 1) return env->NewStringUTF("");
    char out[64];
    snprintf(out, sizeof out, "%s %.4f", lang, prob);
    return env->NewStringUTF(out);
}

// Seconds of speech in 16 kHz mono sound, as Silero VAD hears it; -1 without the language check.
JNIEXPORT jfloat JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeSpeechSeconds(JNIEnv *env, jclass, jlong h, jfloatArray pcm, jint n) {
    auto *a = reinterpret_cast<Asr *>(h);
    if (a == nullptr || a->lid == nullptr || n <= 0) return -1.f;
    jfloat *p = env->GetFloatArrayElements(pcm, nullptr);
    std::vector<float> out((size_t) n);
    int64_t k = tinylid_speech(a->lid, p, (size_t) n, out.data());
    env->ReleaseFloatArrayElements(pcm, p, JNI_ABORT);
    return k < 0 ? -1.f : (float) k / 16000.f;
}

JNIEXPORT jint JNICALL
Java_io_github_jalam1001_lsb_app_TinyAsrNative_nativeBigCores(JNIEnv *, jclass, jlong h) {
    auto *a = reinterpret_cast<Asr *>(h);
    return a == nullptr ? 0 : a->bigCount;
}

}  // extern "C"
