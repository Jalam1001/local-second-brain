// ocr-probe MODEL MMPROJ TASK IMAGE.ppm [TASK IMAGE.ppm ...]
// A check only (Jan 1, 2027): runs DT-OCR-1.0 (a Qwen3.5 0.8B fine-tune) through the app's llama.cpp on this
// machine or on the emulator, one picture per request, the way DT-OCR's own pipeline asks it:
// the task's prompt first, then the picture, thinking off, greedy, no repetition penalty.
// TASK is text, table or formula (DT-OCR's three prompts). Env: CTX (8192), THREADS (4), MAX_TOKENS (2048),
// MAX_IMAGE_TOKENS (0 = the model's default). Prints one JSON line per picture and a summary line with the
// load time and the peak memory of the process (VmHWM).
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>
#include "lsb_core.h"
#include "mtmd.h"
#include "mtmd-helper.h"

static int64_t now_us() {
    return std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

static bool read_ppm(const std::string &p, lsb::Rgb &img) {
    std::ifstream f(p, std::ios::binary);
    std::string magic; int w, h, maxv;
    if (!(f >> magic >> w >> h >> maxv) || magic != "P6" || maxv != 255) return false;
    f.get();
    img.width = w; img.height = h; img.data.resize(static_cast<size_t>(w) * h * 3);
    f.read(reinterpret_cast<char *>(img.data.data()), static_cast<std::streamsize>(img.data.size()));
    return static_cast<size_t>(f.gcount()) == img.data.size();
}

static std::string esc(const std::string &s) {
    std::string o;
    for (char c : s) {
        if (c == '"' || c == '\\') { o += '\\'; o += c; }
        else if (c == '\n') o += "\\n";
        else if (c == '\t') o += "\\t";
        else if (static_cast<unsigned char>(c) >= 0x20) o += c;
    }
    return o;
}

static long vm_hwm_kb() {
    std::ifstream f("/proc/self/status"); std::string line;
    while (std::getline(f, line)) if (line.rfind("VmHWM:", 0) == 0) return std::atol(line.c_str() + 6);
    return -1;
}

static void fill(llama_batch_ext *batch, const llama_token *tokens, size_t from, size_t to, llama_pos pos, bool want_logits) {
    llama_batch_ext_clear(batch);
    for (size_t i = from; i < to; ++i) {
        int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        llama_pos p = pos + static_cast<llama_pos>(i - from);
        llama_batch_ext_set_pos(batch, idx, &p);
    }
    if (want_logits && to > from) llama_batch_ext_set_output_logits(batch, static_cast<int32_t>(to - from - 1), true);
}

static const char *prompt_for(const std::string &task) {
    if (task == "table") return "Parse the table in the image into OTSL.";
    if (task == "formula") return "Identify the formula in the image and represent it using LATEX format.";
    return "Extract the text in the image.";
}

int main(int argc, char **argv) {
    if (argc < 5) { std::fprintf(stderr, "usage: ocr-probe MODEL MMPROJ TASK IMG.ppm ...\n"); return 2; }
    lsb::init_backend([](const char *t) { std::fputs(t, stderr); });
    const int threads = std::getenv("THREADS") ? std::atoi(std::getenv("THREADS")) : 4;
    const int ctx_n = std::getenv("CTX") ? std::atoi(std::getenv("CTX")) : 8192;
    const int max_tokens = std::getenv("MAX_TOKENS") ? std::atoi(std::getenv("MAX_TOKENS")) : 2048;
    const int max_img = std::getenv("MAX_IMAGE_TOKENS") ? std::atoi(std::getenv("MAX_IMAGE_TOKENS")) : 0;
    int64_t t_load = now_us();
    lsb::Session *s = lsb::load(argv[1], ctx_n, threads);
    if (!s) { std::fprintf(stderr, "model did not load\n"); return 1; }
    if (!lsb::load_vision(s, argv[2], max_img)) { std::fprintf(stderr, "image part did not load\n"); return 1; }
    const int64_t load_ms = (now_us() - t_load) / 1000;
    const int n_ctx = static_cast<int>(llama_n_ctx(s->ctx));
    const int n_batch = static_cast<int>(llama_n_batch(s->ctx));
    for (int i = 3; i + 1 < argc; i += 2) {
        const std::string task = argv[i], path = argv[i + 1];
        lsb::Rgb img;
        if (!read_ppm(path, img)) { std::fprintf(stderr, "cannot read %s\n", path.c_str()); return 1; }
        const std::string prompt = std::string("<|im_start|>user\n") + prompt_for(task) + mtmd_default_marker() +
                                   "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
        llama_memory_clear(llama_get_memory(s->ctx), true);
        llama_batch_ext *batch = llama_batch_ext_init(s->ctx);
        int64_t t0 = now_us();
        mtmd_bitmap *bmp = mtmd_bitmap_init(img.width, img.height, img.data.data());
        mtmd_input_chunks *chunks = mtmd_input_chunks_init();
        mtmd_input_text text{prompt.c_str(), prompt.size(), true, true};
        const mtmd_bitmap *bitmaps[1] = {bmp};
        int32_t rc = mtmd_tokenize(s->vision, chunks, &text, bitmaps, 1);
        size_t n_tok = rc == 0 ? mtmd_helper_get_n_tokens(chunks) : 0;
        int64_t image_tokens = 0;
        for (size_t c = 0; rc == 0 && c < mtmd_input_chunks_size(chunks); ++c) {
            const mtmd_input_chunk *ch = mtmd_input_chunks_get(chunks, c);
            if (mtmd_input_chunk_get_type(ch) == MTMD_INPUT_CHUNK_TYPE_IMAGE) image_tokens += static_cast<int64_t>(mtmd_input_chunk_get_n_tokens(ch));
        }
        bool ok = rc == 0 && static_cast<int>(n_tok) + 8 < n_ctx;
        llama_pos pos = 0;
        if (ok) {
            llama_pos new_past = 0;
            ok = mtmd_helper_eval_chunks(s->vision, s->ctx, chunks, 0, 0, n_batch, true, &new_past) == 0;
            pos = new_past;
        }
        mtmd_input_chunks_free(chunks); mtmd_bitmap_free(bmp);
        int64_t t1 = now_us();
        std::string out;
        int produced = 0; bool limit = false;
        if (ok) {
            llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
            llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
            while (true) {
                if (produced >= max_tokens || pos + 1 >= n_ctx) { limit = true; break; }
                llama_token tok = llama_sampler_sample(smpl, s->ctx, -1);
                if (tok == LLAMA_TOKEN_NULL || llama_vocab_is_eog(s->vocab, tok)) break;
                char piece[256];
                int n = llama_token_to_piece(s->vocab, tok, piece, sizeof(piece), 0, false);
                if (n > 0) out.append(piece, static_cast<size_t>(n));
                produced++;
                size_t at = out.find("<|im_end|>");
                if (at != std::string::npos) { out.erase(at); break; }
                fill(batch, &tok, 0, 1, pos, true);
                if (llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) break;
                pos++;
            }
            llama_sampler_free(smpl);
        }
        int64_t t2 = now_us();
        llama_batch_ext_free(batch);
        std::cout << "{\"task\":\"" << task << "\",\"image\":\"" << esc(path) << "\",\"width\":" << img.width << ",\"height\":" << img.height
                  << ",\"ok\":" << (ok ? "true" : "false") << ",\"reply\":\"" << esc(out) << "\",\"prompt_tokens\":" << n_tok
                  << ",\"image_tokens\":" << image_tokens << ",\"output_tokens\":" << produced << ",\"stopped_by_limit\":" << (limit ? "true" : "false")
                  << ",\"read_ms\":" << (t1 - t0) / 1000 << ",\"write_ms\":" << (t2 - t1) / 1000 << ",\"total_ms\":" << (t2 - t0) / 1000 << "}" << std::endl;
    }
    std::cout << "{\"summary\":true,\"load_ms\":" << load_ms << ",\"threads\":" << threads << ",\"ctx\":" << n_ctx << ",\"vm_hwm_kb\":" << vm_hwm_kb() << "}" << std::endl;
    lsb::free_session(s);
    return 0;
}
