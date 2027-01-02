#include "lsb_core.h"

#include <algorithm>
#include <chrono>
#include "mtmd.h"
#include "mtmd-helper.h"

namespace lsb {
namespace {

Log g_log;

void log_cb(ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN && g_log) g_log(text);
}

int64_t now_us() {
    return std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text, bool special) {
    int n = -llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, special, special);
    std::vector<llama_token> out(static_cast<size_t>(n > 0 ? n : 0));
    if (n > 0 && llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), out.data(), n, special, special) < 0) out.clear();
    return out;
}

std::string chatml(const std::string &system, const std::string &user, bool no_think) {
    std::string p = (system.empty() ? std::string() : "<|im_start|>system\n" + system + "<|im_end|>\n") + "<|im_start|>user\n" + user + "<|im_end|>\n<|im_start|>assistant\n";
    if (no_think) p += "<think>\n\n</think>\n\n";
    return p;
}

std::string apply_template(llama_model *model, const std::string &system, const std::string &user, bool no_think) {
    if (no_think) return chatml(system, user, true);
    const char *tmpl = llama_model_chat_template(model, nullptr);
    // An empty system text sends the user turn alone: translation models (Hy-MT2, TranslateGemma) have no system role.
    llama_chat_message msgs[2] = {{"system", system.c_str()}, {"user", user.c_str()}};
    const llama_chat_message *first = system.empty() ? msgs + 1 : msgs;
    const size_t count = system.empty() ? 1 : 2;
    std::vector<char> buf(system.size() * 2 + user.size() * 2 + 1024);
    int n = llama_chat_apply_template(tmpl, first, count, true, buf.data(), static_cast<int32_t>(buf.size()));
    if (n > static_cast<int>(buf.size())) {
        buf.resize(static_cast<size_t>(n));
        n = llama_chat_apply_template(tmpl, first, count, true, buf.data(), static_cast<int32_t>(buf.size()));
    }
    if (n < 0) return chatml(system, user, false);  // no usable template: ChatML, which Qwen models use
    return std::string(buf.data(), static_cast<size_t>(n));
}

void fill(llama_batch_ext *batch, const llama_token *tokens, size_t from, size_t to, llama_pos pos, bool want_logits) {
    llama_batch_ext_clear(batch);
    for (size_t i = from; i < to; ++i) {
        int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        llama_pos p = pos + static_cast<llama_pos>(i - from);
        llama_batch_ext_set_pos(batch, idx, &p);
    }
    if (want_logits && to > from) llama_batch_ext_set_output_logits(batch, static_cast<int32_t>(to - from - 1), true);
}

}  // namespace

std::string render_prompt(Session *s, const std::string &system, const std::string &user, bool no_think) {
    return apply_template(s->model, system, user, no_think);
}

void init_backend(Log log) {
    static std::once_flag once;
    std::call_once(once, [&] {
        g_log = std::move(log);
        llama_log_set(log_cb, nullptr);
        mtmd_helper_log_set(log_cb, nullptr);
        llama_backend_init();
    });
}

Session *load(const std::string &path, int n_ctx, int n_threads) {
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(path.c_str(), mp);
    if (!model) return nullptr;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_ctx);
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    cp.no_perf = true;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) { llama_model_free(model); return nullptr; }
    auto *s = new Session();
    s->model = model; s->ctx = ctx; s->vocab = llama_model_get_vocab(model); s->threads = n_threads;
    llama_set_abort_callback(ctx, [](void *d) { return static_cast<Session *>(d)->abort.load(); }, s);
    return s;
}

bool load_vision(Session *s, const std::string &mmproj, int max_image_tokens) {
    mtmd_context_params p = mtmd_context_params_default();
    p.use_gpu = false;
    p.n_threads = s->threads;
    p.print_timings = false;
    p.warmup = false;
    if (max_image_tokens > 0) p.image_max_tokens = max_image_tokens;
    // Stop while the picture is being read: the picture part looks at every 32nd step and ends its work when the
    // session is told to abort (llama.cpp stops a graph when this callback answers false). Then llama_decode aborts too.
    p.cb_eval = [](struct ggml_tensor *, bool ask, void *d) -> bool {
        auto *ss = static_cast<Session *>(d);
        if (ask) return (++ss->vision_steps & 31) == 0;
        return !ss->abort.load();
    };
    p.cb_eval_user_data = s;
    s->vision = mtmd_init_from_file(mmproj.c_str(), s->model, p);
    return s->vision != nullptr && mtmd_support_vision(s->vision);
}

void free_session(Session *s) {
    if (!s) return;
    { std::lock_guard<std::mutex> g(s->lock); if (s->vision) mtmd_free(s->vision); llama_free(s->ctx); llama_model_free(s->model); }
    delete s;
}

int count_tokens(Session *s, const std::string &text) { return static_cast<int>(tokenize(s->vocab, text, false).size()); }

bool generate(Session *s, const std::string &system, const std::string &user, const Rgb *image, bool no_think,
              int max_tokens, const Sink &sink, std::string &out) {
    return generate(s, system, user, image, no_think, max_tokens, sink, out, GenOptions{});
}

bool generate(Session *s, const std::string &system, const std::string &user, const Rgb *image, bool no_think,
              int max_tokens, const Sink &sink, std::string &out, const GenOptions &opt) {
    std::lock_guard<std::mutex> g(s->lock);
    s->abort = false;
    s->stats = Stats{};
    out.clear();
    const int n_ctx = static_cast<int>(llama_n_ctx(s->ctx));
    const int n_batch = static_cast<int>(llama_n_batch(s->ctx));
    llama_memory_clear(llama_get_memory(s->ctx), true);
    llama_batch_ext *batch = llama_batch_ext_init(s->ctx);
    llama_pos pos = 0;
    int64_t t0 = now_us();

    if (image) {
        if (!s->vision) { llama_batch_ext_free(batch); return false; }
        std::string u = opt.text_first ? user + mtmd_default_marker() : std::string(mtmd_default_marker()) + "\n" + user;
        std::string prompt = apply_template(s->model, system, u, no_think);
        mtmd_bitmap *bmp = mtmd_bitmap_init(image->width, image->height, image->data.data());
        mtmd_input_chunks *chunks = mtmd_input_chunks_init();
        mtmd_input_text text{prompt.c_str(), prompt.size(), true, true};
        const mtmd_bitmap *bitmaps[1] = {bmp};
        int32_t rc = mtmd_tokenize(s->vision, chunks, &text, bitmaps, 1);
        size_t n_tok = rc == 0 ? mtmd_helper_get_n_tokens(chunks) : 0;
        for (size_t i = 0; rc == 0 && i < mtmd_input_chunks_size(chunks); ++i) {
            const mtmd_input_chunk *c = mtmd_input_chunks_get(chunks, i);
            if (mtmd_input_chunk_get_type(c) == MTMD_INPUT_CHUNK_TYPE_IMAGE) s->stats.image_tokens += static_cast<int64_t>(mtmd_input_chunk_get_n_tokens(c));
        }
        if (rc != 0 || static_cast<int>(n_tok) + 8 >= n_ctx) {
            mtmd_input_chunks_free(chunks); mtmd_bitmap_free(bmp); llama_batch_ext_free(batch);
            return false;
        }
        llama_pos new_past = 0;
        rc = mtmd_helper_eval_chunks(s->vision, s->ctx, chunks, 0, 0, n_batch, true, &new_past);
        mtmd_input_chunks_free(chunks); mtmd_bitmap_free(bmp);
        if (rc != 0) { llama_batch_ext_free(batch); return false; }
        s->stats.prompt_tokens = static_cast<int64_t>(n_tok);
        pos = new_past;
    } else {
        const std::string prompt = apply_template(s->model, system, user, no_think);
        std::vector<llama_token> tokens = tokenize(s->vocab, prompt, true);
        if (tokens.empty() || static_cast<int>(tokens.size()) + 8 >= n_ctx) { llama_batch_ext_free(batch); return false; }
        // A long prompt is read in steps of 128 tokens so that Stop takes effect within seconds: a 512-token
        // batch of a 4B model took over two minutes on the emulator (V37 of the v0.2.0 suite).
        const size_t step = static_cast<size_t>(std::min(n_batch, 128));
        for (size_t i = 0; i < tokens.size(); i += step) {
            // The caller can stop between steps (the sink gets no text yet).
            if (i > 0 && sink && !sink(out)) { llama_batch_ext_free(batch); s->stats.prompt_tokens = static_cast<int64_t>(i); return true; }
            size_t end = std::min(tokens.size(), i + step);
            fill(batch, tokens.data(), i, end, static_cast<llama_pos>(i), end == tokens.size());
            if (llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { llama_batch_ext_free(batch); return false; }
        }
        s->stats.prompt_tokens = static_cast<int64_t>(tokens.size());
        pos = static_cast<llama_pos>(tokens.size());
    }
    int64_t t1 = now_us();
    if (image) s->stats.image_us = t1 - t0;

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (opt.repeat_penalty != 1.0f)
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(s->vocab), 64, opt.repeat_penalty, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    int produced = 0;
    bool limit = false;
    while (true) {
        if (produced >= max_tokens || pos + 1 >= n_ctx) { limit = true; break; }
        llama_token tok = llama_sampler_sample(smpl, s->ctx, -1);
        if (tok == LLAMA_TOKEN_NULL || llama_vocab_is_eog(s->vocab, tok)) break;
        char piece[256];
        int n = llama_token_to_piece(s->vocab, tok, piece, sizeof(piece), 0, false);
        if (n > 0) out.append(piece, static_cast<size_t>(n));
        produced++;
        // Some models write another model family's turn markers as plain text when the prompt
        // format is not their own: the answer ends there.
        static const char *const stops[] = {"<|im_end|>", "<|im_start|>", "<end_of_turn>", "<start_of_turn>", "<turn|>", "<|turn>", "<|endoftext|>"};
        size_t cut = std::string::npos;
        for (const char *m : stops) { size_t at = out.find(m); if (at != std::string::npos && at < cut) cut = at; }
        if (cut != std::string::npos) { out.erase(cut); break; }
        if (sink && !sink(out)) break;
        fill(batch, &tok, 0, 1, pos, true);
        if (llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) break;
        pos++;
    }
    int64_t t2 = now_us();
    llama_batch_ext_free(batch);
    llama_sampler_free(smpl);
    s->stats.output_tokens = produced;
    s->stats.prefill_us = t1 - t0;
    s->stats.generate_us = t2 - t1;
    s->stats.stopped_by_limit = limit ? 1 : 0;
    return true;
}

// ---- Embeddings (v0.4.0) ----

Session *load_embed(const std::string &path, int n_ctx, int n_threads) {
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(path.c_str(), mp);
    if (!model) return nullptr;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_ctx);
    // The whole prompt (picture tokens and text) is processed in one batch, as llama-server does with -ub = -b = n_ctx.
    cp.n_batch = static_cast<uint32_t>(n_ctx);
    cp.n_ubatch = static_cast<uint32_t>(n_ctx);
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    cp.embeddings = true;
    cp.pooling_type = LLAMA_POOLING_TYPE_LAST;
    cp.no_perf = true;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) { llama_model_free(model); return nullptr; }
    auto *s = new Session();
    s->model = model; s->ctx = ctx; s->vocab = llama_model_get_vocab(model); s->threads = n_threads;
    return s;
}

bool load_vision_embed(Session *s, const std::string &mmproj, int min_image_tokens, int max_image_tokens) {
    mtmd_context_params p = mtmd_context_params_default();
    p.use_gpu = false;
    p.n_threads = s->threads;
    p.print_timings = false;
    p.warmup = false;
    if (min_image_tokens > 0) p.image_min_tokens = min_image_tokens;
    if (max_image_tokens > 0) p.image_max_tokens = max_image_tokens;
    s->vision = mtmd_init_from_file(mmproj.c_str(), s->model, p);
    return s->vision != nullptr && mtmd_support_vision(s->vision);
}

const char *media_marker() { return mtmd_default_marker(); }

bool embed(Session *s, const std::string &prompt, const Rgb *image, std::vector<float> &out) {
    std::lock_guard<std::mutex> g(s->lock);
    s->stats = Stats{};
    out.clear();
    const int n_batch = static_cast<int>(llama_n_batch(s->ctx));
    llama_memory_clear(llama_get_memory(s->ctx), true);
    int64_t t0 = now_us();
    if (image) {
        if (!s->vision) return false;
        mtmd_bitmap *bmp = mtmd_bitmap_init(image->width, image->height, image->data.data());
        mtmd_input_chunks *chunks = mtmd_input_chunks_init();
        mtmd_input_text text{prompt.c_str(), prompt.size(), true, true};
        const mtmd_bitmap *bitmaps[1] = {bmp};
        int32_t rc = mtmd_tokenize(s->vision, chunks, &text, bitmaps, 1);
        size_t n_tok = rc == 0 ? mtmd_helper_get_n_tokens(chunks) : 0;
        for (size_t i = 0; rc == 0 && i < mtmd_input_chunks_size(chunks); ++i) {
            const mtmd_input_chunk *c = mtmd_input_chunks_get(chunks, i);
            if (mtmd_input_chunk_get_type(c) == MTMD_INPUT_CHUNK_TYPE_IMAGE) s->stats.image_tokens += static_cast<int64_t>(mtmd_input_chunk_get_n_tokens(c));
        }
        if (rc != 0 || static_cast<int>(n_tok) > n_batch) { mtmd_input_chunks_free(chunks); mtmd_bitmap_free(bmp); return false; }
        llama_pos new_past = 0;
        rc = mtmd_helper_eval_chunks(s->vision, s->ctx, chunks, 0, 0, n_batch, true, &new_past);
        mtmd_input_chunks_free(chunks); mtmd_bitmap_free(bmp);
        if (rc != 0) return false;
        s->stats.prompt_tokens = static_cast<int64_t>(n_tok);
    } else {
        std::vector<llama_token> tokens = tokenize(s->vocab, prompt, true);
        if (tokens.empty() || static_cast<int>(tokens.size()) > n_batch) return false;
        llama_batch_ext *batch = llama_batch_ext_init(s->ctx);
        fill(batch, tokens.data(), 0, tokens.size(), 0, true);
        int rc = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        llama_batch_ext_free(batch);
        if (rc != 0) return false;
        s->stats.prompt_tokens = static_cast<int64_t>(tokens.size());
    }
    const float *e = llama_get_embeddings_seq(s->ctx, 0);
    if (!e) return false;
    const int n = llama_model_n_embd_out(s->model);
    out.assign(e, e + n);
    s->stats.prefill_us = now_us() - t0;
    if (image) s->stats.image_us = s->stats.prefill_us;
    return true;
}

}  // namespace lsb
