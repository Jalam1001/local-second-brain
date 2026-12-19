# Benchmarks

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
