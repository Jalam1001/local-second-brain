// Audio and video embeddings with WeMM-Embedding-Omni (v0.4.0). The steps follow Tencent's own runner
// (runtime/gguf/native_worker.cpp, commit c7653cf6, Apache-2.0) for a sound case and a video case without its
// sound; the samples and frames come from Android's decoders instead of the FFmpeg program.
#include "lsb_core.h"

#include <chrono>
#include <cstdio>
#include "mtmd.h"
#include "mtmd-helper.h"
#include "wemm/wemm_av.h"

namespace lsb {

struct AudioEncoder {
    std::unique_ptr<wemm_audio::encoder> enc;
    wemm_audio::audio_protocol protocol;
};

namespace {
// The tester's video limit: 16 frames, with the picture budget cut in the same proportion as Tencent's 64 (Dec 26).
constexpr int kMaxFrames = 16;
constexpr int kTotalPixels = 8192 * 1024 * kMaxFrames / 64;
constexpr int kMaxFramePixels = 256 * 1024;

int64_t now_us() {
    return std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text) {
    int n = -llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, true, true);
    std::vector<llama_token> out(static_cast<size_t>(n > 0 ? n : 0));
    if (n > 0 && llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), out.data(), n, true, true) < 0) out.clear();
    return out;
}

llama_token single(const llama_vocab *vocab, const char *piece) {
    int32_t len = static_cast<int32_t>(strlen(piece));
    llama_token t[4];
    int n = llama_tokenize(vocab, piece, len, t, 4, false, true);
    return n == 1 ? t[0] : LLAMA_TOKEN_NULL;
}

std::string seconds_tag(double seconds) {
    char b[48];
    snprintf(b, sizeof b, "<%.1f seconds>", seconds);
    return b;
}
}  // namespace

AudioEncoder *load_audio_encoder(const std::string &path, int n_threads) {
    try {
        auto *a = new AudioEncoder();
        a->protocol = wemm_audio::read_audio_protocol(path);
        a->enc = std::make_unique<wemm_audio::encoder>(path, false, n_threads, true);
        return a;
    } catch (const std::exception &e) {
        fprintf(stderr, "audio encoder: %s\n", e.what());
        return nullptr;
    }
}

void free_audio_encoder(AudioEncoder *a) { delete a; }

bool embed_audio(Session *s, AudioEncoder *a, const float *pcm, size_t n, int rate, double max_seconds,
                 std::vector<float> &out, double &seconds_used) {
    std::lock_guard<std::mutex> g(s->lock);
    s->stats = Stats{};
    out.clear();
    if (!a || !pcm || n == 0 || rate <= 0) return false;
    const int64_t t0 = now_us();
    try {
        const int hidden = llama_model_n_embd_out(s->model);
        if (a->enc->embedding_size() != hidden) return false;
        // As Tencent's decode: mono float, resampled to 16 kHz, kept to the limit, then rounded to 16-bit PCM.
        std::vector<float> mono(pcm, pcm + n);
        auto samples = wemm_audio::resample_standalone(mono, rate);
        const size_t limit = static_cast<size_t>(std::max(1.0, max_seconds) * wemm_audio::sample_rate);
        if (samples.size() > limit) samples.resize(limit);
        std::transform(samples.begin(), samples.end(), samples.begin(), wemm_audio::pcm16_roundtrip);
        const size_t decoded = samples.size();
        seconds_used = double(decoded) / wemm_audio::sample_rate;
        samples.resize(std::max<size_t>(wemm_audio::sample_rate, samples.size()), 0.0f);
        wemm_audio::logmel mel(a->protocol.mel_bins);
        std::vector<float> encoded;
        size_t segments = 0;
        for (size_t off = 0; off < samples.size(); off += wemm_audio::segment_samples) {
            auto m = mel.segment(samples.data() + off, std::min<size_t>(wemm_audio::segment_samples, samples.size() - off));
            auto v = a->enc->encode(m);
            encoded.insert(encoded.end(), v.begin(), v.end());
            ++segments;
        }
        // The prompt as Tencent's runner writes it for a sound case: a time mark every 5 seconds, one pad per audio token.
        const int padded = static_cast<int>(segments) * a->protocol.windows;
        const double tick = a->protocol.seconds_per_token;
        const int effective = std::clamp(int(std::ceil(double(decoded) / wemm_audio::sample_rate / tick - 1e-9)), 1, padded);
        std::string content = "<|audio_start|>";
        int begin = 0;
        for (int group = 1; begin < effective; ++group) {
            const int end = std::min(effective, int(std::ceil(group * 5 / tick - 1e-9)));
            content += seconds_tag(begin * tick);
            for (int k = begin; k < (end == effective ? padded : end); ++k) content += "<|audio_pad|>";
            begin = end;
        }
        content += "<|audio_end|>";
        // No literal <embedding>: the model's tokenizer adds its end token, the same way as for text and pictures (lsb_core embed).
        const std::string prompt = "<|im_start|>user" + content + "<|im_end|>";
        std::vector<llama_token> ids = tokenize(s->vocab, prompt);
        const llama_token pad = single(s->vocab, "<|audio_pad|>");
        if (ids.empty() || pad == LLAMA_TOKEN_NULL) return false;
        size_t pads = 0;
        for (auto t : ids) pads += t == pad;
        if (pads * hidden != encoded.size()) return false;
        const int n_batch = static_cast<int>(llama_n_batch(s->ctx));
        if (static_cast<int>(ids.size()) > static_cast<int>(llama_n_ctx(s->ctx))) return false;
        llama_memory_clear(llama_get_memory(s->ctx), true);
        llama_batch_ext *batch = llama_batch_ext_init(s->ctx);
        size_t cursor = 0;
        llama_pos past = 0;
        bool ok = true;
        // Runs of text tokens and runs of sound rows go in separately, as in Tencent's runner; the sound rows carry
        // their position on the three picture axes too (M-RoPE).
        for (size_t start = 0; ok && start < ids.size();) {
            const bool audio = ids[start] == pad;
            size_t end = start + 1;
            while (end < ids.size() && (ids[end] == pad) == audio) ++end;
            for (size_t off = start; ok && off < end;) {
                const size_t m = std::min<size_t>(n_batch, end - off);
                llama_batch_ext_clear(batch);
                for (size_t i = 0; i < m; ++i) {
                    llama_pos p = past + static_cast<llama_pos>(i);
                    int32_t idx;
                    if (audio) {
                        llama_embd e{encoded.data() + (cursor + i) * hidden, 1, static_cast<size_t>(hidden)};
                        idx = llama_batch_ext_add_embd(batch, 0, e);
                        llama_pos pos4[4] = {p, p, p, 0};
                        llama_batch_ext_set_pos(batch, idx, pos4);
                    } else {
                        idx = llama_batch_ext_add_token(batch, 0, ids[off + i]);
                        llama_batch_ext_set_pos(batch, idx, &p);
                    }
                    if (idx < 0) ok = false;
                }
                if (off + m == ids.size()) llama_batch_ext_set_output_embd(batch, static_cast<int32_t>(m - 1), true);
                if (ok && llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) ok = false;
                if (audio) cursor += m;
                past += static_cast<llama_pos>(m);
                off += m;
            }
            start = end;
        }
        llama_batch_ext_free(batch);
        if (!ok || cursor != pads) return false;
        const float *e = llama_get_embeddings_seq(s->ctx, 0);
        if (!e) return false;
        out.assign(e, e + hidden);
        s->stats.prompt_tokens = static_cast<int64_t>(ids.size());
        s->stats.image_tokens = static_cast<int64_t>(pads);
        s->stats.prefill_us = now_us() - t0;
        return true;
    } catch (const std::exception &e) {
        fprintf(stderr, "embed_audio: %s\n", e.what());
        return false;
    }
}

std::vector<int64_t> video_frame_indices(int64_t total, double fps, int max_frames) {
    // Tencent's "stage3_pyav" sampling at one frame a second, with the tester's cap on frames.
    std::vector<int64_t> indices;
    if (total < 2 || !(fps > 0) || max_frames < 2) return indices;
    const int stride = std::max(1, wemm_video::round_even(fps / 1.0));
    for (int64_t i = 0; i < total && static_cast<int>(indices.size()) <= max_frames; i += stride) indices.push_back(i);
    if (static_cast<int>(indices.size()) > max_frames) {
        indices.clear();
        for (int i = 0; i < max_frames; ++i) indices.push_back(wemm_video::round_even(double(i) / (max_frames - 1) * (total - 1)));
    }
    if (indices.size() % 2) indices.push_back(indices.back());
    return indices;
}

bool embed_frames(Session *s, const std::vector<Rgb> &frames, const std::vector<int64_t> &indices, double fps,
                  std::vector<float> &out) {
    std::lock_guard<std::mutex> g(s->lock);
    s->stats = Stats{};
    out.clear();
    const int count = static_cast<int>(indices.size());
    if (!s->vision || count < 2 || count % 2 || frames.size() != indices.size() || !(fps > 0)) return false;
    const int64_t t0 = now_us();
    try {
        const int width = static_cast<int>(frames[0].width), height = static_cast<int>(frames[0].height);
        const int maximum = int(std::max(std::min(double(kMaxFramePixels), double(kTotalPixels) / count * 2), double(int(4096 * 1.05))));
        const auto initial = wemm_video::target_size(width, height, kMaxFramePixels, 4096, 64);
        const auto size = wemm_video::target_size(initial.width, initial.height, maximum);
        std::string expansion;
        std::vector<mtmd_bitmap *> bitmaps;
        for (int i = 0; i < count; ++i) {
            const Rgb &f = frames[i];
            if (static_cast<int>(f.width) != width || static_cast<int>(f.height) != height) throw std::runtime_error("frame size changed");
            clip_image_u8 original, mid, scaled;
            original.set_size({width, height}, false);
            original.cpy_buf(f.data);
            const clip_image_u8 *frame = &original;
            if (initial.width != width || initial.height != height) {
                wemm_torch_u8_resize::resize(*frame, mid, initial.width, initial.height, RESIZE_ALGO_BICUBIC);
                frame = &mid;
            }
            if (initial.width != size.width || initial.height != size.height) {
                wemm_torch_u8_resize::resize(*frame, scaled, size.width, size.height, RESIZE_ALGO_BICUBIC);
                frame = &scaled;
            }
            mtmd_bitmap *b = mtmd_bitmap_init(size.width, size.height, frame->get_ro_buf().data());
            mtmd_bitmap_set_mergeable(b, true);
            mtmd_bitmap_set_is_video(b, true);
            mtmd_bitmap_set_id(b, ("hf-video+" + std::to_string(i)).c_str());
            bitmaps.push_back(b);
            if (i % 2 == 0) expansion += seconds_tag((indices[i] / fps + indices[i + 1] / fps) / 2);
            expansion += mtmd_default_marker();
        }
        const std::string prompt = "<|im_start|>user<|vision_start|>" + expansion + "<|vision_end|><|im_end|>";
        mtmd_input_chunks *chunks = mtmd_input_chunks_init();
        mtmd_input_text text{prompt.c_str(), prompt.size(), true, true};
        std::vector<const mtmd_bitmap *> ptrs(bitmaps.begin(), bitmaps.end());
        int32_t rc = mtmd_tokenize(s->vision, chunks, &text, ptrs.data(), ptrs.size());
        const size_t n_tok = rc == 0 ? mtmd_helper_get_n_tokens(chunks) : 0;
        for (size_t i = 0; rc == 0 && i < mtmd_input_chunks_size(chunks); ++i) {
            const mtmd_input_chunk *c = mtmd_input_chunks_get(chunks, i);
            if (mtmd_input_chunk_get_type(c) == MTMD_INPUT_CHUNK_TYPE_IMAGE) s->stats.image_tokens += static_cast<int64_t>(mtmd_input_chunk_get_n_tokens(c));
        }
        const int n_batch = static_cast<int>(llama_n_batch(s->ctx));
        bool ok = rc == 0 && static_cast<int>(n_tok) <= static_cast<int>(llama_n_ctx(s->ctx));
        if (ok) {
            llama_memory_clear(llama_get_memory(s->ctx), true);
            llama_pos past = 0;
            ok = mtmd_helper_eval_chunks(s->vision, s->ctx, chunks, 0, 0, n_batch, true, &past) == 0;
        }
        mtmd_input_chunks_free(chunks);
        for (auto *b : bitmaps) mtmd_bitmap_free(b);
        if (!ok) return false;
        const float *e = llama_get_embeddings_seq(s->ctx, 0);
        if (!e) return false;
        const int hidden = llama_model_n_embd_out(s->model);
        out.assign(e, e + hidden);
        s->stats.prompt_tokens = static_cast<int64_t>(n_tok);
        s->stats.prefill_us = now_us() - t0;
        return true;
    } catch (const std::exception &e) {
        fprintf(stderr, "embed_frames: %s\n", e.what());
        return false;
    }
}

}  // namespace lsb
