# Model selection

v0.1.0 uses two models, both run on the device by ONNX Runtime 1.20.0 on the CPU. Both are pinned to an exact Hugging Face revision and every file is checked against a SHA-256 checksum (models/pins.json) before the app uses it.

Text: sentence-transformers all-MiniLM-L6-v2, int8-quantised ONNX export from Xenova/all-MiniLM-L6-v2 (revision 751bff37182d3f1213fa05d7196b954e230abad9). 384-dimensional embeddings, 256-token window, 23 MB. Apache-2.0. Used for all document text, subtitles and transcripts, file metadata and media tags.

Images: OpenAI CLIP ViT-B/32, int8-quantised text and vision encoders from Xenova/clip-vit-base-patch32 (revision 6b7c523703ae26e39be4b03774966f8571c7f523). 512-dimensional shared space, 65 MB text encoder plus 89 MB vision encoder. MIT. Used for photos, screenshots, diagrams, and video keyframes, and to embed the query words so they can be compared with pictures.

Total download for search about 178 MB. Models are not in the APK and not in the repository; the app downloads them once (Setup tab or POST /models/download) or imports them from a folder (POST /models/import), and works offline afterwards.

## Why these

They are small enough for all three target devices (8 GB and 12 GB RAM) with room left for indexing, they have mature ONNX exports, and their tokenizers and preprocessing are simple enough to reimplement exactly in Kotlin. The CI parity test (core/src/test/.../ModelParityTest.kt) compares the Kotlin tokenizers, image preprocessing and embeddings with the Python reference implementation on every build. Results from the latest build are in [verification](../verification/).

## Text in pictures (v0.1.1)

PP-OCRv5 mobile from PaddleOCR (PaddlePaddle/PP-OCRv5_mobile_det_onnx and PP-OCRv5_mobile_rec_onnx, official ONNX files, Apache-2.0, about 21 MB together) reads printed text in screenshots, photos and scanned PDF pages through the same ONNX Runtime as the search models. It was chosen over Google ML Kit (needs Google Play Services or a bundled model per script, not open source), Tesseract (larger, slower and weaker on photos) and Florence-2 (a 0.23B model at about 275 MB that is slower per page). Small vision language models can also transcribe text, and the vision probe showed Qwen3.5 4B doing so word for word, but at tens of seconds per picture on a phone; PP-OCRv5 takes about a second and runs for every picture and scanned page.

## Picture descriptions and the larger answer model (v0.1.1)

Qwen3.5 4B, Q4_K_M GGUF with its image part (mmproj F16) from unsloth/Qwen3.5-4B-GGUF (revision e87f176479d0855a907a41277aca2f8ee7a09523), 2.74 GB plus 0.67 GB, Apache-2.0. Qwen does not publish GGUF files for Qwen3.5; Unsloth's conversion is pinned by SHA-256. It is natively multimodal (Qwen reports OCRBench 85.0 and MMMU 77.6), so one model both describes pictures while indexing and writes the answers, and only one model is in memory. llama.cpp b13468 runs it with its mtmd library (tools/vlm-probe checks this on every change). Thinking is turned off with an empty think block, so answers stay short. Suggested for phones with 12 GB of memory; on smaller devices the app suggests Qwen2.5 1.5B. Considered: LFM2-VL and LFM3-VL from Liquid AI (strong OCR scores, but the LFM Open License limits commercial use above a revenue threshold), MiniCPM-V 4.6 (0.8B, Apache-2.0, fast, but its 1.1 GB F16 image part and weaker answers), Qwen3-VL 4B (good, older), SmolVLM 256M and 500M (very small, descriptions too vague to search by).

## Model library (v0.2.0)

From v0.2.0 the app offers answer models from four makers so they can be compared on the same phone (Compare tab). Each was pinned (models/llm-pins.json) and run with the app's own llama.cpp build on a photo, a picture of an invoice and a question from numbered notes before it was added (tools/vlm-probe/results/latest.json, made by the Model library probe workflow).

Qwen: Qwen3.5 4B with picture reading, Qwen2.5 1.5B and 0.5B (above).

Liquid AI: LFM3-VL 2B with picture reading (LiquidAI/LFM3-VL-2B-GGUF, Q4_K_M 1.10 GB plus BF16 image part 0.38 GB) and LFM3 1.7B, text only (1.10 GB). LFM Open License v1.0. Both think before answering by default; the app asks for an answer without thinking, and drops any thinking LFM3 1.7B still writes.

OpenBMB: MiniCPM-V 4.6 with picture reading (openbmb/MiniCPM-V-4.6-gguf, Q4_K_M 0.53 GB plus F16 image part 1.11 GB, Apache-2.0) and MiniCPM5 2B, text only (openbmb/MiniCPM5-2B-GGUF, Q4_K_M 1.56 GB, Apache-2.0).

Google: Gemma 4 E2B with picture reading (unsloth/gemma-4-E2B-it-GGUF, Q4_K_M 3.11 GB plus F16 image part 0.99 GB, Gemma Terms of Use). "E2B" means about 2B parameters do the work per token; the file also holds per-layer embeddings, which is why it is larger than other 2B models. It needed about 5.3 GB of memory in the probe.

Probed and left out: LFM2.5-VL 1.6B and 3B (their descriptions were too vague; one called the invoice a blank image), MiniCPM-V 4 (reading one picture took 46 s on the CI machine, ten times the others) and Gemma 4 E4B (its model file is 5 GB, over the 4 GB limit).

## Answer model (optional download)

Lighter choice (the default before v0.1.1, and the suggestion for 8 GB devices): Qwen2.5 1.5B Instruct, Q4_K_M GGUF from Qwen/Qwen2.5-1.5B-Instruct-GGUF (revision 91cad51170dc346986eccefdc2dd33a9da36ead9), 1.12 GB, Apache-2.0. Smaller choice for tight memory: Qwen2.5 0.5B Instruct, Q4_K_M (revision 9217f5db79a29953eb74d5343926648285ec7e67), 0.49 GB, Apache-2.0. Pins and checksums are in models/llm-pins.json. Both run in llama.cpp b13468 on the CPU.

Why: the PRD caps the model at 4 GB and asks for much smaller. A 1.5B model at 4-bit is the largest size that leaves comfortable room on the 8 GB Galaxy Tab A9 next to the search models and the system (the file is memory-mapped; the 4,096-token cache adds about 120 MB). Qwen2.5 Instruct follows instructions and citation formats well for its size, has a 32K context so six sources fit easily, a built-in chat template that llama.cpp applies directly, and a permissive license with no usage gate. Alternatives considered: Llama 3.2 1B and 3B (Llama community license with acceptance terms, which an in-app download would accept for the user), Gemma 2 2B and Gemma 3 1B (Gemma terms with use restrictions), Phi-3.5 mini 3.8B (MIT, but about 2.4 GB at 4-bit and much slower on phones), SmolLM2 1.7B (Apache-2.0, weaker at following source-only instructions). llama.cpp was chosen over MediaPipe LLM Inference and ONNX Runtime GenAI because it runs any GGUF file, has mature ARM dot-product kernels, builds with the NDK into one library inside the APK, and has no Google Play Services or extra runtime downloads.

Larger alternatives seen in the candidate projects (EmbeddingGemma, BGE-M3, SigLIP 2, CLIP ViT-L/14, Whisper, OCR, larger LLMs and vision-language models) would improve quality, multilingual coverage or add OCR and speech, at a cost of hundreds of megabytes to several gigabytes and much slower first indexing. They are on the [roadmap](roadmap.md).

## Known limits of these models

all-MiniLM-L6-v2 is English-centric and sees only about 200 words at a time (256 tokens), so long documents are split into overlapping chunks. CLIP ViT-B/32 is good at general scenes and objects and weak at reading text inside images, so screenshots of code or equations are found mostly through their filename-free visual content rather than their words. Neither model reads text in pictures (no OCR) or hears audio (no speech recognition) in v0.1.0.
