# Benchmarks

## v0.1.1 (run 50468320887, 2026-12-19)

Android 14 x86_64 emulator in GitHub Actions: 4 CPU cores without AVX2 or FMA, 8 GB RAM. Emulator figures, not phone figures. All 32 checks passed; see the [verification report](verification.md).

APK: 89.5 MB. Search and text-reading models: 199.7 MB, downloaded and checked in 24 s. Qwen3.5 4B with its image part: 3,413 MB in two files, downloaded and checked in 311 s; loaded in 0.7 s on 4 threads.

Indexing the 49-file collection: 44 s for reading and indexing (including OCR of screenshots, photos of papers and scanned PDF pages), peak app memory 4,430 MB while the picture model is loaded. Describing the 19 pictures: 230 s per picture on this emulator, 73 minutes in all.

Text read from pictures (V29): 5 of 5 searches found the scanned warranty, the scanned invoice page, the booking screenshot, the receipt photo and a code screenshot first, with the exact details read. Descriptions (V30): 19 of 19 written, 11 of 11 photos named correctly.

Retrieval: right file first 19 of 19, precision at 5 0.886, recall at 10 1.0; held-out 5 of 5, 0.867, 1.0. Search time median 68 ms.

Written answers with Qwen3.5 4B: 6 of 6 general questions and 6 of 6 mixed-file questions grounded with the model's own citations; median 302 s per answer (prompt read at 2.7 tokens per second, answer written at 1.8 tokens per second), peak app memory 4,435 MB. The lighter Qwen2.5 1.5B answered its question in 153 s.

Phone figures for Qwen3.5 4B (seconds per photo, per answer, memory, heat, battery) are NOT TESTED; they need the OnePlus 8 Pro or Galaxy S26.

## v0.1.0

All figures below come from verification run 50434777303 (2026-12-19) on an Android 14 x86_64 emulator in GitHub Actions: 2 CPU cores without AVX2 or FMA, 4 GB RAM. They show that the app works and give an order of magnitude; they are not phone or tablet figures. The full report, with every test, evidence and the answers the model wrote, is in the [verification report](verification.md).

## Search

APK: 84.7 MB (arm64-v8a and x86_64, including llama.cpp). Search models: 178.2 MB, downloaded and checked in 36 s.

Indexing the 44-file test collection (all five kinds): 31 s, peak app memory 244 MB. Index: 0.8 MB, 96 passages.

Retrieval quality on 17 tuning questions: right file first 17 of 17, precision at 5 0.98, recall at 10 1.0. On 5 held-out questions written after tuning: 5 of 5, 1.0, 1.0. Every one of the 38 files that has readable content was found by a question about its topic, with its exact location.

Search time: median 185 ms, 95th percentile 227 ms.

## Written answers (local language model)

Model: Qwen2.5 1.5B Instruct Q4_K_M, 1,117 MB, downloaded and checked in 191 s; loaded in 0.5 s, run on 2 threads.

Six questions: all six answered from the right files with valid citations (the model wrote its own [n] numbers in five; the app matched them in one). Median 185 s per answer including retrieval; prompt median 711 tokens read at 4.4 tokens per second; answers written at 2.8 tokens per second; peak app memory while writing 1,509 MB.

The emulator's processor has no AVX2, FMA or dot-product instructions, which llama.cpp relies on for speed, so these times are far slower than a phone. The arm64 build uses the ARM dot-product instructions that the Galaxy Tab A9, OnePlus 8 Pro and Galaxy S26 all have.

## Not measured yet

Speed, memory and battery on the three target devices are NOT TESTED. They need the physical hardware; the list of checks is at the end of the verification report.
