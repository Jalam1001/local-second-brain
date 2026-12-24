# Local Second Brain

**Install on Android: [download the app, v0.3.2 (75 MB APK)](https://github.com/Jalam1001/local-second-brain/releases/download/v0.3.2/local-second-brain-v0.3.2.apk).** Open the link on your phone, then open the downloaded file. Android 13 or newer, 64-bit. Website: [jalam1001.github.io/local-second-brain](https://jalam1001.github.io/local-second-brain/). All versions: [releases](https://github.com/Jalam1001/local-second-brain/releases).

A personal, offline search and question-answering app for Android: a knowledge base of what is on your device. It indexes the folders you choose (documents, photos and screenshots, recordings, videos and APK files) on the device, tells you what you have about a question and where it is, and, with an optional local language model, writes a short answer that cites the exact files, passages, pages and timestamps it comes from. Nothing is uploaded and your files are never modified.

Status: v0.3.2 (2026-12-24): voice in and out on the phone. Answers, translations and chat replies can be read aloud by Supertonic 3, Kokoro or Pocket TTS, with Android's own voice as the fallback, and the microphone in Chat, Translate and Ask writes down what you say with Whisper small. All of them are optional downloads, picked, downloaded and removed from one drop-down, and every Setup card now folds to one line. It builds on v0.3.1 (OCR in the chat, icons under each answer) and v0.3.0 (the Chat tab, a translator for 11 languages, models from Hugging Face, a look made for phones and tablets). v0.3.2 passed all 52 emulator checks, at a small phone size and a tablet size too, and the update checks from v0.3.1 and from the last test build, and was tested by hand on a OnePlus 8 Pro; see [verification/REPORT.md](verification/REPORT.md), [CHANGELOG.md](CHANGELOG.md) and [benchmarks](docs/benchmarks.md). Requirements are in [docs/PRD.md](docs/PRD.md).

## Using it

Install the APK (Android 13+, arm64 or x86_64), allow "All files access", download the search and text-reading models once (about 200 MB) and, if you want written answers, an answer model: Qwen3.5 4B for 12 GB phones (3.4 GB, also describes your photos), Qwen2.5 1.5B for 8 GB devices (1.1 GB) or the small 0.5B, add folders and tap "Index now". Then ask, for example "find everything I have about neural networks" or "photos of circuit boards". See [installation](docs/installation.md), the [user guide](docs/user-guide.md) and the [REST API](docs/api.md) (127.0.0.1:8080, for Termux and scripts).

## How it is built

Kotlin engine (core/) with no Android dependencies, a NanoHTTPD API (api/) and a Compose app (app/android/). all-MiniLM-L6-v2 and CLIP ViT-B/32 run on the device through ONNX Runtime; SQLite holds metadata, an FTS4 keyword index and the vectors. PP-OCRv5 mobile reads text in pictures and scanned pages, also through ONNX Runtime. Picture descriptions and written answers come from the answer model chosen in Setup (Qwen, Liquid AI, OpenBMB or Google, see [model selection](docs/model-selection.md)) running in llama.cpp with its mtmd image library, built into the APK through the NDK (app/android/src/main/cpp). Details: [architecture](docs/architecture.md), [model selection](docs/model-selection.md), [research](docs/research.md), [limitations](docs/limitations.md), [roadmap](docs/roadmap.md).

## Building and testing

    ./gradlew :app:assembleRelease          # APK, needs the Android SDK
    LSB_JVM_ONLY=1 ./gradlew :core:test :api:test   # engine tests on any JDK 17+

Continuous integration (.github/workflows):
build.yml builds the APK, runs the unit and persistence tests, and compares the Kotlin tokenizers, image preprocessing and embeddings with the Python reference (tools/reference.py).
verify.yml generates a controlled test collection (tools/dataset), installs the APK on an Android emulator and runs the end-to-end checks in tools/verify/verify.py through adb and the REST API, then commits the report to verification/.
release.yml attaches the signed APK to a published GitHub release; pages.yml publishes docs/ as the project site.

The release signing key in app/android/keystore is a public test key committed on purpose, so every build installs over the previous one. It is not a secret and provides no protection beyond update continuity.

## Authors

Javed ([@Jalam1001](https://github.com/Jalam1001)) created Local Second Brain: he wrote the requirements, chose the models and the direction of each release, and tested every build on his own phone. The code was written to his direction by Claude (Anthropic), an AI coding agent. See [CONTRIBUTORS.md](CONTRIBUTORS.md).

## License

Apache-2.0. Third-party components and model licenses are listed in [NOTICE](NOTICE).
