# Model selection

v0.1.0 uses two models, both run on the device by ONNX Runtime 1.20.0 on the CPU. Both are pinned to an exact Hugging Face revision and every file is checked against a SHA-256 checksum (models/pins.json) before the app uses it.

Text: sentence-transformers all-MiniLM-L6-v2, int8-quantised ONNX export from Xenova/all-MiniLM-L6-v2 (revision 751bff37182d3f1213fa05d7196b954e230abad9). 384-dimensional embeddings, 256-token window, 23 MB. Apache-2.0. Used for all document text, subtitles and transcripts, file metadata and media tags.

Images: OpenAI CLIP ViT-B/32, int8-quantised text and vision encoders from Xenova/clip-vit-base-patch32 (revision 6b7c523703ae26e39be4b03774966f8571c7f523). 512-dimensional shared space, 65 MB text encoder plus 89 MB vision encoder. MIT. Used for photos, screenshots, diagrams, video keyframes and APK icons, and to embed the query words so they can be compared with pictures.

Total download about 178 MB. Models are not in the APK and not in the repository; the app downloads them once (Setup tab or POST /models/download) or imports them from a folder (POST /models/import), and works offline afterwards.

## Why these

They are small enough for all three target devices (8 GB and 12 GB RAM) with room left for indexing, they have mature ONNX exports, and their tokenizers and preprocessing are simple enough to reimplement exactly in Kotlin. The CI parity test (core/src/test/.../ModelParityTest.kt) compares the Kotlin tokenizers, image preprocessing and embeddings with the Python reference implementation on every build. Results from the latest build are in [verification](../verification/).

Larger alternatives seen in the candidate projects (EmbeddingGemma, BGE-M3, SigLIP 2, CLIP ViT-L/14, Whisper, OCR, local LLMs) would improve quality, multilingual coverage or add OCR and speech, at a cost of hundreds of megabytes to several gigabytes and much slower first indexing. They are on the [roadmap](roadmap.md).

## Known limits of these models

all-MiniLM-L6-v2 is English-centric and sees only about 200 words at a time (256 tokens), so long documents are split into overlapping chunks. CLIP ViT-B/32 is good at general scenes and objects and weak at reading text inside images, so screenshots of code or equations are found mostly through their filename-free visual content rather than their words. Neither model reads text in pictures (no OCR) or hears audio (no speech recognition) in v0.1.0.
