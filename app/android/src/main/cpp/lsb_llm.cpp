// JNI bridge between the app and llama.cpp. It loads a GGUF model, applies the
// model's chat template, and generates greedily. Only token bytes cross the JNI
// boundary; Kotlin decodes them as UTF-8.
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"

#define TAG "LSB-LLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    std::mutex lock;
    // Stats of the last generation: prompt tokens, output tokens, prefill us, generation us, stopped by limit.
    int64_t stats[5] = {0, 0, 0, 0, 0};
};

std::once_flag backend_once;

void log_cb(ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
}

int64_t now_us() {
    return std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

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

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text, bool special) {
    int n = -llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, special, special);
    std::vector<llama_token> out(static_cast<size_t>(n > 0 ? n : 0));
    if (n > 0 && llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), out.data(), n, special, special) < 0) out.clear();
    return out;
}

std::string apply_template(llama_model *model, const std::string &system, const std::string &user) {
    const char *tmpl = llama_model_chat_template(model, nullptr);
    llama_chat_message msgs[2] = {{"system", system.c_str()}, {"user", user.c_str()}};
    std::vector<char> buf(system.size() * 2 + user.size() * 2 + 1024);
    int n = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int32_t>(buf.size()));
    if (n > static_cast<int>(buf.size())) {
        buf.resize(static_cast<size_t>(n));
        n = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int32_t>(buf.size()));
    }
    if (n < 0) {
        // Model without a usable template: fall back to ChatML, which Qwen models use.
        return "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n" + user + "<|im_end|>\n<|im_start|>assistant\n";
    }
    return std::string(buf.data(), static_cast<size_t>(n));
}

// Fills the batch with tokens[from, to) at positions starting at pos; logits only for the last one if wanted.
void fill(llama_batch_ext *batch, const std::vector<llama_token> &tokens, size_t from, size_t to, llama_pos pos, bool want_logits) {
    llama_batch_ext_clear(batch);
    for (size_t i = from; i < to; ++i) {
        int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        llama_pos p = pos + static_cast<llama_pos>(i - from);
        llama_batch_ext_set_pos(batch, idx, &p);
    }
    if (want_logits && to > from) llama_batch_ext_set_output_logits(batch, static_cast<int32_t>(to - from - 1), true);
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeLoad(JNIEnv *env, jclass, jstring jpath, jint n_ctx, jint n_threads) {
    std::call_once(backend_once, [] { llama_log_set(log_cb, nullptr); llama_backend_init(); });
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) { LOGE("could not load model"); return 0; }
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_ctx);
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    cp.no_perf = true;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) { LOGE("could not create context"); llama_model_free(model); return 0; }
    auto *s = new Session();
    s->model = model; s->ctx = ctx; s->vocab = llama_model_get_vocab(model);
    LOGI("model loaded, n_ctx=%u threads=%d", llama_n_ctx(ctx), n_threads);
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT void JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeFree(JNIEnv *, jclass, jlong h) {
    auto *s = reinterpret_cast<Session *>(h);
    if (!s) return;
    { std::lock_guard<std::mutex> g(s->lock); llama_free(s->ctx); llama_model_free(s->model); }
    delete s;
}

JNIEXPORT jint JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeCountTokens(JNIEnv *env, jclass, jlong h, jbyteArray text) {
    auto *s = reinterpret_cast<Session *>(h);
    return static_cast<jint>(tokenize(s->vocab, jstr(env, text), false).size());
}

JNIEXPORT jlongArray JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeLastStats(JNIEnv *env, jclass, jlong h) {
    auto *s = reinterpret_cast<Session *>(h);
    jlongArray a = env->NewLongArray(5);
    env->SetLongArrayRegion(a, 0, 5, reinterpret_cast<const jlong *>(s->stats));
    return a;
}

// Generates a reply. callback.onBytes(byte[] allBytesSoFar) is called after each token and may return false to stop.
JNIEXPORT jbyteArray JNICALL
Java_io_github_jalam1001_lsb_app_LlamaModel_nativeGenerate(JNIEnv *env, jclass, jlong h, jbyteArray jsystem, jbyteArray juser,
                                                          jint max_tokens, jobject callback) {
    auto *s = reinterpret_cast<Session *>(h);
    std::lock_guard<std::mutex> g(s->lock);
    for (auto &v : s->stats) v = 0;
    jmethodID on_bytes = nullptr;
    if (callback) on_bytes = env->GetMethodID(env->GetObjectClass(callback), "onBytes", "([B)Z");

    const std::string prompt = apply_template(s->model, jstr(env, jsystem), jstr(env, juser));
    std::vector<llama_token> tokens = tokenize(s->vocab, prompt, true);
    const int n_ctx = static_cast<int>(llama_n_ctx(s->ctx));
    if (tokens.empty() || static_cast<int>(tokens.size()) + 8 >= n_ctx) {
        LOGE("prompt of %zu tokens does not fit the context of %d", tokens.size(), n_ctx);
        return nullptr;
    }
    llama_memory_clear(llama_get_memory(s->ctx), true);

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(s->vocab), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    llama_batch_ext *batch = llama_batch_ext_init(s->ctx);

    const size_t n_batch = llama_n_batch(s->ctx);
    int64_t t0 = now_us();
    bool ok = true;
    for (size_t i = 0; i < tokens.size() && ok; i += n_batch) {
        size_t end = std::min(tokens.size(), i + n_batch);
        fill(batch, tokens, i, end, static_cast<llama_pos>(i), end == tokens.size());
        if (llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { LOGE("prompt decode failed"); ok = false; }
    }
    int64_t t1 = now_us();
    std::string out;
    int produced = 0;
    bool limit = false;
    llama_pos pos = static_cast<llama_pos>(tokens.size());
    while (ok) {
        if (produced >= max_tokens || pos + 1 >= n_ctx) { limit = true; break; }
        llama_token tok = llama_sampler_sample(smpl, s->ctx, -1);
        if (tok == LLAMA_TOKEN_NULL || llama_vocab_is_eog(s->vocab, tok)) break;
        char piece[256];
        int n = llama_token_to_piece(s->vocab, tok, piece, sizeof(piece), 0, false);
        if (n > 0) out.append(piece, static_cast<size_t>(n));
        produced++;
        if (on_bytes) {
            jbyteArray so_far = jbytes(env, out);
            jboolean go_on = env->CallBooleanMethod(callback, on_bytes, so_far);
            env->DeleteLocalRef(so_far);
            if (env->ExceptionCheck()) { env->ExceptionClear(); break; }
            if (!go_on) break;
        }
        std::vector<llama_token> one{tok};
        fill(batch, one, 0, 1, pos, true);
        if (llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { LOGE("decode failed"); break; }
        pos++;
    }
    int64_t t2 = now_us();
    llama_batch_ext_free(batch);
    llama_sampler_free(smpl);
    s->stats[0] = static_cast<int64_t>(tokens.size());
    s->stats[1] = produced;
    s->stats[2] = t1 - t0;
    s->stats[3] = t2 - t1;
    s->stats[4] = limit ? 1 : 0;
    if (!ok) return nullptr;
    return jbytes(env, out);
}

}  // extern "C"
