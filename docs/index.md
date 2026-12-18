# Local Second Brain

Ask your Android phone or tablet about your own files in plain English. It tells you what you have and where it is, and a small language model running on the device writes a short answer that cites the exact files and passages it came from. Documents, photos, screenshots, recordings, videos and APK files are indexed on the device. Nothing is uploaded and your files are never changed.

Version 0.1.0. Android 13 or newer, 64-bit.

What it does: finds documents by meaning rather than filename ("everything I have about neural networks"); finds photos and screenshots by what is in them ("photos of circuit boards"); searches recordings and videos by their tags, subtitles and transcripts, and videos by what their frames show; finds installed-app packages (APKs) by name, description and permissions; shows the source location, page, section or timestamp for every result; answers "where is this stored?" for the previous results; offers a local REST API on 127.0.0.1 for scripts and Termux.

How it works: two small open models run on the device (all-MiniLM-L6-v2 for text, CLIP ViT-B/32 for pictures, about 178 MB downloaded once), with a SQLite index that combines keyword and meaning search. Written answers come from an optional local model, Qwen2.5 1.5B Instruct in llama.cpp (about 1.1 GB, downloaded once), which reads only the retrieved passages and works offline. See [architecture](architecture.md) and [models](model-selection.md).

Testing: every build is checked by unit tests and by comparing the on-device model code with the reference Python implementation. Each release is installed and tested on an Android emulator against a controlled test collection; the results are in the [verification report](verification.md).

Get started: [installation](installation.md), [user guide](user-guide.md), [REST API](api.md). Known gaps are in [limitations](limitations.md) and plans in the [roadmap](roadmap.md). The full requirements are in the [PRD](PRD.md).
