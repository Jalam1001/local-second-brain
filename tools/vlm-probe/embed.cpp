// Host check of the app's embedding path (lsb_core embed): prints one JSON line per input with the
// normalized vector, so CI can compare it with llama-server's /v1/embeddings for the same inputs.
// usage: embed-probe model.gguf mmproj.gguf max_image_tokens [audio-gguf=<file>] text:<words> ... image:<file> ...
//        audio:<file> video:<file> (v0.4.0: sound and video with WeMM; on this computer the FFmpeg program stands in
//        for Android's decoders and gives the native code the same samples and frames).
#include <cmath>
#include <cstdio>
#include <memory>
#include <string>
#include <vector>
#include "lsb_core.h"
#include "mtmd.h"
#include "mtmd-helper.h"

static std::string run(const std::string &cmd) {
    std::string out; char buf[4096];
    FILE *p = popen(cmd.c_str(), "r"); if (!p) return out;
    size_t n; while ((n = fread(buf, 1, sizeof buf, p)) > 0) out.append(buf, n);
    pclose(p); return out;
}
static std::string q(const std::string &s) { return "'" + s + "'"; }

/** Sound as Tencent's runner reads it: every channel as float at the file's own rate, then the mean of the channels. */
static bool decode_audio(const std::string &file, std::vector<float> &mono, int &rate) {
    std::string info = run("ffprobe -v error -select_streams a:0 -show_entries stream=sample_rate,channels -of csv=p=0 " + q(file));
    int channels = 0; rate = 0;
    if (sscanf(info.c_str(), "%d,%d", &rate, &channels) != 2 || rate <= 0 || channels <= 0) return false;
    std::string raw = run("ffmpeg -nostdin -v error -threads 1 -i " + q(file) + " -t 361 -map 0:a:0 -vn -threads 1 -f f32le -acodec pcm_f32le pipe:1");
    const float *f = reinterpret_cast<const float *>(raw.data());
    size_t n = raw.size() / sizeof(float) / channels;
    mono.resize(n);
    for (size_t i = 0; i < n; ++i) { float sum = 0; for (int c = 0; c < channels; ++c) sum += f[i * channels + c]; mono[i] = sum / channels; }
    return n > 0;
}

/** The frames video_frame_indices() picks, decoded at the video's own size as RGB. */
static bool decode_frames(const std::string &file, std::vector<lsb::Rgb> &frames, std::vector<int64_t> &idx, double &fps) {
    std::string info = run("ffprobe -v error -select_streams v:0 -count_frames -show_entries stream=width,height,avg_frame_rate,nb_read_frames -of csv=p=0 " + q(file));
    int w = 0, h = 0, num = 0, den = 1; long long total = 0;
    if (sscanf(info.c_str(), "%d,%d,%d/%d,%lld", &w, &h, &num, &den, &total) != 5 || w <= 0 || den <= 0) return false;
    fps = double(num) / den;
    idx = lsb::video_frame_indices(total, fps, 16);
    if (idx.empty()) return false;
    std::string sel = "select=";
    int unique = 0;
    for (size_t i = 0; i < idx.size(); ++i) {
        if (i && idx[i] == idx[i - 1]) continue;
        if (unique++) sel += '+';
        sel += "eq(n\\," + std::to_string(idx[i]) + ")";
    }
    std::string raw = run("ffmpeg -nostdin -v error -threads 1 -i " + q(file) + " -an -vf " + q(sel) + " -vsync 0 -frames:v " + std::to_string(unique) + " -threads 1 -f rawvideo -pix_fmt rgb24 pipe:1");
    const size_t one = size_t(w) * h * 3;
    if (raw.size() != one * unique) return false;
    size_t k = 0;
    for (size_t i = 0; i < idx.size(); ++i) {
        if (i && idx[i] == idx[i - 1]) { frames.push_back(frames.back()); continue; }
        lsb::Rgb f; f.width = w; f.height = h; f.data.assign(raw.begin() + k * one, raw.begin() + (k + 1) * one); ++k;
        frames.push_back(std::move(f));
    }
    return true;
}

int main(int argc, char **argv) {
    if (argc < 4) { fprintf(stderr, "usage\n"); return 2; }
    lsb::init_backend([](const char *t) { fprintf(stderr, "%s", t); });
    lsb::Session *s = lsb::load_embed(argv[1], 4096, 4);
    if (!s) { fprintf(stderr, "load failed\n"); return 1; }
    if (!lsb::load_vision_embed(s, argv[2], 64, atoi(argv[3]))) { fprintf(stderr, "vision failed\n"); return 1; }
    lsb::AudioEncoder *audio = nullptr;
    for (int i = 4; i < argc; ++i) {
        std::string a = argv[i];
        std::vector<float> v;
        bool ok;
        double used = 0;
        if (a.rfind("audio-gguf=", 0) == 0) {
            audio = lsb::load_audio_encoder(a.substr(11), 4);
            if (!audio) { fprintf(stderr, "audio encoder failed\n"); return 1; }
            continue;
        }
        if (a.rfind("audio:", 0) == 0) {
            std::vector<float> pcm; int rate = 0;
            ok = decode_audio(a.substr(6), pcm, rate) && lsb::embed_audio(s, audio, pcm.data(), pcm.size(), rate, 60.0, v, used);
        } else if (a.rfind("video:", 0) == 0) {
            std::vector<lsb::Rgb> frames; std::vector<int64_t> idx; double fps = 0;
            ok = decode_frames(a.substr(6), frames, idx, fps) && lsb::embed_frames(s, frames, idx, fps, v);
        } else if (a.rfind("text:", 0) == 0) {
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
        printf("{\"input\":\"%s\",\"ms\":%lld,\"image_tokens\":%lld,\"tokens\":%lld,\"seconds\":%.2f,\"vec\":[", a.c_str(), (long long)(s->stats.prefill_us / 1000), (long long)s->stats.image_tokens, (long long)s->stats.prompt_tokens, used);
        for (size_t j = 0; j < v.size(); ++j) printf(j ? ",%.6f" : "%.6f", v[j] / n);
        printf("]}\n");
        fflush(stdout);
    }
    if (audio) lsb::free_audio_encoder(audio);
    lsb::free_session(s);
}
