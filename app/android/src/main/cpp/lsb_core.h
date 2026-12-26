// Platform-neutral part of the native bridge: load a GGUF model (and, for vision
// models, its image part), build the prompt and generate greedily. Used by the
// Android JNI wrapper (lsb_llm.cpp) and by the host probe (tools/vlm-probe).
#pragma once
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

}  // namespace lsb
