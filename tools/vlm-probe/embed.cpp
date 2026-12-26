// Host check of the app's embedding path (lsb_core embed): prints one JSON line per input with the
// normalized vector, so CI can compare it with llama-server's /v1/embeddings for the same inputs.
// usage: embed-probe model.gguf mmproj.gguf max_image_tokens text:<words> ... image:<file> ...
#include <cmath>
#include <cstdio>
#include <string>
#include "lsb_core.h"
#include "mtmd.h"
#include "mtmd-helper.h"

int main(int argc, char **argv) {
    if (argc < 4) { fprintf(stderr, "usage\n"); return 2; }
    lsb::init_backend([](const char *t) { fprintf(stderr, "%s", t); });
    lsb::Session *s = lsb::load_embed(argv[1], 4096, 4);
    if (!s) { fprintf(stderr, "load failed\n"); return 1; }
    if (!lsb::load_vision_embed(s, argv[2], 64, atoi(argv[3]))) { fprintf(stderr, "vision failed\n"); return 1; }
    for (int i = 4; i < argc; ++i) {
        std::string a = argv[i];
        std::vector<float> v;
        bool ok;
        if (a.rfind("text:", 0) == 0) {
            ok = lsb::embed(s, "<|im_start|>user\n" + a.substr(5) + "<|im_end|>", nullptr, v);
        } else {
            mtmd_bitmap *b = mtmd_helper_bitmap_init_from_file(s->vision, a.substr(6).c_str(), false, mtmd_helper_init_opt_default()).bitmap;
            if (!b) { printf("{\"input\":\"%s\",\"error\":\"decode\"}\n", a.c_str()); continue; }
            lsb::Rgb img; img.width = mtmd_bitmap_get_nx(b); img.height = mtmd_bitmap_get_ny(b);
            const unsigned char *d = mtmd_bitmap_get_data(b); img.data.assign(d, d + mtmd_bitmap_get_n_bytes(b));
            mtmd_bitmap_free(b);
            ok = lsb::embed(s, std::string("<|im_start|>user\n") + lsb::media_marker() + "<|im_end|>", &img, v);
        }
        if (!ok) { printf("{\"input\":\"%s\",\"error\":\"embed\"}\n", a.c_str()); continue; }
        double n = 0; for (float x : v) n += x * x; n = std::sqrt(n);
        printf("{\"input\":\"%s\",\"ms\":%lld,\"image_tokens\":%lld,\"vec\":[", a.c_str(), (long long)(s->stats.prefill_us / 1000), (long long)s->stats.image_tokens);
        for (size_t j = 0; j < v.size(); ++j) printf(j ? ",%.6f" : "%.6f", v[j] / n);
        printf("]}\n");
        fflush(stdout);
    }
    lsb::free_session(s);
}
