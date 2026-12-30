/* asr-probe (v0.5.0 step 1): writes down a recording with TinyASR and reports time and peak memory.
 * Usage: tinyasr_cli MODEL.tzf silero_vad.onnx LANG THREADS AUDIO.f32 [AUDIO.f32 ...]
 * AUDIO.f32: raw 16 kHz mono float32 (ffmpeg -ar 16000 -ac 1 -f f32le). The model is loaded once; one JSON line per
 * file on stdout, then a last line with the load time and peak memory. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <sys/resource.h>
#include "tinyasr.h"

static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }
static long rss_kb(void) { struct rusage u; getrusage(RUSAGE_SELF, &u); return u.ru_maxrss; }

static void put_json_str_escaped_text(const char *json, FILE *out) {
    /* copy the "text" values of a JSON array of pieces, joined by spaces */
    const char *p = json;
    while ((p = strstr(p, "\"text\":\"")) != NULL) {
        p += 8;
        fputc(' ', out);
        while (*p && !(*p == '"' && p[-1] != '\\')) { if (*p == '\n') fputs(" ", out); else fputc(*p, out); p++; }
    }
}

static void json_text(FILE *txt) {
    rewind(txt);
    int c, first = 1;
    while ((c = fgetc(txt)) != EOF) { if (first && c == ' ') { first = 0; continue; } first = 0; putchar(c); }
}

int main(int argc, char **argv) {
    if (argc < 6) { fprintf(stderr, "usage: %s model.tzf vad.onnx lang threads audio.f32 [audio.f32 ...]\n", argv[0]); return 2; }
    char err[512] = {0};
    long rss0 = rss_kb();
    double t0 = now();
    tinyasr_models *m = tinyasr_load_file(argv[1], argv[2], err, sizeof err);
    if (!m) { fprintf(stderr, "load: %s\n", err); return 1; }
    int threads = atoi(argv[4]);
    tinyasr_set_threads(m, threads);
    double t_load = now() - t0;
    long rss_loaded = rss_kb();
    double total_audio = 0, total_run = 0;
    for (int a = 5; a < argc; a++) {
        FILE *f = fopen(argv[a], "rb");
        if (!f) { perror(argv[a]); return 1; }
        fseek(f, 0, SEEK_END); long bytes = ftell(f); fseek(f, 0, SEEK_SET);
        size_t n = bytes / sizeof(float);
        float *pcm = malloc(bytes > 0 ? bytes : 1);
        if (fread(pcm, sizeof(float), n, f) != n) { fprintf(stderr, "short read %s\n", argv[a]); return 1; }
        fclose(f);
        tinyasr_file *tf = tinyasr_file_new(m, argv[3], 0, err, sizeof err);
        if (!tf) { fprintf(stderr, "file_new: %s\n", err); return 1; }
        FILE *txt = tmpfile();
        double t1 = now();
        size_t chunk = 16000;  /* one second at a time, as a reader of a long file would feed it */
        const char *out;
        for (size_t i = 0; i < n; i += chunk) {
            tinyasr_file_push(tf, pcm + i, (i + chunk <= n) ? chunk : n - i);
            while ((out = tinyasr_file_next(tf)) != NULL) put_json_str_escaped_text(out, txt);
        }
        tinyasr_file_finish(tf);
        while ((out = tinyasr_file_next(tf)) != NULL) put_json_str_escaped_text(out, txt);
        double t_run = now() - t1, audio_s = n / 16000.0;
        total_audio += audio_s; total_run += t_run;
        const char *name = strrchr(argv[a], '/'); name = name ? name + 1 : argv[a];
        printf("{\"file\":\"%s\",\"audio_s\":%.2f,\"run_s\":%.3f,\"x_realtime\":%.1f,\"text\":\"", name, audio_s, t_run, t_run > 0 ? audio_s / t_run : 0);
        json_text(txt);
        printf("\"}\n");
        fflush(stdout);
        fclose(txt);
        tinyasr_file_free(tf);
        free(pcm);
    }
    printf("{\"summary\":true,\"threads\":%d,\"load_s\":%.3f,\"audio_s\":%.2f,\"run_s\":%.3f,\"x_realtime\":%.1f,"
           "\"rss_start_kb\":%ld,\"rss_loaded_kb\":%ld,\"rss_peak_kb\":%ld}\n",
           threads, t_load, total_audio, total_run, total_run > 0 ? total_audio / total_run : 0, rss0, rss_loaded, rss_kb());
    tinyasr_free(m);
    return 0;
}
