# Installation

Requirements: Android 13 or newer (API 33), a 64-bit ARM or x86_64 device, about 250 MB free for the app and models plus room for the index. Tested targets are the Samsung Galaxy Tab A9 (8 GB), OnePlus 8 Pro (12 GB) and Samsung Galaxy S26 (12 GB).

1. Download the APK from the release page in a phone browser and open it. Allow installing from that browser if Android asks.
2. Open Second Brain. On the Folders tab tap "Allow all files access" and switch it on for Second Brain. The app only reads files.
3. On the Setup tab tap "Download models" (about 178 MB, once). If the device has no internet, copy the minilm and clip folders produced by tools/fetch_models.py to the device and use "Import models".
4. On the Folders tab add folders, for example /storage/emulated/0/Documents, /storage/emulated/0/DCIM, /storage/emulated/0/Pictures, /storage/emulated/0/Music, /storage/emulated/0/Movies and /storage/emulated/0/Download, then tap "Index now". Indexing continues in the background with a notification.
5. Ask questions on the Ask tab, or use the local API (see api.md).

Updates: every release is signed with the same key, so a newer APK installs over the old one and keeps the index and models.

Uninstalling removes the app, its index and its models. Your files are not touched.

## Building from source

    ./gradlew :app:assembleRelease

needs JDK 17 and the Android SDK (compileSdk 35). The APK lands in app/android/build/outputs/apk/release/. The engine alone builds and tests without the Android SDK: LSB_JVM_ONLY=1 ./gradlew :core:test :api:test.
