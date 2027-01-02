# Roadmap

The version plan follows section 19 of the [PRD](PRD.md). The items under each version that come from v0.1.0's own limitations are my proposals.

v0.2, distributed storage discovery: index SMB/Samba shares on Windows and Linux computers and network storage into the same index, without copying the files. The engine already reads files through a storage-source interface (core/.../discovery), so a network source plugs in beside the local one. Also proposed for v0.2: user-adjustable processing limits in the app (they are fixed defaults in v0.1.0) and automatic re-indexing when files change.

v0.2.0 became the model-library release after the phone tests: answer models from Qwen, Liquid AI, OpenBMB and Google, models kept across reinstalls, the Compare tab, and adding Download and other folders directly. The network-storage work planned for v0.2 moves to the next version.

v0.3.0, asked for by the tester on Dec 20, released Dec 21 with a new look for phones and tablets added after his first phone test (translation models compared first at the tester's request, tools/translate-probe/results/RESULTS.md):
- Chat mode: a Chat tab where you talk to the answer model directly and attach a picture or a PDF to ask about it, without searching the index. Pictures go to models that read pictures; a PDF's text (and scanned pages read by OCR) is cut to the passages closest to the question so it fits the model's context.
- Models from Hugging Face: search Hugging Face from the app, shown only for models the app can run (GGUF files for llama.cpp; picture reading only when the repo has the matching mmproj file). Each file shows its size, its quantization in plain words, and whether it fits this phone. Typing a repo name works too. A downloaded model keeps its name in the library under "From Hugging Face", with Remove. Its SHA-256 is taken from Hugging Face's file record and checked after the download. A few popular models, checked with the app's llama.cpp first, are listed beside the current ones.
- Recommended for this phone: the app reads memory, free storage and the chip, says in plain words how large a model the phone can run and what the compressed versions (quantizations) mean, and offers one best pick with a Download button plus a faster and a more accurate alternative.
- Translator, beside the chat: translate typed text, or the text in an attached picture or PDF (read by OCR first), with the answer model on the phone. A from/to picker, with the source language detected. Languages, chosen by the tester on Dec 20: English, Spanish, Chinese, Hindi, Arabic, French, Portuguese, Russian, Japanese, German and Korean; each is tested and reported, Arabic shown right to left.
- Searching Hugging Face sends the search words to Hugging Face; it happens only when you search.

v0.3.1, released Dec 22: OCR as a function in the chat (asked for by the tester on Dec 21), icons under each answer (Copy, Retry, Share) and type with more contrast.

v0.3.2, released Dec 24: voice in and out (asked for by the tester on Dec 22). Three voices side by side (Supertonic 3, Kokoro, Pocket TTS) with Android's voice as the fallback, Whisper small to listen, all in one drop-down with Download, Try and Remove; the microphone and the speaker in Chat, Translate and Ask; Setup cards folded to one line (the tester on Dec 23: "The gui is cluttered").

v0.3.3, released Dec 25, moved ahead of v0.4.0 by the tester on Dec 24 ("that would be 0.3.3 before we move on to 4"): cloud answer models with the person's own API key, from NVIDIA's API catalog (build.nvidia.com, free models) and OpenRouter, both OpenAI-style APIs. The key is pasted in Setup and kept encrypted with Android Keystore; local models stay the default, a cloud answer is marked as one, and the phone writes the answer when the cloud cannot. This was planned as v0.5.0 on Dec 23. The release also has the rebuilt Models pages, Translate under a chat answer, the chat ideas under the message bar and a readable REST API page in a browser.

v0.4.0, released Dec 27 (queued by the tester on Dec 19, scope set on Dec 26: "It's not a replacement, it's an option"): WeMM-Embedding-Omni 0.9B as an optional picture search model beside CLIP, with audio (the first 60 s of sound) and video (16 pictures and the first 60 s of sound) inside it; sqlite-vector as an optional search storage; the rose fix.

v0.4.1, released Dec 28 (agreed by the tester on Dec 27: "build both"): a Context size setting for the model on the phone and a Longest answer setting for cloud models, as drawn on Dec 26.

v0.5.0, released Jan 1, 2027 (the tester, Dec 30: "Can we try this as an additional option", then "Both uses"): TinyASR English, Telegram's speech-to-text, beside Whisper small, at the mic and for Spoken words in search, with Play from the minute and a language check that leaves out recordings in other languages.

v0.5.1, Jan 2027 (the tester, Dec 30: "Check it after v0.5.0"; Jan 1: "Yes"; Jan 2: "Draw it", then "Build it"): DT-OCR-1.0 as a second reader for tables and formulas in Chat, beside PP-OCRv5, as an optional 1.0 GB download.

v0.6.0: network storage (SMB and other shares), moved from v0.5.0. An agent mode was considered on Dec 23 and dropped for now.

v0.1.1 brought forward two v0.3 items after the first phone test: on-device OCR for screenshots, photos of text and scanned PDFs, and a larger answer model (Qwen3.5 4B) that also describes pictures.

v0.4, enhanced multimedia understanding (planned as v0.3 before Dec 20): speech recognition for recordings and videos with a small Whisper model, run while charging; more keyframes per video with segment-level results; optional larger models (for example EmbeddingGemma or multilingual-e5 for text, SigLIP 2 for images) offered as extra downloads; a reranker for the top results; larger or faster answer models and GPU or NPU acceleration for them; answers that use earlier questions in the conversation; XLSX, PPTX and EPUB extraction; APK icon analysis.

v0.5, personal knowledge graph: extract concepts, entities and relationships from the index and connect related information across formats and storage locations.

v0.6, executable information workflows: connect the knowledge graph and the REST API to user-authorised scripts, tools and agents.

Always: processing stays on the user's devices, files are never modified, and every release ships with a verification report.
