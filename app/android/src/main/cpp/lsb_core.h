// Platform-neutral part of the native bridge: load a GGUF model (and, for vision
// models, its image part), build the prompt and generate greedily. Used by the
// Android JNI wrapper (lsb_llm.cpp) and by the host probe (tools/vlm-probe).
#pragma once
#include <atomic>
#include <cstdint>
#include <functional>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"

struct mtmd_context;

namespace lsb {

struct Stats {
    int64_t prompt_tokens = 0, output_tokens = 0, prefill_us = 0, generate_us = 0, stopped_by_limit = 0, image_tokens = 0, image_us = 0;
};

struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    mtmd_context *vision = nullptr;
    int threads = 4;
    /** Set from another thread to stop the reading of a long prompt or picture (v0.5.1, Stop while DT-OCR reads a page). */
    std::atomic<bool> abort{false};
    unsigned vision_steps = 0;
    std::mutex lock;
    Stats stats;
};

/** An RGB picture, 3 bytes per pixel, row by row. */
struct Rgb {
    uint32_t width = 0, height = 0;
    std::vector<unsigned char> data;
};

using Sink = std::function<bool(const std::string &so_far)>;
using Log = std::function<void(const char *)>;

void init_backend(Log log);
Session *load(const std::string &path, int n_ctx, int n_threads);
/** Loads the image part (mmproj). max_image_tokens caps the picture size the model sees; 0 keeps the model's default. */
bool load_vision(Session *s, const std::string &mmproj, int max_image_tokens);
void free_session(Session *s);
int count_tokens(Session *s, const std::string &text);
/** The prompt text that generate() would give the model, for checks and probes. */
std::string render_prompt(Session *s, const std::string &system, const std::string &user, bool no_think);

/**
 * Writes a reply. no_think: the model thinks before answering by default (Qwen3.5), so the
 * prompt is built in ChatML with an empty thinking block, which is how those models are put
 * in non-thinking mode. image: optional picture placed in the user turn (needs load_vision).
 * Returns false when the prompt could not be processed; out holds the text written so far.
 */
bool generate(Session *s, const std::string &system, const std::string &user, const Rgb *image, bool no_think,
              int max_tokens, const Sink &sink, std::string &out);

/**
 * How a reply is written, where a model needs it otherwise (v0.5.1, DT-OCR-1.0): text_first puts the user's text
 * before the picture, as DT-OCR's own pipeline sends it; repeat_penalty 1.0 leaves out the repetition penalty, which
 * would change numbers that repeat in a table.
 */
struct GenOptions {
    bool text_first = false;
    float repeat_penalty = 1.1f;
};
bool generate(Session *s, const std::string &system, const std::string &user, const Rgb *image, bool no_think,
              int max_tokens, const Sink &sink, std::string &out, const GenOptions &opt);

// ---- Embeddings (v0.4.0): WeMM-Embedding-Omni as an optional picture-search model ----

/** Loads a model for embeddings: last-token pooling, the whole prompt in one batch of n_ctx tokens. */
Session *load_embed(const std::string &path, int n_ctx, int n_threads);
/** Loads the image part for embeddings with a token budget per picture (min and max, 0 = the model's default). */
bool load_vision_embed(Session *s, const std::string &mmproj, int min_image_tokens, int max_image_tokens);
/** The marker that stands for the picture in an embedding prompt. */
const char *media_marker();
/**
 * Embeds a prompt the way llama-server's /v1/embeddings does (special tokens parsed, BOS/EOS as the
 * model asks). With an image, the prompt holds media_marker() where the picture goes. out gets the
 * pooled vector, not normalized. Returns false when the prompt could not be processed.
 */
bool embed(Session *s, const std::string &prompt, const Rgb *image, std::vector<float> &out);

// ---- Audio and video (v0.4.0, inside WeMM, with the tester's limits of Dec 26) ----
// The sound and video code follows Tencent's own WeMM runner (wemm/wemm_av.h); the app passes in samples and
// frames decoded by Android, where Tencent's runner calls the FFmpeg program.

/** WeMM's sound encoder (audio.gguf), loaded beside the embedding session. */
struct AudioEncoder;
AudioEncoder *load_audio_encoder(const std::string &path, int n_threads);
void free_audio_encoder(AudioEncoder *a);
/**
 * Embeds sound: mono float samples at the given rate. Only the first max_seconds are used (60 by the tester's
 * limit). out gets the pooled vector, not normalized; seconds_used how much sound went in.
 */
bool embed_audio(Session *s, AudioEncoder *a, const float *pcm, size_t n, int rate, double max_seconds,
                 std::vector<float> &out, double &seconds_used);
/** Which frames of a video go in: one a second, spread over the whole video when there are more than max_frames. */
std::vector<int64_t> video_frame_indices(int64_t total_frames, double fps, int max_frames);
/**
 * Embeds a video by its frames, the ones video_frame_indices() picked, decoded at the video's own size, in order
 * (a repeated index repeats the frame before). out gets the pooled vector, not normalized.
 */
bool embed_frames(Session *s, const std::vector<Rgb> &frames, const std::vector<int64_t> &indices, double fps,
                  std::vector<float> &out);

}  // namespace lsb
