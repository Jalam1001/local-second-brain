// vlm-probe MODEL [MMPROJ] -- runs the app's native core on this machine:
//   describe IMAGE.ppm          one description of a picture (binary PPM, P6)
//   ask "question"              a text-only answer
// Prints the reply and the timings as one JSON line per request.
#include <cstdio>
#include <cstdlib>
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
    lsb::Session *s = lsb::load(argv[1], 4096, threads);
    if (!s) { std::fprintf(stderr, "model did not load\n"); return 1; }
    if (std::string(argv[2]) != "-" && !lsb::load_vision(s, argv[2], max_img)) { std::fprintf(stderr, "image part did not load\n"); return 1; }
    if (std::getenv("PRINT_TEMPLATE")) {
        const char *t = llama_model_chat_template(s->model, nullptr);
        std::cout << "{\"mode\":\"template\",\"input\":\"\",\"ok\":true,\"reply\":\"" << esc(t ? std::string(t).substr(0, 3000) : std::string("(none)")) << "\"}" << std::endl;
    }
    const std::string system = std::getenv("SYSTEM") ? std::getenv("SYSTEM") : "You are a helpful assistant.";
    // NO_THINK=1 (default) writes the prompt as ChatML with an empty think block, as the app does for Qwen3.5;
    // NO_THINK=0 uses the chat template stored in the model file.
    const bool no_think = !std::getenv("NO_THINK") || std::string(std::getenv("NO_THINK")) != "0";
    for (int i = 3; i + 1 < argc; i += 2) {
        std::string mode = argv[i], arg = argv[i + 1], out;
        lsb::Rgb img;
        bool ok;
        if (mode == "describe") {
            if (!read_ppm(arg, img)) { std::fprintf(stderr, "cannot read %s\n", arg.c_str()); return 1; }
            const char *prompt = std::getenv("DESCRIBE_PROMPT") ? std::getenv("DESCRIBE_PROMPT") : "Describe this picture in one or two sentences.";
            ok = lsb::generate(s, system, prompt, &img, no_think, 160, nullptr, out);
        } else {
            ok = lsb::generate(s, system, arg, nullptr, no_think, 320, nullptr, out);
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
