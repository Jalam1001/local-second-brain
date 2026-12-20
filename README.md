# Local Second Brain

A personal, offline search and question-answering app for Android: a knowledge base of what is on your device. It indexes the folders you choose (documents, photos and screenshots, recordings, videos and APK files) on the device, tells you what you have about a question and where it is, and, with an optional local language model, writes a short answer that cites the exact files, passages, pages and timestamps it comes from. Nothing is uploaded and your files are never modified.

Status: v0.1.0 released on 2026-12-19; v0.2.0 (text in pictures and scanned pages, picture descriptions, a library of answer models from Qwen, Liquid AI, OpenBMB and Google, a Compare tab, models kept across reinstalls, the Download folder) passed all 36 emulator checks and its update checks, and is being tested on a phone before release. Requirements are in [docs/PRD.md](docs/PRD.md). The latest self-verification run on an Android emulator passed all 36 checks; see [verification/REPORT.md](verification/REPORT.md) and [benchmarks](docs/benchmarks.md). Phone and tablet measurements are still to be done.

## Using it

Install the APK (Android 13+, arm64 or x86_64), allow "All files access", download the search and text-reading models once (about 200 MB) and, if you want written answers, an answer model: Qwen3.5 4B for 12 GB phones (3.4 GB, also describes your photos), Qwen2.5 1.5B for 8 GB devices (1.1 GB) or the small 0.5B, add folders and tap "Index now". Then ask, for example "find everything I have about neural networks" or "photos of circuit boards". See [installation](docs/installation.md), the [user guide](docs/user-guide.md) and the [REST API](docs/api.md) (127.0.0.1:8080, for Termux and scripts).

## How it is built

Kotlin engine (core/) with no Android dependencies, a NanoHTTPD API (api/) and a Compose app (app/android/). all-MiniLM-L6-v2 and CLIP ViT-B/32 run on the device through ONNX Runtime; SQLite holds metadata, an FTS4 keyword index and the vectors. PP-OCRv5 mobile reads text in pictures and scanned pages, also through ONNX Runtime. Picture descriptions and written answers come from Qwen3.5 4B (or the lighter Qwen2.5 Instruct) running in llama.cpp with its mtmd image library, built into the APK through the NDK (app/android/src/main/cpp). Details: [architecture](docs/architecture.md), [model selection](docs/model-selection.md), [research](docs/research.md), [limitations](docs/limitations.md), [roadmap](docs/roadmap.md).

## Building and testing

    ./gradlew :app:assembleRelease          # APK, needs the Android SDK
    LSB_JVM_ONLY=1 ./gradlew :core:test :api:test   # engine tests on any JDK 17+

Continuous integration (.github/workflows):
build.yml builds the APK, runs the unit and persistence tests, and compares the Kotlin tokenizers, image preprocessing and embeddings with the Python reference (tools/reference.py).
verify.yml generates a controlled test collection (tools/dataset), installs the APK on an Android emulator and runs the end-to-end checks in tools/verify/verify.py through adb and the REST API, then commits the report to verification/.
release.yml attaches the signed APK to a published GitHub release; pages.yml publishes docs/ as the project site.

The release signing key in app/android/keystore is a public test key committed on purpose, so every build installs over the previous one. It is not a secret and provides no protection beyond update continuity.

## License

Apache-2.0. Third-party components and model licenses are listed in [NOTICE](NOTICE).
