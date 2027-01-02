# Local Second Brain

**Install on Android: [download the app, v0.5.1 (81 MB APK)](https://github.com/Jalam1001/local-second-brain/releases/download/v0.5.1/local-second-brain-v0.5.1.apk).** Open the link on your phone, then open the downloaded file. Android 13 or newer, 64-bit. Website: [jalam1001.github.io/local-second-brain](https://jalam1001.github.io/local-second-brain/). All versions: [releases](https://github.com/Jalam1001/local-second-brain/releases).

A personal, offline search and question-answering app for Android: a knowledge base of what is on your device. It indexes the folders you choose (documents, photos and screenshots, recordings, videos and APK files) on the device, tells you what you have about a question and where it is, and, with an optional local language model, writes a short answer that cites the exact files, passages, pages and timestamps it comes from. Nothing is uploaded and your files are never modified.

Status: v0.5.1 (2027-01-02): DT-OCR-1.0 (inclusionAI, Apache 2.0) as a second reader beside PP-OCRv5, an optional 1.0 GB download: OCR in Chat can read a picture or PDF with Tables and formulas, which shows tables as tables and formulas as math, handwritten ones too. It builds on v0.5.0 (2027-01-01): TinyASR English, Telegram's speech-to-text, as a second listener beside Whisper small (a 39 MB download, about 10 times faster), at the mic and for a new Spoken words setting: it writes down what is said in your audio files and videos, so search finds the words and the minute, with Play from that minute in a small player. Before that came v0.4.1 (2026-12-28): a Context size setting for the model on the phone (4,096 to 32,768 tokens, or your own number, with the memory each size takes) and a Longest answer setting for cloud models (2,048 to 16,384 tokens, or your own number). It builds on v0.4.0 (2026-12-27): a choice of picture search model, CLIP built in or WeMM-Embedding-Omni 0.9B as an optional 1.57 GB download, which also searches the first 60 seconds of sound files and 16 pictures plus the first 60 seconds of sound of each video; a choice of search storage, Standard or sqlite-vector for large collections; and picture search that no longer shows pictures only because a word printed on them names what you asked for. Before that came v0.3.3 (cloud answer models, the Models pages), v0.3.2 (voice in and out) and v0.3.0 (Chat, the translator, Hugging Face models). v0.5.1 passed all 67 emulator checks and the update check from v0.5.0, and the tester's phone read a handwritten equation with it; tables, PDFs and Stop were checked on the emulator only; see [verification/REPORT.md](verification/REPORT.md), [verification/REAL-DEVICE.md](verification/REAL-DEVICE.md), [CHANGELOG.md](CHANGELOG.md) and [benchmarks](docs/benchmarks.md). Requirements are in [docs/PRD.md](docs/PRD.md).

## Why this app

**Fully multimodal, on your phone.** Local Second Brain works with text, pictures and voice, all offline once the models are downloaded. It finds photos by what they show. It answers questions about a picture with a model that can see. It reads text in pictures and scanned pages (OCR), and it translates. It writes down what you say with Whisper and reads answers aloud. Apps that run AI on a phone usually do one piece of this; this one puts it all in one app, with search over your own files and a local API for your other apps.

**Your choice of model, checked against your phone.** Pick the small language model that suits you, from four places: the app's suggested list (Qwen, Liquid AI, OpenBMB, Tencent, IBM, Mistral and others), a search of Hugging Face, a model file already on your phone, or a cloud model with your own NVIDIA or OpenRouter key. The app reads your phone's memory and free storage and marks each model as fitting, a squeeze, or too large, so you know before you download. Nothing over 4 GB is suggested.

## Features

1. **Choose your own small language model:** One Models page shows the model in use in a drop-down, and everything on the phone with its size and quantization, with Remove. Add a model offers the app's suggested list or a search of Hugging Face; Import takes a model file already on the phone; cloud models work with your own NVIDIA or OpenRouter key. Each model is marked as fitting, a squeeze, or too large for your phone before you download. Nothing over 4 GB is suggested.
2. **Chat with translation and voice built in:** Talk to the model directly, or attach a picture or a PDF and ask about it. Under every answer: Copy, Retry, Share, Read aloud, and Translate, which puts the translation right below the answer. Speak instead of typing with the microphone. Ideas to start with sit under the message bar.
3. **Ask your own files:** Search documents, photos and screenshots by what is in them, in plain words. The app says what you have and in which folder, and writes a short answer naming each file.
4. **Find pictures by what they show:** “Photos of circuit boards” finds them by how they look, not by file name.
5. **Read text in pictures (OCR):** Screenshots, photos of paper and scanned PDFs are read on the phone; then ask about the text.
6. **Translate:** 11 languages, including Chinese, Hindi and Arabic. Typed text, or the text of a picture or PDF, with the microphone and read aloud.
7. **Voice:** Answers read aloud by Supertonic 3, Kokoro or Pocket TTS, with Android's own voice as the fallback; Whisper small writes down what you say. Each is an optional download from one drop-down, with Try and Remove.
8. **Folders and indexing:** Pick any folder, an SD card too. Only new and changed files are indexed, and files are only read. Reads PDF, Word, text, Markdown, HTML, CSV and JSON, and JPG, PNG, WebP, HEIC and GIF pictures; audio and video are found by their tags and subtitle files.
9. **Compare models side by side:** Give several models the same questions and pictures, see the time, speed and memory each used, and rate the answers.
10. **REST API for Termux, Tasker and scripts:** A web address that works only on this phone. In a browser it shows a page with every address and curl examples.
11. **Private and offline:** Files are never changed or uploaded, and the index stays in the app, out of backups. Once the models are downloaded it works offline. The network is used only for downloads, Hugging Face search, and cloud answers if you turn them on.
12. **Made for phones and tablets:** Tabs at the bottom on a phone, down the side on a tablet.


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
