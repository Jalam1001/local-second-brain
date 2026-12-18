# Research: the six candidate projects

The PRD named six open-source projects as a guide. None of them was adopted as a dependency. I read each project's README on 2026-12-18 and took ideas from them into one design of my own, described in [architecture.md](architecture.md).

## What each project does

Better Files (aipdv/better-files) is an Android file manager with "meaning search" over documents and photos. It downloads EmbeddingGemma (about 320 MB) plus a second image model (about 110 MB), indexes newest files first, resumes after interruption, and falls back to keyword-only search on phones with less than about 3.5 GB of RAM. It is the only candidate that runs on Android, and it shows that on-device semantic search works but that model size and first-index time are the main pain points.

Soma (AwesomeDog/soma) is a desktop single binary with CLI, web UI and HTTP API. It uses EmbeddingGemma, a Qwen3 reranker, Qwen3-VL for images and Whisper for audio, and combines BM25, vectors and HyDE. Derived data lives in SQLite with sqlite-vec and source files are never modified. MIT license.

Unfoldly (Unary-Works/Unfoldly) is a macOS beta that finds files "by what you remember" and supports follow-up questions. It runs GGUF language and vision-language models through llama.cpp, stores vectors in ChromaDB and uses BGE embedding and reranking with lexical search. Apache-2.0.

magpie (newdee/magpie) is a Rust/Tauri desktop launcher. Keyword search is SQLite FTS5 BM25, fused with semantic results by reciprocal rank fusion; text uses multilingual-e5-small and images SigLIP 2, both through ONNX. Everything sits in one SQLite file and vectors are held in memory. MIT.

FrameScout (bobgsning/FrameScout) is a Windows image and video search app. It uses SigLIP 2 (768-dimensional) through ONNX Runtime, EasyOCR for text in images, samples video at 1 frame per second, and keeps vectors in SQLite (WAL) with an in-memory flat matrix searched by dot product. Apache-2.0.

MediaSearch / OmniSearch (Suman-2901/MediaSearch) is a Python server: BGE-M3 dense retrieval plus BM25 by rank fusion, a cross-encoder reranker, CLIP ViT-L/14 for images and frames, Tesseract OCR and Whisper. It needs about 5 GB of models and 8 GB of RAM.

## What I took, and what I left

Taken: one SQLite file for metadata, keyword index and vectors (magpie, FrameScout, Soma); brute-force cosine over an in-memory matrix, which is fast enough at personal scale (magpie, FrameScout); hybrid keyword plus semantic retrieval (magpie, Soma, OmniSearch); ONNX Runtime as the inference engine (magpie, FrameScout); a shared text-image embedding space for searching pictures with words (FrameScout, OmniSearch); never modifying source files and indexing only chosen folders (all six); resumable, incremental indexing (Better Files); a local HTTP API (Soma, OmniSearch); follow-up questions over earlier results (Unfoldly), in v0.1.0 limited to asking where earlier results are stored.

Taken later in v0.1.0 at your request: a local language model run through llama.cpp from a GGUF file (Unfoldly), kept small (1.5B parameters, 1.1 GB) and loaded only when answering, not while indexing, so it fits the 8 GB Galaxy Tab A9.

Left for later: larger language models and vision-language models (Unfoldly, Soma), because they need several gigabytes of RAM; rerankers, OCR and speech recognition (Soma, FrameScout, OmniSearch) because each adds 100 MB to several GB and slows first indexing. v0.1.0 keeps the total model download under 200 MB (about 178 MB) so it fits all three target devices; see [model-selection.md](model-selection.md) and [roadmap.md](roadmap.md).

## Resulting strategy

A Kotlin engine with no Android dependencies (so it can be tested on any JVM), two small quantised ONNX models (all-MiniLM-L6-v2 for text, CLIP ViT-B/32 for images and for matching words to images), SQLite FTS4 with BM25 for keywords, vectors as float32 blobs, weighted fusion of keyword and semantic scores, extraction per category (documents, images, audio, video, APKs), a summary of what you have and where that only ever uses indexed evidence, and an optional small local model that writes a cited answer from the retrieved passages.
