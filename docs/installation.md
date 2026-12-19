# Installation

Requirements: Android 13 or newer (API 33), a 64-bit ARM or x86_64 device, about 250 MB free for the app and search models plus room for the index, and room for an answer model if you add one: 3.5 GB for Qwen3.5 4B, 1.2 GB for Qwen2.5 1.5B, 0.5 GB for the small one. Tested targets are the Samsung Galaxy Tab A9 (8 GB), OnePlus 8 Pro (12 GB) and Samsung Galaxy S26 (12 GB).

1. Download the APK from the release page in a phone browser and open it. Allow installing from that browser if Android asks.
2. Open Second Brain. On the Folders tab tap "Allow all files access" and switch it on for Second Brain. The app only reads files.
3. On the Setup tab tap "Download models" (about 178 MB, once). If the device has no internet, copy the minilm and clip folders produced by tools/fetch_models.py to the device and use "Import models".
4. Optional, for written answers: on the Setup tab under "Answer model" tap Download next to the model the app suggests for your device: Qwen3.5 4B with picture reading (3.4 GB, for 12 GB phones) or Qwen2.5 1.5B Instruct (1.1 GB, for 8 GB devices), or the smaller 0.5B. Wi-Fi recommended. With Qwen3.5 4B the next indexing run also describes your pictures; that is slow, so leave the phone charging, or switch "Describe pictures while indexing" off. You can keep using search while it downloads.
5. On the Folders tab add folders, for example /storage/emulated/0/Documents, /storage/emulated/0/DCIM, /storage/emulated/0/Pictures, /storage/emulated/0/Music, /storage/emulated/0/Movies and /storage/emulated/0/Download, then tap "Index now". Indexing continues in the background with a notification.
6. Ask questions on the Ask tab, or use the local API (see api.md).

Updates: every release is signed with the same key, so a newer APK installs over the old one and keeps the index and models.

Uninstalling removes the app, its index and its models. Your files are not touched.

## Getting the models without the in-app download

The app's "Download models" button fetches six files from Hugging Face at pinned revisions and checks each SHA-256 against models/pins.json. To prepare them elsewhere (for example in Termux or on a computer) and copy them over:

    python3 tools/fetch_models.py fetch lsb-models

This needs only Python 3 and writes lsb-models/minilm (model.onnx, vocab.txt) and lsb-models/clip (text_model.onnx, vision_model.onnx, vocab.json, merges.txt) and lsb-models/ocr (det.onnx, rec.onnx, rec.yml), verifying every checksum. Copy the lsb-models folder to the device, for example to /storage/emulated/0/Download/lsb-models, type that path under "Or import from folder" on the Setup tab and tap "Import models", or call POST /models/import with {"path": "/storage/emulated/0/Download/lsb-models"}. The files are checked again on import.

To fetch an answer model elsewhere:

    python3 tools/pin_llm.py fetch lsb-models qwen2.5-1.5b-instruct-q4_k_m

writes the .gguf file and checks its SHA-256 against models/llm-pins.json. For Qwen3.5 4B fetch both of its files into the same folder:

    python3 tools/pin_llm.py fetch lsb-models qwen3.5-4b-q4_k_m qwen3.5-4b-mmproj-f16

 Copy it to the device, type its path (or its folder) under "Import" in the Answer model section, or call POST /llm/import with {"model": "qwen2.5-1.5b-instruct-q4_k_m", "path": "/storage/emulated/0/Download/lsb-models"}.

## Building from source

    ./gradlew :app:assembleRelease

needs JDK 17, the Android SDK (compileSdk 35), the NDK and CMake 3.22.1 (the build fetches llama.cpp b13468 with git and checks its commit). The APK lands in app/android/build/outputs/apk/release/. The engine alone builds and tests without the Android SDK: LSB_JVM_ONLY=1 ./gradlew :core:test :api:test.
