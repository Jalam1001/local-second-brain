// Adapted for Local Second Brain (v0.4.0) from Tencent/WeMM-Embedding, commit c7653cf65fa0243748d5e0b9ab18eabcf64a0f12,
// runtime/native_media, Apache License 2.0 (https://github.com/Tencent/WeMM-Embedding/blob/main/LICENSE).
// Changes: the FFmpeg program calls are left out (the app decodes with Android's own decoders and passes PCM samples
// and RGB frames in), and the parts that read llama.cpp's internal picture types use a small stand-in.
#pragma once
#include <cstdint>
#include <vector>
// Stand-ins for llama.cpp's internal clip_image_size, clip_image_u8 and resize_algo (tools/mtmd/clip-impl.h),
// with only what the resize code uses.
struct clip_image_size { int width = 0, height = 0; };
enum resize_algo { RESIZE_ALGO_BILINEAR, RESIZE_ALGO_BICUBIC, RESIZE_ALGO_LANCZOS };
struct clip_image_u8 {
    clip_image_size size;
    std::vector<uint8_t> buf;
    clip_image_size get_size() const { return size; }
    const std::vector<uint8_t> & get_ro_buf() const { return buf; }
    void set_size(clip_image_size s, bool) { size = s; }
    void cpy_buf(const std::vector<uint8_t> & b) { buf = b; }
};
