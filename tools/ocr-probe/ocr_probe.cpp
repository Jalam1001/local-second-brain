// ocr-probe MODEL MMPROJ TASK IMAGE.ppm [TASK IMAGE.ppm ...]
// A check only (Jan 1, 2027): runs DT-OCR-1.0 (a Qwen3.5 0.8B fine-tune) through the app's llama.cpp on this
// machine or on the emulator, one picture per request, the way DT-OCR's own pipeline asks it:
// the task's prompt first, then the picture, thinking off, greedy, no repetition penalty. From v0.5.1 it calls the
// app's own lsb::generate with those options, so it tests the code the app runs.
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
    for (int i = 3; i + 1 < argc; i += 2) {
        const std::string task = argv[i], path = argv[i + 1];
        lsb::Rgb img;
        if (!read_ppm(path, img)) { std::fprintf(stderr, "cannot read %s\n", path.c_str()); return 1; }
        // The app's own path (lsb_core generate with DT-OCR's options, as LlamaModel.readPage calls it).
        lsb::GenOptions opt; opt.text_first = true; opt.repeat_penalty = 1.0f;
        std::string out;
        int64_t t0 = now_us();
        bool ok = lsb::generate(s, "", prompt_for(task), &img, true, max_tokens, nullptr, out, opt);
        int64_t t2 = now_us();
        const lsb::Stats &st = s->stats;
        const int64_t n_tok = st.prompt_tokens, image_tokens = st.image_tokens, produced = st.output_tokens;
        const bool limit = st.stopped_by_limit != 0;
        const int64_t t1 = t0 + st.prefill_us;
        std::cout << "{\"task\":\"" << task << "\",\"image\":\"" << esc(path) << "\",\"width\":" << img.width << ",\"height\":" << img.height
                  << ",\"ok\":" << (ok ? "true" : "false") << ",\"reply\":\"" << esc(out) << "\",\"prompt_tokens\":" << n_tok
                  << ",\"image_tokens\":" << image_tokens << ",\"output_tokens\":" << produced << ",\"stopped_by_limit\":" << (limit ? "true" : "false")
                  << ",\"read_ms\":" << (t1 - t0) / 1000 << ",\"write_ms\":" << (t2 - t1) / 1000 << ",\"total_ms\":" << (t2 - t0) / 1000 << "}" << std::endl;
    }
    std::cout << "{\"summary\":true,\"load_ms\":" << load_ms << ",\"threads\":" << threads << ",\"ctx\":" << n_ctx << ",\"vm_hwm_kb\":" << vm_hwm_kb() << "}" << std::endl;
    lsb::free_session(s);
    return 0;
}
