// vlm-probe MODEL [MMPROJ] -- runs the app's native core on this machine:
//   describe IMAGE.ppm          one description of a picture (binary PPM, P6)
//   ask "question"              a text-only answer
//   askdir DIR                  a text-only answer for each DIR/*.txt, in name order (one model load for all)
// SYSTEM="" sends no system turn. PRINT_PROMPT=1 prints the first prompt as the model gets it.
// Prints the reply and the timings as one JSON line per request.
#include <cstdio>
#include <cstdlib>
#include <algorithm>
#include <filesystem>
#include <vector>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include "lsb_core.h"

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
    for (char c : s) { if (c == '"' || c == '\\') { o += '\\'; o += c; } else if (c == '\n') o += "\\n"; else if (static_cast<unsigned char>(c) >= 0x20) o += c; }
    return o;
}

int main(int argc, char **argv) {
    if (argc < 4) { std::fprintf(stderr, "usage: vlm-probe MODEL MMPROJ|- describe IMG.ppm | ask TEXT ...\n"); return 2; }
    lsb::init_backend([](const char *t) { std::fputs(t, stderr); });
    int threads = std::getenv("THREADS") ? std::atoi(std::getenv("THREADS")) : 4;
    int max_img = std::getenv("MAX_IMAGE_TOKENS") ? std::atoi(std::getenv("MAX_IMAGE_TOKENS")) : 0;
    // CTX: the context size to load with (the app uses 4,096); the context-size probe sets it (Dec 26).
    const int ctx = std::getenv("CTX") ? std::atoi(std::getenv("CTX")) : 4096;
    lsb::Session *s = lsb::load(argv[1], ctx, threads);
    if (!s) { std::fprintf(stderr, "model did not load\n"); return 1; }
    if (std::string(argv[2]) != "-" && !lsb::load_vision(s, argv[2], max_img)) { std::fprintf(stderr, "image part did not load\n"); return 1; }
    if (std::getenv("PRINT_TEMPLATE")) {
        const char *t = llama_model_chat_template(s->model, nullptr);
        std::cout << "{\"mode\":\"template\",\"input\":\"\",\"ok\":true,\"reply\":\"" << esc(t ? std::string(t).substr(0, 3000) : std::string("(none)")) << "\"}" << std::endl;
    }
    const std::string system = std::getenv("SYSTEM") ? std::getenv("SYSTEM") : "You are a helpful assistant.";
    const int max_tokens = std::getenv("MAX_TOKENS") ? std::atoi(std::getenv("MAX_TOKENS")) : 320;
    // NO_THINK=1 (default) writes the prompt as ChatML with an empty think block, as the app does for Qwen3.5;
    // NO_THINK=0 uses the chat template stored in the model file.
    const bool no_think = !std::getenv("NO_THINK") || std::string(std::getenv("NO_THINK")) != "0";
    std::vector<std::pair<std::string, std::string>> work;
    for (int i = 3; i + 1 < argc; i += 2) {
        std::string mode = argv[i], arg = argv[i + 1];
        if (mode != "askdir") { work.emplace_back(mode, arg); continue; }
        std::vector<std::filesystem::path> files;
        for (auto &e : std::filesystem::directory_iterator(arg)) if (e.path().extension() == ".txt") files.push_back(e.path());
        std::sort(files.begin(), files.end());
        for (auto &f : files) work.emplace_back("file:" + f.string(), "");
    }
    bool printed = false;
    for (auto &w : work) {
        std::string mode = w.first, arg = w.second, out;
        if (mode.rfind("file:", 0) == 0) {
            std::ifstream in(mode.substr(5), std::ios::binary); std::stringstream ss; ss << in.rdbuf();
            arg = ss.str(); mode = mode.substr(5);
        }
        if (std::getenv("PRINT_PROMPT") && !printed && mode != "describe") {
            printed = true;
            std::cout << "{\"mode\":\"prompt\",\"input\":\"\",\"ok\":true,\"reply\":\"" << esc(lsb::render_prompt(s, system, arg, no_think)) << "\"}" << std::endl;
        }
        lsb::Rgb img;
        bool ok;
        if (mode == "describe") {
            if (!read_ppm(arg, img)) { std::fprintf(stderr, "cannot read %s\n", arg.c_str()); return 1; }
            const char *prompt = std::getenv("DESCRIBE_PROMPT") ? std::getenv("DESCRIBE_PROMPT") : "Describe this picture in one or two sentences.";
            ok = lsb::generate(s, system, prompt, &img, no_think, 160, nullptr, out);
        } else {
            ok = lsb::generate(s, system, arg, nullptr, no_think, max_tokens, nullptr, out);
        }
        const lsb::Stats &st = s->stats;
        std::cout << "{\"mode\":\"" << mode << "\",\"input\":\"" << esc(arg) << "\",\"ok\":" << (ok ? "true" : "false")
                  << ",\"reply\":\"" << esc(out) << "\",\"prompt_tokens\":" << st.prompt_tokens << ",\"image_tokens\":" << st.image_tokens
                  << ",\"output_tokens\":" << st.output_tokens << ",\"prefill_ms\":" << st.prefill_us / 1000 << ",\"generate_ms\":" << st.generate_us / 1000
                  << "}" << std::endl;
    }
    lsb::free_session(s);
    return 0;
}
