# Local Second Brain

Ask your Android phone or tablet about your own files in plain words. It tells you what you have and where it is, and a language model running on the phone writes a short answer that names the files it came from. It also chats, reads the text in pictures, translates and speaks. Your files are only read, never changed or uploaded, and everything runs on the phone.

<p class="install"><a class="btn" href="https://github.com/Jalam1001/local-second-brain/releases/download/v0.5.1/local-second-brain-v0.5.1.apk">Install the Android app (v0.5.1, 81 MB)</a></p>

Open the button's link in your phone's browser, then open the downloaded file and allow installing from that browser if Android asks. Android 13 or newer, 64-bit. Its SHA-256 checksum, the verification report and the test files are on the [release page](https://github.com/Jalam1001/local-second-brain/releases/tag/v0.5.1), and every version is on the [releases list](https://github.com/Jalam1001/local-second-brain/releases). A newer version installs over the old one and keeps your index and models.

After installing: on the Folders tab allow All files access and add your folders; on the Setup tab tap Download models (about 180 MB, once). The [installation guide](installation.md) has the details.

## What it does

**Ask your files.** Find documents by meaning, not file name ("everything I have about neural networks"), and photos and screenshots by what is in them ("photos of circuit boards"). Text inside pictures and scanned PDF pages is read too. Every result shows where the file is, with the page or passage. Ask "where is it stored?" about the last results, or list a whole folder. An optional answer model writes the answer from the files found, numbering each source, and the microphone, speaker, Copy and Share sit beside it.

**Chat.** Talk to the answer model directly, without searching your files. Attach a picture or a PDF to ask about it. Under each answer: Copy, Retry, Share, read aloud, and More with Edit and Delete.

**OCR.** Attach a picture or a PDF in the chat and tap OCR to see its text, read on the phone by PP-OCRv5. A question after it is about that text.

**Translate.** Typed text, or the text of a picture or PDF, between 11 languages: English, Spanish, Chinese, Hindi, Arabic, French, Portuguese, Russian, Japanese, German and Korean (Arabic shown right to left). Hy-MT2 1.8B by Tencent is the default translator; TranslateGemma 4B and Qwen3.5 4B are there too.

**Voice.** Answers, chat replies and translations can be read aloud by Supertonic 3, Kokoro or Pocket TTS, with Android's own voice as the fallback. The microphone in Chat, Translate and Ask writes down what you say with Whisper small, so you can check it before sending. Each voice is an optional download, with Try and Remove.

**Models.** One drop-down in Setup lists every answer model with its size and whether it is on the phone: Qwen3.5 4B (for 12 GB phones), Qwen2.5 1.5B and 0.5B, LFM3-VL 2B and LFM3 1.7B (Liquid AI), MiniCPM-V 4.6 and MiniCPM5 2B (OpenBMB), Gemma 4 E2B (Google), and popular models from Meta, Microsoft, Hugging Face, IBM and Mistral AI. No listed model is over 4 GB. Recommended for this phone reads the phone's memory and storage and suggests one. Search Hugging Face from the app for more models that run on the phone. The Compare tab runs the same questions and pictures on several models and shows time, speed and memory, so you can pick for yourself. Models are kept in a LocalSecondBrain folder, so they survive an uninstall.

**Folders.** Add Download, DCIM, Documents and other folders with a tap, including SD cards and USB drives. Indexing runs in the background with a notification.

**For scripts.** A local REST API on 127.0.0.1 (this phone only), for Termux and your own tools, with an optional access token. See [REST API](api.md).

The Setup screen keeps each part folded to one line that says where it stands, and opens with a tap.

## Privacy

Files are only read. The index stays in the app's private storage and is left out of backups. The only network use is the one-time model downloads you start, and your search words when you search Hugging Face. Answers, translations, text reading and voice all run on the phone.

## How it is tested

Every release passes unit tests and a full run on an Android emulator against a fixed set of test files, at a phone size and a tablet size, plus update checks from the previous release, and is then tested by hand on a phone (a OnePlus 8 Pro, and a Galaxy S26 since v0.3.3). v0.5.1 passed 67 of 67 emulator checks; see the [verification report](verification.md) and [benchmarks](benchmarks.md).

## What is next

v0.5.1, released Jan 2: DT-OCR-1.0 as a second reader for OCR in Chat, which shows tables as tables and formulas as math. v0.5.0, released Jan 1: TinyASR English as a second, faster speech-to-text model beside Whisper small, at the mic and in a new Spoken words setting that writes down what is said in your recordings and videos, so search finds the words and the minute. v0.4.1, released Dec 28: a Context size setting for the model on the phone and a Longest answer setting for cloud models. v0.4.0, released Dec 27: a choice of picture search model (CLIP built in, or WeMM-Embedding-Omni 0.9B as an optional download that also searches the sound of audio files and the pictures and sound of videos) and of search storage (Standard, or sqlite-vector for large collections). Next, v0.6.0 network storage. See the [roadmap](roadmap.md).

More: [user guide](user-guide.md), [architecture](architecture.md), [models](model-selection.md), [limitations](limitations.md), [requirements (PRD)](PRD.md), [source code](https://github.com/Jalam1001/local-second-brain).
